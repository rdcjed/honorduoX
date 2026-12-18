package io.github.odomu.honorduo.ui.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import io.github.odomu.honorduo.model.Prefs

/** The chosen themed Wi-Fi set, in its own 64 by 48 viewport. */
internal object ThemeWifiMark {
    private fun curve(x1: Float, y1: Float, cx: Float, cy: Float, x2: Float, y2: Float) =
        Path().apply { moveTo(x1, y1); quadTo(cx, cy, x2, y2) }

    private fun polygon(vararg points: Float) = Path().apply {
        moveTo(points[0], points[1])
        for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
    }

    private val outer = curve(7f, 20f, 32f, -1f, 57f, 20f)
    private val middle = curve(16f, 28f, 32f, 13f, 48f, 28f)
    private val inner = curve(24f, 34f, 32f, 26f, 40f, 34f)
    private val badgeOuter = curve(18f, 21f, 32f, 7f, 46f, 21f)
    private val badgeInner = curve(23f, 27f, 32f, 18f, 41f, 27f)
    private val orbitLeft = Path().apply { moveTo(9f, 34f); cubicTo(1f, 27f, 6f, 17f, 20f, 12f) }
    private val orbitRight = Path().apply { moveTo(44f, 35f); cubicTo(57f, 31f, 63f, 21f, 57f, 15f) }
    private val angularOuter = polygon(7f, 20f, 21f, 9f, 43f, 9f, 57f, 20f)
    private val angularMid = polygon(16f, 28f, 25f, 20f, 39f, 20f, 48f, 28f)
    private val angularInner = polygon(24f, 34f, 29f, 30f, 35f, 30f, 40f, 34f)
    private val diamond = polygon(32f, 36f, 36f, 40f, 32f, 44f, 28f, 40f).apply { close() }
    private val fan = Path().apply {
        moveTo(7f, 16f); quadTo(31f, -2f, 57f, 16f)
        quadTo(49f, 28f, 32f, 42f); quadTo(15f, 27f, 7f, 16f); close()
    }
    private val fanOuter = curve(14f, 17f, 32f, 6f, 50f, 17f)
    private val fanInner = curve(20f, 23f, 32f, 15f, 44f, 23f)
    private val rainbowDark = LinearGradient(8f, 0f, 56f, 0f,
        intArrayOf(0xffff9cb8.toInt(), 0xffd0aeff.toInt(), 0xff79e6fc.toInt()), null, Shader.TileMode.CLAMP)
    private val rainbowLight = LinearGradient(8f, 0f, 56f, 0f,
        intArrayOf(0xffac3769.toInt(), 0xff7046b2.toInt(), 0xff006e87.toInt()), null, Shader.TileMode.CLAMP)
    private val liquidDark = LinearGradient(8f, 0f, 56f, 0f,
        0xff1a6aa1.toInt(), 0xff4badb2.toInt(), Shader.TileMode.CLAMP)
    private val liquidLight = LinearGradient(8f, 0f, 56f, 0f,
        0xff388cbf.toInt(), 0xff4badb2.toInt(), Shader.TileMode.CLAMP)

    // Actual visible artwork bounds, including the widest stroke. Normalizing the
    // ink instead of the empty 64×48 viewport keeps badges and arcs equally tall.
    private val opticalBounds = arrayOf(
        RectF(3f, 5f, 61f, 42f), RectF(4f, 6f, 60f, 42f), RectF(9f, 1f, 55f, 47f),
        RectF(4f, 7f, 60f, 43f), RectF(4f, 7f, 60f, 44f), RectF(4f, 6f, 60f, 45f),
        RectF(4f, 7f, 60f, 44f), RectF(6f, 6f, 58f, 43f),
    )

