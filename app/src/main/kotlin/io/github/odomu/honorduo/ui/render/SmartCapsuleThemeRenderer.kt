package io.github.odomu.honorduo.ui.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.min
import io.github.odomu.honorduo.model.Prefs

/** Shared vector artwork for the settings previews and the native compact capsule. */
internal object SmartCapsuleThemeRenderer {
    val ids = Prefs.SMART_CAPSULE_THEME_IDS

    private val fills = arrayOf(
        intArrayOf(0xff1161bc.toInt(), 0xff222656.toInt(), 0xff101420.toInt(), 0xff8d35b5.toInt()),
        intArrayOf(0xff096453.toInt(), 0xff152f34.toInt(), 0xff101420.toInt(), 0xff14546b.toInt()),
        intArrayOf(0xffa13270.toInt(), 0xff382247.toInt(), 0xff101420.toInt(), 0xff7854b8.toInt()),
        intArrayOf(0xff317d92.toInt(), 0xff223a54.toInt(), 0xff101420.toInt(), 0xffa64b83.toInt()),
        intArrayOf(0xff176b9e.toInt(), 0xff1b395b.toInt(), 0xff101420.toInt(), 0xff188ba2.toInt()),
        intArrayOf(0xff3a4288.toInt(), 0xff2e2350.toInt(), 0xff101420.toInt(), 0xffa33e65.toInt()),
        intArrayOf(0xff126689.toInt(), 0xff263555.toInt(), 0xff101420.toInt(), 0xff6342a0.toInt()),
        intArrayOf(0xff146a9e.toInt(), 0xff111f32.toInt(), 0xff101420.toInt(), 0xffa04d25.toInt()),
    )
    private val edges = arrayOf(
        intArrayOf(0xff47daf5.toInt(), 0xff946bff.toInt(), 0xfff2b0ff.toInt()),
        intArrayOf(0xff75f1cf.toInt(), 0xff44e0d8.toInt(), 0xff7dbdff.toInt()),
        intArrayOf(0xffff94ce.toInt(), 0xffc898fa.toInt(), 0xff9caeff.toInt()),
        intArrayOf(0xffa7f5e5.toInt(), 0xff9ed4ff.toInt(), 0xfff8c7e9.toInt()),
        intArrayOf(0xff83dfff.toInt(), 0xff4be5f1.toInt(), 0xffa4d6ff.toInt()),
        intArrayOf(0xff8cb7ff.toInt(), 0xffce9cf8.toInt(), 0xffffc6a3.toInt()),
        intArrayOf(0xff63e8ff.toInt(), 0xffb6e5ff.toInt(), 0xffd8b3ff.toInt()),
        intArrayOf(0xff62d9ff.toInt(), 0xffffaa74.toInt(), 0xffffdf8a.toInt()),
    )
    private val fillStops = floatArrayOf(0f, .42f, .54f, 1f)
    private val edgeStops = floatArrayOf(0f, .5f, 1f)
    internal fun waistInset(style: Int, height: Float, holeHeight: Float, guard: Float): Float {
        val proposed = when (style) { 15 -> .19f; 21 -> .095f; else -> 0f }
        return min(height * proposed, ((height - holeHeight - 2f * guard) / 2f).coerceAtLeast(0f))
    }

