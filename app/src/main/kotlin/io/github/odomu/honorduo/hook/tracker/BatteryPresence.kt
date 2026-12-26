/*
 * Copyright (C) 2026 yixing233 and HyperDuo contributors
 * Copyright (C) 2026 odomu and HonorDuo contributors
 *
 * This file is part of HonorDuo, a fork of HyperDuo, released under the GNU
 * General Public License v3.0. See the LICENSE file at the repository root, or
 * <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package io.github.odomu.honorduo.hook.tracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.provider.Settings
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import io.github.odomu.honorduo.hook.core.SystemUiHook
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager
import io.github.odomu.honorduo.model.ChargeMode
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusState
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Battery state for readouts in the glyph or status-bar rows.
 *
 * Why the framework and not the filesystem: this module runs inside SystemUI
 * as `android.uid.systemui`, and every kernel-side route is closed to it.
 * `/sys/class/power_supply/battery/` refuses even a rooted shell, the health HAL
 * answers FAILED_TRANSACTION, and `dumpsys battery` is a shell tool rather than an
 * API. What is left is the pair the platform itself uses: the sticky
 * ACTION_BATTERY_CHANGED broadcast for the temperature and the voltage, and
 * BatteryManager for the current.
 *
 * Use the battery broadcast when it arrives, and a bounded watchdog to cover
 * deliveries MagicOS drops. Only the displayed module's configured readings
 * need a sample.
 */
internal object BatteryPresence {

    private val main = Handler(Looper.getMainLooper())

    private data class Readouts(
        val power: Boolean,
        val colorOnly: Boolean,
        val temperature: Boolean,
        val thermalAlert: Boolean,
        val current: Boolean,
        val voltage: Boolean,
    ) {
        fun needed(): Boolean = power || temperature || current || voltage
    }

    private val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    private var appContext: Context? = null
    private var batteryManager: BatteryManager? = null
    private var powerManager: PowerManager? = null
    // The user-facing all-scenarios preference, not a claim about hardware current flow.
    private const val BYPASS_KEY = "charge_separation_all_scenarios_switch"
    private var plugType = 0
    private var bypassEnabled = false
    private val plugged get() = plugType != 0

    internal fun wiredBypass(enabled: Boolean, source: Int): Boolean {
        val wired = BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB
        return enabled && (source and wired) != 0
    }

    private fun updateBypass() {
        val next = wiredBypass(bypassEnabled, plugType)
        if (next == StatusState.sWiredBypass) return
        StatusState.sWiredBypass = next
        updateWatchdog()
        val a = ModuleConfig.appearance()
        if (a.enabled && a.decor.on(Decor.ChargeColors)) {
            // Include the native battery tint, which is set during row synchronization.
            StatusBarRowManager.syncAll(a)
            SystemUiHook.invalidateHosts()
        }
    }

    private fun observeBypass(context: Context) {
        val resolver = context.contentResolver
        fun refreshSetting() {
            bypassEnabled = runCatching { Settings.Secure.getInt(resolver, BYPASS_KEY, 0) == 1 }
                .getOrDefault(false)
            updateBypass()
        }
        runCatching {
            resolver.registerContentObserver(Settings.Secure.getUriFor(BYPASS_KEY), false,
                object : ContentObserver(main) {
                    override fun onChange(selfChange: Boolean) = refreshSetting()
                })
        }
        refreshSetting()
    }
    private var readouts: Readouts? = null
    private var intervalMs = 0L
    private val watchdogTick = object : Runnable {
        override fun run() {
            val context = appContext ?: return
            val needed = readouts ?: return
            if (!barVisible()) return
            refresh(context, needed)
            if (readouts === needed && barVisible() && !main.hasCallbacks(this)) {
                main.postDelayed(this, intervalMs)
            }
        }
    }

    private fun barVisible(): Boolean =
        ScreenStateTracker.isScreenOn && BarVisibility.shown && !StatusBarRowManager.suppressed

