package io.github.odomu.honorduo.hook.core

import kotlin.math.roundToInt

/** Coordinates are calculated from the ROM's untransformed tile bounds, in panel pixels. */
internal object PanelGrid {
    data class Tile(val index: Int, val row: Int, val col: Int, val rows: Int, val cols: Int,
                    val left: Int, val top: Int, val width: Int, val height: Int) {
        val small get() = rows == 1 && cols == 1
    }
    data class Position(val tile: Tile, val left: Float, val top: Float, val scale: Float,
                        val afterFold: Boolean = false)

    // MagicOS uses square empty slots even when a tile in the same row has a label.
    // Give them the same row pitch, but keep their actual bounds and ROM coordinates.
    fun editor(tiles: List<Tile>, width: Int, columns: Int, gap: Int, split: Int, rtl: Boolean): List<Position> {
        val start = tiles.filterNot { it.small }.maxOfOrNull { it.top + it.height } ?: 0
        val height = tiles.filter { it.small && it.top >= start }.maxOfOrNull { it.height } ?: return emptyList()
        val uniform = tiles.map {
            if (it.small && it.height == it.width && it.top >= start) it.copy(height = height) else it
        }
        val originals = tiles.associateBy { it.index }
        return measured(uniform, width, columns, gap, split, rtl).map {
            it.copy(tile = originals.getValue(it.tile.index))
        }
    }

    // A visual fifth/sixth column can map to the next native row. Avoid snapping
    // across the fold, into large cards or into holes beyond the last slot.
    fun target(plan: List<Position>, x: Float, y: Float, gap: Int): Tile? {
        var best: Tile? = null
        var distance = Float.MAX_VALUE
        for (p in plan) {
            // A labelled tile is taller than its icon. Give the visible rectangle
            // priority over a neighbouring hit slop, including the label at the bottom.
            val right = p.left + p.tile.width * p.scale
            val bottom = p.top + p.tile.height * p.scale
            val dx = maxOf(p.left - x, x - right, 0f)
            val dy = maxOf(p.top - y, y - bottom, 0f)
            if (dx == 0f && dy == 0f) return p.tile
            if (dx > gap / 2f || dy > gap / 2f) continue
            val d = dx * dx + dy * dy
            if (d < distance) {
                best = p.tile
                distance = d
            }
        }
        return best
    }

    // The ROM uses the old row count both for the arrow and for the scroll limit.
    // Keep its own bottom padding and interpolate the extra rows during expansion.
    data class Trim(val before: Int, val after: Int) {
        fun at(expansion: Float): Int = before + (after * expansion.coerceIn(0f, 1f)).roundToInt()
        fun place(p: Position) = if (p.afterFold && before > 0) p.copy(top = p.top - before) else p
    }

    fun trim(plan: List<Position>): Trim {
        fun saved(expanded: Boolean): Int {
            val last = plan.lastOrNull { it.afterFold == expanded } ?: return 0
            val bottom = (last.top + last.tile.height * last.scale).roundToInt()
            return (last.tile.top + last.tile.height - bottom).coerceAtLeast(0)
        }
        return Trim(saved(false), saved(true))
    }

    // During expansion the grid model can contain hidden placeholders or the
    // previous column count. Use the measured row and preserve the fold boundary.
    fun measured(tiles: List<Tile>, panelWidth: Int, columns: Int, gap: Int, split: Int, rtl: Boolean): List<Position> {
        if (panelWidth <= 0 || gap < 0) return emptyList()
        val top = tiles.filterNot { it.small }.maxOfOrNull { it.top + it.height } ?: 0
        val rows = tiles.filter { it.small && it.top >= top && it.height > 0 && it.width > 0 }
            .groupBy { it.top }.toSortedMap()
        val first = rows.values.firstOrNull()?.firstOrNull() ?: return emptyList()
        val stride = first.width + gap
        val native = (panelWidth + gap + stride / 2) / stride
        if (native !in 4..6 || kotlin.math.abs(native * stride - gap - panelWidth) > native) return emptyList()
        val cells = mutableListOf<Tile>()
        var boundary = rows.size
        for ((r, group) in rows.values.withIndex()) {
            val expanded = group.first().row >= split
            if (group.any { (it.row >= split) != expanded }) return emptyList()
            if (expanded) boundary = minOf(boundary, r) else if (boundary < r) return emptyList()
            var previous = -1
            for (tile in group.sortedBy { it.left }) {
                val x = (tile.left + stride / 2) / stride
                if (x <= previous || x >= native || kotlin.math.abs(x * stride - tile.left) > native) return emptyList()
                previous = x
                cells += tile.copy(row = r, col = if (rtl) native - x - 1 else x)
            }
        }
        return arrange(cells, native, columns, gap, boundary, rtl)
    }

    fun arrange(tiles: List<Tile>, native: Int, columns: Int, gap: Int, split: Int, rtl: Boolean): List<Position> {
        if (native !in 4..6 || columns !in 4..6 || native == columns || gap < 0) return emptyList()
        if (tiles.any { it.row < 0 || it.col < 0 || it.rows !in 1..6 || it.cols !in 1..native ||
                it.col + it.cols > native || it.width <= 0 || it.height <= 0 }) return emptyList()
        // Never cross a multi-cell card or move a collapsed shortcut into the expanded section.
        val start = tiles.filterNot { it.small }.maxOfOrNull { it.row + it.rows } ?: 0
        val tail = tiles.filter { it.row >= start }.sortedWith(compareBy({ it.row }, { it.col }))
        val first = tail.firstOrNull() ?: return emptyList()
        if (tail.any { it.width != first.width || it.height != first.height }) return emptyList()
        val stride = first.width + gap
        val span = native * stride - gap
        val left = first.left - (if (rtl) native - 1 - first.col else first.col) * stride
        if (tail.any { kotlin.math.abs(it.left - left - (if (rtl) native - 1 - it.col else it.col) * stride) > 2 })
            return emptyList()
        val result = ArrayList<Position>(tail.size)
        for (section in tail.groupBy { it.row < split }.values) {
            val top = section.first().top
            val bottom = section.last().top + first.height
            val count = (section.size + columns - 1) / columns
            val rowCount = section.last().row - section.first().row + 1
            val verticalGap = if (rowCount == 1) gap.toFloat() else
                (bottom - top - rowCount * first.height).toFloat() / (rowCount - 1)
            if (verticalGap < 0f || bottom <= top) return emptyList()
            val pitch = first.height + verticalGap
            val scale = minOf(native.toFloat() / columns, 1f,
                (bottom - top) / (first.height + (count - 1) * pitch))
            if (scale < .55f) return emptyList()
            val stepX = (span - first.width * scale) / (columns - 1)
            for ((i, tile) in section.withIndex()) {
                val x = if (rtl) columns - 1 - i % columns else i % columns
                result += Position(tile, left + x * stepX, top + i / columns * pitch * scale, scale, tile.row >= split)
            }
        }
        return result
    }
}
