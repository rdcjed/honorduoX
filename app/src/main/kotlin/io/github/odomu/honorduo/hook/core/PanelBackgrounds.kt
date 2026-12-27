package io.github.odomu.honorduo.hook.core

import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.core.view.isNotEmpty
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** The ROM animates the controls themselves. Fade only their separate backing layers. */
internal class PanelBackgrounds {
    private class Alpha(var original: Float) {
        var applied = original
        var requested = original
        var seen = false
    }

    private val layers = WeakHashMap<View, Alpha>()
    private val fills = WeakHashMap<Drawable, Alpha>()
    private var pass = false
    private var factor = 1f

    fun update(transparency: Int, collect: PanelBackgrounds.() -> Unit) {
        pass = !pass
        factor = (100 - transparency.coerceIn(0, 100)) / 100f
        try {
            if (factor < 1f) collect()
        } finally {
            // A tile may have changed size, theme, or role since the previous layout.
            layers.entries.removeAll { (v, a) ->
                if (a.seen == pass) return@removeAll false
                if (v.transitionAlpha == a.applied) v.transitionAlpha = a.original
                true
            }
            fills.entries.removeAll { (d, a) ->
                if (a.seen == pass) return@removeAll false
                if (d.alpha == a.applied.toInt()) d.alpha = a.original.toInt()
                true
            }
        }
    }

    fun clear() = update(0) {}

    fun layer(view: View?) {
        if (view == null || view is ViewGroup && view.isNotEmpty()) return
        val state = layers.getOrPut(view) { Alpha(view.transitionAlpha) }
        state.seen = pass
        if (state.applied != view.transitionAlpha) state.original = view.transitionAlpha
        state.applied = state.original * factor
        if (view.transitionAlpha != state.applied) view.transitionAlpha = state.applied
    }

    private fun fill(drawable: Drawable?) {
        if (drawable == null) return
        val state = fills.getOrPut(drawable) { Alpha(drawable.mutate().alpha.toFloat()) }
        state.seen = pass
        val current = drawable.alpha
        val changed = state.applied.toInt() != current
        if (changed) state.original = current.toFloat()
        val alpha = (state.original * factor).roundToInt()
        if (!changed && state.requested.toInt() == alpha) return
        if (current != alpha) drawable.alpha = alpha
        // ColorDrawable can quantize alpha. Do not treat rounding as a new system baseline.
        state.requested = alpha.toFloat()
        state.applied = drawable.alpha.toFloat()
    }

    fun button(frame: View, blur: View?) {
        if (blur != null) layer(blur) else fill(frame.background)
    }

    fun slider(slider: SeekBar) {
        fill(slider.background)
        val track = slider.progressDrawable as? LayerDrawable ?: return
        fill(track.findDrawableByLayerId(android.R.id.background))
    }

    fun card(container: View) {
        fun find(name: String): View? {
            val id = Refl.resId(container.resources, name, cl = container.javaClass.classLoader)
            return if (id > 0) container.findViewById(id) else null
        }
        // Do not change cover artwork, slider progress, or the automatic brightness icon.
        layer(find("media_background"))
        layer(find("slider_blur_view"))
        (find("central_toggle_slider") as? SeekBar)?.let { slider(it) }
    }
}
