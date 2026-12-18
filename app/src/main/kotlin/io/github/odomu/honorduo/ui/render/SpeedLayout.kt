package io.github.odomu.honorduo.ui.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import io.github.odomu.honorduo.model.*

/** Measured once per reading, shared drawing code for the settings preview and status bar. */
internal class SpeedLayout(
    speed: Speed, private val options: DecorSettings, private val density: Float,
    private val size: Float, private val foreground: Int, compact: Boolean = false,
) {
    private val face = Typeface.create(Typeface.DEFAULT, options[Decor.SpeedWeight], false)

    private class Run(val text: String, val paint: Paint, val gap: Float = 0f) {
        val width = paint.measureText(text) + gap
    }

    private fun run(text: String, color: Int, scale: Float = 1f, gap: Float = 0f) =
        Run(text, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size * scale
            typeface = face
            this.color = color
        }, gap)

    private fun reading(up: Boolean, speed: Speed): List<Run> = buildList {
        val (number, unit) = speedParts(if (up) speed.up else speed.down, options)
        val color = StatusIconPalette.presetColor(options[if (up) Decor.UpColor else Decor.DownColor]) ?: foreground
        val arrow = run(if (up) "↑" else "↓",
            StatusIconPalette.presetColor(options[Decor.ArrowColor]) ?: foreground)
        if (options[Decor.Arrow] == 0) add(arrow)
        add(run(number, color))
        add(run(unit, color, options[Decor.UnitSize] / 100f, options[Decor.UnitGap] * density))
        if (options[Decor.Arrow] == 1) add(arrow)
    }

    private val directions = when (options.speedMode) {
        SpeedMode.Upload -> listOf(true)
        SpeedMode.Download -> listOf(false)
        SpeedMode.Smart -> listOf(speed.preferUp)
        else -> listOf(!options.on(Decor.DownloadFirst), options.on(Decor.DownloadFirst))
    }
    private val stack = options.speedMode == SpeedMode.Stack && !compact
    private val lines = directions.map { reading(it, speed) }
    private val widths = lines.map { line -> line.fold(0f) { sum, run -> sum + run.width } }
    private val gap = if (lines.size == 1) 0f else size * 0.45f
    val width = if (stack) widths.max() else widths.sum() + gap
    // Keep neighboring icons still as the number of digits changes.
    val reservedWidth: Float = run {
        val digits = when (options[Decor.Decimals]) {
            1 -> "0000"
            2 -> "000.0"
            3 -> "000.00"
            else -> "00.00"
        }
        val unit = if (options.on(Decor.ShortUnit)) "M" else "MB/s"
        val single = lines.first().fold(0f) { sum, run ->
            sum + when {
                run.text.first().isDigit() -> run.paint.measureText(digits)
                run.text.first() in "KM" -> run.paint.measureText(unit) + run.gap
                else -> run.width
            }
        }
        if (stack) single else single * lines.size + gap
    }
    private val ascent = lines.first().maxOf { -it.paint.ascent() }
    private val advance = ascent + lines.first().maxOf { it.paint.descent() }
    val height = if (stack) 2 * advance + options[Decor.LineGap] * density else advance

    fun draw(canvas: Canvas, left: Float, top: Float, scale: Float) {
        val saved = canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        var x = 0f
        var baseline = ascent
        lines.forEachIndexed { index, line ->
            if (stack) x = (width - widths[index]) * options[Decor.Align] / 2f
            for (run in line) {
                canvas.drawText(run.text, x + run.gap, baseline, run.paint)
                x += run.width
            }
            if (stack) baseline += advance + options[Decor.LineGap] * density else x += gap
        }
        canvas.restoreToCount(saved)
    }
}
