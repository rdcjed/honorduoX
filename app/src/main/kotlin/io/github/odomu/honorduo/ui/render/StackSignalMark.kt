package io.github.odomu.honorduo.ui.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import io.github.odomu.honorduo.model.Prefs
import kotlin.math.min

/** Shared by the stack picker, the live preview and SystemUI, on their respective UI threads. */
internal object StackSignalMark {
    private const val W = 104f
    private const val H = 48f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val pulse4 = floatArrayOf(16f, 32f, 46f, 25f)
    private val pulse5 = floatArrayOf(15f, 31f, 46f, 25f, 37f)
    private val stars4 = floatArrayOf(.25f, .36f, .55f, 1f)
    private val stars5 = floatArrayOf(.24f, .34f, .47f, .65f, 1f)

    private class Palette(val from: Int, val to: Int, val nightFrom: Int, val nightTo: Int) {
        private fun gradient(start: Int, end: Int) = LinearGradient(
            0f, 40f, W, 4f, start or Color.BLACK, end or Color.BLACK, Shader.TileMode.CLAMP,
        )
        val light by lazy { gradient(from, to) }
        val dark by lazy { gradient(nightFrom, nightTo) }
    }

    private val colors = mapOf(
        Prefs.STACK_STYLE_MINT to Palette(0x007E91, 0x10B98B, 0x46CCFF, 0x4BF0AE),
        Prefs.STACK_STYLE_SLANT to Palette(0x493BD3, 0x9782FA, 0xA4A1FF, 0xE3B4FF),
        Prefs.STACK_STYLE_PEAK to Palette(0x202D45, 0x202D45, 0xF1F5FF, 0xF1F5FF),
        Prefs.STACK_STYLE_PIXEL to Palette(0x1266C4, 0x27A9E9, 0x65B5FF, 0x76EFEF),
        Prefs.STACK_STYLE_STARS to Palette(0xBE266F, 0xF47767, 0xFF74B6, 0xFFB395),
        Prefs.STACK_STYLE_ENERGY to Palette(0x057C65, 0x3CAF60, 0x40EBAD, 0xB2E765),
        Prefs.STACK_STYLE_PULSE to Palette(0x6547C1, 0xDB4EB1, 0x8FBCFF, 0xFB91DB),
        Prefs.STACK_STYLE_DIAMOND to Palette(0x2356BA, 0x02B4B0, 0x6C97FF, 0x5AF1DF),
    )

    fun draw(
        canvas: Canvas, style: Int, left: Float, top: Float, width: Float, height: Float,
        columns: Int, lit: Int, foreground: Int, inactive: Int, gapRatio: Float, horizontalScale: Float,
    ) {
        if (width <= 0f || height <= 0f || columns !in 4..5) return
        val palette = colors[style] ?: return
        val gradient = if (GlyphInk.isDarkBackground(foreground)) palette.dark else palette.light
        val checkpoint = canvas.save()
        canvas.translate(left, top)
        canvas.scale(width / W, height / H)
        // Only the gaps between segments consume width. Both outer edges line up
        // with the original signal bars regardless of column count or spacing.
        val gap = W / columns * gapRatio.coerceIn(0.06f, 0.76f)
        val pitch = (W + gap) / columns
        val bar = pitch - gap
        if (style == Prefs.STACK_STYLE_STARS) {
            // Share the row by diameter, not by cell. The largest dot can now fill the
            // entire row at normal spacing. Narrow layouts shrink all dots together.
            val weights = if (columns == 5) stars5 else stars4
            val total = weights.sum()
            val ratio = width * horizontalScale * H / (height * W)
            val diameter = min(H / ratio, (W - gap * .5f * (columns - 1)) / total)
            val space = (W - diameter * total) / (columns - 1)
            var x = 0f
            for (i in 0 until columns) {
                val d = diameter * weights[i]
                val ry = d * ratio / 2
                paint.shader = if (i < lit) gradient else null
                paint.color = if (i < lit) foreground else inactive
                canvas.drawOval(x, H / 2 - ry, x + d, H / 2 + ry, paint)
                x += d + space
            }
            paint.shader = null
            canvas.restoreToCount(checkpoint)
            return
        }
        if (style == Prefs.STACK_STYLE_ENERGY) {
            // Leave each socket transparent, so it matches the actual status bar background.
            val step = 96f / columns
            path.rewind()
            path.addRoundRect(0f, 0f, W, H, 15f, 15f, Path.Direction.CW)
            for (i in 0 until columns) {
                val start = 5f + i * step
                val radius = if (i == 0 || i == columns - 1) 7f else 3f
                val end = min(W - 4f, start + step - gap * .4f)
                path.addRoundRect(start, 5f, end, H - 5f, radius, radius, Path.Direction.CCW)
                if (i < lit) {
                    paint.shader = gradient
                    paint.color = foreground
                    canvas.drawRoundRect(start, 5f, end, H - 5f, radius, radius, paint)
                }
            }
            paint.shader = null
            paint.color = inactive
            canvas.drawPath(path, paint)
            canvas.restoreToCount(checkpoint)
            return
        }
        for (i in 0 until columns) {
            val active = i < lit
            paint.shader = if (active) gradient else null
            paint.color = if (active) foreground else inactive
            val t = i.toFloat() / (columns - 1)
            val h = 14f + (H - 14f) * t
            val x = pitch * i
            when (style) {
                Prefs.STACK_STYLE_MINT ->
                    canvas.drawRoundRect(x, H - h, x + bar, H, bar / 2, bar / 2, paint)
                Prefs.STACK_STYLE_SLANT -> {
                    val base = (W - H * .4f) / W
                    val start = x * base
                    val end = (x + bar) * base
                    path.rewind()
                    path.moveTo(start, H)
                    path.lineTo(start + h * .4f, H - h)
                    path.lineTo(end + h * .4f, H - h)
                    path.lineTo(end, H)
                    path.close()
                    canvas.drawPath(path, paint)
                }
                Prefs.STACK_STYLE_PEAK -> {
                    val split = gap * .18f
                    val start = i * (W + split) / columns
                    val end = (i + 1) * (W + split) / columns - split
                    path.rewind()
                    path.moveTo(start, H)
                    path.lineTo(start, H - start * H / W)
                    path.lineTo(end, H - end * H / W)
                    path.lineTo(end, H)
                    path.close()
                    canvas.drawPath(path, paint)
                }
                Prefs.STACK_STYLE_PIXEL -> {
                    val step = (H + 2f) / columns
                    for (j in 0..i) {
                        val bottom = H - j * step
                        canvas.drawRoundRect(x, bottom - step + 2f, x + bar, bottom, 1.5f, 1.5f, paint)
                    }
                }
                Prefs.STACK_STYLE_PULSE -> {
                    val half = (if (columns == 5) pulse5 else pulse4)[i] * H / 92f
                    canvas.drawRoundRect(x, H / 2 - half, x + bar, H / 2 + half, bar / 2, bar / 2, paint)
                }
                Prefs.STACK_STYLE_DIAMOND -> {
                    val half = 10f + 14f * t
                    val radius = (W - (columns - 1) * .33f * gap) / (2 * columns)
                    val center = radius + t * (W - 2 * radius)
                    val cy = H / 2
                    path.rewind()
                    path.moveTo(center, cy - half)
                    path.lineTo(center + radius, cy)
                    path.lineTo(center, cy + half)
                    path.lineTo(center - radius, cy)
                    path.close()
                    canvas.drawPath(path, paint)
                }
            }
        }
        paint.shader = null
        canvas.restoreToCount(checkpoint)
    }
}
