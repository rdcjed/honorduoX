package io.github.odomu.honorduo.hook.tracker

import android.view.View
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.Prefs
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.ceil

/** Shrink the shared viewport, but enlarge only the inset controls, even while off screen. */
internal object ShadePanelScale {
    private class Original(view: View) {
        val pivotExplicit = view.isPivotSet
        val pivotX = view.pivotX
        val pivotY = view.pivotY
        var appliedScale = 1f
        var requested = 1f
        var exclusions = 0
        var controls: WeakReference<View>? = null
        var header: WeakReference<View>? = null
    }
    private val panels = WeakHashMap<View, Original>()
    private val children = WeakHashMap<View, Original>()
    private var controlsId = View.NO_ID
    private var headerId = View.NO_ID
    private val writing = ThreadLocal<Boolean>()
    fun internalWrite(): Boolean = writing.get() == true
    fun isControl(view: View): Boolean = view.id != View.NO_ID && (view.id == controlsId || view.id == headerId)
    private fun scaleOf(view: View) = (panels[view] ?: children[view])?.appliedScale ?: 1f
    fun nativeScale(panel: View, value: Float): Float = value * scaleOf(panel)

    fun register(panel: View) {
        val original = panels[panel] ?: Original(panel).also { original ->
            panels[panel] = original
            panel.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                apply(view, original, original.requested)
            }
        }
        controlsId = Refl.resId(panel.resources, "plugin_frame", cl = panel.javaClass.classLoader)
        headerId = Refl.resId(panel.resources, "plugin_frame_header", cl = panel.javaClass.classLoader)
        val a = ModuleConfig.appearance()
        original.exclusions = ScopeTracker.panelExclusions(a.effectiveScope)
        apply(panel, original, a.shadeIconScale)
    }

    fun applyAll(scale: Float, exclusions: Int = 0) {
        panels.forEach { (panel, original) ->
            if (original.requested != scale || original.exclusions != exclusions) {
                original.exclusions = exclusions
                apply(panel, original, scale)
            }
        }
    }

    internal fun bindControls(panel: View, controls: View, header: View?) {
        val original = panels[panel] ?: return
        if (original.controls?.get() === controls && original.header?.get() === header) return
        original.controls = WeakReference(controls)
        original.header = header?.let { WeakReference(it) }
        val owner = WeakReference(panel)
        for (child in listOfNotNull(controls, header)) {
            if (children.containsKey(child)) continue
            children[child] = Original(child)
            child.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                owner.get()?.let { apply(it, original, original.requested) }
            }
        }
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

    fun heightMeasureSpec(panel: View, spec: Int): Int {
        val scale = scaleOf(panel)
        if (scale == 1f || View.MeasureSpec.getMode(spec) == View.MeasureSpec.UNSPECIFIED) return spec
        val height = ceil(View.MeasureSpec.getSize(spec) / scale.toDouble()).toInt()
        return View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.getMode(spec))
    }

    private fun apply(panel: View, original: Original, requested: Float) {
        original.requested = requested
        val shade = if (original.exclusions and Prefs.SCOPE_BIT_SHADE == 0) minOf(1f, requested) else 1f
        val target = if (original.exclusions and Prefs.SCOPE_BIT_CC == 0) requested else 1f
        if (target != shade && controlsId > 0) {
            val controls = panel.findViewById<View>(controlsId)
            if (controls != null) {
                val header = if (headerId > 0) panel.findViewById<View>(headerId) else null
                bindControls(panel, controls, header)
            }
        }
        // The notification page uses the shared viewport. Compensate its scale
        // on the nested control grid and header so each page keeps its own size.
        val controls = original.controls?.get()
        if (controls == null && target != shade) return transform(panel, original, 1f)
        transform(panel, original, shade)
        if (controls == null) return
        val scale = fit(panel, controls, target) / shade
        children[controls]?.let { transform(controls, it, scale) }
        original.header?.get()?.let { header ->
            children[header]?.let { transform(header, it, scale) }
        }
    }

    private fun transform(panel: View, original: Original, scale: Float) {
        if (scale == 1f && original.appliedScale == 1f) return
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
