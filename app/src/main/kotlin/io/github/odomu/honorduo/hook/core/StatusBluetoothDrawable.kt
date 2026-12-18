package io.github.odomu.honorduo.hook.core

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.ui.render.BluetoothMark
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.ui.render.StatusIconPalette

/** Recolor the host's icon while leaving its bounds, alpha and state under system control. */
internal class StatusBluetoothDrawable(
    icon: Drawable,
    private val deviceIcon: Boolean,
    private val connected: Boolean,
) : DrawableWrapper(icon) {
    private var mark: BluetoothMark? = null
    private var filter: ColorFilter? = null

    override fun setColorFilter(colorFilter: ColorFilter?) {
        filter = colorFilter
        super.setColorFilter(colorFilter)
        invalidateSelf()
    }

    private var tint: ColorStateList? = null
    private var appliedColor: Int? = null
    private val recolor = Paint()
    private val box = RectF()

    override fun setTintList(tint: ColorStateList?) {
        this.tint = tint
        super.setTintList(tint)
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val appearance = ModuleConfig.appearance()
        val preset = StatusIconPalette.bluetoothPreset(appearance, deviceIcon, connected)
        val foreground = tint?.let { it.getColorForState(state, it.defaultColor) } ?: Color.WHITE
        val color = if (appearance.enabled) StatusIconPalette.color(preset, appearance, foreground) else null
        val scale = appearance.decor[if (deviceIcon) Decor.BtDeviceSize else Decor.BtSize] / 100f
        val shape = appearance.decor[Decor.BtShape]
        if (!deviceIcon && shape != 0) {
            val symbol = mark ?: BluetoothMark().also { mark = it }
            symbol.paint.color = color ?: foreground
            symbol.paint.alpha = symbol.paint.alpha * alpha / 255
            symbol.paint.colorFilter = if (color == null) filter else null
            symbol.draw(canvas, bounds.exactCenterX(), bounds.exactCenterY(),
                minOf(bounds.width(), bounds.height()) * scale, shape, connected)
            return
        }
        if (scale == 1f) return drawOriginal(canvas, color)
        val checkpoint = canvas.save()
        canvas.scale(scale, scale, bounds.exactCenterX(), bounds.exactCenterY())
        drawOriginal(canvas, color)
        canvas.restoreToCount(checkpoint)
    }

    private fun drawOriginal(canvas: Canvas, color: Int?) {
        if (color == null) {
            super.draw(canvas)
            return
        }
        if (color != appliedColor) {
            recolor.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            appliedColor = color
        }
        box.set(bounds)
        val save = canvas.saveLayer(box, recolor)
        super.draw(canvas)
        canvas.restoreToCount(save)
    }
}
