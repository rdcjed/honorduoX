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
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.StatusIconPalette

/** Recolor the host's icon while leaving its bounds, alpha and state under system control. */
internal class StatusBluetoothDrawable(
    icon: Drawable,
    private val deviceIcon: Boolean,
    private val connected: Boolean,
    private val combined: Boolean = false,
) : DrawableWrapper(icon) {
    companion object {
        // Match complete MagicOS icon resources, never a battery fill layer or the stylus.
        private val combinedIcon = Regex(
            """(?:ic_hnstatusbar_(?:earphone|earservices|loudspeaker|bluetooth)_battery|stat_sys_data_bluetooth_(?:un)?register_battery)\d+""")

        internal fun hasDeviceAndBattery(entry: String) = combinedIcon.matches(entry)
    }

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

    override fun draw(canvas: Canvas) = drawWith(canvas, ModuleConfig.appearance())

    internal fun drawWith(canvas: Canvas, appearance: StatusAppearance) {
        val preset = StatusIconPalette.bluetoothPreset(appearance, deviceIcon, connected)
        val foreground = tint?.let { it.getColorForState(state, it.defaultColor) } ?: Color.WHITE
        val color = if (appearance.enabled) StatusIconPalette.color(preset, appearance, foreground) else null
        val scale = appearance.decor[if (deviceIcon) Decor.BtDeviceSize else Decor.BtSize] / 100f
        val shape = if (deviceIcon) appearance.decor[Decor.BtDeviceShape] else appearance.decor[Decor.BtShape]
        if (shape != 0 && (!deviceIcon || combined)) {
            val symbol = mark ?: BluetoothMark().also { mark = it }
            symbol.paint.color = color ?: foreground
            symbol.paint.alpha = symbol.paint.alpha * alpha / 255
            symbol.paint.colorFilter = if (color == null) filter else null
            if (deviceIcon) {
                drawDevice(canvas, symbol, shape, scale, color)
            } else {
                symbol.draw(canvas, bounds.exactCenterX(), bounds.exactCenterY(),
                    minOf(bounds.width(), bounds.height()) * scale, shape, connected)
            }
            return
        }
        if (scale == 1f) return drawOriginal(canvas, color)
        val checkpoint = canvas.save()
        canvas.scale(scale, scale, bounds.exactCenterX(), bounds.exactCenterY())
        drawOriginal(canvas, color)
        canvas.restoreToCount(checkpoint)
    }

    private fun drawDevice(canvas: Canvas, symbol: BluetoothMark, shape: Int, scale: Float, color: Int?) {
        // The original layer-list includes both the device and a right-aligned
        // battery (34 units in a 60-unit-high viewport). Keep its actual fill.
        val h = bounds.height().toFloat()
        val split = bounds.right - h * (34f / 60f)
        val available = split - bounds.left
        val save = canvas.save()
        canvas.scale(scale, scale, bounds.exactCenterX(), bounds.exactCenterY())
        if (available > 0f && h > 0f) {
            val clip = canvas.save()
            canvas.clipRect(split, bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
            drawOriginal(canvas, color)
            canvas.restoreToCount(clip)
            symbol.drawDevice(canvas, bounds.left + available / 2f, bounds.exactCenterY(),
                minOf(available, h * 0.86f), shape)
        } else drawOriginal(canvas, color)
        canvas.restoreToCount(save)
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
