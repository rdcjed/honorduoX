package io.github.odomu.honorduo.hook.launcher

import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import io.github.odomu.honorduo.model.WidgetCardAppearance
import kotlin.math.roundToInt

/** A cached fill drawn after native glass but before the card's child content. */
internal class WidgetCardTint {
    private val fill = GradientDrawable()
    private var last: WidgetCardAppearance? = null
    private var lastRadius = -1f

    fun draw(canvas: Canvas, rect: RectF, style: WidgetCardAppearance, radius: Float) {
        if (style.backgroundMode == 0 || style.opacity <= 0f || rect.isEmpty) return
        val px = radius.coerceIn(0f, minOf(rect.width(), rect.height()) / 2f)
        if (last != style || lastRadius != px) {
            fill.shape = GradientDrawable.RECTANGLE
            fill.cornerRadius = px
            val start = style.start or 0xff000000.toInt()
            val end = style.end or 0xff000000.toInt()
            if (style.backgroundMode == 1) fill.setColor(start) else {
                fill.orientation = when (style.backgroundMode) {
                    2 -> GradientDrawable.Orientation.LEFT_RIGHT
                    3 -> GradientDrawable.Orientation.TOP_BOTTOM
                    else -> GradientDrawable.Orientation.TL_BR
                }
                fill.colors = intArrayOf(start, end)
            }
            fill.alpha = (255 * style.opacity).roundToInt()
            last = style
            lastRadius = px
        }
        val l = rect.left.roundToInt()
        val t = rect.top.roundToInt()
        val r = rect.right.roundToInt()
        val b = rect.bottom.roundToInt()
        val bounds = fill.bounds
        if (bounds.left != l || bounds.top != t || bounds.right != r || bounds.bottom != b) fill.setBounds(l, t, r, b)
        fill.draw(canvas)
    }
}