    private fun updateWatchdog() {
        if (appContext == null) return
        val a = ModuleConfig.appearance()
        val needed = if (barVisible() && a.enabled) {
            val temperature = a.perfTemp || a.hasRingPart(Prefs.PART_TEMP)
            val showPower = a.perfPower || a.perfRunning ||
                a.hasRingPart(Prefs.PART_POWER) || a.hasRingPart(Prefs.PART_RUNNING)
            val colorOnly = !showPower && plugged && !StatusState.sWiredBypass && a.decor.on(Decor.ChargeColors)
            Readouts(
                power = showPower || colorOnly,
                colorOnly = colorOnly,
                temperature = temperature,
                thermalAlert = temperature && a.roleColorsTemp,
                current = a.perfCurrent || a.hasRingPart(Prefs.PART_CURRENT),
                voltage = a.perfVoltage || a.hasRingPart(Prefs.PART_VOLTAGE),
            ).takeIf { it.needed() }
        } else null
        val interval = a.perfRefreshSec.coerceIn(Prefs.MIN_PERF_REFRESH_SEC, Prefs.MAX_PERF_REFRESH_SEC) * 1_000L
        val demandChanged = readouts != needed
        if (!demandChanged && intervalMs == interval) return
        readouts = needed
        intervalMs = interval
        main.removeCallbacks(watchdogTick)
        if (needed != null) {
            if (demandChanged) main.post(watchdogTick)
            else main.postDelayed(watchdogTick, interval)
        }
    }

    fun onVisibilityChanged() {
        if (Looper.myLooper() == Looper.getMainLooper()) updateWatchdog()
        else main.post { updateWatchdog() }
    }

    fun onConfigChanged() {
        if (appContext == null) return
        main.post {
            updateWatchdog()
            // A change to the warning threshold can update the color without reading sensors.
            if (readouts?.thermalAlert == true &&
                StatusState.updateBatteryHot(ModuleConfig.appearance().tempThreshold)
            ) {
                SystemUiHook.invalidateHosts()
            }
        }
    }

