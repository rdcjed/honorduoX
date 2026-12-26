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

package io.github.odomu.honorduo.hook.core

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager
import io.github.odomu.honorduo.hook.tracker.BarVisibility
import io.github.odomu.honorduo.hook.tracker.ScreenStateTracker
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.StatusState
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import java.lang.reflect.Field
import java.lang.ref.WeakReference

/**
 * Bluetooth headset battery, read from the cache the stock icon already fills.
 *
 * `HwPhoneStatusBarPolicy.updateBluetooth` writes `mBluetooth.mBluetoothBatteryLevel`
 * right before this hook returns, so reading it costs nothing and stays in step with
 * the system icon.
 *
 * Two behaviours are borrowed from the newer HonourDuo One hook:
 * - the level is seeded once through the HEADSET profile proxy when the native cache
 *   has no answer yet (a SystemUI restart happens before the first battery broadcast),
 *   without writing the cache or touching the native icon;
 * - a level change only asks for a coalesced repaint of the module's own hosts, never
 *   the full status-bar resync - TWS earbuds and the case each report separately, and
 *   repainting the whole bar for every one of those reads as dropped frames.
 */
internal object BtBatteryHook {

    private const val CLS_POLICY = "com.android.systemui.statusbar.phone.HwPhoneStatusBarPolicy"

    private const val SEED_TIMEOUT_MS = 5_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var sBluetoothField: Field? = null
    private class LevelFields(val type: Class<*>) {
        val valid = Refl.field(type, "mIsBluetoothEarBattery")
        val level = Refl.field(type, "mBluetoothBatteryLevel")
    }
    private var fields: LevelFields? = null
    @Volatile private var sContextField: Field? = null

    // Main-thread only. The timeout is also the identity of this particular proxy request.
    private var pendingSeed: Runnable? = null
    private var lastPolicy = WeakReference<Any>(null)
    private var deferred = false

    fun install(module: XposedModule, cl: ClassLoader): Int {
        val policy = Refl.cls(CLS_POLICY, cl) ?: return 0
        val update = Refl.methodNamed(policy, "updateBluetooth", 0) ?: return 0
        return SystemUiHook.hook(module, update, "honorduo-bluetooth-battery") { chain ->
            val result = chain.proceed()
            val self = chain.thisObject
            if (self != null) {
                if (Looper.myLooper() == Looper.getMainLooper()) runCatching { onUpdateBluetooth(self) }
                else mainHandler.post { runCatching { onUpdateBluetooth(self) } }
            }
            result
        }
    }

    private fun onUpdateBluetooth(policy: Any) {
        if (lastPolicy.get() !== policy) {
            pendingSeed?.let { finishSeed(it) }
            lastPolicy = WeakReference(policy)
        }
        val level = readLevel(policy)
        if (level != -1) pendingSeed?.let { finishSeed(it) }
        publish(level ?: -1)
        deferred = level == -1 && pendingSeed == null
        if (deferred) onDemandChanged()
    }

    private fun wantsProxy(): Boolean {
        if (!ScreenStateTracker.isScreenOn || !BarVisibility.shown) return false
        val a = ModuleConfig.appearance()
        return a.enabled && (hasReadout(a) || a.decor.on(Decor.BtAlert))
    }

