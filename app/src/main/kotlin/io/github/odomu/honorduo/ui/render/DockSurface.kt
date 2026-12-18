package io.github.odomu.honorduo.ui.render

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings

/** Shared by the launcher and preview. Reuse paints and gradients across layout passes. */
internal class DockSurface {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var width = 0f
    private var height = 0f
    private var radius = 0f
    private var direction = 0
    private var start = 0
    private var end = 0

    fun update(d: DecorSettings, w: Float, h: Float, density: Float, dark: Boolean) {
        val base = if (dark) 0xff26272b.toInt() else 0xfffafafa.toInt()
        val first = StatusIconPalette.presetColor(d[Decor.DockFill]) ?: base
        val last = StatusIconPalette.presetColor(d[Decor.DockEnd]) ?: base
        val mode = d[Decor.DockGradient]
        if (width != w || height != h || start != first || end != last || direction != mode) {
            width = w
            height = h
            start = first
            end = last
            direction = mode
            fill.shader = if (mode == 0 || w <= 0f || h <= 0f) null else LinearGradient(
                0f, 0f, if (mode == 2) 0f else w, if (mode == 1) 0f else h,
                first, last, Shader.TileMode.CLAMP,
            )
        }
        radius = minOf(w / 2f, h / 2f, d[Decor.DockRadius] * density)
        fill.color = first
        fill.alpha = (100 - d[Decor.DockTransparency]) * 255 / 100
        edge.strokeWidth = d[Decor.DockOutline] * density
        edge.color = StatusIconPalette.presetColor(d[Decor.DockEdge]) ?:
            if (dark) 0xffffffff.toInt() else 0xff000000.toInt()
        edge.alpha = d[Decor.DockEdgeAlpha] * 255 / 100
    }

    fun draw(canvas: Canvas, left: Float, top: Float) {
        if (width <= 0f || height <= 0f) return
        val save = canvas.save()
        canvas.translate(left, top)
        if (fill.alpha > 0) canvas.drawRoundRect(0f, 0f, width, height, radius, radius, fill)
        val inset = edge.strokeWidth / 2f
        if (inset > 0f && edge.alpha > 0 && minOf(width, height) > 2 * inset) {
            val r = (radius - inset).coerceAtLeast(0f)
            canvas.drawRoundRect(inset, inset, width - inset, height - inset, r, r, edge)
        }
        canvas.restoreToCount(save)
    }
}
