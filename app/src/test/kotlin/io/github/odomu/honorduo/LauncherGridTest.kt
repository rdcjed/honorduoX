package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.LauncherGrid
import io.github.odomu.honorduo.model.LauncherGridSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherGridTest {
    @Test
    fun fitsOnlyWhenNativeCellsAndGapsFitBothAxes() {
        val grid = LauncherGrid(columns = 5, rows = 7)
        assertTrue(grid.fits(1200, 1760, 224, 224, 20, 32))
        assertFalse(grid.fits(1199, 1760, 224, 224, 20, 32))
        assertFalse(grid.fits(1200, 1759, 224, 224, 20, 32))
    }

    @Test
    fun workspaceAndFolderHaveIndependentBounds() {
        val workspace = LauncherGridSettings.workspaceColumns
        val rows = LauncherGridSettings.workspaceRows
        assertEquals(LauncherGrid(6, 8), LauncherGridSettings.parse("6x8", workspace, rows))
        assertNull(LauncherGridSettings.parse("7x8", workspace, rows))
        assertNull(LauncherGridSettings.parse("6x8x9", workspace, rows))
        assertNull(LauncherGridSettings.parse(
            "6x8", LauncherGridSettings.folderColumns, LauncherGridSettings.folderRows,
        ))
    }

    @Test
    fun unknownNativeCellSizeDoesNotEnableAnOverride() {
        val grid = LauncherGrid(columns = 5, rows = 7)
        assertFalse(grid.fits(1272, 2800, 0, 224))
        assertFalse(grid.fits(1272, 2800, 224, -1))
    }
}
