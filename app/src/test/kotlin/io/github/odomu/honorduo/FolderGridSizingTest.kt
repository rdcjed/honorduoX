package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.FolderGridSizing
import io.github.odomu.honorduo.model.LauncherGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderGridSizingTest {
    @Test
    fun x70FiveBySevenUsesInnerWindowAfterPaddingTitleAndGaps() {
        val grid = LauncherGrid(5, 7)
        // Simulate large side insets, where the old 88% screen estimate overflows.
        val width = 1200 - 192
        val height = 2640 - 840
        val w = FolderGridSizing.cellLimit(width, 5, 4)
        val h = FolderGridSizing.cellLimit(height, 7, 6)
        assertEquals(198, w)
        assertEquals(252, h)
        assertTrue(!grid.fits(width, height, 211, 264, 4, 6))
        assertTrue(grid.fits(width, height, w, h, 4, 6))
        assertEquals(0, FolderGridSizing.cellLimit(0, 5, 0))
        assertEquals(0, FolderGridSizing.cellLimit(10, 5, 40))
        assertEquals(0, FolderGridSizing.cellLimit(100, 0, 0))
    }

    @Test
    fun measuredLimitsFitAllSupportedFolderGrids() {
        for (columns in 3..5) for (rows in 5..7) {
            for (gap in listOf(0, 4, 13)) {
                val w = FolderGridSizing.cellLimit(998, columns, gap)
                val h = FolderGridSizing.cellLimit(1741, rows, gap)
                val grid = LauncherGrid(columns, rows)
                assertTrue(grid.fits(998, 1741, w, h, gap, gap))
                assertTrue(!grid.fits(998, 1741, w + 1, h, gap, gap))
                assertTrue(!grid.fits(998, 1741, w, h + 1, gap, gap))
            }
        }
    }

    @Test
    fun largerSystemIconsKeepTheBoundedCellWidth() {
        assertEquals(224f, FolderGridSizing.cellSize(312f, 224f), 0f)
        assertEquals(200f, FolderGridSizing.cellSize(200f, 224f), 0f)
        assertEquals(208, FolderGridSizing.iconSize(312, 224, 280, 16, 20, 48, 4))
        assertEquals(160, FolderGridSizing.iconSize(160, 224, 280, 16, 20, 48, 4))
    }

    @Test
    fun spacingShrinksBeforeTheSelectedIconSize() {
        assertEquals(32, FolderGridSizing.spacing(160, 224, 32))
        assertEquals(24, FolderGridSizing.spacing(200, 224, 32))
        assertEquals(0, FolderGridSizing.spacing(224, 224, 48))
        val padding = FolderGridSizing.spacing(224, 224, 48)
        assertEquals(224, FolderGridSizing.iconSize(224, 224, 320, padding, 16, 48, 4))
    }

    @Test
    fun titleAndPaddingAlsoLimitIconHeight() {
        assertEquals(148, FolderGridSizing.iconSize(312, 224, 240, 16, 24, 64, 4))
        assertEquals(224, FolderGridSizing.iconSize(312, 224, 500, -20, 0, 0, 0))
    }

    @Test
    fun everyFolderGridFitsAtEachTestedDensityAndIconSize() {
        for (density in listOf(477f / 160f, 442f / 160f, 424f / 160f)) {
            for (columns in 3..5) {
                for (rows in 5..7) {
                    val width = FolderGridSizing.cellSize(380f, 1272f * 0.88f / columns).toInt()
                    val height = FolderGridSizing.cellSize(440f, 2800f * 0.70f / rows).toInt()
                    val horizontalPadding = (8 * density).toInt()
                    val verticalPadding = (12 * density).toInt()
                    val titleHeight = (28 * density).toInt()
                    val gap = (2 * density).toInt()
                    for (requested in listOf(160, 224, 312)) {
                        val size = FolderGridSizing.iconSize(
                            requested, width, height, horizontalPadding, verticalPadding, titleHeight, gap,
                        )
                        assertTrue(size > 0)
                        assertTrue(size <= requested)
                        assertTrue(size + horizontalPadding <= width)
                        assertTrue(size + verticalPadding + titleHeight + gap <= height)
                        assertTrue(columns * width <= 1272)
                        assertTrue(rows * height <= 2800 * 0.70f)
                    }
                }
            }
        }
    }
}
