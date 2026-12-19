package io.github.odomu.honorduo.ui.render

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.PathParser
import io.github.odomu.honorduo.model.BluetoothStyles

/** Shared by the picker and SystemUI. Only the selected shape is built on first draw. */
internal class BluetoothMark {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(canvas: Canvas, x: Float, y: Float, side: Float, shape: Int, connected: Boolean) {
        val paths = if (connected) linked else idle
        val index = shape.takeIf { it in paths.indices } ?: 0
        drawIcon(canvas, x, y, side, paths[index].value)
    }

    fun drawDevice(canvas: Canvas, x: Float, y: Float, side: Float, shape: Int, useArtworkColors: Boolean = true) {
        val layers = when (shape) {
            BluetoothStyles.NEON -> neon.value
            BluetoothStyles.CANDY -> candy.value
            else -> null
        }
        if (layers == null) {
            val path = devices.getOrNull(shape)?.value ?: return
            drawIcon(canvas, x, y, side, path)
            return
        }
        val save = canvas.save()
        canvas.translate(x - side / 2f, y - side / 2f)
        canvas.scale(side / 24f, side / 24f)
        paint.style = Paint.Style.FILL
        val originalColor = paint.color
        val originalFilter = paint.colorFilter
        if (useArtworkColors) paint.colorFilter = null
        try {
            for (layer in layers) {
                if (useArtworkColors) paint.color = (originalColor and -0x1000000) or layer.rgb
                canvas.drawPath(layer.path, paint)
            }
        } finally {
            paint.color = originalColor
            paint.colorFilter = originalFilter
            canvas.restoreToCount(save)
        }
    }

    private class Layer(val rgb: Int, val path: Path)

    private fun drawIcon(canvas: Canvas, x: Float, y: Float, side: Float, icon: Path) {
        val save = canvas.save()
        canvas.translate(x, y)
        canvas.scale(side / 24f, side / 24f)
        paint.style = Paint.Style.FILL
        canvas.drawPath(icon, paint)
        canvas.restoreToCount(save)
    }

