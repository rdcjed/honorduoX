package io.github.odomu.honorduo.hook.launcher

import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.View
import io.github.odomu.honorduo.model.WidgetCardAppearance
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/** The inner face owns its color and alpha independently from the launcher backing. */
internal class WidgetFaceRadius {
    private var target = WeakReference<GradientDrawable>(null)
    private var original = 0f
    private var corners: FloatArray? = null
    private var applied = -1f

    fun clear() {
        val bg = target.get()
        if (bg != null && bg.cornerRadius == applied && bg.cornerRadii == null) {
            corners?.let { bg.cornerRadii = it } ?: run { bg.cornerRadius = original }
        }
        target.clear()
        corners = null
    }

    fun apply(view: View?, style: WidgetCardAppearance) {
        val bg = view?.background as? GradientDrawable
        if (view == null || bg == null || bg.shape != GradientDrawable.RECTANGLE || style.radiusDp == null) return clear()
        val px = style.radiusPx(view.resources.displayMetrics.density, view.width, view.height) ?: return clear()
        if (target.get() !== bg) {
            clear()
            bg.mutate()
            target = WeakReference(bg)
            applied = -1f
        }
        if (bg.cornerRadius != applied || bg.cornerRadii != null) {
            original = bg.cornerRadius
            corners = bg.cornerRadii?.clone()
        }
        if (bg.cornerRadius != px || bg.cornerRadii != null) bg.cornerRadius = px
        applied = px
    }
}

/** Owns only the backing drawable, not the widget's alpha, padding, content or position. */
internal class WidgetCardBacking(keepBoardOpacity: Boolean = false, insetPx: Int = 0) {
    private val keepBoardOpacity = keepBoardOpacity

    // The preview's outer margin can change when the launcher updates its
    // highlight state. Rebuild the wrapper when it does.
    var insetPx: Int = insetPx.coerceAtLeast(0)
        set(value) {
            val next = value.coerceAtLeast(0)
            if (field == next) return
            field = next
            ownedInset = -1
        }
    private var ownedInset = -1
    // HiBoard resets the widget face's drawable alpha to zero after binding.
    // Only our replacement owns its opacity. View animations remain untouched.
    private class BoardFill : GradientDrawable() {
        override fun setAlpha(alpha: Int) = Unit
        fun setOpacity(alpha: Int) = super.setAlpha(alpha)
    }

    // On cold bind HiBoard also fades the original RemoteViews background.
    // Delegate drawing, state and bounds to the real drawable. Only the module
    // adjusts its alpha while the user has explicitly selected transparency.
    internal class BoardFace(source: Drawable) : DrawableWrapper(source) {
        override fun setAlpha(alpha: Int) = Unit
    }

    private var native: Drawable? = null
    private var owned: Drawable? = null
    private var originalAlpha = 255
    private var appliedAlpha: Int? = null
    private var originalRadius: Float? = null
    private var originalCorners: FloatArray? = null
    private var appliedRadius: Float? = null
    private var last: WidgetCardAppearance? = null
    private var lastRadius = -1f
    private var captured = false

    internal fun hasNativeFill(view: View): Boolean {
        val source = if (owned != null && view.background === owned) native else view.background
        if (source == null) return false
        val alpha = if (source === native && source.alpha == appliedAlpha) originalAlpha else source.alpha
        return source !is ColorDrawable || alpha != 0
    }

    // ColorDrawable.setAlpha multiplies the base color's alpha and rounds down.
    // Write the exact effective alpha so consecutive edits and restoration don't compound.
    private fun setOpacity(d: Drawable, value: Int) {
        if (d.alpha == value) return
        if (d is ColorDrawable) d.color = (d.color and 0xffffff) or (value shl 24)
        else d.alpha = value
    }

    private fun replace(view: View, drawable: Drawable?) {
        if (view.background === drawable) return
        val relative = view.isPaddingRelative
        val left = view.paddingLeft
        val right = view.paddingRight
        val start = view.paddingStart
        val end = view.paddingEnd
        val top = view.paddingTop
        val bottom = view.paddingBottom
        view.background = drawable
        if (view.paddingLeft != left || view.paddingRight != right ||
            view.paddingTop != top || view.paddingBottom != bottom) {
            if (relative) view.setPaddingRelative(start, top, end, bottom)
            else view.setPadding(left, top, right, bottom)
        }
    }