    fun onDemandChanged() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { onDemandChanged() }
            return
        }
        runCatching {
            if (!wantsProxy()) {
                if (pendingSeed != null) deferred = true
                pendingSeed?.let { finishSeed(it) }
            } else if (deferred) {
                lastPolicy.get()?.let { seed(it) }
            }
        }
    }

    private fun publish(level: Int) {
        val previous = StatusState.sBluetoothBatteryLevel
        if (previous == level) return
        StatusState.sBluetoothBatteryLevel = level
        val a = ModuleConfig.appearance()
        if (hasReadout(a)) StatusBarRowManager.invalidateBluetooth()
        if (StatusIconPalette.headsetAlert(a, previous) != StatusIconPalette.headsetAlert(a, level)) {
            StatusBarIconHook.invalidateBluetoothDevices()
        }
    }

    private fun hasReadout(a: StatusAppearance) =
        a.enabled && (a.btBatteryMode > 0 || a.placed(Prefs.PART_BT) || a.perfBt)

    // null means explicitly unavailable. Only an empty cache (-1) may use the profile proxy.
    internal fun readLevel(policy: Any): Int? {
        val bluetooth = sBluetoothField
            ?: Refl.field(policy.javaClass, "mBluetooth")?.also { sBluetoothField = it }
            ?: return -1
        val controller = Refl.get(bluetooth, policy) ?: return null
        val f = fields?.takeIf { it.type == controller.javaClass }
            ?: LevelFields(controller.javaClass).also { fields = it }
        // MagicOS leaves the last percentage in the field when it disables headset reporting.
        if (f.valid != null && !Refl.getBool(f.valid, controller, false)) return null
        return Refl.getInt(f.level, controller, -1).takeIf { it in 0..100 } ?: -1
    }

    private fun finishSeed(request: Runnable, level: Int = -1) {
        if (pendingSeed !== request) return
        pendingSeed = null
        mainHandler.removeCallbacks(request)
        if (level in 0..100) publish(level)
    }

    /** Prefer a live call, then routed media, then the active headset profile. */
    internal fun <T : Any> selectHeadset(
        connected: List<T>, call: List<T>, media: List<T>, headset: T?,
    ): T? {
        val active = when {
            call.isNotEmpty() -> call.singleOrNull()
            media.isNotEmpty() -> media.singleOrNull()
            else -> headset ?: connected.singleOrNull()
        }
        return active?.takeIf { it in connected }
    }

    internal fun canConnect(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    // The caller is the SystemUI host, not the settings APK. Check its permission
    // before binding and again on delivery. A revoked permission invalidates the entire read.
    @SuppressLint("MissingPermission")
    private fun activeHeadset(context: Context, adapter: BluetoothAdapter, proxy: BluetoothProfile): BluetoothDevice? {
        if (!canConnect(context)) return null
        val devices = proxy.connectedDevices.orEmpty()
        if (devices.isEmpty()) return null
        val calls = if (proxy is BluetoothHeadset) devices.filter {
            proxy.isAudioConnected(it)
        } else emptyList()
        val media = Refl.invoke(
            Refl.method(adapter.javaClass, "getActiveDevices", Integer.TYPE), adapter, BluetoothProfile.A2DP,
        ) as? List<*>
        val active = Refl.invoke(Refl.method(proxy.javaClass, "getActiveDevice"), proxy) as? BluetoothDevice
        return selectHeadset(devices, calls, media.orEmpty().filterIsInstance<BluetoothDevice>(), active)
    }

    /**
     * Reads the level through the HEADSET proxy while the native cache is empty.
     *
     * Deliberately read-only: the proxy's answer goes into this module's own state and
     * never into the host's cache, so the stock icon keeps whatever the host decided.
     * A timeout releases the guard when the proxy callback never arrives (Bluetooth
     * switching off, or the proxy request being refused).
     */
    private fun seed(policy: Any) {
        if (pendingSeed != null) return
        val contextField = sContextField
            ?: Refl.field(policy.javaClass, "mContext")?.also { sContextField = it }
            ?: return
        val host = Refl.get(contextField, policy) as? Context ?: return
        val context = host.applicationContext ?: host
        if (!canConnect(context)) return
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) return
        deferred = false
        val owner = lastPolicy
        val request = object : Runnable {
            override fun run() = finishSeed(this)
        }
        pendingSeed = request
        mainHandler.postDelayed(request, SEED_TIMEOUT_MS)
        val accepted = runCatching {
            adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    mainHandler.post {
                        try {
                            if (pendingSeed !== request || profile != BluetoothProfile.HEADSET) return@post
                            val current = owner.get() ?: return@post
                            if (!wantsProxy()) { deferred = true; return@post }
                            val native = readLevel(current) ?: return@post
                            val level = if (native != -1) native else {
                                val device = activeHeadset(context, adapter, proxy) ?: return@post
                                device.javaClass.getMethod("getBatteryLevel").invoke(device) as Int
                            }
                            finishSeed(request, level)
                        } catch (_: Exception) {
                            // Disconnected service or permission revoked while resolving the route.
                        } finally {
                            finishSeed(request)
                            runCatching { adapter.closeProfileProxy(profile, proxy) }
                        }
                    }
                }

                override fun onServiceDisconnected(profile: Int) {
                    mainHandler.post { finishSeed(request) }
                }
            }, BluetoothProfile.HEADSET)
        }.getOrDefault(false)
        if (!accepted) finishSeed(request)
    }
}