    class Artwork(style: Int, w: Float, h: Float, holeHeight: Float = 0f, guard: Float = 0f) {
        val path = Path()
        val fill: Shader?
        val edge: Shader?
        init {
            val index = ids.indexOf(style) - 1
            if (index !in fills.indices || w <= 0f || h <= 0f) {
                path.addRoundRect(RectF(0f, 0f, w.coerceAtLeast(0f), h.coerceAtLeast(0f)), h / 2f, h / 2f, Path.Direction.CW)
                fill = null
                edge = null
            } else {
                val waist = if (h > 0f) waistInset(style, h, holeHeight, guard) / h * 84f else 0f
                when (style) {
                    13 -> path.addRoundRect(RectF(0f, 0f, 360f, 84f), 18f, 18f, Path.Direction.CW)
                    14 -> {
                        path.moveTo(23f, 0f); path.lineTo(337f, 0f); path.lineTo(360f, 23f)
                        path.lineTo(360f, 61f); path.lineTo(337f, 84f); path.lineTo(23f, 84f)
                        path.lineTo(0f, 61f); path.lineTo(0f, 23f); path.close()
                    }
                    15 -> {
                        val t = waist
                        path.moveTo(42f, 0f); path.lineTo(100f, 0f)
                        path.cubicTo(140f, 0f, 144f, t, 180f, t)
                        path.cubicTo(216f, t, 220f, 0f, 260f, 0f)
                        path.lineTo(318f, 0f); path.cubicTo(344f, 0f, 360f, 16f, 360f, 42f)
                        path.cubicTo(360f, 68f, 344f, 84f, 318f, 84f); path.lineTo(260f, 84f)
                        path.cubicTo(220f, 84f, 216f, 84f-t, 180f, 84f-t)
                        path.cubicTo(144f, 84f-t, 140f, 84f, 100f, 84f)
                        path.lineTo(42f,84f); path.cubicTo(16f,84f,0f,68f,0f,42f)
                        path.cubicTo(0f,16f,16f,0f,42f,0f); path.close()
                    }
                    21 -> {
                        // Soft continuous lobes with a cutout-safe central pair.
                        // Keep all geometry inside the native measured bounds.
                        val c = waist
                        path.moveTo(42f,5f)
                        path.cubicTo(24f,0f,8f,8f,4f,24f); path.cubicTo(0f,30f,0f,54f,4f,60f)
                        path.cubicTo(8f,76f,24f,84f,42f,79f)
                        path.quadTo(69f,84f,95f,77f); path.lineTo(124f,77f)
                        path.quadTo(153f,84f,180f,84f-c)
                        path.quadTo(207f,84f,236f,77f); path.lineTo(265f,77f)
                        path.quadTo(291f,84f,318f,79f)
                        path.cubicTo(336f,84f,352f,76f,356f,60f)
                        path.cubicTo(360f,54f,360f,30f,356f,24f)
                        path.cubicTo(352f,8f,336f,0f,318f,5f)
                        path.quadTo(291f,0f,265f,7f); path.lineTo(236f,7f)
                        path.quadTo(207f,0f,180f,c); path.quadTo(153f,0f,124f,7f)
                        path.lineTo(95f,7f); path.quadTo(69f,0f,42f,5f); path.close()
                    }
                    17 -> {
                        path.moveTo(25f, 16f); path.lineTo(113f, 16f)
                        path.cubicTo(145f,16f,146f,0f,180f,0f)
                        path.cubicTo(214f,0f,215f,16f,247f,16f); path.lineTo(335f,16f)
                        path.cubicTo(351f,16f,360f,25f,360f,42f)
                        path.cubicTo(360f,59f,351f,68f,335f,68f); path.lineTo(247f,68f)
                        path.cubicTo(215f,68f,214f,84f,180f,84f)
                        path.cubicTo(146f,84f,145f,68f,113f,68f); path.lineTo(25f,68f)
                        path.cubicTo(9f,68f,0f,59f,0f,42f); path.cubicTo(0f,25f,9f,16f,25f,16f); path.close()
                    }
                    24 -> {
                        path.moveTo(20f,18f); path.lineTo(122f,18f); path.lineTo(154f,0f)
                        path.lineTo(206f,0f); path.lineTo(238f,18f); path.lineTo(340f,18f)
                        path.quadTo(360f,18f,360f,42f); path.quadTo(360f,66f,340f,66f)
                        path.lineTo(238f,66f); path.lineTo(206f,84f); path.lineTo(154f,84f)
                        path.lineTo(122f,66f); path.lineTo(20f,66f)
                        path.quadTo(0f,66f,0f,42f); path.quadTo(0f,18f,20f,18f); path.close()
                    }
                    20 -> {
                        path.moveTo(36f,5f); path.lineTo(135f,5f); path.lineTo(151f,0f)
                        path.lineTo(209f,0f); path.lineTo(225f,5f); path.lineTo(324f,5f)
                        path.lineTo(360f,42f); path.lineTo(324f,79f); path.lineTo(225f,79f)
                        path.lineTo(209f,84f); path.lineTo(151f,84f); path.lineTo(135f,79f)
                        path.lineTo(36f,79f); path.lineTo(0f,42f); path.close()
                    }
                    else -> {
                        path.moveTo(13f,16f); path.quadTo(21f,0f,43f,0f); path.lineTo(306f,0f)
                        path.quadTo(332f,0f,347f,21f); path.lineTo(357f,38f)
                        path.quadTo(360f,56f,347f,75f); path.quadTo(337f,84f,316f,84f)
                        path.lineTo(54f,84f); path.quadTo(27f,84f,14f,64f); path.lineTo(3f,47f)
                        path.quadTo(0f,32f,13f,16f); path.close()
                    }
                }
                path.transform(Matrix().apply { setScale(w / 360f, h / 84f) })
                fill = LinearGradient(0f, 0f, w, h, fills[index], fillStops, Shader.TileMode.CLAMP)
                edge = LinearGradient(0f, 0f, w, 0f, edges[index], edgeStops, Shader.TileMode.CLAMP)
            }
        }

        fun drawBorder(canvas: Canvas, stroke: Paint, px: Float) {
            if (edge == null) return
            val save = canvas.save()
            try {
                canvas.clipPath(path)
                stroke.style = Paint.Style.STROKE
                stroke.strokeWidth = px * 2f
                stroke.shader = edge
                canvas.drawPath(path, stroke)
            } finally {
                stroke.shader = null
                canvas.restoreToCount(save)
            }
        }

        fun drawPreview(canvas: Canvas, paint: Paint, w: Float, h: Float) {
            paint.style = Paint.Style.FILL
            paint.color = Color.BLACK
            paint.shader = fill
            canvas.drawPath(path, paint)
            paint.shader = null
            drawBorder(canvas, paint, h / 26f)
            paint.style = Paint.Style.FILL
            // Native in-use content is intentionally preserved; neutral sample glyphs here
            // demonstrate only the theme without claiming to replace music or timer data.
            paint.color = 0xffd9e9f8.toInt()
            val r = h * .15f
            canvas.drawRoundRect(RectF(w * .105f-r, h*.5f-r, w*.105f+r, h*.5f+r), r*.45f,r*.45f,paint)
            paint.color = Color.BLACK
            canvas.drawCircle(w*.5f,h*.5f,h*.14f,paint)
            paint.color = 0xffd9e9f8.toInt()
            val heights = floatArrayOf(.11f,.23f,.33f,.25f,.12f)
            for (i in heights.indices) {
                val x = w * (.72f + i * .033f)
                val bh = heights[i]*h
                canvas.drawRoundRect(RectF(x,h*.5f-bh/2f,x+w*.014f,h*.5f+bh/2f),h*.04f,h*.04f,paint)
            }
        }
    }
}
