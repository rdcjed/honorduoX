package io.github.odomu.honorduo.ui.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** Draw inside a square, without changing SystemUI's slot or touch bounds. */
internal class BluetoothMark {
    private val path = Path().apply {
        moveTo(-4.5f, -4.5f)
        lineTo(4.5f, 4.5f)
        lineTo(0f, 9f)
        lineTo(0f, -9f)
        lineTo(4.5f, -4.5f)
        lineTo(-4.5f, 4.5f)
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(canvas: Canvas, x: Float, y: Float, side: Float, shape: Int, connected: Boolean) {
        val save = canvas.save()
        canvas.translate(x, y)
        canvas.scale(side / 24f, side / 24f)
        val round = shape != 1
        paint.style = Paint.Style.STROKE
        paint.strokeCap = if (round) Paint.Cap.ROUND else Paint.Cap.BUTT
        paint.strokeJoin = if (round) Paint.Join.ROUND else Paint.Join.BEVEL
        if (shape == 3) {
            paint.strokeWidth = 1.6f
            canvas.drawRoundRect(-10f, -11f, 10f, 11f, 6f, 6f, paint)
            canvas.scale(0.75f, 0.75f)
        }
        paint.strokeWidth = if (round) 2.6f else 1.8f
        canvas.drawPath(path, paint)
        if (connected) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(-7.5f, 0f, 1.5f, paint)
            canvas.drawCircle(7.5f, 0f, 1.5f, paint)
        }
        canvas.restoreToCount(save)
    }
}
