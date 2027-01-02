package io.github.odomu.honorduo.ui.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import io.github.odomu.honorduo.model.BadgePattern
import kotlin.math.cos
import kotlin.math.sin

/** Shared by the launcher and the settings samples. Coordinates use a 20-unit badge height. */
internal class BadgeMark {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.2f
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        textSize = 11.5f
    }
    private val baseline = -(text.ascent() + text.descent()) / 2f
    private val labels = Array(101) { if (it == 100) "99+" else it.toString() }
    private val shapes = arrayOfNulls<Path>(BadgePattern.entries.size * 3)
    private val gradients = arrayOfNulls<LinearGradient>(3)

    // Fit the complete silhouette (including stroke and scallops) inside the native badge.
    fun draw(canvas: Canvas, centerX: Float, centerY: Float, width: Float, height: Float, pattern: BadgePattern,
             count: Int, dark: Boolean) {
        if (count <= 0 || width <= 0f || height <= 0f || !width.isFinite() || !height.isFinite()) return
        val label = labels[count.coerceAtMost(100)]
        val slot = label.length - 1
        val half = 10f + 4f * slot
        val index = pattern.ordinal * 3 + slot
        val path = shapes[index] ?: shape(pattern, half).also { shapes[index] = it }
        val wave = if (pattern == BadgePattern.Candy) 1.09f else 1f
        val sx = width / (2f * half * wave + ink.strokeWidth)
        val sy = height / (20f * wave + ink.strokeWidth)
        val save = canvas.save()
        try {
            canvas.translate(centerX, centerY)
            canvas.scale(sx, sy)
            ink.style = Paint.Style.FILL
            ink.color = when (pattern) {
                BadgePattern.Rounded -> 0xffff5265.toInt()
                BadgePattern.Glass -> if (dark) 0xe6546986.toInt() else 0xe6e2eaff.toInt()
                BadgePattern.Gradient -> Color.WHITE
                BadgePattern.Crystal -> 0xff6242eb.toInt()
                BadgePattern.Candy -> 0xffff8c17.toInt()
                BadgePattern.Pixel -> 0xffffdf58.toInt()
            }
            ink.shader = if (pattern == BadgePattern.Gradient) {
                gradients[slot] ?: LinearGradient(-half, 0f, half, 0f, 0xffff5082.toInt(),
                    0xff8860ff.toInt(), Shader.TileMode.CLAMP).also { gradients[slot] = it }
            } else null
            canvas.drawPath(path, ink)
            ink.shader = null
            ink.style = Paint.Style.STROKE
            ink.color = when {
                !dark -> 0xeeffffff.toInt()
                pattern == BadgePattern.Glass -> 0x99d9e9ff.toInt()
                else -> 0xdd142037.toInt()
            }
            canvas.drawPath(path, ink)
            text.color = when {
                pattern == BadgePattern.Glass && !dark -> 0xff192e54.toInt()
                pattern == BadgePattern.Candy || pattern == BadgePattern.Pixel -> 0xff261c10.toInt()
                else -> Color.WHITE
            }
            // Keep digits undistorted even when the launcher supplies a narrower pill.
            val fontScale = minOf(height / 21.2f, width * .79f / text.measureText(label))
            canvas.scale(fontScale / sx, fontScale / sy)
            canvas.drawText(label, 0f, baseline, text)
        } finally {
            canvas.restoreToCount(save)
        }
    }

    private fun shape(pattern: BadgePattern, w: Float) = Path().apply {
        when (pattern) {
            BadgePattern.Rounded, BadgePattern.Glass, BadgePattern.Gradient -> {
                val radius = when (pattern) {
                    BadgePattern.Rounded -> 4f
                    BadgePattern.Glass -> 8f
                    else -> 10f
                }
                addRoundRect(-w, -10f, w, 10f, radius, radius, Path.Direction.CW)
            }
            BadgePattern.Crystal -> {
                moveTo(-w + 6f, -10f)
                lineTo(w - 6f, -10f)
                lineTo(w, 0f)
                lineTo(w - 6f, 10f)
                lineTo(-w + 6f, 10f)
                lineTo(-w, 0f)
            }
            BadgePattern.Candy -> {
                for (i in 0 until 80) {
                    val angle = i * Math.PI / 40
                    val wave = 1.0 + 0.09 * cos(8 * angle)
                    val x = (w * cos(angle) * wave).toFloat()
                    val y = (10 * sin(angle) * wave).toFloat()
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            BadgePattern.Pixel -> {
                moveTo(-w + 4f, -10f)
                lineTo(w - 4f, -10f)
                lineTo(w - 4f, -6f)
                lineTo(w, -6f)
                lineTo(w, 6f)
                lineTo(w - 4f, 6f)
                lineTo(w - 4f, 10f)
                lineTo(-w + 4f, 10f)
                lineTo(-w + 4f, 6f)
                lineTo(-w, 6f)
                lineTo(-w, -6f)
                lineTo(-w + 4f, -6f)
            }
        }
        close()
    }
}