    companion object {
        private val linked = Array(12) { lazy { symbol(it, true) } }
        private val idle = Array(12) { lazy { symbol(it, false) } }
        private val devices = Array(8) { lazy { device(it) } }
        private val neon = lazy {
            listOf(
                Layer(0x6372F4, outline("M3,14 V11 A9,9 0,0,1 21,11 V14", 3f)),
                Layer(0x08ABA9, Path().apply { addRoundRect(1.5f, 11.5f, 8f, 21f, 2.7f, 2.7f, Path.Direction.CW) }),
                Layer(0x9956DC, Path().apply { addRoundRect(16f, 11.5f, 22.5f, 21f, 2.7f, 2.7f, Path.Direction.CW) }),
                Layer(0xD4FFF8, outline("M4,14.5 V17.5", 1.2f)),
                Layer(0xF9DEFF, outline("M20,14.5 V17.5", 1.2f)),
            )
        }
        private val candy = lazy {
            listOf(
                Layer(0xE95579, PathParser.createPathFromPathData("M2 7C2 4 4.3 2.5 7.4 3l2.1.4A2.9 2.9 0 0 1 9 9.1H7.7v9.3a2.2 2.2 0 0 1-4.4 0V9.8C2.5 9.1 2 8.1 2 7Z")),
                Layer(0x1189C5, PathParser.createPathFromPathData("M22 7c0-3-2.3-4.5-5.4-4l-2.1.4a2.9 2.9 0 0 0 .5 5.7h1.3v9.3a2.2 2.2 0 0 0 4.4 0V9.8C21.5 9.1 22 8.1 22 7Z")),
                Layer(0xFFD3D9, outline("M5.6,6.4 H7.8", 1.3f)),
                Layer(0xBCEAFF, outline("M16.2,6.4 H18.4", 1.3f)),
            )
        }

        private fun outline(data: String, width: Float, round: Boolean = true): Path {
            val pen = Paint().apply {
                style = Paint.Style.STROKE
                strokeWidth = width
                strokeCap = if (round) Paint.Cap.ROUND else Paint.Cap.BUTT
                strokeJoin = if (round) Paint.Join.ROUND else Paint.Join.BEVEL
            }
            return Path().also { pen.getFillPath(PathParser.createPathFromPathData(data), it) }
        }

        private fun Path.dot(x: Float, y: Float, r: Float) {
            op(Path().apply { addCircle(x, y, r, Path.Direction.CW) }, Path.Op.UNION)
        }

        private fun symbol(id: Int, connected: Boolean): Path {
            val width = when (id) { 0 -> 3.1f; 1 -> 1.8f; 9 -> 2f; else -> 2.6f }
            val rune = if (id == 0) outline("M-6,-4 L6,4 0,9 0,-9 6,-4 -6,4", width)
                else outline("M-4.5,-4.5 L4.5,4.5 0,9 0,-9 4.5,-4.5 -4.5,4.5", width, id != 1)
            if (connected) {
                rune.dot(-7.5f, 0f, 1.5f)
                if (id != 5 && id != 11) rune.dot(7.5f, 0f, 1.5f)
            }
            val scale = when (id) {
                3, 8 -> 0.75f
                4 -> 0.8f
                6 -> 0.65f
                7, 10 -> 0.84f
                else -> 1f
            }
            rune.transform(Matrix().apply { setScale(scale, scale) })
            if (id == 5 || id == 11) rune.offset(-3f, 0f)
            if (id == 6) rune.offset(0f, -1f)
            val frame = when (id) {
                3 -> outline("M-4,-11 H4 Q10,-11 10,-5 V5 Q10,11 4,11 H-4 Q-10,11 -10,5 V-5 Q-10,-11 -4,-11 Z", 1.6f)
                4 -> return Path().apply {
                    addCircle(0f, 0f, 11f, Path.Direction.CW)
                    op(rune, Path.Op.DIFFERENCE)
                }
                5 -> outline("M4,-3.5 Q7,0 4,3.5 M7,-6 Q13,0 7,6", 2f)
                6 -> outline("M0,-11 L9.5,-7.5 C9.5,3 8,7 0,11 C-8,7 -9.5,3 -9.5,-7.5 Z", 1.9f)
                7 -> outline("M-7,-3 L-10.5,0 -7,3 M7,-3 L10.5,0 7,3", 2.1f)
                8 -> Path().apply {
                    addCircle(0f, 0f, 11.5f, Path.Direction.CW)
                    addCircle(0f, 0f, 9.6f, Path.Direction.CCW)
                }
                9 -> return rune.apply {
                    dot(-5f, -5f, 2.2f)
                    dot(-5f, 5f, 2.2f)
                    dot(5f, -5f, 2.2f)
                    dot(5f, 5f, 2.2f)
                }
                10 -> outline("M-7,-7 Q-14,0 -7,7 M7,-7 Q14,0 7,7", 2.2f)
                11 -> outline("M5,-2 V2 M8,-5 V5 M11,-3 V3", 2f)
                else -> return rune
            }
            return rune.apply { op(frame, Path.Op.UNION) }
        }

        // Zero is a sample for the picker. The system keeps its own drawable at zero.
        private fun device(id: Int): Path = when (id) {
            0 -> symbol(2, false)
            1 -> outline("M-9,5 V0 A9,9 0 0,1 9,0 V5", 2.7f).apply {
                op(Path().apply {
                    addRoundRect(-10.5f, -1f, -4f, 9f, 2.5f, 2.5f, Path.Direction.CW)
                    addRoundRect(4f, -1f, 10.5f, 9f, 2.5f, 2.5f, Path.Direction.CW)
                }, Path.Op.UNION)
            }
            2 -> PathParser.createPathFromPathData(
                "M-2,-9 C-13,-11 -13,1 -8,1 V8 Q-8,11 -4,10 V0 L-2,-1 Z " +
                    "M2,-9 C13,-11 13,1 8,1 V8 Q8,11 4,10 V0 L2,-1 Z")
            3 -> PathParser.createPathFromPathData(
                "M-2,-5 C-4,-13 -14,-6 -10,2 Q-8,9 -4,8 Q0,7 -2,-5 Z " +
                    "M2,-5 C4,-13 14,-6 10,2 Q8,9 4,8 Q0,7 2,-5 Z").apply {
                fillType = Path.FillType.EVEN_ODD
                addCircle(-6f, -2f, 1.65f, Path.Direction.CW)
                addCircle(6f, -2f, 1.65f, Path.Direction.CW)
            }
            4 -> Path().apply {
                fillType = Path.FillType.EVEN_ODD
                addRoundRect(-8f, -11f, 8f, 11f, 3.5f, 3.5f, Path.Direction.CW)
                addCircle(0f, -6f, 1.8f, Path.Direction.CW)
                addCircle(0f, 3f, 5f, Path.Direction.CW)
                addCircle(0f, 3f, 2.4f, Path.Direction.CW)
            }
            5 -> Path().apply {
                fillType = Path.FillType.EVEN_ODD
                addRoundRect(-8f, -8f, 8f, 8f, 5f, 5f, Path.Direction.CW)
                addRoundRect(-5.5f, -5.5f, 5.5f, 5.5f, 3f, 3f, Path.Direction.CW)
                addRect(-4.5f, -11.5f, 4.5f, -8f, Path.Direction.CW)
                addRect(-4.5f, 8f, 4.5f, 11.5f, Path.Direction.CW)
                op(outline("M0,-3 V0 L2,1", 2f), Path.Op.UNION)
            }
            6 -> PathParser.createPathFromPathData(
                "M-11,6 V0 L-9,-2 -7,-7 Q-6,-9 -4,-9 H4 Q6,-9 7,-7 L9,-2 11,0 V6 " +
                    "H9 V9 H5 V6 H-5 V9 H-9 V6 Z M-6.5,-2 L-5,-6 H5 L6.5,-2 Z").apply {
                fillType = Path.FillType.EVEN_ODD
                addCircle(-6.5f, 2f, 1.6f, Path.Direction.CW)
                addCircle(6.5f, 2f, 1.6f, Path.Direction.CW)
            }
            else -> PathParser.createPathFromPathData(
                "M-5,-7 H5 Q10,-7 11,5 Q11,11 5,6 L3,4 H-3 L-5,6 Q-11,11 -11,5 Q-10,-7 -5,-7 Z " +
                    "M-8,-2 H-6 V-4 H-4 V-2 H-2 V0 H-4 V2 H-6 V0 H-8 Z").apply {
                fillType = Path.FillType.EVEN_ODD
                addCircle(4f, 0f, 1.5f, Path.Direction.CW)
                addCircle(7f, -3f, 1.5f, Path.Direction.CW)
            }
        }
    }
}
