package io.github.odomu.honorduo.hook.core

import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewTreeObserver
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** The same WindowBlurView is reused by both panels and the lock screen. */
internal object PanelBackdrop {
    private val columns = WeakHashMap<View, Layer>()
    private var style = DecorSettings.Default
    private var scope = 0

    data class Background(val colors: IntArray?, val alpha: Float)

    fun background(d: DecorSettings, exclusions: Int, controls: Boolean, shade: Boolean): Background? {
        if (controls) {
            if (exclusions and Prefs.SCOPE_BIT_CC != 0) return null
            return colors(d)?.let { Background(it, 1f) }
        }
        if (!shade || exclusions and Prefs.SCOPE_BIT_SHADE != 0) return null
        val alpha = (100 - d[Decor.ShadeTransparency]) / 100f
        val tint = if (d.on(Decor.ShadeTint) && d[Decor.ShadeOpacity] > 0) {
            val argb = d[Decor.ShadeColor] or ((255 * d[Decor.ShadeOpacity] / 100) shl 24)
            intArrayOf(argb, argb)
        } else null
        return if (alpha == 1f && tint == null) null else Background(tint, alpha)
    }

    fun colors(d: DecorSettings): IntArray? {
        val mode = d[Decor.PanelBackdrop]
        val alpha = (255 * d[Decor.PanelOpacity] / 100) shl 24
        if (mode == 0 || alpha == 0) return null
        val start = d[Decor.PanelStart] or alpha
        return intArrayOf(start, when (mode) {
            2 -> d[Decor.PanelStart]
            3 -> d[Decor.PanelEnd] or alpha
            else -> start
        })
    }

    // The system uses one blur layer for both pages. A native endpoint has
    // no overlay and leaves the original blur alpha intact.
    private val native = Background(null, 1f)

    internal fun blend(shade: Background, controls: Background, fraction: Float): Background {
        if (fraction <= 0f) return shade
        if (fraction >= 1f) return controls
        val colors = if (shade.colors == null && controls.colors == null) null else IntArray(2) {
            blendStop(shade.colors?.get(it) ?: 0, controls.colors?.get(it) ?: 0, fraction)
        }
        return Background(colors, shade.alpha + (controls.alpha - shade.alpha) * fraction)
    }

    // Weight RGB by coverage so fading a tint to a transparent stop never adds black.
    private fun blendStop(from: Int, to: Int, fraction: Float): Int {
        if (from == to) return from
        val a = (from ushr 24) * (1f - fraction)
        val b = (to ushr 24) * fraction
        val alpha = a + b
        if (alpha == 0f) return 0
        fun channel(shift: Int) = ((((from ushr shift) and 255) * a +
            ((to ushr shift) and 255) * b) / alpha).roundToInt() shl shift
        return (alpha.roundToInt() shl 24) or channel(16) or channel(8) or channel(0)
    }

    fun install(module: XposedModule, loader: ClassLoader): Int {
        val owner = Refl.cls("com.android.systemui.statusbar.phone.HnColumeContainer", loader) ?: return 0
        val listener = Refl.field(owner, "mControlCenterExpandListener")?.type ?: return 0
        val field = Refl.field(listener, "this\$0") ?: return 0
        val change = Refl.methodNamed(listener, "onControlCenterPanelChange", 1) ?: return 0
        return SystemUiHook.hook(module, change, "honorduox-control-background") { chain ->
            val result = chain.proceed()
            val column = Refl.get(field, chain.thisObject) as? View ?: return@hook result
            register(column)
            columns[column]?.update(column, chain.getArg(0) == true, ScopeTracker.shadeActive)
            result
        }
    }

    fun register(column: View) {
        if (columns.containsKey(column)) return
        val layer = Layer()
        columns[column] = layer
        column.addOnAttachStateChangeListener(layer)
        if (column.isAttachedToWindow) layer.onViewAttachedToWindow(column)
    }

    fun configure(d: DecorSettings, exclusions: Int) {
        if (style == d && scope == exclusions) return
        style = d
        scope = exclusions
        refresh()
    }

    fun forEachColumn(action: (View) -> Unit) {
        columns.keys.forEach { if (it.isAttachedToWindow) action(it) }
    }

