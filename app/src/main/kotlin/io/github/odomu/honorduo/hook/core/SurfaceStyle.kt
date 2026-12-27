package io.github.odomu.honorduo.hook.core

import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.util.WeakHashMap

/** Only installed on a dedicated background view. Never fade its parent or siblings. */
internal class SurfaceStyle private constructor(view: View, private val blurRadius: Field?) :
    ViewOutlineProvider(), View.OnAttachStateChangeListener {
    private var nativeRadius = blurRadius?.getFloat(view)
    private var nativeOutline = view.outlineProvider
    private var nativeClip = view.clipToOutline
    private var nativeAlpha = view.transitionAlpha
    private var appliedAlpha = nativeAlpha
    private var radius = -1f
    private var shape: WeakReference<GradientDrawable>? = null
    private var originalRadius = 0f
    private var originalCorners: FloatArray? = null

    override fun getOutline(view: View, outline: Outline) {
        outline.setRoundRect(0, 0, view.width, view.height, radius.coerceIn(0f, minOf(view.width, view.height) / 2f))
    }

    private fun resetShape() {
        shape?.get()?.let {
            if (originalCorners != null) it.cornerRadii = originalCorners else it.cornerRadius = originalRadius
        }
        shape = null
    }

    private fun apply(view: View, dp: Int, transparency: Int) {
        if (view.outlineProvider !== this) {
            nativeOutline = view.outlineProvider
            nativeClip = view.clipToOutline
            view.outlineProvider = this
        }
        if (view.transitionAlpha != appliedAlpha) nativeAlpha = view.transitionAlpha
        val px = dp * view.resources.displayMetrics.density
        // The launcher's wallpaper blur uses its own radius, including during drag.
        if (blurRadius != null) {
            val currentRadius = blurRadius.getFloat(view)
            if (currentRadius != radius) nativeRadius = currentRadius
            if (currentRadius != px) blurRadius.setFloat(view, px)
        }
        val current = ((view as? ImageView)?.drawable as? GradientDrawable)
            ?: view.background as? GradientDrawable
        if (shape?.get() !== current) {
            resetShape()
            if (current != null && current.shape == GradientDrawable.RECTANGLE) {
                current.mutate()
                originalCorners = current.cornerRadii?.clone()
                originalRadius = current.cornerRadius
                shape = WeakReference(current)
            }
        }
        shape?.get()?.let { if (it.cornerRadius != px || it.cornerRadii != null) it.cornerRadius = px }
        if (radius != px) {
            radius = px
            view.invalidateOutline()
        }
        if (!view.clipToOutline) view.clipToOutline = true
        appliedAlpha = nativeAlpha * (100 - transparency) / 100f
        if (view.transitionAlpha != appliedAlpha) view.transitionAlpha = appliedAlpha
    }

    private fun restore(view: View) {
        styles.remove(view)
        val field = blurRadius
        val original = nativeRadius
        if (field != null && original != null) runCatching {
            if (field.getFloat(view) == radius) field.setFloat(view, original)
        }
        resetShape()
        if (view.outlineProvider === this) {
            view.outlineProvider = nativeOutline
            view.clipToOutline = nativeClip
        }
        if (view.transitionAlpha == appliedAlpha) view.transitionAlpha = nativeAlpha
        view.removeOnAttachStateChangeListener(this)
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) = restore(v)

    companion object {
        // MagicOS can replace an outline during blur/theme transitions. The view owns
        // our attach listener, and this lookup must never keep a detached view alive.
        private val styles = WeakHashMap<View, WeakReference<SurfaceStyle>>()

        fun current(view: View): Boolean {
            val style = view.outlineProvider as? SurfaceStyle ?: return false
            return view.clipToOutline && view.transitionAlpha == style.appliedAlpha &&
                style.shape?.get() === (((view as? ImageView)?.drawable as? GradientDrawable)
                    ?: view.background as? GradientDrawable)
        }

        fun update(view: View, enabled: Boolean, radius: Int, transparency: Int, blurRadius: Field? = null) {
            val old = styles[view]?.get()
            if (!enabled) {
                old?.restore(view)
                return
            }
            val style = old ?: SurfaceStyle(view, blurRadius).also {
                styles[view] = WeakReference(it)
                view.addOnAttachStateChangeListener(it)
            }
            try {
                style.apply(view, radius, transparency.coerceIn(0, 100))
            } catch (_: Exception) {
                style.restore(view)
            }
        }
    }
}
