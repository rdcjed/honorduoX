package io.github.odomu.honorduo.hook.core

import android.graphics.drawable.GradientDrawable
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.tracker.ShadePanelScale
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** The full-window blur sits behind both pages. Only tint it while the control page owns it. */
internal object PanelBackdrop {
    private val opened = WeakHashMap<View, Layer>()
    private var style = DecorSettings.Default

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

    fun install(module: XposedModule, loader: ClassLoader): Int {
        val owner = Refl.cls("com.android.systemui.statusbar.phone.HnColumeContainer", loader) ?: return 0
        val listener = Refl.field(owner, "mControlCenterExpandListener")?.type ?: return 0
        val field = Refl.field(listener, "this\$0") ?: return 0
        val change = Refl.methodNamed(listener, "onControlCenterPanelChange", 1) ?: return 0
        return SystemUiHook.hook(module, change, "honorduox-control-background") { chain ->
            val result = chain.proceed()
            val column = Refl.get(field, chain.thisObject) as? View ?: return@hook result
            val open = chain.getArg(0) == true && column.isAttachedToWindow
            runCatching { ShadePanelScale.controlCenterChanged(column, open) }
            runCatching {
                if (open) {
                    opened.getOrPut(column) { Layer().also(column::addOnAttachStateChangeListener) }.show(column)
                } else close(column)
            }.onFailure { close(column) }
            result
        }
    }

    fun configure(d: DecorSettings) {
        if (style[Decor.PanelBackdrop] == d[Decor.PanelBackdrop] && style[Decor.PanelOpacity] == d[Decor.PanelOpacity] &&
            style[Decor.PanelStart] == d[Decor.PanelStart] && style[Decor.PanelEnd] == d[Decor.PanelEnd]) return
        style = d
        opened.forEach { (column, layer) -> runCatching { layer.show(column) }.onFailure { layer.clear() } }
    }

    private fun close(column: View) {
        val layer = opened.remove(column) ?: return
        column.removeOnAttachStateChangeListener(layer)
        layer.clear()
    }

    private class Layer : View.OnAttachStateChangeListener, View.OnLayoutChangeListener {
        private var host: WeakReference<View>? = null
        private val tint = GradientDrawable()

        fun show(column: View) {
            val stops = colors(style) ?: return clear()
            val id = Refl.resId(column.resources, "blur", cl = column.javaClass.classLoader)
            val view = if (id > 0) column.rootView.findViewById<View>(id) else null
            if (view == null || !view.javaClass.name.endsWith(".WindowBlurView")) return clear()
            tint.orientation = GradientDrawable.Orientation.TOP_BOTTOM
            tint.colors = stops
            if (host?.get() === view) return
            clear()
            host = WeakReference(view)
            tint.setBounds(0, 0, view.width, view.height)
            view.overlay.add(tint)
            view.addOnLayoutChangeListener(this)
        }

        fun clear() {
            host?.get()?.let {
                it.removeOnLayoutChangeListener(this)
                it.overlay.remove(tint)
            }
            host = null
        }

        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            tint.setBounds(0, 0, v.width, v.height)
        }

        override fun onViewDetachedFromWindow(v: View) {
            ShadePanelScale.controlCenterChanged(v, false)
            close(v)
        }
        override fun onViewAttachedToWindow(v: View) = Unit
    }
}
