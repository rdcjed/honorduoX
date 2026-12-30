package io.github.odomu.honorduo.hook.core

import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.GradientDrawable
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
        private var baseAlpha = 255

        // ColorDrawable.setAlpha multiplies the intrinsic color alpha. Its
        // getter returns the product, not the multiplier used to draw it.
        fun setFillAlpha(drawable: Drawable, target: Int, sampleBase: Boolean = false) {
            if (drawable is ColorDrawable && sampleBase) {
                if (drawable.alpha != 255) drawable.alpha = 255
                baseAlpha = drawable.alpha
            }
            if (drawable.alpha == target || baseAlpha == 0) return
            if (drawable !is ColorDrawable || (baseAlpha == 255 && target != original.toInt())) {
                drawable.alpha = target
            } else {
                // Android maps the upper half of the 0..255 scale to 129..256.
                val multiplier = (target * 256 + baseAlpha - 1) / baseAlpha
                drawable.alpha = (if (multiplier > 128) multiplier - 1 else multiplier).coerceAtMost(255)
            }
        }
    }

    private class Track(slider: SeekBar) {
        val field = Refl.field(slider.javaClass, "mOriRadius")
        // HnCentralToggleSlider inherits both members from HnCentralSlider.
        // Refl.method only searches the declaring class.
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
                if (d.alpha == a.applied.toInt()) a.setFillAlpha(d, a.original.toInt())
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
            is DrawableWrapper -> drawable.drawable?.let { shapeFill(it, px) }
        }
    }

    fun fill(drawable: Drawable?, density: Float = 1f) {
        if (drawable == null) return
        // A LayerDrawable's alpha is not the alpha of its children. Setting it
        // directly overwrites every child's independent opacity, even on reset.
        // Mutate the leaves only. Mutating the whole container can recreate
        // the children from constant state and lose their runtime alpha.
        if (drawable is LayerDrawable) {
            for (i in 0 until drawable.numberOfLayers) {
                val child = drawable.getDrawable(i) ?: continue
                if (drawable.getId(i) == android.R.id.mask) {
                    radius?.let { shapeFill(child.mutate(), it * density) }
                } else fill(child, density)
            }
            return
        }
        if (drawable is DrawableWrapper && drawable.drawable != null) {
            fill(drawable.drawable, density)
            return
        }
        radius?.let { shapeFill(drawable.mutate(), it * density) }
        val state = fills.getOrPut(drawable) { Alpha(drawable.mutate().alpha.toFloat()) }
        state.seen = pass
        val current = drawable.alpha
        val changed = state.applied.toInt() != current
        if (changed) state.original = current.toFloat()
        val alpha = (state.original * factor).roundToInt()
        if (!changed && state.requested.toInt() == alpha) return
        if (current != alpha) state.setFillAlpha(drawable, alpha, changed || state.applied == state.original)
        // ColorDrawable can quantize alpha. Do not treat rounding as a new system baseline.
        state.requested = alpha.toFloat()
        state.applied = drawable.alpha.toFloat()
    }

    fun button(frame: View, blur: View?) {
        matchClip(frame)
        if (blur != null) layer(blur) else fill(frame.background, frame.resources.displayMetrics.density)
    }

    fun slider(slider: SeekBar) {
        val density = slider.resources.displayMetrics.density
        radius?.let { dp ->
            matchClip(slider, true)
            val state = tracks.getOrPut(slider) { Track(slider) }
            state.seen = pass
            val px = (dp * density).roundToInt()
            val size = minOf(slider.width, slider.height)
            state.apply(slider, if (size > 0) minOf(size / 2, px) else px)
        }
        fill(slider.background, density)
        val track = slider.progressDrawable ?: return
        // The slider clips the entire track. Rounding the scaled fill separately
        // would round the moving edge and leave gaps at low levels. MagicOS also
        // resets the fill to a rectangle after a drag. Never fade the fill.
        if (track is LayerDrawable) {
            fill(track.findDrawableByLayerId(android.R.id.background), density)
            if (radius != null) {
                track.findDrawableByLayerId(android.R.id.progress)?.let { shapeFill(it.mutate(), 0f) }
                track.findDrawableByLayerId(android.R.id.secondaryProgress)?.let { shapeFill(it.mutate(), 0f) }
            }
        } else if (radius != null) {
            shapeFill(track.mutate(), 0f)
        }
    }

    fun card(container: View) {
        fun find(name: String): View? {
            val id = Refl.resId(container.resources, name, cl = container.javaClass.classLoader)
            return if (id > 0) container.findViewById(id) else null
        }
        // The three native cards own their material independently of the tile grid.
        // Only the backing material fades; progress, artwork and glyphs remain opaque.
        matchClip(container, true)
        matchClip(find("media_center"))
        val media = Refl.get(Refl.field(container.javaClass, "mBackground"), container) as? View
        layer(media ?: find("media_background"))
        layer(find("slider_blur_view"))
        val frame = find("slider_view_frame")
        matchClip(frame)
        fill(frame?.background, container.resources.displayMetrics.density)
        val seek = Refl.get(Refl.field(container.javaClass, "mSlider"), container) as? SeekBar
        (seek ?: find("central_toggle_slider") as? SeekBar)?.let { slider(it) }
    }
}