    @Synchronized
    fun start(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext ?: context
        appContext = app
        batteryManager = app.getSystemService(BatteryManager::class.java)
        powerManager = app.getSystemService(PowerManager::class.java)
        ScreenStateTracker.addListener { onVisibilityChanged() }
        BarVisibility.addListener { onVisibilityChanged() }

        observeBypass(app)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ignored: Context?, intent: Intent?) {
                val attached = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
                if (plugType != attached) {
                    plugType = attached
                    if (!plugged) StatusState.sChargePowerW = StatusState.POWER_UNKNOWN
                    updateBypass()
                    updateWatchdog()
                }
                val needed = readouts ?: return
                if (barVisible()) refresh(app, needed, intent)
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // ACTION_BATTERY_CHANGED is a system-protected broadcast.
                app.registerReceiver(receiver, batteryFilter, Context.RECEIVER_EXPORTED)
            } else {
                app.registerReceiver(receiver, batteryFilter)
            }
        } catch (_: RuntimeException) {
            // The watchdog can still read on devices that refuse the receiver.
        }
        onVisibilityChanged()
    }

    private fun refresh(context: Context, needed: Readouts, directIntent: Intent? = null) {
        try {
            val battery = directIntent ?: context.registerReceiver(null, batteryFilter) ?: return
            val status = battery.getIntExtra(
                BatteryManager.EXTRA_STATUS,
                BatteryManager.BATTERY_STATUS_UNKNOWN,
            )
            // FULL still counts as attached, even after charging current falls to zero.
            val attached = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 ||
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            val temperature = if (needed.temperature) {
                battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, StatusState.TEMP_UNKNOWN)
            } else StatusState.TEMP_UNKNOWN
            val wholeDegrees = if (temperature != StatusState.TEMP_UNKNOWN) {
                (temperature / 10f).roundToInt()
            } else StatusState.TEMP_UNKNOWN
            // The ring and the standalone row can receive the charger transition at
            // different times. Share one watt sample between both power readouts.
            val voltage = if (needed.power || needed.voltage) {
                battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, StatusState.VOLTAGE_UNKNOWN)
            } else StatusState.VOLTAGE_UNKNOWN
            val current = if (needed.power || needed.current) currentNow(context) else StatusState.CURRENT_UNKNOWN
            val thermal = if (needed.thermalAlert) thermalStatus(context) else StatusState.THERMAL_UNKNOWN
            publish(
                attached,
                if (needed.power) wattsOf(current, voltage) else StatusState.POWER_UNKNOWN,
                wholeDegrees,
                thermal,
                if (needed.current) current else StatusState.CURRENT_UNKNOWN,
                if (needed.voltage) voltage else StatusState.VOLTAGE_UNKNOWN,
            )
        } catch (error: RuntimeException) {
            // Permissions or ROM differences must never crash SystemUI.
            if (ModuleConfig.debugLog()) android.util.Log.w("HonorDuoX-Battery", "Reading failed", error)
        }
    }

    /**
     * The framework's own throttling verdict on the SoC.
     *
     * A public call with no permission, and a different question from the battery
     * temperature: it is reached from skin and junction sensors this process cannot
     * read, and it is the platform already deciding to slow the device down. The
     * readout uses it to turn hot before the battery has warmed, which is the state
     * a user notices as stutter.
     */
    private fun thermalStatus(context: Context): Int = try {
        powerManager?.currentThermalStatus ?: context.getSystemService(PowerManager::class.java)
            ?.currentThermalStatus
            ?: StatusState.THERMAL_UNKNOWN
    } catch (_: RuntimeException) {
        StatusState.THERMAL_UNKNOWN
    }

    // Some Honor HALs expose BOTH charge and current in mAh/mA. Estimate full capacity
    // from the counter and SOC once, independently of how small the instantaneous current is.
    internal class CurrentUnits(honor: Boolean) {
        private var scale = if (honor) 0 else 1
        private var retryAt = 0L

        fun microamps(raw: Int, battery: BatteryManager): Int {
            if (raw == StatusState.CURRENT_UNKNOWN || raw == 0) return raw
            // A mixed-unit HAL delivering >50 A in supposed mA is already reporting µA.
            if (abs(raw.toLong()) > 50_000L) scale = 1
            if (scale == 0 && SystemClock.elapsedRealtime() >= retryAt) {
                retryAt = SystemClock.elapsedRealtime() + 60_000L
                try {
                    val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    val charge = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                    if (percent in 1..100 && charge > 0) {
                        val full = charge * 100L / percent
                        if (full in 500L..30_000L) scale = 1000
                        if (full >= 500_000L) scale = 1
                    }
                } catch (_: RuntimeException) {
                    // Keep the Android default and retry only on a later requested sample.
                }
            }
            return if (scale == 1000) raw * 1000 else raw
        }
    }

    private val currentUnits = CurrentUnits(Build.MANUFACTURER.equals("HONOR", ignoreCase = true))

    internal fun currentNow(context: Context): Int {
        val bm = batteryManager ?: context.getSystemService(BatteryManager::class.java) ?: return StatusState.CURRENT_UNKNOWN
        val now = try {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        } catch (_: RuntimeException) {
            StatusState.CURRENT_UNKNOWN
        }
        // A full battery can report a real zero while the rolling average is still high.
        if (now != StatusState.CURRENT_UNKNOWN) return currentUnits.microamps(now, bm)

        val average = try {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        } catch (_: RuntimeException) {
            StatusState.CURRENT_UNKNOWN
        }
        return currentUnits.microamps(average, bm)
    }

    /**
     * The power going into the battery, in watts, from its own current and voltage.
     */
    internal fun wattsOf(currentUa: Int, voltageMilliVolts: Int): Float {
        if (currentUa == StatusState.CURRENT_UNKNOWN || voltageMilliVolts <= 0) {
            return StatusState.POWER_UNKNOWN
        }
        // µA × mV = nW. Keep the conversion continuous down to trickle currents.
        return (abs(currentUa.toLong()) * voltageMilliVolts / 1_000_000_000.0).toFloat()
    }

    private fun publish(
        attached: Boolean, watts: Float, temperature: Int, thermal: Int, currentUa: Int, voltageMv: Int,
    ) {
        val beforeAttached = StatusState.sChargingAttached
        val beforeWatts = StatusState.sChargePowerW
        val beforeTemperature = StatusState.sBatteryTempC
        val beforeCurrent = StatusState.sCurrentUa
        val beforeVoltage = StatusState.sVoltageMv

        StatusState.sChargingAttached = attached
        StatusState.sChargePowerW = watts
        StatusState.sBatteryTempC = temperature
        StatusState.sThermalStatus = thermal
        StatusState.sCurrentUa = currentUa
        StatusState.sVoltageMv = voltageMv
        val hotMoved = StatusState.updateBatteryHot(ModuleConfig.appearance().tempThreshold)

        // A color-only sample only needs a repaint when it crosses a threshold.
        val powerChanged = if (readouts?.colorOnly == true) {
            beforeWatts.isNaN() != watts.isNaN() ||
                ChargeMode.Normal.forPower(beforeWatts) != ChargeMode.Normal.forPower(watts)
        } else beforeWatts.compareTo(watts) != 0
        val moved = beforeAttached != attached ||
            powerChanged ||
            beforeTemperature != temperature ||
            beforeCurrent != currentUa ||
            beforeVoltage != voltageMv
        if (moved || hotMoved) SystemUiHook.invalidateHosts()
    }
}
