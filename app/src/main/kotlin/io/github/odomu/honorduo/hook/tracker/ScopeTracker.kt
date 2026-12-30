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

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import io.github.odomu.honorduo.hook.core.SystemBarHook
import io.github.odomu.honorduo.model.Prefs

/**
 * The two inputs the effective scope needs: the lockscreen from the platform's own
 * callback (no hook), the pull-down panel from the one transition-only hook.
 *
 * The panel type is resolved into two separate facts - *which* panel is expanded and
 * whether it is expanded over the lockscreen. Keeping them separate is what stops the
 * scope from going ambiguous: the old encoding mapped only type 2 to the control center,
 * so a control center pulled down over the lockscreen (type 4) was read as the
 * notification panel and "exclude the control center" silently stopped applying there.
 */
internal object ScopeTracker {

    private const val PANEL_NONE = 0
    private const val PANEL_SHADE = 1
    private const val PANEL_CONTROL_CENTER = 2
    // HnPanelViewControllerImpl.onHeadsUpStatusChanged(true) shows the notification
    // stack for a banner while keeping the shade header and blur hidden.
    private const val PANEL_HEADS_UP = 3
    private const val PANEL_CONTROL_CENTER_OVER_KEYGUARD = 4
    private const val PANEL_SWIPING = 5

    @Volatile
    private var panelType = PANEL_NONE

    @Volatile
    private var keyguardActive = false

    private var keyguardWatched = false
    @Volatile private var panelOverKeyguard = false

    fun allowsPanel(scope: Int, panel: Int): Boolean = panelExclusions(scope) and panel == 0

    /** The lockscreen callback can lag behind a pull-down. Keep its panel origin through a swipe. */
    fun panelExclusions(scope: Int): Int =
        if (scope and Prefs.SCOPE_BIT_KEYGUARD != 0 && (keyguardActive || panelOverKeyguard))
            scope or Prefs.SCOPE_BIT_CC or Prefs.SCOPE_BIT_SHADE
        else scope

    /** A panel is expanded, whichever page it is and whether it is over the lockscreen. */
    val panelExpanded: Boolean
        get() = when (panelType) {
            PANEL_NONE, PANEL_HEADS_UP -> false
            PANEL_SHADE, PANEL_CONTROL_CENTER, PANEL_CONTROL_CENTER_OVER_KEYGUARD, PANEL_SWIPING -> true
            else -> false
        }

    val panelSwiping: Boolean
        get() = panelType == PANEL_SWIPING

    val headsUpActive: Boolean
        get() = panelType == PANEL_HEADS_UP

    val shadeActive: Boolean
        get() = panelType == PANEL_SHADE

    val controlCenterActive: Boolean
        get() = panelType == PANEL_CONTROL_CENTER || panelType == PANEL_CONTROL_CENTER_OVER_KEYGUARD

    /**
     * The lockscreen scope.
     *
     * Deliberately independent of the panel: the panel type can stay non-zero for a frame
     * after the shade closes (or indefinitely, on a ROM whose transition hook stops firing),
     * and tying the lockscreen to it would then silently keep the module drawn on the
     * lockscreen - which is exactly what "excluded the lockscreen but it still shows" looks
     * like. A lockscreen is a lockscreen whether or not a panel is over it.
     */
    val lockscreenActive: Boolean
        get() = keyguardActive

    /** The platform's keyguard service, kept so [refreshKeyguard] can fall back to it. */
    @Volatile
    private var keyguard: KeyguardManager? = null

    /**
     * Re-reads the lockscreen state when the platform callback is not available.
     *
     * Some builds refuse `addKeyguardLockedStateListener`, and then nothing ever sets the
     * flag: the scope row would look broken rather than the listener missing. The query is a
     * binder call, so it only runs on a scope evaluation (a panel transition or a settings
     * change), never per frame.
     */
    fun refreshKeyguard() {
        val manager = keyguard ?: return
        val locked = try {
            manager.isKeyguardLocked
        } catch (_: Throwable) {
            return
        }
        if (locked != keyguardActive) keyguardActive = locked
    }

    @SuppressLint("NewApi", "MissingPermission")
    fun start(context: Context?) {
        val app = context?.applicationContext ?: context ?: return
        if (keyguardWatched) return
        val manager = app.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return
        keyguard = manager
        keyguardWatched = true
        // Platform callback: no hook and no polling. `isKeyguardLocked` already folds
        // in the occluded case, where an activity is drawn over the lockscreen.
        val listener = KeyguardManager.KeyguardLockedStateListener { locked ->
            if (locked == keyguardActive) return@KeyguardLockedStateListener
            keyguardActive = locked
            SystemBarHook.updateEffectiveScopeState()
        }
        try {
            manager.addKeyguardLockedStateListener(app.mainExecutor, listener)
            keyguardActive = manager.isKeyguardLocked
        } catch (_: Throwable) {
            keyguardWatched = false
            return
        }
        try {
            val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
            val unlockReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    keyguardActive = false
                    SystemBarHook.updateEffectiveScopeState()
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(unlockReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                app.registerReceiver(unlockReceiver, filter)
            }
        } catch (_: Throwable) {
        }
        SystemBarHook.updateEffectiveScopeState()
    }
    /**
     * Fed by the panel hook.
     *
     * A heads-up banner can reuse an attached shade row. Report the transition
     * even when both the previous and the new state have no expanded panel.
     */
    fun onPanelType(type: Int) {
        if (type == panelType) return
        if (type != PANEL_SWIPING) {
            panelOverKeyguard = type == PANEL_CONTROL_CENTER_OVER_KEYGUARD
        }
        panelType = type
        SystemBarHook.updateEffectiveScopeState()
    }

    fun describe(): String =
        "panel=$panelType shade=$shadeActive cc=$controlCenterActive " +
            "keyguard=$keyguardActive lockscreen=$lockscreenActive"
}
