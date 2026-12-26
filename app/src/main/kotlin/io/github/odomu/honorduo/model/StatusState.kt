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

package io.github.odomu.honorduo.model

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.telephony.CellSignalStrength
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.view.View
import androidx.core.content.ContextCompat
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.hook.core.SystemUiHook
import io.github.odomu.honorduo.hook.statusbar.ClockTicker
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager
import io.github.odomu.honorduo.hook.tracker.BarVisibility
import io.github.odomu.honorduo.hook.tracker.BatteryPresence
import io.github.odomu.honorduo.hook.tracker.FpsTicker
import io.github.odomu.honorduo.log.LogManager
import io.github.odomu.honorduo.hook.tracker.ScreenStateTracker
import io.github.odomu.honorduo.hook.tracker.WeatherManager
import io.github.odomu.honorduo.hook.tracker.WifiPresence
import io.github.odomu.honorduo.model.StatusState.Companion.SIMS_INTERVAL_MS
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.round

/**
 * Snapshot of everything the status glyph needs: battery level and charge state,
 * the Wi-Fi and mobile signal levels, and the ink MagicOS is drawing the status
 * bar icons in.
 *
 * Every reading comes from a public field or method of the host, so nothing
 * here guesses:
 *
 * - battery state from `HwBatteryManager`, the singleton
 *   `HwStatusBarBatteryView.onBatteryUpdate` itself reads, so the glyph and the
 *   native battery artwork can never disagree;
 * - ink supplied by the row's tint event, resolved at the visible glyph's position;
 * - Wi-Fi and mobile levels from the two `setIconForView` entry points, the one
 *   call every signal icon on this ROM goes through;
 * - per-SIM levels from telephony, because the icons name no SIM.
 */
internal class StatusState(val host: View) {

    @JvmField
    var level = -1

    @JvmField
    var charging = false

    @JvmField
    var quickCharging = false
    private var protocolMode = ChargeMode.Off
    internal val chargeMode: ChargeMode
        get() = when {
            sWiredBypass -> ChargeMode.Bypass
            sChargingAttached -> protocolMode.forPower(sChargePowerW)
            else -> protocolMode
        }

    @JvmField
    var low = false

    @JvmField
    var powerSave = false

    /** The visible glyph's tint, supplied by its row rather than the hidden battery. */
    @JvmField
    var ink = 0

    @JvmField
    var wifiLevel = -1

    @JvmField
    var mobileLevel = -1

    @JvmField
    var wifiPresent = true

    @JvmField
    var mobileType = ""

    /** Per-card types by physical slot. Empty means this card has no reading yet. */
    @JvmField
    var slotTypes: Array<String> = arrayOf("", "")

    /** Per-SIM levels by slot; a fresh array each refresh, never mutated in place. */
    @JvmField
    var slotLevels = intArrayOf(-1, -1)

    /** How many of [slotLevels] carry a reading. */
    @JvmField
    var sims = 0

    /** Current Bluetooth headset battery level (0..100), or -1 if unavailable. */
    @JvmField
    var bluetoothBattery = -1

    /** Read only the battery flags, without triggering SIM or hardware sampling. */
    internal fun refreshBattery() {
        ensureHostFields(host.javaClass)
        ensureManager(host.javaClass.classLoader)

        val manager = manager()
        if (manager != null && mgrLevel != null) {
            level = Refl.getInt(mgrLevel, manager, level)
            charging = Refl.getBool(mgrCharging, manager, charging)
            powerSave = Refl.getBool(mgrPowerSave, manager, powerSave)
            protocolMode = ChargeMode.of(charging,
                Refl.getBool(mgrQuick, manager, false) || Refl.getBool(mgrWireless, manager, false),
                Refl.getBool(mgrSuperQuick, manager, false) || Refl.getBool(mgrTurbo, manager, false) ||
                    Refl.getBool(mgrSuperWireless, manager, false),
            )
        } else {
            level = Refl.getInt(hostLevel, host, level)
            charging = Refl.getBool(hostCharging, host, charging)
            powerSave = Refl.getBool(hostPowerSave, host, powerSave)
            protocolMode = ChargeMode.of(charging, false, false)
        }
        quickCharging = protocolMode == ChargeMode.Fast || protocolMode == ChargeMode.Super
        low = level >= 0 && level <= ModuleConfig.appearance().lowThreshold
    }

    fun refresh() {
        refreshBattery()
        resolvePending(resourcesOf(host))

        // One telephony poll is enough for every host, so it is rate-limited here rather than expressed as a background subscription no host owns.
        val appearance = ModuleConfig.appearance()
        if (appearance.dualSim || appearance.foldsMobile() || appearance.perfSignal ||
            (!sSlotKnown && sMobileLevel < 0)
        ) {
            sampleSimsIfDue()
        }

        wifiLevel = sWifiLevel
        mobileLevel = dataSimSignalLevel()
        wifiPresent = sWifiPresent
        // The radio is the answer; the icon name only refines it and is the fallback
        // when telephony has no reading for the card. Trusting the icon alone made the
        // capsule's type text vanish as soon as the ROM stopped drawing a type icon -
        // which is exactly what switching 5G off does on this build.
        val types = sSlotTypes
        if (!slotTypes.contentEquals(types)) {
            slotTypes = types.copyOf()
        }

        val slots = sSlotLevels
        slotLevels[0] = slots[0]
        slotLevels[1] = slots[1]
        // A row exists for a slot that is in service, even while its level read has not
        // arrived yet. Counting only valid levels made the layout collapse to one row
        // right after a SIM was re-enabled - the other card's dots disappeared with it.
        sims = (if (slotHasRow(0, slots[0])) 1 else 0) + (if (slotHasRow(1, slots[1])) 1 else 0)
        val dataType = types.getOrNull(sDataSlot)?.takeIf { it.isNotEmpty() }
        mobileType = dataType ?: if (!sSlotKnown) {
            types.firstOrNull { it.isNotEmpty() } ?: shownLabel(sMobileType)
        } else ""

        bluetoothBattery = if (appearance.btBatteryMode > 0) sBluetoothBatteryLevel else -1

    }


    /** Current glyph foreground; previews may supply their own ink. */
    fun foreground(): Int = if (ink != 0) ink else DEFAULT_FOREGROUND


