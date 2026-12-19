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

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.StatusState
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import java.lang.reflect.Field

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
        val level = readLevel(policy)
        if (level != -1) pendingSeed?.let { finishSeed(it) }
        publish(level ?: -1)
        val a = ModuleConfig.appearance()
        if (level == -1 && (hasReadout(a) || a.decor.on(Decor.BtAlert))) seed(policy)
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
        val adapter = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull()
        if (adapter == null || !runCatching { adapter.isEnabled }.getOrDefault(false)) return
        val contextField = sContextField
            ?: Refl.field(policy.javaClass, "mContext")?.also { sContextField = it }
            ?: return
        val context = Refl.get(contextField, policy) as? Context ?: return
        val request = object : Runnable {
            override fun run() = finishSeed(this)
        }
        pendingSeed = request
        mainHandler.postDelayed(request, SEED_TIMEOUT_MS)
        val accepted = runCatching {
            adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    var level = -1
                    if (profile == BluetoothProfile.HEADSET) {
                        val device = runCatching { proxy.connectedDevices?.firstOrNull() }.getOrNull()
                        level = device?.let {
                            runCatching {
                                it.javaClass.getMethod("getBatteryLevel").invoke(it) as Int
                            }.getOrDefault(-1)
                        } ?: -1
                    }
                    runCatching { adapter.closeProfileProxy(profile, proxy) }
                    mainHandler.post { finishSeed(request, level) }
                }

                override fun onServiceDisconnected(profile: Int) {
                    mainHandler.post { finishSeed(request) }
                }
            }, BluetoothProfile.HEADSET)
        }.getOrDefault(false)
        if (!accepted) finishSeed(request)
    }
}
