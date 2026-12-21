package io.github.odomu.honorduo.model

import kotlin.math.abs

/** The custom plate is independent from the experimental icon layout. */
internal fun DecorSettings.usesExperimentalDockGrid() = on(Decor.Dock) && this[Decor.DockRows] == 2

internal fun DecorSettings.dockColumns(native: Int): Int {
    val previous = if (this[Decor.DockColumns] == 0) native else this[Decor.DockColumns] + 2
    if (this[Decor.DockRows] == 2) return previous
    val single = this[Decor.DockSingleColumns]
    return if (single > 0) single + 3 else previous.coerceIn(4, 6)
}

internal fun DecorSettings.dockCapacity(native: Int, occupied: Int): Int {
    val requested = if (on(Decor.Dock)) dockColumns(native) * this[Decor.DockRows] else native
    return maxOf(occupied, requested)
}

internal fun DecorSettings.dockHeight(): Int {
    if (this[Decor.DockRows] == 1) return this[Decor.DockHeight]
    return if (on(Decor.DockAutoHeight)) minOf(144, 136 + this[Decor.DockGapY])
        else this[Decor.DockDoubleHeight]
}

// Keep the single-row preference intact when switching between Dock layouts.
internal val DecorSettings.dockSearchOption: Decor
    get() = if (this[Decor.DockRows] == 2) Decor.DockDoubleHideSearch else Decor.DockHideSearch

/** One rank per drag. Release never reselects using the moving layout. */
internal class DockDropPlan(initialRank: Int) {
    var rank = initialRank
        private set
    var requested = initialRank
        private set

    fun hover(candidate: Int) {
        if (candidate >= 0 && candidate != requested) {
            requested = candidate
            rank = candidate
        }
    }
    fun target(capacity: Int): Int? = rank.takeIf { it in 0 until capacity }
    fun nativeResult(candidate: Int, capacity: Int): Boolean {
        if (candidate !in 0 until capacity) return false
        rank = candidate
        return true
    }
}

// A native insertion grows a packed row and shifts its suffix. Reuse holes first.
internal fun reuseDockVacancy(lines: Int, slots: Int, children: Int): Boolean =
    lines == 2 && slots in 2..16 && children in 0 until slots

/** Move the gap to the target by shifting the intervening icons one rank. */
internal fun dockRankMoves(
    capacity: Int, occupied: Set<Int>, source: Int?, target: Int, immovable: Set<Int>,
): Map<Int, Int>? {
    if (capacity !in 2..16 || target !in 0 until capacity ||
        occupied.any { it !in 0 until capacity } || !occupied.containsAll(immovable)) return null
    if (source != null && source !in occupied) return null
    val fixed = if (source == null) occupied else occupied - source
    val candidates = if (source != null) listOf(source) else {
        (0 until capacity).filter { it !in fixed }.sortedWith(compareBy({ abs(it - target) }, { it }))
    }
    for (hole in candidates) {
        val moves = mutableMapOf<Int, Int>()
        for (rank in fixed) {
            val next = when {
                hole < target && rank in (hole + 1)..target -> rank - 1
                hole > target && rank in target until hole -> rank + 1
                else -> continue
            }
            if (rank in immovable) {
                moves.clear()
                break
            }
            moves[rank] = next
        }
        val newOrder = fixed.map { moves[it] ?: it }
        if (target !in newOrder && newOrder.toSet().size == fixed.size) return moves
    }
    return null
}

/** Keep the launcher's linear ranks. A shorter last row is centred independently. */
internal class DockGrid(
    val count: Int, private val rows: Int, private val width: Float, private val height: Float,
    private val gapX: Float, private val gapY: Float, private val rtl: Boolean = false,
) {
    val lines = rows.coerceIn(1, count.coerceAtLeast(1))
    private val columns = (count + lines - 1) / lines

    private val dy = gapY.coerceIn(0f, height / (2 * lines))
    // Spend spare width on spacing only after reserving a full-height cell.
    // Dense rows already have clearance inside each cell for badges.
    private val dx = if (columns <= 1) 0f else {
        val spare = width - columns * ((height - dy) / lines)
        gapX.coerceIn(0f, maxOf(0f, spare / (columns - 1)))
    }
    val cell = minOf((width - dx * (columns - 1)) / columns.coerceAtLeast(1),
        (height - dy * (lines - 1)) / lines)
    private val stepX = cell + dx
    // Keep row centres independent of the width-limited icon size, including at zero gap.
    private val stepY = (height + dy) / lines
    private val cx = width / 2
    private val cy = height / 2

    // Inserting a child can change both row lengths before the next onLayout.
    fun withCount(size: Int) = if (size == count) this
        else DockGrid(size, rows, width, height, gapX, gapY, rtl)

    fun iconScale(iconSide: Float) = if (iconSide > 0f) minOf(1f, cell / iconSide) else 1f

    // BubbleTextView draws the icon below its top padding, but scales about the view centre.
    fun iconCenterY(rank: Int, height: Int, paddingTop: Int, iconSize: Int?, scale: Float): Float {
        if (iconSize == null || height <= 0) return y(rank)
        return y(rank) + (paddingTop + (iconSize - height) / 2f) * scale
    }

    fun x(rank: Int): Float {
        val n = minOf(columns, count - rank / columns * columns)
        return cx + (rank % columns - (n - 1) / 2f) * stepX * (if (rtl) -1 else 1)
    }
    fun y(rank: Int) = cy + (rank / columns - (lines - 1) / 2f) * stepY

    // Preserve the side of the icon for insertion, but never cross the
    // neighbouring native slot when the visual row has wider spacing.
    fun mapDrag(localX: Float, localY: Float, rank: Int, center: IntArray, pitch: Int, out: FloatArray) {
        val limit = pitch * 0.48f
        out[0] = center[0] + (localX - x(rank)).coerceIn(-limit, limit)
        // The stock drop engine has only one row. The selected visual rank
        // already encodes the row; do not let visual Y leak into its hit test.
        out[1] = if (lines == 2) center[1].toFloat() else center[1] + localY - y(rank)
    }

    fun nearest(x: Float, y: Float, previous: Int = -1): Int {
        if (count == 0) return -1
        val hold = cell * 0.10f
        val previousValid = previous in 0 until count
        val lower = lines == 2 && when {
            !previousValid -> y > cy
            previous >= columns -> y > cy - hold
            else -> y > cy + hold
        }
        val start = if (lower) columns else 0
        val end = minOf(count, start + columns)
        val closest = (start until end).minBy { abs(x(it) - x) }
        if (closest != previous && previous in start until end &&
            abs(x(previous) - x) <= abs(x(closest) - x) + 2f * hold) return previous
        return closest
    }
}
