package io.github.odomu.honorduo.ui.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.withSave

/** Shared geometry for the selectable tiles, the battery preview and the live standalone icon. */
internal object BatteryIconShape {
    const val HORIZONTAL_WIDTH = 30
    const val HORIZONTAL_HEIGHT = 17
    const val VERTICAL_WIDTH = 15
    const val VERTICAL_HEIGHT = 26
    const val NEON = 5
    const val PIXEL = 6
    const val MECH = 7
    const val FROST = 8
    const val CELL = 9
    const val STRIPES = 10
    const val RING = 11
    const val DOUBLE_FRAME = 12
    const val SYSTEM_DEFAULT = 13

    fun vertical(style: Int, preferred: Boolean) =
        style == CELL || (style != RING && style != SYSTEM_DEFAULT && preferred)
    fun width(vertical: Boolean, style: Int) = when {
        style == RING -> HORIZONTAL_HEIGHT
        vertical -> VERTICAL_WIDTH
        else -> HORIZONTAL_WIDTH
    }
    fun height(vertical: Boolean) = if (vertical) VERTICAL_HEIGHT else HORIZONTAL_HEIGHT

    fun themeColor(style: Int): Int? = when (style) {
        NEON -> 0xff53efba.toInt()
        PIXEL -> 0xff83dd51.toInt()
        MECH -> 0xff66b8ff.toInt()
        FROST -> 0xfff298c6.toInt()
        CELL -> 0xff6ae2f3.toInt()
        STRIPES -> 0xfff7b84e.toInt()
        RING -> 0xff9faffd.toInt()
        DOUBLE_FRAME -> 0xfff38fc9.toInt()
        else -> null
    }

    fun fillColor(style: Int, current: Int, followSystem: Boolean, specialState: Boolean): Int =
        if (followSystem || specialState) current else themeColor(style) ?: current

    fun setBody(body: RectF, vertical: Boolean, style: Int = 0) {
        when {
            style == RING -> body.set(0.65f, 0.65f, HORIZONTAL_HEIGHT - 0.65f, HORIZONTAL_HEIGHT - 0.65f)
            vertical -> body.set(0.75f, 3f, VERTICAL_WIDTH - 0.75f, VERTICAL_HEIGHT - 0.75f)
            else -> body.set(0.75f, 0.75f, HORIZONTAL_WIDTH - 3f, HORIZONTAL_HEIGHT - 0.75f)
        }
    }

    fun drawTerminal(canvas: Canvas, paint: Paint, vertical: Boolean, style: Int = 0) {
        if (style == RING) return
        if (vertical) {
            val x = VERTICAL_WIDTH / 2f
            val w = if (style == CELL) 3.5f else 2.6f
            canvas.drawRoundRect(x - w, 0.4f, x + w, 2.1f, 0.8f, 0.8f, paint)
        } else {
            val y = HORIZONTAL_HEIGHT / 2f
            canvas.drawRoundRect(HORIZONTAL_WIDTH - 2.3f, y - 2.5f,
                HORIZONTAL_WIDTH - 0.3f, y + 2.5f, 1f, 1f, paint)
        }
    }

    fun trace(path: Path, body: RectF, style: Int) {
        path.rewind()
        val l = body.left
        val t = body.top
        val r = body.right
        val b = body.bottom
        val short = minOf(body.width(), body.height())
        when (style) {
            1 -> path.addRect(body, Path.Direction.CW)
            2, NEON -> path.addRoundRect(body, short / 2f, short / 2f, Path.Direction.CW)
            3, MECH -> {
                val d = short * if (style == MECH) 0.29f else 0.24f
                val e = if (style == MECH) d * 0.50f else d
                path.moveTo(l + d, t)
                path.lineTo(r - e, t)
                path.lineTo(r, t + e)
                path.lineTo(r, b - d)
                path.lineTo(r - d, b)
                path.lineTo(l + e, b)
                path.lineTo(l, b - e)
                path.lineTo(l, t + d)
                path.close()
            }
            4, PIXEL -> {
                val d = short * if (style == PIXEL) 0.15f else 0.20f
                path.moveTo(l + d, t)
                path.lineTo(r - d, t)
                path.lineTo(r - d, t + d)
                path.lineTo(r, t + d)
                path.lineTo(r, b - d)
                path.lineTo(r - d, b - d)
                path.lineTo(r - d, b)
                path.lineTo(l + d, b)
                path.lineTo(l + d, b - d)
                path.lineTo(l, b - d)
                path.lineTo(l, t + d)
                path.lineTo(l + d, t + d)
                path.close()
            }
            FROST -> path.addRoundRect(body, 4.6f, 4.6f, Path.Direction.CW)
            CELL -> path.addRoundRect(body, 2.15f, 2.15f, Path.Direction.CW)
            STRIPES -> path.addRoundRect(body, 1.1f, 1.1f, Path.Direction.CW)
            RING -> path.addOval(body, Path.Direction.CW)
            DOUBLE_FRAME -> path.addRoundRect(body, 2.4f, 2.4f, Path.Direction.CW)
            else -> path.addRoundRect(body, 3f, 3f, Path.Direction.CW)
        }
    }