    fun refresh() {
        columns.forEach { (column, layer) ->
            layer.update(column, ScopeTracker.controlCenterActive, ScopeTracker.shadeActive)
        }
    }

    internal class Layer : View.OnAttachStateChangeListener, View.OnLayoutChangeListener {
        private var host: WeakReference<View>? = null
        private val tint = GradientDrawable().apply { orientation = GradientDrawable.Orientation.TOP_BOTTOM }
        private var swipe: Swipe? = null
        private var originalAlpha = 1f
        private var appliedAlpha: Float? = null
        private var tinted = false

        fun update(column: View, controls: Boolean, shade: Boolean) {
            runCatching {
                stopSwipe()
                if (!column.isAttachedToWindow) return clear()
                val switching = ScopeTracker.panelSwiping
                val current = background(style, scope, !switching && controls, switching || shade)
                val target = if (switching) background(style, scope, true, false) else null
                if (current == null && target == null) return clear()
                val view = find(column, "blur") ?: return clear()
                if (!view.javaClass.name.endsWith(".WindowBlurView")) return clear()
                if (switching) {
                    // Keep the last tint if this ROM has no recognizable animation driver.
                    val frame = find(column, "plugin_frame") ?: return
                    follow(view, frame, current ?: native, target ?: native)
                } else {
                    show(view, current ?: return clear())
                }
            }.onFailure { clear() }
        }

        private fun find(column: View, name: String): View? {
            val id = Refl.resId(column.resources, name, cl = column.javaClass.classLoader)
            return if (id > 0) column.rootView.findViewById(id) else null
        }

        internal fun follow(view: View, frame: View, shade: Background, controls: Background) {
            stopSwipe()
            bind(view)
            swipe = Swipe(frame, shade, controls).also {
                view.viewTreeObserver.addOnPreDrawListener(it)
            }
        }

        // Only observe frames during type 5. The native control page alpha runs
        // from 0 to 1 in either direction, including cancellation and rebound.
        private inner class Swipe(frame: View, val shade: Background, val controls: Background) :
            ViewTreeObserver.OnPreDrawListener {
            val driver = WeakReference(frame)
            var last = Float.NaN

            override fun onPreDraw(): Boolean {
                if (swipe !== this) return true
                runCatching {
                    val view = host?.get() ?: return true
                    val frame = driver.get() ?: return true
                    val fraction = if (frame.visibility == View.VISIBLE) frame.alpha.coerceIn(0f, 1f) else 0f
                    if (fraction != last) {
                        show(view, blend(shade, controls, fraction))
                        last = fraction
                    }
                }.onFailure { clear() }
                return true
            }
        }

        private fun stopSwipe() {
            val listener = swipe ?: return
            swipe = null
            host?.get()?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
        }

        private fun bind(view: View) {
            if (host?.get() !== view) {
                clear()
                host = WeakReference(view)
                view.addOnLayoutChangeListener(this)
            }
        }

        fun show(view: View, background: Background) {
            bind(view)
            // Leave the normal alpha to the system pull-down animation.
            if (appliedAlpha != view.transitionAlpha) originalAlpha = view.transitionAlpha
            val alpha = originalAlpha * background.alpha
            if (view.transitionAlpha != alpha) view.transitionAlpha = alpha
            appliedAlpha = alpha
            if (background.colors == null) {
                if (tinted) view.overlay.remove(tint)
                tinted = false
            } else {
                tint.colors = background.colors
                tint.setBounds(0, 0, view.width, view.height)
                if (!tinted) view.overlay.add(tint)
                tinted = true
            }
        }

        fun clear() {
            stopSwipe()
            host?.get()?.let {
                it.removeOnLayoutChangeListener(this)
                if (tinted) it.overlay.remove(tint)
                if (appliedAlpha == it.transitionAlpha && appliedAlpha != originalAlpha) {
                    it.transitionAlpha = originalAlpha
                }
            }
            tinted = false
            appliedAlpha = null
            host = null
        }

        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            tint.setBounds(0, 0, v.width, v.height)
        }

        override fun onViewDetachedFromWindow(v: View) = clear()
        override fun onViewAttachedToWindow(v: View) =
            update(v, ScopeTracker.controlCenterActive, ScopeTracker.shadeActive)
    }
}
