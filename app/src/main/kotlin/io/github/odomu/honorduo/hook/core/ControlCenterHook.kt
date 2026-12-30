/*
 * Copyright (C) 2026 odomu and HonorDuo contributors
 *
 * This file is part of HonorDuo, a fork of HyperDuo, released under the GNU
 * General Public License v3.0. See the LICENSE file at the repository root, or
 * <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package io.github.odomu.honorduo.hook.core

import android.view.MotionEvent
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.tracker.HiddenViews
import io.github.odomu.honorduo.hook.tracker.ShadePanelScale
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.hook.tracker.SliderPress
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.Prefs

/**
 * Hooks for the MagicOS control center (right pull panel).
 *
 * Responsibilities:
 * - Hides the header's power button.
 * - Turns a long press on the volume slider into the system media-output dialog.
 */
internal object ControlCenterHook {

    private const val CLS_CONTROL_HEADER = "com.android.systemui.controllercenter.HnControlCenterHeader"
    private const val CLS_SLIDER_VIEW = "com.android.systemui.settings.brightness.HnCentralSliderView"
    private const val CLS_SWITCHER_UI = "com.android.systemui.media.dialog.MediaOutputSwitcherDialogUI"

    private const val FIELD_POWER_BUTTON = "mPowerButton"

    fun install(module: XposedModule, cl: ClassLoader): Int {
        var n = 0
        n += hookPowerButton(module, cl)
        n += hookVolumeSlider(module, cl)
        n += hookSwitcher(module, cl)
        n += hookPanelScale(module, cl)
        n += PanelTiles.install(module, cl)
        n += PanelBackdrop.install(module, cl)
        n += PanelSliderGlass.install(module, cl)
        n += SurfaceStyle.installPanelBlur(module, cl)
        n += SurfaceStyle.installPanelOutlines(module, cl)
        refreshPanels(ModuleConfig.appearance())
        return n
    }

    /** Keep native page geometry and compose user scale with MagicOS animation values. */
    private fun hookPanelScale(module: XposedModule, cl: ClassLoader): Int {
        val column = Refl.cls("com.android.systemui.statusbar.phone.HnColumeContainer", cl) ?: return 0
        var n = SystemUiHook.hook(module, Refl.methodNamed(column, "onFinishInflate", 0), "honorduo-shade-scale") { chain ->
            val result = chain.proceed()
            (chain.thisObject as? View)?.let {
                PanelBackdrop.register(it)
                ShadePanelScale.register(it)
            }
            result
        }
        val scroll = Refl.cls("com.android.systemui.controllercenter.HnControlCenterScrollView", cl)
        val columnMeasure = Refl.methodNamed(column, "onMeasure", 2)
        val scrollMeasure = scroll?.let { Refl.methodNamed(it, "onMeasure", 2) }
        for (measure in listOfNotNull(columnMeasure, scrollMeasure).distinct()) {
            n += SystemUiHook.hook(module, measure, "honorduo-shade-viewport") { chain ->
                val view = chain.thisObject as? View
                val matches = (measure == columnMeasure && column.isInstance(view)) ||
                    (measure == scrollMeasure && scroll.isInstance(view))
                if (view == null || !matches) chain.proceed() else {
                    val height = chain.getArg(1) as Int
                    val adjusted = ShadePanelScale.heightMeasureSpec(view, height)
                    if (height == adjusted) chain.proceed() else chain.proceed(arrayOf<Any>(chain.getArg(0), adjusted))
                }
            }
        }
        for (method in listOf("setScaleX", "setScaleY")) {
            n += SystemUiHook.hook(module, Refl.method(View::class.java, method, Float::class.javaPrimitiveType!!), "honorduo-shade-" + method) { chain ->
                val view = chain.thisObject as? View
                if (view == null || (!column.isInstance(view) && !ShadePanelScale.isControl(view)) || ShadePanelScale.internalWrite()) chain.proceed()
                else chain.proceed(arrayOf<Any>(ShadePanelScale.nativeScale(view, chain.getArg(0) as Float)))
            }
        }
        // ViewPropertyAnimator writes RenderNode directly, bypassing View setters.
        val animatorView = Refl.field(android.view.ViewPropertyAnimator::class.java, "mView")
        for (method in listOf("scaleX", "scaleY", "scaleXBy", "scaleYBy")) {
            n += SystemUiHook.hook(module, Refl.method(android.view.ViewPropertyAnimator::class.java, method, Float::class.javaPrimitiveType!!), "honorduo-shade-anim-" + method) { chain ->
                val view = Refl.get(animatorView, chain.thisObject) as? View
                if (view == null || (!column.isInstance(view) && !ShadePanelScale.isControl(view))) chain.proceed()
                else chain.proceed(arrayOf<Any>(ShadePanelScale.nativeScale(view, chain.getArg(0) as Float)))
            }
        }
        return n
    }