    fun draw(
        c: Canvas, box: RectF, theme: Int, level: Int, foreground: Int, inactiveAlpha: Int,
        arcStroke: Int, originalColors: Boolean, paint: Paint,
    ) {
        val art = opticalBounds[theme.coerceIn(opticalBounds.indices)]
        // Keep round strokes and antialiasing inside the same physical icon slot.
        val fit = minOf((box.width() - 1f) / art.width(), (box.height() - 1f) / art.height())
        if (fit <= 0f) return
        val save = c.save()
        c.clipRect(box)
        c.translate(box.centerX() - art.centerX() * fit, box.centerY() - art.centerY() * fit)
        c.scale(fit, fit)
        val dark = Color.luminance(foreground or (0xff shl 24)) >= 0.46f
        val opacity = Color.alpha(foreground)
        val strength = level.coerceIn(0, 4)
        // Keep each theme's default proportions and the same optical slot.
        val strokeScale = 1f + (arcStroke.coerceIn(Prefs.MIN_ARC_STROKE, Prefs.MAX_ARC_STROKE) -
            Prefs.DEF_ARC_STROKE) * 0.05f
        val faint = opacity * inactiveAlpha.coerceIn(0, 255) / 255
        fun alpha(step: Int): Int = if (strength >= step) opacity else faint
        fun tone(onDark: Int, onLight: Int): Int =
            if (originalColors) (if (dark) onDark else onLight) else foreground
        fun stroke(
            path: Path, width: Float, ink: Int, a: Int, shader: Shader? = null, scale: Float = strokeScale,
        ) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = width * scale
            paint.color = ink
            paint.alpha = a
            paint.shader = shader
            c.drawPath(path, paint)
            paint.shader = null
        }
        fun dot(x: Float, y: Float, size: Float, color: Int, a: Int) {
            paint.style = Paint.Style.FILL
            paint.color = color
            paint.alpha = a
            c.drawCircle(x, y, size, paint)
        }
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        when (theme) {
            0 -> {
                val cyan = tone(0xff6be4ff.toInt(), 0xff007493.toInt())
                if (originalColors && strength >= 4) stroke(outer, 8f, cyan, opacity / 5, scale = 1f)
                stroke(outer, 4.2f, cyan, alpha(4))
                stroke(middle, 4.2f, tone(0xffb58dff.toInt(), 0xff7748bb.toInt()), alpha(2))
                dot(32f, 38f, 3.4f, tone(0xffe7d5ff.toInt(), 0xff55318e.toInt()), alpha(1))
            }
            // W03 takes the place of W10 in the personalized set.
            1 -> {
                val ink = tone(0xffe6efff.toInt(), 0xff162742.toInt())
                stroke(outer, 5.2f, ink, alpha(4))
                stroke(middle, 5.2f, ink, alpha(2))
                dot(32f, 38f, 3.5f, ink, alpha(1))
            }
            2 -> {
                val rim = tone(0xff998bff.toInt(), 0xff604db2.toInt())
                if (originalColors) dot(32f, 24f, 21f, rim, opacity / 5)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.1f
                paint.color = rim
                paint.alpha = alpha(1)
                c.drawCircle(32f, 24f, 21f, paint)
                val arc = tone(0xffdecaff.toInt(), 0xff5e428c.toInt())
                stroke(badgeOuter, 3.5f, arc, alpha(4))
                stroke(badgeInner, 3.5f, arc, alpha(2))
                dot(32f, 34f, 2.8f, tone(0xffffcbec.toInt(), 0xffa1447e.toInt()), alpha(1))
            }
            3 -> {
                val green = tone(0xff75e9ab.toInt(), 0xff117844.toInt())
                val orbit = tone(0xff64b7ed.toInt(), 0xff2f6e9e.toInt())
                stroke(outer, 3f, green, alpha(4)); stroke(middle, 3f, green, alpha(3))
                stroke(inner, 3f, green, alpha(2))
                stroke(orbitLeft, 1.7f, orbit, alpha(1) * 3 / 4); stroke(orbitRight, 1.7f, orbit, alpha(1) * 3 / 4)
                dot(9f, 34f, 2.1f, orbit, alpha(1)); dot(57f, 15f, 2.1f, orbit, alpha(1))
                dot(32f, 40f, 2.6f, green, alpha(1))
            }
            4 -> {
                val shader = if (!originalColors) null else if (dark) rainbowDark else rainbowLight
                stroke(outer, 4.2f, foreground, alpha(4), shader)
                stroke(middle, 3.8f, foreground, alpha(3), shader)
                stroke(inner, 3.6f, foreground, alpha(2), shader)
                dot(32f, 40f, 3.1f, tone(0xffffb2d5.toInt(), 0xffa33b68.toInt()), alpha(1))
            }
            5 -> {
                paint.strokeJoin = Paint.Join.BEVEL
                paint.strokeCap = Paint.Cap.SQUARE
                stroke(angularOuter, 3.6f, tone(0xffe5f4ff.toInt(), 0xff204d81.toInt()), alpha(4))
                stroke(angularMid, 3.5f, tone(0xff85befa.toInt(), 0xff316ba6.toInt()), alpha(3))
                stroke(angularInner, 3f, tone(0xff7d82fa.toInt(), 0xff5548b3.toInt()), alpha(2))
                paint.style = Paint.Style.FILL
                paint.color = tone(0xffadc8ff.toInt(), 0xff4764a3.toInt())
                paint.alpha = alpha(1)
                c.drawPath(diamond, paint)
            }
            6 -> {
                // Classic two round arcs and a dot, lighter than the W03 option.
                val ink = tone(0xffe6efff.toInt(), 0xff162742.toInt())
                stroke(outer, 3.4f, ink, alpha(4))
                stroke(middle, 3.4f, ink, alpha(2))
                dot(32f, 38f, 2.8f, ink, alpha(1))
            }
            else -> {
                if (originalColors && strength > 0) {
                    paint.style = Paint.Style.FILL
                    paint.alpha = opacity * strength / 5
                    paint.shader = if (dark) liquidDark else liquidLight
                    c.drawPath(fan, paint)
                    paint.shader = null
                }
                val ink = tone(0xffa7f8ff.toInt(), 0xff076a83.toInt())
                stroke(fan, 1.8f, ink, alpha(1))
                stroke(fanOuter, 2.4f, ink, alpha(4)); stroke(fanInner, 2.2f, ink, alpha(2))
                dot(32f, 33f, 2.9f, ink, alpha(1))
            }
        }
        paint.shader = null
        c.restoreToCount(save)
    }
}
