package io.github.odomu.honorduo.ui.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

/** Reuse the centered native Wi-Fi artwork area without resizing its status-bar slot. */
internal object WifiOpticalBox {
    // Honor's 71/73×60 assets leave consistent side and top/bottom space.
    private const val WIDTH = 0.84f
    private const val HEIGHT = 0.70f
    private const val CEILING = 0.97f

    fun scale(requested: Float): Float = requested.coerceIn(0.1f, CEILING / WIDTH)

    /**
     * The drawable's bounds include transparent pixels. Cache the visible artwork
     * by drawable bounds, not by Wi-Fi style or tint.
     */
    fun measure(source: Drawable, slot: Rect, out: RectF) {
        out.set(11f / 71f, 10f / 60f, 60f / 71f, 47f / 60f)
        if (slot.isEmpty || source.alpha <= 0) return
        val w = slot.width().coerceAtMost(96)
        val h = slot.height().coerceAtMost(96)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.scale(w.toFloat() / slot.width(), h.toFloat() / slot.height())
            canvas.translate(-slot.left.toFloat(), -slot.top.toFloat())
            source.draw(canvas)
            val px = IntArray(w * h)
            bitmap.getPixels(px, 0, w, 0, 0, w, h)
            var left = w
            var top = h
            var right = -1
            var bottom = -1
            val minAlpha = (source.alpha / 8).coerceAtLeast(1)
            for (y in 0 until h) for (x in 0 until w) {
                if (Color.alpha(px[y * w + x]) < minAlpha) continue
                if (x < left) left = x
                if (y < top) top = y
                if (x > right) right = x
                if (y > bottom) bottom = y
            }
            if (right > left && bottom > top) {
                out.set(left.toFloat() / w, top.toFloat() / h,
                    (right + 1f) / w, (bottom + 1f) / h)
            }
        } catch (_: RuntimeException) {
            // A hardware-only system drawable uses the bundled asset's optical area.
        } finally {
            bitmap.recycle()
        }
    }

    fun fitReference(slot: Rect, reference: RectF, requested: Float, out: RectF): Float {
        val width = slot.width()
        val height = slot.height()
        val cx = reference.centerX() * width
        val cy = reference.centerY() * height
        val maxWidth = 2f * minOf(cx, width - cx)
        val maxHeight = 2f * minOf(cy, height - cy)
        val refWidth = reference.width() * width
        val refHeight = reference.height() * height
        val zoom = minOf(requested.coerceAtLeast(0.1f), maxWidth / refWidth, maxHeight / refHeight)
        val halfWidth = refWidth * zoom / 2f
        val halfHeight = refHeight * zoom / 2f
        out.set(slot.left + cx - halfWidth, slot.top + cy - halfHeight,
            slot.left + cx + halfWidth, slot.top + cy + halfHeight)
        return zoom
    }

    fun fit(slot: RectF, requested: Float) {
        val zoom = scale(requested)
        slot.inset(slot.width() * (1f - WIDTH * zoom) / 2f,
            slot.height() * (1f - HEIGHT * zoom) / 2f)
    }
}
