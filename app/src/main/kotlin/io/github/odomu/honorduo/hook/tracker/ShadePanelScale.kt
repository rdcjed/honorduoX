package io.github.odomu.honorduo.hook.tracker

import android.view.View
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.ModuleConfig
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.ceil

/** One user scale for the existing shared page. No polling or hierarchy changes. */
internal object ShadePanelScale {
    private class Original(view: View) {
        val pivotExplicit = view.isPivotSet
        val pivotX = view.pivotX
        val pivotY = view.pivotY
        var appliedScale = 1f
        var requested = 1f
        var controlsOpen = false
        var controls: WeakReference<View>? = null
    }
    private val panels = WeakHashMap<View, Original>()
    private val writing = ThreadLocal<Boolean>()
    fun internalWrite(): Boolean = writing.get() == true
    fun nativeScale(panel: View, value: Float): Float = value * (panels[panel]?.appliedScale ?: 1f)

    fun register(panel: View) {
        val original = panels[panel] ?: Original(panel).also { original ->
            panels[panel] = original
            panel.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                apply(view, original, original.requested)
            }
        }
        apply(panel, original, ModuleConfig.appearance().shadeIconScale)
    }

    fun applyAll(scale: Float) {
        panels.forEach { (panel, original) -> apply(panel, original, scale) }
    }

    fun controlCenterChanged(panel: View, open: Boolean) {
        val original = panels[panel] ?: return
        original.controlsOpen = open
        if (original.requested > 1f) apply(panel, original, original.requested)
    }

    // The left page already uses the available width. Only the inset control grid
    // has room to grow. Use native layout bounds, excluding transient animation scales.
    internal fun fit(panel: View, controls: View?, requested: Float): Float {
        if (requested <= 1f) return requested
        if (controls == null || controls.width <= 0 || panel.width <= 0) return 1f
        var left = controls.left
        var parent = controls.parent
        while (parent is View && parent !== panel) {
            left += parent.left - parent.scrollX
            parent = parent.parent
        }
        if (parent !== panel) return 1f
        val extent = maxOf(panel.width - 2 * left, 2 * (left + controls.width) - panel.width)
        return (panel.width.toFloat() / extent).coerceIn(1f, requested)
    }

    private fun controls(panel: View, original: Original): View? {
        if (!original.controlsOpen) return null
        original.controls?.get()?.takeIf { it.isAttachedToWindow }?.let { return it }
        val id = Refl.resId(panel.resources, "plugin_frame", cl = panel.javaClass.classLoader)
        if (id <= 0) return null
        return panel.findViewById<View>(id)?.also { original.controls = WeakReference(it) }
    }

    fun heightMeasureSpec(panel: View, spec: Int): Int {
        val scale = panels[panel]?.appliedScale ?: 1f
        if (scale == 1f || View.MeasureSpec.getMode(spec) == View.MeasureSpec.UNSPECIFIED) return spec
        val height = ceil(View.MeasureSpec.getSize(spec) / scale.toDouble()).toInt()
        return View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.getMode(spec))
    }

    private fun apply(panel: View, original: Original, requested: Float) {
        original.requested = requested
        val scale = if (requested > 1f) fit(panel, controls(panel, original), requested) else requested
        if (original.appliedScale != scale) {
            // Preserve the native animation's current progress when the user changes scale.
            val ratio = scale / original.appliedScale
            writing.set(true)
            try {
                panel.scaleX *= ratio
                panel.scaleY *= ratio
            } finally {
                writing.remove()
            }
            original.appliedScale = scale
            panel.requestLayout()
        }
        if (scale == 1f) {
            if (original.pivotExplicit) {
                if (panel.pivotX != original.pivotX) panel.pivotX = original.pivotX
                if (panel.pivotY != original.pivotY) panel.pivotY = original.pivotY
            } else if (panel.isPivotSet) panel.resetPivot()
        } else {
            if (panel.pivotX != panel.width / 2f) panel.pivotX = panel.width / 2f
            if (panel.pivotY != 0f) panel.pivotY = 0f
        }
    }
}
