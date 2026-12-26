/*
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
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.view.Display
import java.util.concurrent.CopyOnWriteArrayList

/** The status bar belongs to the primary display, even when a virtual display stays awake. */
internal object ScreenStateTracker {

    @Volatile
    var isScreenOn: Boolean = true
        private set

    private var registered = false
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    fun addListener(listener: (Boolean) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    internal fun screenActive(state: Int?, fallback: Boolean): Boolean = when (state) {
        Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND,
        Display.STATE_ON_SUSPEND -> false
        Display.STATE_ON, Display.STATE_VR -> true
        else -> fallback
    }

    private fun publish(on: Boolean) {
        if (isScreenOn == on) return
        isScreenOn = on
        notifyListeners(on)
    }

    @Synchronized
    fun start(context: Context) {
        if (registered) return
        val app = context.applicationContext ?: context
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        isScreenOn = pm?.isInteractive ?: true
        // Android 16+ can subscribe only to state transitions. Avoid listening to
        // brightness, refresh rate and mode changes on older platforms.
        val displays = if (Build.VERSION.SDK_INT >= 36) runCatching {
            val manager = app.getSystemService(DisplayManager::class.java) ?: return@runCatching null
            manager.registerDisplayListener(app.mainExecutor, DisplayManager.EVENT_TYPE_DISPLAY_STATE,
                object : DisplayManager.DisplayListener {
                    override fun onDisplayAdded(displayId: Int) = Unit
                    override fun onDisplayRemoved(displayId: Int) = Unit
                    override fun onDisplayChanged(displayId: Int) {
                        if (displayId != Display.DEFAULT_DISPLAY) return
                        val state = runCatching { manager.getDisplay(displayId)?.state }.getOrNull()
                        publish(screenActive(state, isScreenOn))
                    }
                })
            manager
        }.getOrNull() else null
        fun primaryState() = runCatching { displays?.getDisplay(Display.DEFAULT_DISPLAY)?.state }.getOrNull()
        isScreenOn = screenActive(primaryState(), isScreenOn)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> publish(false)
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> publish(screenActive(primaryState(), true))
                }
            }
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                app.registerReceiver(receiver, filter)
            }
        }
        registered = true
    }

    private fun notifyListeners(screenOn: Boolean) {
        for (listener in listeners) {
            try {
                listener(screenOn)
            } catch (_: Throwable) {

            }
        }
    }
}
