package io.github.odomu.honorduo.hook.core

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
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
) : DrawableWrapper(icon) {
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
        val preset = if (deviceIcon) appearance.bluetoothDeviceIconColor else appearance.bluetoothIconColor
        val foreground = tint?.let { it.getColorForState(state, it.defaultColor) } ?: Color.WHITE
        val color = if (appearance.enabled) StatusIconPalette.color(preset, appearance, foreground) else null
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
