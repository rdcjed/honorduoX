package io.github.odomu.honorduo.model

internal object FolderGridSizing {
    // The window includes the folder title, background and page padding. The
    // caller removes those first. Leave room for every inter-cell gap as well.
    fun cellLimit(space: Int, count: Int, gap: Int): Int {
        if (space <= 0 || count <= 0 || gap < 0) return 0
        return ((space - (count - 1L) * gap).coerceAtLeast(0L) / count).toInt()
    }

    fun cellSize(original: Float, available: Float): Float {
        if (original <= 0f || available <= 0f) return original
        return original.coerceAtMost(available)
    }

    fun spacing(requested: Int, available: Int, original: Int): Int =
        original.coerceAtLeast(0).coerceAtMost((available - requested).coerceAtLeast(0))

    fun iconSize(
        requested: Int,
        cellWidth: Int,
        cellHeight: Int,
        horizontalPadding: Int,
        verticalPadding: Int,
        titleHeight: Int,
        titleGap: Int,
    ): Int {
        if (requested <= 0 || cellWidth <= 0 || cellHeight <= 0) return requested
        val width = (cellWidth - horizontalPadding.coerceAtLeast(0)).coerceAtLeast(1)
        val height = (cellHeight - verticalPadding.coerceAtLeast(0) - titleHeight.coerceAtLeast(0) - titleGap.coerceAtLeast(0)).coerceAtLeast(1)
        return requested.coerceAtMost(width).coerceAtMost(height)
    }
}
