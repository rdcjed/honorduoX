package io.github.odomu.honorduo.hook.core

import android.content.res.ColorStateList
import android.graphics.BlendModeColorFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import io.github.odomu.honorduo.ui.render.WifiIconRenderer
import io.github.odomu.honorduo.ui.render.WifiOpticalBox

/** Keep the native slot, dimensions and state while allowing the Wi-Fi ink to change live. */
internal class StatusWifiDrawable(
    private val original: Drawable,
    private val level: Int,
    private val native: Drawable = original,
) : Drawable(), Drawable.Callback {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val recolor = Paint()
    private val box = RectF()
    private val reference = RectF()
    private var referenceValid = false
    private val nativeReference = RectF()
    private var nativeReferenceValid = false
    private val layerBounds = RectF()
    private var tint: ColorStateList? = null
    private var filter: ColorFilter? = null
    private var opacity = original.alpha
    private var preset: Int? = null

    init {
        original.callback = this
        if (native !== original) native.callback = this
    }

    override fun draw(canvas: Canvas) = drawWith(canvas, ModuleConfig.appearance())

    internal fun drawWith(canvas: Canvas, a: StatusAppearance) {
        val foreground = tint?.getColorForState(state, tint?.defaultColor ?: Color.WHITE)
            ?: (filter as? BlendModeColorFilter)?.color ?: Color.WHITE
        val fixed = if (a.enabled) StatusIconPalette.color(a.wifiIconColor, a, foreground) else null
        box.set(bounds)
        if (a.enabled && a.wifiIconStyle == Prefs.WIFI_STYLE_SYSTEM) {
            drawResourceAtScale(canvas, native, fixed, a.wifiScaleFactor())
            return
        }
        if (a.enabled && (a.wifiIconStyle != Prefs.WIFI_STYLE_ORIGINAL || a.wifiStyleSwitch)) {
            val scale = a.wifiScaleFactor()
            val themed = Prefs.usesWifiTheme(a.wifiIconStyle)
            val fourBands = a.wifiStyleSwitch && !themed
            if (bounds.isEmpty || opacity == 0) return
            WifiOpticalBox.fitReference(bounds, referenceFor(original), scale, box)
            val color = fixed ?: foreground
            val originalColors = themed && fixed == null && a.decor.on(Decor.WifiThemeColors)
            // Some SystemUI versions pass only a drawable color filter, not a tint list.
            ink.colorFilter = if (fixed == null && !originalColors && (!themed || tint == null)) filter else null
            val inkColor = (color and 0x00ffffff) or ((Color.alpha(color) * opacity / 255) shl 24)
            val saved = canvas.save()
            canvas.clipRect(box)
            WifiIconRenderer.draw(canvas, box, a.wifiIconStyle, fourBands, level,
                inkColor, 65, a.arcStroke, ink, originalColors)
            canvas.restoreToCount(saved)
        } else {
            drawResourceAtScale(canvas, original, fixed, if (a.enabled) a.wifiScaleFactor() else 1f)
        }
    }

    private fun referenceFor(source: Drawable): RectF {
        if (source === original) {
            if (!referenceValid) {
                WifiOpticalBox.measure(original, bounds, reference)
                referenceValid = true
            }
            return reference
        }
        if (!nativeReferenceValid) {
            WifiOpticalBox.measure(native, bounds, nativeReference)
            nativeReferenceValid = true
        }
        return nativeReference
    }

    private fun drawResourceAtScale(canvas: Canvas, source: Drawable, fixed: Int?, requested: Float) {
        if (bounds.isEmpty || opacity == 0) return
        if (requested == 1f) {
            drawResource(canvas, source, fixed)
            return
        }
        val zoom = WifiOpticalBox.fitReference(bounds, referenceFor(source), requested, box)
        val restore = canvas.save()
        canvas.clipRect(bounds)
        canvas.scale(zoom, zoom, box.centerX(), box.centerY())
        drawResource(canvas, source, fixed)
        canvas.restoreToCount(restore)
    }

    private fun drawResource(canvas: Canvas, source: Drawable, fixed: Int?) {
        if (fixed == null) {
            source.draw(canvas)
            return
        }
        if (fixed != preset) {
            recolor.colorFilter = PorterDuffColorFilter(fixed, PorterDuff.Mode.SRC_IN)
            preset = fixed
        }
        layerBounds.set(bounds)
        val save = canvas.saveLayer(layerBounds, recolor)
        source.draw(canvas)
        canvas.restoreToCount(save)
    }

    override fun onBoundsChange(bounds: Rect) {
        referenceValid = false
        nativeReferenceValid = false
        original.bounds = bounds
        if (native !== original) native.bounds = bounds
    }
    override fun getIntrinsicWidth(): Int = original.intrinsicWidth
    override fun getIntrinsicHeight(): Int = original.intrinsicHeight
    override fun getAlpha(): Int = opacity
    override fun setAlpha(alpha: Int) {
        opacity = alpha
        original.alpha = alpha
        if (native !== original) native.alpha = alpha
        invalidateSelf()
    }
    override fun setColorFilter(colorFilter: ColorFilter?) {
        filter = colorFilter
        original.colorFilter = colorFilter
        if (native !== original) native.colorFilter = colorFilter
        invalidateSelf()
    }
    override fun setTintList(tint: ColorStateList?) {
        this.tint = tint
        original.setTintList(tint)
        if (native !== original) native.setTintList(tint)
        invalidateSelf()
    }
    override fun setTintMode(tintMode: PorterDuff.Mode?) {
        original.setTintMode(tintMode)
        if (native !== original) native.setTintMode(tintMode)
    }
    override fun isStateful(): Boolean = original.isStateful || native.isStateful || tint?.isStateful == true
    override fun onStateChange(state: IntArray): Boolean {
        val custom = original.setState(state)
        val system = native !== original && native.setState(state)
        return custom || system || tint?.isStateful == true
    }
    override fun onLevelChange(level: Int): Boolean {
        val custom = original.setLevel(level)
        val system = native !== original && native.setLevel(level)
        return custom || system
    }
    @Deprecated("Required by Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    override fun invalidateDrawable(who: Drawable) = invalidateSelf()
    override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) = scheduleSelf(what, `when`)
    override fun unscheduleDrawable(who: Drawable, what: Runnable) = unscheduleSelf(what)
}