    private fun hookPowerButton(module: XposedModule, cl: ClassLoader): Int {
        val header = Refl.cls(CLS_CONTROL_HEADER, cl) ?: return 0
        val inflate = Refl.method(header, "onFinishInflate") ?: return 0
        return SystemUiHook.hook(module, inflate, "honorduo-cc-power") { chain ->
            val result = chain.proceed()
            val self = chain.thisObject
            if (self is View) {
                val button = Refl.get(Refl.field(self.javaClass, FIELD_POWER_BUTTON), self)
                if (button is View) HiddenViews.register(button) { a ->
                    a.shadeHidePower && ScopeTracker.allowsPanel(a.effectiveScope, Prefs.SCOPE_BIT_CC)
                }
                PanelTiles.registerHeader(self)
            }
            result
        }
    }

    /**
     * Long press on the volume slider opens the media output dialog.
     *
     * The slider only sees the gesture, so the press has to be timed here; motion
     * beyond the touch slop cancels it, which keeps a plain volume drag untouched.
     */
    private fun hookVolumeSlider(module: XposedModule, cl: ClassLoader): Int {
        val sliderClass = Refl.cls(CLS_SLIDER_VIEW, cl) ?: return 0
        val touch = Refl.methodNamed(sliderClass, "dispatchTouchEvent", 1) ?: return 0
        return SystemUiHook.hook(module, touch, "honorduo-cc-slider-touch") { chain ->
            val self = chain.thisObject
            val event = chain.args.getOrNull(0) as? MotionEvent
            if (self is View && event != null && SliderPress.isSlider(self)) {
                SliderPress.onTouch(self, event)
            }
            chain.proceed()
        }
    }

    /**
     * Keeps the media-output switcher, which is a `CoreStartable` the host starts once.
     *
     * Its `showMediaOutputSwitcher` is the vendor path: it pre-inflates
     * `HnMediaDialogEx` and asks the manager for the rounded MagicOS list. Reached
     * through `CommandQueue` it is refused - that entry only accepts uid 0/1000, and
     * SystemUI runs as its own uid here - so the instance is called directly.
     */
    private fun hookSwitcher(module: XposedModule, cl: ClassLoader): Int {
        val switcherClass = Refl.cls(CLS_SWITCHER_UI, cl) ?: return 0
        val start = Refl.methodNamed(switcherClass, "start", 0) ?: return 0
        return SystemUiHook.hook(module, start, "honorduo-cc-switcher") { chain ->
            chain.proceed()
            chain.thisObject?.let { SliderPress.remember(it) }
            null
        }
    }

    fun onConfigChanged(a: StatusAppearance) {
        refreshPanels(a)
    }

    fun refreshPanels(a: StatusAppearance) {
        val exclusions = ScopeTracker.panelExclusions(a.effectiveScope)
        PanelTiles.configure(a, exclusions)
        ShadePanelScale.applyAll(a.shadeIconScale, exclusions)
    }
}