    fun drawRing(canvas: Canvas, body: RectF, paint: Paint, fill: Int, fraction: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.7f
        paint.color = GlyphInk.withAlpha(fill, 68)
        val d = 1.25f
        val l = body.left + d
        val t = body.top + d
        val r = body.right - d
        val b = body.bottom - d
        canvas.drawOval(l, t, r, b, paint)
        if (fraction > 0f) {
            paint.color = fill
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawArc(l, t, r, b, -90f, 360f * fraction, false, paint)
        }
        paint.strokeCap = Paint.Cap.BUTT
        paint.style = Paint.Style.FILL
    }

    fun drawCapacity(canvas: Canvas, body: RectF, paint: Paint, style: Int, vertical: Boolean,
                     fillTop: Float, fillRight: Float, color: Int, themeInk: Boolean) {
        if (fillRight <= body.left || fillTop >= body.bottom) return
        paint.color = color
        canvas.drawRect(body.left, fillTop, fillRight, body.bottom, paint)
        if (style !in NEON..DOUBLE_FRAME) return
        val contrast = if (Color.luminance(color) > 0.42f) Color.BLACK else Color.WHITE
        canvas.withSave {
            clipRect(body.left, fillTop, fillRight, body.bottom)
            when (style) {
                PIXEL, CELL -> {
                    paint.color = GlyphInk.withAlpha(contrast, if (style == PIXEL) 99 else 63)
                    val gaps = if (style == PIXEL) 5 else 4
                    for (i in 1 until gaps) {
                        if (vertical) {
                            val y = body.top + body.height() * i / gaps
                            drawRect(body.left, y - 0.46f, body.right, y + 0.46f, paint)
                        } else {
                            val x = body.left + body.width() * i / gaps
                            drawRect(x - 0.46f, body.top, x + 0.46f, body.bottom, paint)
                        }
                    }
                }
                FROST -> {
                    paint.color = if (themeInk) 0xffb5a4f5.toInt() else GlyphInk.withAlpha(contrast, 48)
                    val split = body.top + body.height() * 0.41f
                    drawRect(body.left, body.top, body.right, split, paint)
                }
                STRIPES -> {
                    paint.color = GlyphInk.withAlpha(contrast, 100)
                    paint.strokeWidth = 0.72f
                    val step = body.width() / 6f
                    for (i in -2..7) {
                        val x = body.left + i * step
                        drawLine(x, body.bottom, x + body.height() * 0.55f, body.top, paint)
                    }
                }
                else -> Unit
            }
        }
    }

    fun drawDetail(canvas: Canvas, body: RectF, path: Path, paint: Paint, style: Int, color: Int) {
        if (style != NEON && style != MECH && style != DOUBLE_FRAME) return
        paint.color = GlyphInk.withAlpha(color, 220)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (style == NEON) 0.92f else 0.62f
        canvas.drawPath(path, paint)
        if (style == DOUBLE_FRAME || style == NEON) {
            val d = if (style == DOUBLE_FRAME) 2.1f else 1.32f
            val radius = if (style == NEON) minOf(body.width(), body.height()) / 2f - d else 1.45f
            canvas.drawRoundRect(body.left + d, body.top + d, body.right - d, body.bottom - d,
                radius, radius, paint)
        }
        paint.style = Paint.Style.FILL
    }

    /** Uses the same terminal, outline and decorative fill as the live icon, with a sample level. */
    class Preview {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val body = RectF()

        fun draw(canvas: Canvas, width: Float, height: Float, vertical: Boolean, style: Int,
                 color: Int, followSystem: Boolean = true) {
            val upright = BatteryIconShape.vertical(style, vertical)
            val w = BatteryIconShape.width(upright, style)
            val h = BatteryIconShape.height(upright)
            val fit = minOf(width / w, height / h)
            if (fit <= 0f) return
            setBody(body, upright, style)
            trace(path, body, style)
            val fill = fillColor(style, color, followSystem, false)
            canvas.withSave {
                translate((width - w * fit) / 2f, (height - h * fit) / 2f)
                scale(fit, fit)
                paint.color = if (followSystem) color else fill
                drawTerminal(this, paint, upright, style)
                if (style == RING) {
                    drawRing(this, body, paint, fill, 0.72f)
                } else {
                    paint.color = GlyphInk.withAlpha(fill, 68)
                    drawPath(path, paint)
                    withSave {
                        clipPath(path)
                        val top = if (upright) body.bottom - body.height() * 0.72f else body.top
                        val right = if (upright) body.right else body.left + body.width() * 0.72f
                        drawCapacity(this, body, paint, style, upright, top, right, fill, !followSystem)
                    }
                    drawDetail(this, body, path, paint, style, fill)
                }
            }
        }
    }
}