    companion object {

        /** Latest resolved signal levels; shared by every status host. */
        @Volatile
        @JvmField
        var sWifiLevel = -1

        @Volatile
        @JvmField
        var sMobileLevel = -1

        /** Latest Bluetooth headset battery level (0..100, or -1 if none). */
        @Volatile
        @JvmField
        var sBluetoothBatteryLevel = -1

        /**
         * Whether the status bar is showing a Wi-Fi indicator at all.
         *
         * The level alone is not enough: the icon chain only reports a level
         * while Wi-Fi is connected, so switching Wi-Fi off would leave the last
         * level behind and the arcs would never disappear.
         */
        @Volatile
        @JvmField
        var sWifiPresent = true

        /**
         * Mobile network type as the status bar itself renders it: "5G", "5GA",
         * "4G"... Empty when there is nothing to show.
         */
        @Volatile
        @JvmField
        var sMobileType = ""

        /**
         * Per-card types by slot.
         *
         * The icon hook sees each card's own type icon, and the card it sits in is the
         * slot, so the two can be recorded together - one table, one source, per card
         * rather than one value standing for both.
         */
        @Volatile
        private var sSlotTypes = arrayOf("", "")
        private var sRawTypes = arrayOf("", "")

        /**
         * The clock string the capsule arrangement draws: "19:41", or "9:41" where
         * the locale's own time format says so.
         *
         * Kept here rather than sampled in the renderer because the renderer
         * also serves the settings preview, which must not tick.
         */
        @Volatile
        @JvmField
        var sClockText = ""

        /** The date the settings preview stacks above its clock sample (preview only). */
        @Volatile
        @JvmField
        var sClockDate = ""

        /** The time the clock sheet's own sample draws; unlike [sClockText] it has seconds. */
        @Volatile
        @JvmField
        var sClockBarText = ""
        
        @Volatile
        @JvmField
        var sClockWeekday = ""

        @Volatile
        @JvmField
        var sClockLunar = ""
        @Volatile
        @JvmField
        var sWeather = ""

        @Volatile
        @JvmField
        var sDataActivity = 0

        @Volatile
        private var sNativeActivityAt = 0L

        /** Prefer activity changes reported by the ROM's own mobile icon. */
        fun noteNativeDataActivity(res: Resources?, resId: Int) {
            if (res == null || !ModuleConfig.appearance().screenshotSignal) return
            val direction = when (runCatching { res.getResourceEntryName(resId) }.getOrNull()) {
                "stat_sys_signal_in" -> 1
                "stat_sys_signal_out" -> 2
                "stat_sys_signal_inout" -> 3
                else -> return
            }
            sDataActivity = direction
            sNativeActivityAt = SystemClock.elapsedRealtime()
        }

        /** Whether mobile data is enabled for the current data subscription. */
        @Volatile
        @JvmField
        var sMobileDataEnabled = false

        /**
         * Joins the date and the weekday into the one line above the time.
         *
         * @return null when neither is on, which keeps the clock a single line.
         */
        @JvmStatic
        fun clockDateLine(date: String?, weekday: String?): String? {
            val d = date.orEmpty()
            val w = weekday.orEmpty()
            return when {
                d.isEmpty() -> w.takeIf { it.isNotEmpty() }
                w.isEmpty() -> d
                else -> "$d $w"
            }
        }

        /**
         * Whether an external power source is attached at all.
         *
         * Not the same question as [charging]: at 100 % the platform stops
         * pushing current, and a readout that vanished there would disappear
         * exactly where a user looks for it.
         */
        @Volatile
        @JvmField
        var sChargingAttached = false

        @Volatile
        internal var sWiredBypass = false

        /**
         * The power going into the battery, in watts, or [POWER_UNKNOWN] until a
         * source answers. Defaults to "unknown" rather than 0: a module that never
         * managed to read the current must not print "0.0W" as if it had.
         */
        @Volatile
        @JvmField
        var sChargePowerW = POWER_UNKNOWN

        /** No temperature reading has arrived yet; draw nothing rather than "0". */
        const val TEMP_UNKNOWN = Int.MIN_VALUE

        /**
         * The platform would not say how much power is going in; draw nothing
         * rather than "0.0W". A NaN so that a comparison against it reads as "is a
         * reading".
         */
        const val POWER_UNKNOWN = Float.NaN

        /** The battery temperature in whole degrees Celsius, or [TEMP_UNKNOWN]. */
        @Volatile
        @JvmField
        var sBatteryTempC = TEMP_UNKNOWN

        /** No current reading has arrived; draw nothing rather than "0 mA". */
        const val CURRENT_UNKNOWN = Int.MIN_VALUE

        /**
         * The battery current in microamperes, signed as the platform reports it.
         *
         * Negative while the battery is discharging on this platform, positive while it
         * charges; the sign is kept so the readout can show the direction when the user
         * asks for it, and dropped at formatting time when they do not.
         */
        @Volatile
        @JvmField
        var sCurrentUa = CURRENT_UNKNOWN

        /**
         * The current as a piece of text, or null when it is unknown.
         *
         * The magnitude is what the reading is for, so the sign is dropped unless the user
         * asks to keep it; the unit is theirs too, because milliamps are what a phone's
         * currents are actually talked about in while amps stay readable past 1 A.
         */
        @JvmStatic
        fun currentText(unit: Int, positive: Boolean): String? {
            val raw = sCurrentUa
            if (raw == CURRENT_UNKNOWN) return null
            val milliamps = raw / 1_000f
            val shown = if (positive) abs(milliamps) else milliamps
            return if (unit == Prefs.CURRENT_UNIT_A) {
                String.format(Locale.US, "%.2fA", shown / 1_000f)
            } else {
                "${round(shown).toInt()}mA"
            }
        }

        /** The battery voltage in millivolts, or [VOLTAGE_UNKNOWN] before it is read. */
        @Volatile
        @JvmField
        var sVoltageMv = VOLTAGE_UNKNOWN

        const val VOLTAGE_UNKNOWN = 0

        @JvmStatic
        fun voltageText(): String? {
            val mv = sVoltageMv
            if (mv <= 0) return null
            return String.format(Locale.US, "%.2fV", mv / 1_000f)
        }

        /** Cellular signal strength in dBm for the active data card, or [SIGNAL_DBM_UNKNOWN]. */
        @Volatile
        @JvmField
        var sSignalDbm = SIGNAL_DBM_UNKNOWN

        const val SIGNAL_DBM_UNKNOWN = 0

        @JvmStatic
        fun signalText(): String? {
            val dbm = sSignalDbm
            if (dbm in -140..-40) {
                return "${dbm}dBm"
            }
            val level = dataSimSignalLevel()
            if (level in 0..5) {
                return "${level}格"
            }
            return null
        }
        /**
         * The platform's thermal status, or [THERMAL_UNKNOWN] before it is read.
         *
         * A different question from [sBatteryTempC]: the battery warms up under
         * charge, while this is the framework's own throttling verdict on the SoC,
         * which it reaches from skin and junction sensors the module cannot see.
         */
        @Volatile
        @JvmField
        var sThermalStatus = THERMAL_UNKNOWN

        /**
         * Latched "the device is running hot" state, with one degree of hysteresis.
         *
         * A bare `temperature >= threshold` flips the ink twice whenever the reading
         * sits on the threshold: the platform reports tenths of a degree, this module
         * rounds to whole degrees, so 39.4 and 39.6 alternate 39 and 40. Latching it
         * keeps the hot ink on until the reading falls below `threshold - 1`.
         *
         * The platform's thermal status sets it as well, which covers a throttled SoC
         * whose battery has not caught up yet - the state a temperature readout exists
         * to warn about.
         */
        @Volatile
        @JvmField
        var sBatteryHot = false

        /** Degrees of hysteresis between the hot and the cool threshold. */
        const val HOT_HYSTERESIS_C = 1

        /** `PowerManager.THERMAL_STATUS_SEVERE`, from which the SoC is throttling. */
        const val THERMAL_STATUS_SEVERE = 4

        /** No thermal status has been read. */
        const val THERMAL_UNKNOWN = -1

        /**
         * Recomputes [sBatteryHot] from the temperature, the thermal status and the
         * user's threshold.
         *
         * @return true when the answer changed, so the caller knows to repaint.
         */
        @JvmStatic
        fun updateBatteryHot(threshold: Int): Boolean {
            val before = sBatteryHot
            val temperature = sBatteryTempC
            sBatteryHot = when {
                sThermalStatus >= THERMAL_STATUS_SEVERE -> true
                temperature == TEMP_UNKNOWN -> false
                temperature >= threshold -> true
                temperature <= threshold - HOT_HYSTERESIS_C -> false
                else -> sBatteryHot
            }
            return sBatteryHot != before
        }

        /** The display's current refresh rate in whole hertz, or 0 before it is read. */
        @Volatile
        @JvmField
        var sFps = 0

        /** How many SIM slots the reading covers. */
        const val SIM_SLOTS = 2

        /** Signal level per slot, or -1 where that slot has no reading. */
        @Volatile
        @JvmField
        var sSlotLevels = intArrayOf(-1, -1)

        /** The default-data SIM's slot, or -1 when unknown. */
        @Volatile
        @JvmField
        var sDataSlot = -1

        /**
         * Whether a card is in service in each slot.
         *
         * `activeSubscriptionInfoList` omits disabled subscriptions, so the slot index
         * stays valid while the card drops out. Drawing uses this only to render that
         * row as empty; the level sampling itself stays exactly as it was in 1.0.7.
         */
        @Volatile
        private var sSlotEnabled = booleanArrayOf(true, true)

        /** False until the first successful subscription read. */
        @Volatile
        private var sSlotKnown = false

        /** True when `slot` may be drawn as a live reading. */
        @JvmStatic
        fun slotEnabled(slot: Int): Boolean =
            slot !in 0 until SIM_SLOTS || !sSlotKnown || sSlotEnabled[slot]

        /**
         * Whether a placed SIM row exists this frame.
         *
         * A slot in service keeps its row even when the level has not been read yet:
         * otherwise a re-enabled card briefly counted as absent and the layout fell back
         * to one row, dropping the other card's dots as well.
         */
        @JvmStatic
        fun slotHasRow(slot: Int, level: Int): Boolean =
            slotEnabled(slot) && (level >= 0 || sSlotKnown)

        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val DEFAULT_FOREGROUND = WHITE

        private const val SIMS_INTERVAL_MS = 2_000L
        private const val PENDING_MAX = 8

        private const val C_IGNORE = -1
        private const val C_CLEAR = -2
        private const val C_TYPE = -3
        private const val C_WIFI_BASE = 100

        private val PENDING = ArrayList<Int>()
        private val CLASSIFIED = ConcurrentHashMap<Int, Int>()

        /**
         * The application context, captured from the first hooked view.
         *
         * Held weakly on purpose: this object is a process-wide singleton inside
         * SystemUI, and a strong `Context` field there is the leak the platform's own
         * lint warns about. The application is alive for the whole process regardless,
         * so the reference never actually clears in practice.
         */
        @Volatile
        private var sContextRef: WeakReference<Context>? = null

        @JvmStatic
        fun appContext(): Context? = sContextRef?.get()

        // Visibility hooks run for many views. Read the setting only when it changes.
        @Volatile private var airplaneEnabled: Boolean? = null

        private fun readAirplaneMode(context: Context): Boolean =
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0

        fun airplaneMode(): Boolean = airplaneEnabled ?: runCatching {
            appContext()?.let(::readAirplaneMode)
        }.getOrNull() ?: false

        internal fun observeAirplaneMode(app: Context) {
            val observer = object : ContentObserver(sMainHandler) {
                override fun onChange(selfChange: Boolean) {
                    runCatching {
                        val next = readAirplaneMode(app)
                        if (airplaneEnabled == next) return
                        airplaneEnabled = next
                        sSimsDueAt = 0L
                        if (next) clearRadioReadings(airplane = true)
                        // A removed signal view must be mounted again on exiting airplane mode.
                        StatusBarRowManager.syncAll()
                    }
                }
            }
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.AIRPLANE_MODE_ON), false, observer,
            )
            airplaneEnabled = readAirplaneMode(app)
        }

        @Volatile
        private var sSimsDueAt = 0L

        /** One main-thread handler for repaints queued from a draw pass. */
        private val sMainHandler = Handler(Looper.getMainLooper())

        // Battery manager (com.android.systemui.battery.HwBatteryManager).
        private var mgrGetInstance: Method? = null
        private var mgrLevel: Field? = null
        private var mgrCharging: Field? = null
        private var mgrPowerSave: Field? = null
        private var mgrQuick: Field? = null
        private var mgrSuperQuick: Field? = null
        private var mgrWireless: Field? = null
        private var mgrSuperWireless: Field? = null
        private var mgrTurbo: Field? = null
        private var mgrTried = false

        // Host fields, used when the singleton cannot be reached.
        private var hostLevel: Field? = null
        private var hostCharging: Field? = null
        private var hostPowerSave: Field? = null
        private var hostFieldsReady = false

        /**
         * Captures the context telephony needs, from a view the module already has.
         *
         * SystemUI is `android.uid.systemui` with READ_PRIVILEGED_PHONE_STATE,
         * and this module runs inside it, so the framework answers these calls
         * without the module's own manifest asking for anything.
         */
        @JvmStatic
        fun attachContext(context: Context?) {
            if (context == null || sContextRef != null) return
            try {
                val app = context.applicationContext ?: context
                sContextRef = WeakReference(app)
                runCatching { observeAirplaneMode(app) }
                LogManager.onSystemUiReady()
                WifiPresence.start(app)
                // The battery broadcast is not routed through the hooked views, so
                // it needs a receiver of its own.
                BatteryPresence.start(app)
                // The one reading with no event behind it: the clock is correct
                // until the minute rolls over, so it has to wake itself up.
                ClockTicker.start(app)
                WeatherManager.start(app)
                // The one reading with no event behind it either: the panel's refresh rate
                // moves on its own schedule, so it is sampled rather than pushed. The
                // ticker reports through this callback, so it never has to know what a new
                // rate repaints.
                FpsTicker.onSample = { fps ->
                    sFps = fps
                    SystemUiHook.invalidateHosts()
                }
                FpsTicker.start(app)
                startDataActivityTracking(app)
            } catch (_: Throwable) {
                // Leave it null; the reading stays on the single-row fallback.
            }
        }

        /**
         * Records a signal icon resource id - the id every signal icon on this ROM
         * is applied through.
         *
         * Names look like `stat_sys_signal_five_3_small` (the five-bar layout),
         * `stat_sys_signal_3` (four-bar), `stat_sys_wifi_signal_2` or
         * `stat_sys_data_connected_5g` (the network type). Ids seen before a
         * Resources handle exists are buffered and resolved on the next draw.
         */
        @JvmStatic
        fun noteSignalIcon(res: Resources?, resId: Int) {
            if (resId == 0) return
            if (res == null) {
                synchronized(PENDING) {
                    if (PENDING.size >= PENDING_MAX) PENDING.removeAt(0)
                    PENDING.add(resId)
                }
                return
            }
            absorb(res, resId)
        }

        /** Records Wi-Fi presence and reports whether it changed. */
        @JvmStatic
        fun setWifiPresent(present: Boolean): Boolean {
            val resolved = WifiPresence.resolve(present, -1)
            if (sWifiPresent == resolved) return false
            sWifiPresent = resolved
            return true
        }

        /**
         * Records one card's type. Empty clears it.
         *
         * @param fromIcon `true` when the label was read off the card's own type icon,
         *   `false` when telephony reported it. Telephony decides the family and the
         *   icon may only refine it: Honor draws `stat_sys_data_connected_5g_cust_available`
         *   on an LTE cell whose carrier merely advertises NR as available, and taking
         *   that name at face value claimed a 5G network the card was not on. An icon
         *   whose family agrees with the radio still wins, which is what keeps "5GA"
         *   and "4G+" - refinements the radio has no word for.
         */
        @JvmStatic
        fun setSlotType(slot: Int, type: String?, fromIcon: Boolean = true) {
            if (slot !in 0 until SIM_SLOTS) return
            val next = type ?: ""
            if (fromIcon) {
                val radio = sRadioTypes[slot]
                if (radio.isNotEmpty() && !next.startsWith(radio) &&
                    !(radio == "5G" && next == "5.5G") && !(radio == "4G" && next == "4.5G")) return
            } else if (sRadioTypes[slot] != next) {
                val radios = sRadioTypes.copyOf()
                radios[slot] = next
                sRadioTypes = radios
            } else if (next.isNotEmpty()) {
                // Preserve a matching icon refinement (5GA, 5G+, 4G+) between samples.
                return
            }
            val raw = sRawTypes
            if (raw[slot] == next) return
            val copy = raw.copyOf()
            copy[slot] = next
            sRawTypes = copy
            publishTypes()
        }

        /**
         * Re-derives the displayed labels from the raw ones.
         *
         * "5GA" is a name the ROM's icon carries, not a radio family: some users read
         * the trailing A as a separate standard and want plain "5G". The setting only
         * rewrites the label shown; the raw value stays so turning it back off restores
         * the original wording.
         */
        private fun publishTypes() {
            val raw = sRawTypes
            val shown = sSlotTypes.copyOf()
            var changed = false
            for (i in raw.indices) {
                val v = shownLabel(raw[i])
                if (shown[i] != v) {
                    shown[i] = v
                    changed = true
                }
            }
            if (changed) sSlotTypes = shown
        }

        /** The label as the setting wants it written: "5GA" or "5A". */
        private fun shownLabel(type: String): String =
            if (type == "5GA" && ModuleConfig.appearance().fiveGaStyle == Prefs.FIVE_GA_STYLE_A) "5A" else type

        /** Re-applies label-level settings after a config change. */
        @JvmStatic
        fun refreshTypeLabels() {
            publishTypes()
        }

        /**
         * What telephony last said about each card's family.
         *
         * Kept beside the published labels so the icon path can be checked against it:
         * the icon is the refinement, the radio is the answer.
         */
        private var sRadioTypes = arrayOf("", "")
        private var slotSubscriptions = IntArray(SIM_SLOTS) { SubscriptionManager.INVALID_SUBSCRIPTION_ID }
        private var slotDbms = IntArray(SIM_SLOTS)
        private var slotLevelAt = LongArray(SIM_SLOTS)
        private var slotDbmAt = LongArray(SIM_SLOTS)
        private var lastSimSnapshotAt = -1L
        private val slotDisplays = arrayOfNulls<DisplayType>(SIM_SLOTS)

        private fun clearRadioReadings(airplane: Boolean) {
            if (!airplane && !sSlotKnown) return // Keep the native fallback on unprivileged hosts.
            if (airplane && sSlotKnown && sSlotEnabled.none { it } && slotDisplays.all { it == null } &&
                sSlotTypes.all { it.isEmpty() } && sDataSlot < 0 && !sMobileDataEnabled) return
            for (slot in slotDisplays.indices) setSlotType(slot, null, fromIcon = false)
            slotDisplays.fill(null)
            slotSubscriptions.fill(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
            slotDbms.fill(SIGNAL_DBM_UNKNOWN)
            slotLevelAt.fill(0L)
            slotDbmAt.fill(0L)
            sSlotLevels = IntArray(SIM_SLOTS) { -1 }
            sSlotEnabled = BooleanArray(SIM_SLOTS)
            sSlotKnown = airplane
            sDataSlot = -1
            sSignalDbm = SIGNAL_DBM_UNKNOWN
            sMobileDataEnabled = false
            lastSimSnapshotAt = -1L
            if (BarVisibility.shown) sMainHandler.post { SystemUiHook.invalidateHosts() }
        }

        private fun expireFailedSample() {
            // Keep both row positions across a service outage, but not stale readings.
            if (lastSimSnapshotAt < 0L ||
                SystemClock.elapsedRealtime() - lastSimSnapshotAt <= 2 * SIMS_INTERVAL_MS) return
            lastSimSnapshotAt = -1L
            sSlotLevels = IntArray(SIM_SLOTS) { -1 }
            slotDbms.fill(SIGNAL_DBM_UNKNOWN)
            sSignalDbm = SIGNAL_DBM_UNKNOWN
            sDataSlot = -1
            sMobileDataEnabled = false
            for (slot in slotDisplays.indices) setSlotType(slot, null, fromIcon = false)
            if (BarVisibility.shown) sMainHandler.post { SystemUiHook.invalidateHosts() }
        }

        private data class DisplayType(val subId: Int, val base: Int, val override: Int, val modern: Boolean) {
            @Suppress("DEPRECATION")
            fun label(subscription: Int): String? {
                if (subId != subscription) return null
                val family = labelOfNetworkType(base) ?: return null
                // TelephonyDisplayInfo can report LTE as the anchor for a 5G NSA connection.
                if (family != "4G") return family
                return when (override) {
                    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
                    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE,
                    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G"
                    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA,
                    TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> "4G+"
                    else -> family
                }
            }
        }

        fun noteDisplayInfo(slotHint: Int, subId: Int, base: Int, override: Int, modern: Boolean = false) {
            if (subId < 0) return
            sMainHandler.post {
                val slot = if (slotHint in slotDisplays.indices) slotHint else {
                    slotSubscriptions.indexOf(subId).takeIf { it >= 0 }
                        ?: runCatching { SubscriptionManager.getSlotIndex(subId) }.getOrDefault(-1)
                }
                if (slot !in slotDisplays.indices) return@post
                // A queued callback can outlive a SIM swap. Do not evict the current
                // card's modern display override before checking ownership.
                if (airplaneEnabled == true) return@post
                if (slotSubscriptions[slot] >= 0 && slotSubscriptions[slot] != subId) {
                    val liveSlot = runCatching { SubscriptionManager.getSlotIndex(subId) }.getOrDefault(-1)
                    if (liveSlot != slot) return@post
                }
                val next = DisplayType(subId, base, override, modern)
                val old = slotDisplays[slot]
                if (old == next || (!modern && old?.subId == subId && old.modern)) return@post
                slotDisplays[slot] = next
                if (slotSubscriptions[slot] >= 0 && slotSubscriptions[slot] != subId) return@post
                val label = next.label(subId)
                LogManager.d(Prefs.TAG, "SIM ${slot + 1} display=$label override=$override modern=$modern")
                val previous = sSlotTypes
                setSlotType(slot, label, fromIcon = false)
                if (previous !== sSlotTypes) SystemUiHook.invalidateHosts()
            }
        }

        /** The type an icon id names, or null when it names none. Cached per id. */
        @JvmStatic
        fun typeOfIcon(res: Resources?, resId: Int): String? {
            if (res == null || resId <= 0) return null
            synchronized(TYPE_NAMES) {
                if (TYPE_NAMES.containsKey(resId)) {
                    return TYPE_NAMES[resId]?.ifEmpty { null }
                }
                val name = runCatching { res.getResourceEntryName(resId) }.getOrNull()
                val type = name?.let { typeOfName(it) }
                TYPE_NAMES[resId] = type ?: ""
                return type?.ifEmpty { null }
            }
        }

        /** Resource ids already classified as a type label; "" is "not a type". */
        private val TYPE_NAMES = HashMap<Int, String>()

        /** Records the network type label and reports whether it changed. */
        @JvmStatic
        fun setMobileType(type: String?): Boolean {
            val next = type ?: ""
            if (next == sMobileType) return false
            sMobileType = next
            return true
        }

        private fun ensureManager(cl: ClassLoader?) {
            if (mgrTried) return
            mgrTried = true
            val c =
                Refl.cls("com.android.systemui.battery.HwBatteryManager", cl ?: return) ?: return
            mgrGetInstance = Refl.method(c, "getInstance")
            mgrLevel = Refl.field(c, "mLevel")
            mgrCharging = Refl.field(c, "mIsCharging")
            mgrPowerSave = Refl.field(c, "mIsPowerSave")
            mgrQuick = Refl.field(c, "mIsQuickStatus")
            mgrSuperQuick = Refl.field(c, "mIsSuperQuickStatus")
            mgrWireless = Refl.field(c, "mIsQuickWirelessStatus")
            mgrSuperWireless = Refl.field(c, "mIsSuperWirelessStatus")
            mgrTurbo = Refl.field(c, "mIsTurboCharging")
        }

        /**
         * The battery-manager singleton.
         *
         * `HwBatteryManager.getInstance()` is the object
         * `HwStatusBarBatteryView.onBatteryUpdate` reads its state from, so a glyph
         * fed from the same object cannot show a level the native battery
         * disagrees with.
         */
        private fun manager(): Any? = Refl.invoke(mgrGetInstance, Unit)

        private fun ensureHostFields(c: Class<*>) {
            if (hostFieldsReady) return
            hostLevel = Refl.field(c, "mLevel")
            hostCharging = Refl.field(c, "mIsCharging")
            hostPowerSave = Refl.field(c, "mIsPowerSave")
            hostFieldsReady = hostLevel != null
        }

        private fun resourcesOf(v: View): Resources? = try {
            v.resources
        } catch (_: Throwable) {
            null
        }

        /**
         * Re-reads the per-SIM levels at most once every [SIMS_INTERVAL_MS].
         *
         * Called from [refresh], which runs in onDraw: the guard is what keeps a
         * per-frame call from becoming a per-frame IPC.
         */
        private fun sampleSimsIfDue() {
            if (!canSampleTelephony()) return
            val now = SystemClock.elapsedRealtime()
            if (now < sSimsDueAt) return
            sSimsDueAt = now + SIMS_INTERVAL_MS
            sampleSims(appContext())
        }
        /**
         * Whether the ROM considers `slot` active, from the same call SystemUI uses.
         *
         * `HwTelephonyManager.getSubState(slot)`: 0 means the card was deactivated in
         * settings, non-zero means it is in service. Returns null where the class or
         * method is absent, so the active-subscription list remains the fallback.
         */
        private fun hwSlotActive(context: Context, slot: Int): Boolean? = runCatching {
            val cls = Refl.cls("com.hihonor.android.telephony.HwTelephonyManager", context.classLoader)
                ?: return null
            val getDefault = Refl.method(cls, "getDefault") ?: return null
            val manager = getDefault.invoke(null) ?: return null
            val subState = Refl.methodNamed(cls, "getSubState", 1) ?: return null
            (subState.invoke(manager, slot.toLong()) as? Int)?.let { it != 0 }
        }.getOrNull()

        /**
         * Reads one signal level per SIM slot straight from telephony.
         *
         * Why not the icons: `setIconForView` names neither a SIM nor a slot, so
         * the icons cannot say which SIM a level belongs to. The framework can, and
         * [SubscriptionInfo] is the one place that maps a subscription to its slot.
         *
         * Collect a complete sample before publishing. A temporary radio failure can
         * reuse a recent reading only for the same subscription in the same slot.
         */
        private fun sampleSims(source: Context?) {
            val context = source ?: return
            if (runCatching { readAirplaneMode(context) }.getOrDefault(false)) {
                clearRadioReadings(airplane = true)
                return
            }
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) !=
                PackageManager.PERMISSION_GRANTED) {
                clearRadioReadings(airplane = false)
                return
            }

            val previousTypes = sSlotTypes
            val levels = IntArray(SIM_SLOTS) { -1 }
            val dbms = IntArray(SIM_SLOTS)
            val ids = IntArray(SIM_SLOTS) { SubscriptionManager.INVALID_SUBSCRIPTION_ID }
            val radios = arrayOfNulls<String>(SIM_SLOTS)
            val levelAt = LongArray(SIM_SLOTS)
            val dbmAt = LongArray(SIM_SLOTS)
            val enabled = BooleanArray(SIM_SLOTS)
            val mobileDataEnabled: Boolean
            val dataSlot: Int
            try {
                val subs = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE)
                    as? SubscriptionManager ?: return expireFailedSample()
                val tel = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return expireFailedSample()
                val dataSubId = SubscriptionManager.getDefaultDataSubscriptionId()
                val activeList = subs.activeSubscriptionInfoList ?: return expireFailedSample()
                mobileDataEnabled = dataSubId >= 0 && runCatching {
                    tel.createForSubscriptionId(dataSubId).isDataEnabled
                }.getOrElse {
                    Settings.Global.getInt(context.contentResolver, "mobile_data", 0) != 0
                }
                for (info in activeList) {
                    val slot = info.simSlotIndex
                    if (slot in ids.indices) ids[slot] = info.subscriptionId
                }
                for (slot in ids.indices) {
                    // MagicOS can list a disabled SIM or omit a SIM while re-enabling it.
                    enabled[slot] = hwSlotActive(context, slot) ?: (ids[slot] >= 0)
                    if (!enabled[slot]) ids[slot] = SubscriptionManager.INVALID_SUBSCRIPTION_ID
                }
                dataSlot = when {
                    dataSubId >= 0 -> ids.indexOf(dataSubId)
                    enabled.count { it } == 1 -> enabled.indexOf(true)
                    else -> -1
                }
                val now = SystemClock.elapsedRealtime()
                for (slot in ids.indices) {
                    if (!enabled[slot]) continue
                    val subId = ids[slot]
                    if (subId < 0) continue
                    val sub = runCatching { tel.createForSubscriptionId(subId) }.getOrNull()
                    val radio = slotDisplays[slot]?.label(subId)
                        ?: typeOf(sub) ?: romSlotType(slot, subId)
                        ?: if (activeList.size == 1 && subId == dataSubId) typeOf(tel) else null
                    radios[slot] = radio
                    // One binder read per card for both bars and dBm.
                    val ss = runCatching { sub?.signalStrength }.getOrNull()
                    val level = runCatching { ss?.level }.getOrNull()?.takeIf { it in 0..4 }
                    val dbm = runCatching { ss?.cellSignalStrengths?.let { signalDbm(it, radio) } }.getOrNull()
                    val sameCard = slotSubscriptions[slot] == subId
                    if (level != null) {
                        levels[slot] = level
                        levelAt[slot] = now
                    } else if (sameCard && now - slotLevelAt[slot] <= 2 * SIMS_INTERVAL_MS) {
                        levels[slot] = sSlotLevels[slot]
                        levelAt[slot] = slotLevelAt[slot]
                    }
                    if (dbm != null) {
                        dbms[slot] = dbm
                        dbmAt[slot] = now
                    } else if (sameCard && now - slotDbmAt[slot] <= 2 * SIMS_INTERVAL_MS) {
                        dbms[slot] = slotDbms[slot]
                        dbmAt[slot] = slotDbmAt[slot]
                    }
                }
            } catch (_: RuntimeException) {
                // Never publish a partially filled snapshot on a telephony service failure.
                return expireFailedSample()
            }

            lastSimSnapshotAt = SystemClock.elapsedRealtime()
            for (slot in ids.indices) {
                if (!enabled[slot] || slotSubscriptions[slot] != ids[slot]) {
                    if (slotDisplays[slot]?.subId != ids[slot]) slotDisplays[slot] = null
                    setSlotType(slot, null, fromIcon = false)
                }
                if (radios[slot] != null || (levels[slot] <= 0 && dbms[slot] == SIGNAL_DBM_UNKNOWN)) {
                    setSlotType(slot, radios[slot], fromIcon = false)
                }
            }
            slotSubscriptions = ids
            slotDbms = dbms
            slotLevelAt = levelAt
            slotDbmAt = dbmAt
            val dbm = dbms.getOrNull(dataSlot) ?: SIGNAL_DBM_UNKNOWN
            val dbmChanged = dbm != sSignalDbm
            sSignalDbm = dbm
            val enabledChanged = !sSlotKnown || !enabled.contentEquals(sSlotEnabled)
            sSlotEnabled = enabled
            sSlotKnown = true
            val changed = !previousTypes.contentEquals(sSlotTypes) ||
                !sSlotLevels.contentEquals(levels) || sDataSlot != dataSlot ||
                sMobileDataEnabled != mobileDataEnabled || enabledChanged ||
                (dbmChanged && wantsSignalStrength(ModuleConfig.appearance()))
            sSlotLevels = levels
            sDataSlot = dataSlot
            sMobileDataEnabled = mobileDataEnabled
            if (changed && BarVisibility.shown) {
                // This sampler is reached from GlyphView.onDraw. Repainting the hosts from
                // here would re-enter their refresh pass in the middle of the frame, so the
                // repaint is queued and the current frame finishes first.
                sMainHandler.post { SystemUiHook.invalidateHosts() }
            }
        }

        /**
         * The Wi-Fi level the glyph may ink this frame, or `-1` when there is nothing to
         * draw.
         *
         * Explicit rather than a default on the sizing functions: the status bar and the
         * settings preview size two different frames, and a default would silently size
         * one of them for the other's Wi-Fi state.
         */
        @JvmStatic
        fun wifiInkLevel(): Int = if (sWifiPresent) sWifiLevel else -1

        /**
         * Resolves the real-time signal strength level for the active mobile data SIM.
         */
        @JvmStatic
        fun dataSimSignalLevel(): Int {
            // The generic icon callback may have most recently updated the other card.
            return sSlotLevels.getOrNull(sDataSlot) ?: if (!sSlotKnown) sMobileLevel else -1
        }

        internal fun placedSignalLevel(slot: Int, levels: IntArray?, fallback: Int): Int {
            if (slot !in 0 until SIM_SLOTS) return fallback
            if (!slotEnabled(slot)) return -2
            // Only previews without per-slot readings may repeat a generic sample.
            return if (levels == null) fallback else levels.getOrNull(slot) ?: -1
        }

        internal fun signalDbm(cells: List<CellSignalStrength>, type: String?): Int? {
            var fallback: Int? = null
            for (cell in cells) {
                val dbm = cell.dbm
                if (dbm !in -140..-40) continue
                if (type == "5G" && cell is CellSignalStrengthNr ||
                    (type == "4G" || type == "4G+") && cell is CellSignalStrengthLte) return dbm
                if (fallback == null) fallback = dbm
            }
            return fallback
        }

        /**
         * The network type the ROM itself is showing for one slot, or null.
         *
         * `HwSignalUtil.sCurrentNetWorkTypes[slot]` is the table SystemUI fills in
         * `HwMobileSignalController.notifyListeners` from `TelephonyDisplayInfo`, and
         * every per-card type icon is derived from it. Reading the same table means the
         * module cannot disagree with the bar about what a card is on - including the NSA
         * override, which `TelephonyManager.dataNetworkType` does not carry.
         *
         * @return the module's own label, or null when the ROM has not written that slot
         */
        private fun romSlotType(slot: Int, subId: Int): String? {
            val table = romTypeTable() ?: return null
            val perSlot = table.getOrNull(slot) as? Map<*, *> ?: return null
            val raw = perSlot[subId] as? Number ?: return null
            return labelOfNetworkType(raw.toInt())
        }

        /** The ROM's per-slot type table, resolved once. */
        private fun romTypeTable(): Array<*>? {
            if (romTried) return romTypes
            romTried = true
            romTypes = try {
                val loader = appContext()?.classLoader ?: return null
                val c = Refl.cls("com.android.systemui.utils.HwSignalUtil", loader)
                Refl.field(c, "sCurrentNetWorkTypes")?.get(null) as? Array<*>
            } catch (_: Throwable) {
                null
            }
            return romTypes
        }

        private var romTried = false
        private var romTypes: Array<*>? = null

        /**
         * The module's label for a raw `TelephonyManager` network type.
         *
         * The same families the status bar's own icons use: 20 is NR and is also what
         * the ROM stores for an NSA override, 19 is LTE carrier aggregation, which Honor
         * draws as "4G+".
         */
        private fun labelOfNetworkType(type: Int): String? = when (type) {
            20 -> "5G"
            19 -> "4G+"
            13, 14 -> "4G"
            3, 5, 6, 8, 9, 10, 12, 15, 17 -> "3G"
            1, 2, 4, 7, 11, 16 -> "2G"
            else -> null
        }

        // An unscoped manager can be reporting the other SIM. Keep both reads on
        // the same subscription and avoid a second binder call for known types.
        @Suppress("DEPRECATION")
        private fun typeOf(sub: TelephonyManager?): String? {
            if (sub == null) return null
            // Permission may be revoked between sampleSims' check and the binder call.
            try {
                labelOfNetworkType(sub.dataNetworkType)?.let { return it }
            } catch (_: SecurityException) {
                return null
            } catch (_: RuntimeException) {
                // Some ROMs only expose the older accessor for this subscription.
            }
            return try {
                labelOfNetworkType(sub.networkType)
            } catch (_: SecurityException) {
                null
            } catch (_: RuntimeException) {
                null
            }
        }

        private const val DATA_ACTIVITY_POLL_MS = 1_000L
        private const val NATIVE_ACTIVITY_GRACE_MS = 2_000L
        private var activityTelephony: TelephonyManager? = null
        private var dataActivityPollScheduled = false
        private var dataActivityListenerAttempted = false
        private var dataActivityCallback: TelephonyCallback? = null

        private val dataActivityTick = object : Runnable {
            override fun run() {
                dataActivityPollScheduled = false
                val appearance = ModuleConfig.appearance()
                if (!canSampleTelephony()) return
                val activity = wantsDataActivity(appearance)
                val strength = wantsSignalStrength(appearance)
                if (!activity && !strength) return
                // dBm can change without changing bars, battery readings or FPS.
                // Share the existing two-second SIM sampling budget with onDraw.
                if (strength || appearance.screenshotSignal) sampleSimsIfDue()
                val showArrows = activity && !airplaneMode() && (!appearance.screenshotSignal || sMobileDataEnabled)
                if (showArrows && !hasRecentNativeActivity(appearance)) {
                    // The callback can go quiet after changing data SIM. Keep this fallback
                    // for visible arrows and let the ROM's own image win when it reports one.
                    runCatching { activityTelephony?.dataActivity }.getOrNull()?.let(::updateDataActivity)
                }
                val delay = if (showArrows) DATA_ACTIVITY_POLL_MS else SIMS_INTERVAL_MS
                dataActivityPollScheduled = sMainHandler.postDelayed(this, delay)
            }
        }

        private fun canSampleTelephony(): Boolean =
            ScreenStateTracker.isScreenOn && BarVisibility.shown && !StatusBarRowManager.suppressed

        private fun wantsSignalStrength(appearance: StatusAppearance): Boolean =
            appearance.enabled && (appearance.perfSignal || appearance.hasRingPart(Prefs.PART_SIGNAL))

        private fun wantsDataActivity(appearance: StatusAppearance): Boolean =
            appearance.stackedOut() && (appearance.screenshotSignal || appearance.showMobileActivity)

        private fun hasRecentNativeActivity(appearance: StatusAppearance): Boolean =
            appearance.screenshotSignal && sNativeActivityAt != 0L &&
                SystemClock.elapsedRealtime() - sNativeActivityAt < NATIVE_ACTIVITY_GRACE_MS

        fun onDataActivityDemandChanged() {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                sMainHandler.post { onDataActivityDemandChanged() }
                return
            }
            val tm = activityTelephony ?: return
            val appearance = ModuleConfig.appearance()
            val activity = wantsDataActivity(appearance)
            if (!canSampleTelephony() || (!activity && !wantsSignalStrength(appearance))) {
                if (dataActivityPollScheduled) {
                    sMainHandler.removeCallbacks(dataActivityTick)
                    dataActivityPollScheduled = false
                }
                return
            }
            if (activity) appContext()?.let { startDataActivityListener(it, tm) }
            if (dataActivityPollScheduled) return
            dataActivityPollScheduled = sMainHandler.post(dataActivityTick)
        }

        private fun startDataActivityTracking(context: Context) {
            activityTelephony = context.getSystemService(TelephonyManager::class.java) ?: return
            ScreenStateTracker.addListener { onDataActivityDemandChanged() }
            BarVisibility.addListener { onDataActivityDemandChanged() }
            onDataActivityDemandChanged()
        }

        private fun startDataActivityListener(context: Context, tm: TelephonyManager) {
            if (dataActivityListenerAttempted || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            dataActivityListenerAttempted = true
            try {
                val callback = object : TelephonyCallback(), TelephonyCallback.DataActivityListener {
                    override fun onDataActivity(direction: Int) {
                        val appearance = ModuleConfig.appearance()
                        if (!canSampleTelephony() || !wantsDataActivity(appearance)) return
                        if (appearance.screenshotSignal && !sMobileDataEnabled) return
                        if (!hasRecentNativeActivity(appearance)) updateDataActivity(direction)
                    }
                }
                tm.registerTelephonyCallback(context.mainExecutor, callback)
                // Telephony keeps a weak reference.
                dataActivityCallback = callback
            } catch (_: RuntimeException) {
                // The poll still covers devices that refuse the privileged callback.
            }
        }

        private fun updateDataActivity(direction: Int) {
            if (sDataActivity == direction) return
            sDataActivity = direction
            StatusBarRowManager.invalidateSignalActivity()
        }

        private fun resolvePending(res: Resources?) {
            if (res == null) return
            synchronized(PENDING) {
                if (PENDING.isEmpty()) return
                PENDING.forEach { absorb(res, it) }
                PENDING.clear()
            }
        }

        private fun absorb(res: Resources, resId: Int) {
            // Classification is a pure function of the resource id, and this runs on
            // the hot icon path, so it is cached.
            val code = CLASSIFIED[resId] ?: classify(res, resId).also { CLASSIFIED[resId] = it }
            when {
                code == C_IGNORE || code == C_TYPE -> Unit
                code == C_CLEAR -> sMobileLevel = 0
                code >= C_WIFI_BASE -> sWifiLevel = code - C_WIFI_BASE
                else -> sMobileLevel = code
            }
        }

        private fun classify(res: Resources, resId: Int): Int {
            val code = computeCode(res, resId)
            CLASSIFIED[resId] = code
            return code
        }

        private fun computeCode(res: Resources, resId: Int): Int {
            val name = try {
                res.getResourceEntryName(resId)
            } catch (_: Throwable) {
                return C_IGNORE
            } ?: return C_IGNORE
            if (name.contains("activity_inout")) {
                sDataActivity = 3
            } else if (name.contains("activity_in")) {
                sDataActivity = 1
            } else if (name.contains("activity_out")) {
                sDataActivity = 2
            }

            // A network-type icon is not a level, but it is the reading the glyph draws when it owns the label - so it is sampled here rather than from a second hook.
            typeOfName(name)?.let { type ->
                setMobileType(type)
                return C_TYPE
            }

            val wifi = name.startsWith("stat_sys_wifi_signal") ||
                    (name.startsWith("stat_sys_wifi2") && name.contains("_signal_"))
            if (!wifi && !name.startsWith("stat_sys_signal")) return C_IGNORE

            val value = parseLevel(name)
            if (value < 0) {
                // Decoration rather than a level change: keep the last level.
                return if (name == "stat_sys_signal_null" || name == "stat_sys_signal_flightmode") {
                    C_CLEAR
                } else {
                    C_IGNORE
                }
            }
            return if (wifi) C_WIFI_BASE + value else value
        }

        /**
         * The level an icon name carries, normalised to 0..4.
         *
         * MagicOS has two families on this ROM: `stat_sys_signal_N` (four bars) and
         * `stat_sys_signal_five_N[_small|_fully]` (five bars, the shape the stock bar
         * draws on a 5G phone). The glyph has four dots, so a five-bar level is scaled
         * rather than truncated - a full five bars must still read as full.
         */
        private fun parseLevel(name: String): Int {
            val parts = name.split("_")
            for (i in 0 until parts.size - 1) {
                if (parts[i] != "signal") continue
                val five = parts[i + 1] == "five"
                val raw = when {
                    five -> parts.getOrNull(i + 2)
                    else -> parts[i + 1]
                }
                if (raw == null || raw.length != 1 || raw[0] !in '0'..'9') return -1
                val max = if (five) 5 else 4
                val value = raw[0] - '0'
                if (value > max) return -1
                return if (max == 4) value else Math.round(value * 4f / max)
            }
            return -1
        }

        /**
         * The network type an icon name names, or `null` when it names none.
         *
         * MagicOS' own `MobileMappings` picks `stat_sys_data_connected_*` for the
         * connected state and `stat_sys_data_fully_connected_*` for the
         * fully-connected one; both families carry the same suffixes, so one table
         * covers them.
         */
        @JvmStatic
        fun typeOfName(name: String): String? {
            if (!name.startsWith("stat_sys_data_")) return null
            if (name.contains("disabled")) return ""
            // Roaming is drawn as its own marker; the type behind it is unchanged.
            if (name.contains("roam")) return null
            return when {
                name.contains("_5ga") -> "5GA"
                name.contains("_5point5g") -> "5.5G"
                name.contains("_4point5g") -> "4.5G"
                name.contains("_5g_plus") || name.contains("_5gplus") -> "5G+"
                name.contains("_5g") -> "5G"
                name.contains("_4gplus") || name.contains("_4g_plus") || name.contains("_4glte_plus") -> "4G+"
                name.contains("_4g") -> "4G"
                name.contains("_3gplus") || name.contains("_3g_plus") -> "3G+"
                name.contains("_3g") -> "3G"
                name.contains("_2g") -> "2G"
                name.contains("_hplus") -> "H+"
                name.endsWith("_h") -> "H"
                name.endsWith("_e") -> "E"
                name.endsWith("_g") || name.contains("_g_for_gsm_gprs") -> "G"
                name.contains("_1x") || name.contains("_cdma") -> "1X"
                else -> null
            }
        }
    }
}