    private fun resetNative() {
        native?.let { d ->
            if (appliedAlpha == d.alpha) setOpacity(d, originalAlpha)
            val gradient = d as? GradientDrawable
            if (gradient != null && appliedRadius == gradient.cornerRadius && gradient.cornerRadii == null) {
                originalCorners?.let { gradient.cornerRadii = it }
                    ?: originalRadius?.let { gradient.cornerRadius = it }
            }
        }
        appliedAlpha = null
        appliedRadius = null
    }

    fun clear(view: View) {
        resetNative()
        if (owned != null && view.background === owned) replace(view, native)
        owned = null
        ownedInset = -1
        native = null
        captured = false
        last = null
    }

    fun apply(view: View, style: WidgetCardAppearance, nativeRadius: Float, allowEmpty: Boolean,
              protectNative: Boolean = false) {
        if (!style.active) {
            if (captured) clear(view)
            return
        }
        val current = view.background
        if (!captured || (current !== native && (owned == null || current !== owned))) {
            resetNative()
            owned = null
            native = current
            captured = true
            originalAlpha = current?.alpha ?: 255
            originalRadius = (current as? GradientDrawable)?.cornerRadius
            originalCorners = (current as? GradientDrawable)?.cornerRadii?.clone()
            last = null
        }
        val px = style.radiusPx(view.resources.displayMetrics.density, view.width, view.height)
        val radius = px ?: nativeRadius.coerceAtLeast(0f)
        val guard = keepBoardOpacity && protectNative && style.transparency > 0 &&
            (native is ColorDrawable || native is GradientDrawable)
        val nativeVisible = if (guard) owned is BoardFace && current === owned else owned == null && current === native
        if (style.backgroundMode == 0 && last == style && lastRadius == radius && nativeVisible &&
            (native == null || native?.alpha == appliedAlpha) &&
            (appliedRadius == null || (native as? GradientDrawable)?.cornerRadius == appliedRadius)) return
        if (style.backgroundMode != 0 && (native != null || allowEmpty)) {
            resetNative()
            if (owned != null && current === owned && ownedInset == insetPx &&
                last == style && lastRadius == radius) return
            val wrapper = owned as? InsetDrawable
            val fill = (wrapper?.drawable ?: owned) as? GradientDrawable
                ?: if (keepBoardOpacity) BoardFill() else GradientDrawable()
            fill.shape = GradientDrawable.RECTANGLE
            fill.cornerRadius = radius
            val start = style.start or 0xff000000.toInt()
            val end = style.end or 0xff000000.toInt()
            if (style.backgroundMode == 1) fill.setColor(start) else {
                fill.orientation = when (style.backgroundMode) {
                    2 -> GradientDrawable.Orientation.LEFT_RIGHT
                    3 -> GradientDrawable.Orientation.TOP_BOTTOM
                    else -> GradientDrawable.Orientation.TL_BR
                }
                fill.colors = intArrayOf(start, end)
            }
            val alpha = (255 * style.opacity).roundToInt()
            if (fill is BoardFill) fill.setOpacity(alpha) else fill.alpha = alpha
            val reuse = wrapper?.takeIf { ownedInset == insetPx }
            val background = if (insetPx > 0) reuse ?: InsetDrawable(fill, insetPx) else fill
            replace(view, background)
            owned = background
            ownedInset = insetPx
        } else {
            if (!guard) {
                if (owned != null && current === owned) replace(view, native)
                owned = null
                ownedInset = -1
            }
            native?.let { d ->
                d.mutate()
                if (d.alpha != appliedAlpha) originalAlpha = d.alpha
                val alpha = (originalAlpha * style.opacity).roundToInt()
                setOpacity(d, alpha)
                appliedAlpha = d.alpha
                if (guard && !nativeVisible) {
                    val face = BoardFace(d)
                    replace(view, face)
                    // View.setBackground detaches the previous drawable callback.
                    d.callback = face
                    owned = face
                    ownedInset = -1
                }
                (d as? GradientDrawable)?.takeIf { it.shape == GradientDrawable.RECTANGLE }?.let { bg ->
                    if (bg.cornerRadius != appliedRadius || bg.cornerRadii != null) {
                        originalRadius = bg.cornerRadius
                        originalCorners = bg.cornerRadii?.clone()
                    }
                    if (px != null) {
                        if (bg.cornerRadius != px || bg.cornerRadii != null) bg.cornerRadius = px
                        appliedRadius = px
                    } else if (appliedRadius != null) {
                        originalCorners?.let { bg.cornerRadii = it }
                            ?: originalRadius?.let { bg.cornerRadius = it }
                        appliedRadius = null
                    }
                }
            }
        }
        last = style
        lastRadius = radius
    }
}
