package io.github.odomu.honorduo.hook.core

import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ScaleDrawable
import android.graphics.drawable.InsetDrawable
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

    private class Track(slider: SeekBar) {
        val field = Refl.field(slider.javaClass, "mOriRadius")
        // HnCentralToggleSlider inherits both the path radius and setter from HnCentralSlider.
        val setter = Refl.method(field?.declaringClass, "setProgressRadius", Int::class.javaPrimitiveType!!)
        var original = Refl.getInt(field, slider, -1)
        var applied = original
        var seen = false

        fun apply(slider: SeekBar, px: Int?) {
            val current = Refl.getInt(field, slider, -1)
            if (current < 0 || setter == null) return
            if (current != applied) original = current
            val next = px ?: original
            if (current != next) Refl.invoke(setter, slider, next)
            applied = next
        }
    }

    private val tracks = WeakHashMap<SeekBar, Track>()
    private val layers = WeakHashMap<View, Alpha>()
    private val styled = WeakHashMap<View, Boolean>()
    private val fills = WeakHashMap<Drawable, Alpha>()
    private class FillShape(drawable: GradientDrawable) {
        var originalRadius = drawable.cornerRadius
        var originalCorners = drawable.cornerRadii?.clone()
        var applied = Float.NaN
        var seen = false
    }
    private val fillShapes = WeakHashMap<GradientDrawable, FillShape>()
    private var pass = false
    private var factor = 1f
    private var radius: Int? = null
    private var percent = 0

    fun update(transparency: Int, radiusDp: Int? = null, collect: PanelBackgrounds.() -> Unit) {
        pass = !pass
        radius = radiusDp
        percent = transparency.coerceIn(0, 100)
        factor = (100 - percent) / 100f
        try {
            if (factor < 1f || radius != null) collect()
        } finally {
            // A tile may have changed size, theme, or role since the previous layout.
            tracks.entries.removeAll { (v, t) ->
                if (t.seen == pass) return@removeAll false
                t.apply(v, null)
                true
            }
            styled.entries.removeAll { (v, seen) ->
                if (seen == pass) return@removeAll false
                SurfaceStyle.update(v, false, 0, 0)
                true
            }
            layers.entries.removeAll { (v, a) ->
                if (a.seen == pass) return@removeAll false
                if (v.transitionAlpha == a.applied) v.transitionAlpha = a.original
                true
            }
            fillShapes.entries.removeAll { (d, shape) ->
                if (shape.seen == pass) return@removeAll false
                if (d.cornerRadius == shape.applied && d.cornerRadii == null) {
                    if (shape.originalCorners != null) d.cornerRadii = shape.originalCorners
                    else d.cornerRadius = shape.originalRadius
                }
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

    // Some ROMs clip the already-shaped background a second time on its parent.
    // Match that clip without ever applying transparency to the content.
    fun matchClip(view: View?, force: Boolean = false) {
        val dp = radius ?: return
        if (view == null || (!force && !view.clipToOutline)) return
        styled[view] = pass
        SurfaceStyle.updatePanel(view, dp, 0)
    }

    fun layer(view: View?) {
        if (view == null || view is ViewGroup && view.isNotEmpty()) return
        radius?.let { dp ->
            styled[view] = pass
            SurfaceStyle.updatePanel(view, dp, percent)
            return
        }
        val state = layers.getOrPut(view) { Alpha(view.transitionAlpha) }
        state.seen = pass
        if (state.applied != view.transitionAlpha) state.original = view.transitionAlpha
        state.applied = state.original * factor
        if (view.transitionAlpha != state.applied) view.transitionAlpha = state.applied
    }

    private fun shapeFill(drawable: Drawable, px: Float) {
        when (drawable) {
            is GradientDrawable -> if (drawable.shape == GradientDrawable.RECTANGLE) {
                val shape = fillShapes.getOrPut(drawable) { FillShape(drawable) }
                shape.seen = pass
                if (drawable.cornerRadius != shape.applied || drawable.cornerRadii != null) {
                    shape.originalRadius = drawable.cornerRadius
                    shape.originalCorners = drawable.cornerRadii?.clone()
                }
                if (drawable.cornerRadius != px || drawable.cornerRadii != null) drawable.cornerRadius = px
                shape.applied = px
            }
            is LayerDrawable -> for (i in 0 until drawable.numberOfLayers) shapeFill(drawable.getDrawable(i), px)
            is ScaleDrawable -> drawable.drawable?.let { shapeFill(it, px) }
            is InsetDrawable -> drawable.drawable?.let { shapeFill(it, px) }
        }
    }

    fun fill(drawable: Drawable?, density: Float = 1f) {
        if (drawable == null) return
        radius?.let { shapeFill(drawable.mutate(), it * density) }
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
        matchClip(frame)
        if (blur != null) layer(blur) else fill(frame.background, frame.resources.displayMetrics.density)
    }

    fun slider(slider: SeekBar) {
        radius?.let { dp ->
            matchClip(slider, true)
            val state = tracks.getOrPut(slider) { Track(slider) }
            state.seen = pass
            val px = (dp * slider.resources.displayMetrics.density).roundToInt()
            val size = minOf(slider.width, slider.height)
            state.apply(slider, if (size > 0) minOf(size / 2, px) else px)
        }
        fill(slider.background, slider.resources.displayMetrics.density)
        val track = slider.progressDrawable as? LayerDrawable ?: return
        fill(track.findDrawableByLayerId(android.R.id.background), slider.resources.displayMetrics.density)
        radius?.let { dp -> track.findDrawableByLayerId(android.R.id.progress)?.let { shapeFill(it.mutate(), dp * slider.resources.displayMetrics.density) } }
    }

    fun card(container: View) {
        fun find(name: String): View? {
            val id = Refl.resId(container.resources, name, cl = container.javaClass.classLoader)
            return if (id > 0) container.findViewById(id) else null
        }
        // The three native cards own their material independently of the tile grid.
        // Only the backing material fades; progress, artwork and glyphs remain opaque.
        matchClip(container, true)
        matchClip(find("slider_view_frame"))
        val media = Refl.get(Refl.field(container.javaClass, "mBackground"), container) as? View
        layer(media ?: find("media_background"))
        layer(find("slider_blur_view"))
        val seek = Refl.get(Refl.field(container.javaClass, "mSlider"), container) as? SeekBar
        (seek ?: find("central_toggle_slider") as? SeekBar)?.let { slider(it) }
    }
}
