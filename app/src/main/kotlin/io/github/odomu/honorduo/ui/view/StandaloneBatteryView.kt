package io.github.odomu.honorduo.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import androidx.core.graphics.withSave
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.render.BatteryIconShape
import io.github.odomu.honorduo.ui.render.GlyphInk
import io.github.odomu.honorduo.ui.render.StatusIconPalette

/** An upright level display drawn from the existing battery reading. */
internal class StandaloneBatteryView(context: Context) : View(context) {
    var vertical = true
    var iconShape = 0
    var followSystemColors = false
    var level = -1
    var charging = false
    var powerSave = false
    var low = false
    var greenAbove20 = false
    var iconColor = Prefs.ICON_COLOR_SYSTEM
    var chargeTint: Int? = null
    var showNumber = true
    var foreground = Color.BLACK

    val batteryInkRight: Float
        get() = when {
            iconShape == BatteryIconShape.RING -> width * (HORIZONTAL_HEIGHT_DP - 0.65f) / HORIZONTAL_HEIGHT_DP
            vertical -> width * (VERTICAL_WIDTH_DP - BODY_INSET) / VERTICAL_WIDTH_DP
            else -> width * (HORIZONTAL_WIDTH_DP - TIP_INSET) / HORIZONTAL_WIDTH_DP
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val body = RectF()
    private val track = Path()
    private val bolt = Path()
    private val textInk = Rect()

    override fun onDraw(canvas: Canvas) {
        if (level !in 0..100 || width <= 0 || height <= 0) return
        val designW = BatteryIconShape.width(vertical, iconShape).toFloat()
        val designH = BatteryIconShape.height(vertical).toFloat()
        val scaleX = width / designW
        val scaleY = height / designH
        val current = chargeTint ?: StatusIconPalette.batteryColor(iconColor, level, low, powerSave) ?: when {
            charging -> Prefs.COLOR_BATTERY_CHARGING
            powerSave -> 0xFFD59A28.toInt()
            low -> Prefs.DEF_COLOR_LOW_ON_LIGHT
            greenAbove20 && level > Prefs.BATTERY_GREEN_THRESHOLD -> Prefs.COLOR_BATTERY_CHARGING
            else -> foreground
        }
        val specialState = chargeTint != null || charging || low || powerSave
        val themeInk = !followSystemColors && !specialState && BatteryIconShape.themeColor(iconShape) != null
        val fill = BatteryIconShape.fillColor(iconShape, current, followSystemColors, specialState)
        val fraction = level / 100f
        canvas.withSave {
            scale(scaleX, scaleY)
            paint.color = if (themeInk) fill else foreground
            BatteryIconShape.setBody(body, vertical, iconShape)
            BatteryIconShape.drawTerminal(this, paint, vertical, iconShape)
            if (iconShape == BatteryIconShape.RING) {
                BatteryIconShape.drawRing(this, body, paint, fill, fraction)
                drawMark(this, foreground)
                return@withSave
            }
            BatteryIconShape.trace(track, body, iconShape)
            paint.color = GlyphInk.withAlpha(fill, 68)
            if (iconShape == 0) drawRoundRect(body, 3f, 3f, paint) else drawPath(track, paint)
            val fillTop = body.bottom - body.height() * if (vertical) fraction else 1f
            val fillRight = body.left + body.width() * if (vertical) 1f else fraction
            withSave {
                clipPath(track)
                BatteryIconShape.drawCapacity(this, body, paint, iconShape, vertical, fillTop, fillRight,
                    fill, themeInk)
                drawMark(this, foreground)
                withSave {
                    clipRect(body.left, fillTop, fillRight, body.bottom)
                    val contrast = if (Color.luminance(fill) > 0.42f) Color.BLACK else Color.WHITE
                    drawMark(this, contrast)
                }
            }
            BatteryIconShape.drawDetail(this, body, track, paint, iconShape, fill)
        }
    }

    private fun drawMark(canvas: Canvas, color: Int) {
        paint.color = color
        if (showNumber) {
            val digits = level.toString()
            paint.textSize = when {
                iconShape == BatteryIconShape.RING -> if (level >= 100) 6.2f else 7.4f
                vertical -> 7.3f
                else -> 9.2f
            }
            paint.getTextBounds(digits, 0, digits.length, textInk)
            val y = body.centerY() - if (charging && vertical) 3f else 0f
            canvas.drawText(digits, body.centerX(), y - (textInk.top + textInk.bottom) / 2f, paint)
        }
        if (!charging || (showNumber && !vertical)) return
        val x = body.centerX()
        val y = body.centerY() + if (showNumber) 5f else 0f
        bolt.reset()
        bolt.moveTo(x + 1.1f, y - 3.8f)
        bolt.lineTo(x - 2.7f, y + 0.6f)
        bolt.lineTo(x - 0.4f, y + 0.6f)
        bolt.lineTo(x - 1.1f, y + 3.8f)
        bolt.lineTo(x + 2.7f, y - 0.6f)
        bolt.lineTo(x + 0.4f, y - 0.6f)
        bolt.close()
        canvas.drawPath(bolt, paint)
    }

    companion object {
        private const val BODY_INSET = 0.75f
        private const val TIP_INSET = 0.3f
        const val VERTICAL_WIDTH_DP = BatteryIconShape.VERTICAL_WIDTH
        const val VERTICAL_HEIGHT_DP = BatteryIconShape.VERTICAL_HEIGHT
        const val HORIZONTAL_WIDTH_DP = BatteryIconShape.HORIZONTAL_WIDTH
        const val HORIZONTAL_HEIGHT_DP = BatteryIconShape.HORIZONTAL_HEIGHT
    }
}
