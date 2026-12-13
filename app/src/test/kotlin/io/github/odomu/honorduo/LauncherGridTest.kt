package io.github.odomu.honorduo

import io.github.odomu.honorduo.hook.launcher.WorkspaceGridHook
import io.github.odomu.honorduo.hook.launcher.LauncherRotation

import io.github.odomu.honorduo.model.LauncherGrid
import io.github.odomu.honorduo.model.LauncherGridSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherGridTest {
    @Test
    fun legacyLauncherWaitsForPortraitWindowAndDisplay() {
        assertFalse(LauncherRotation.portraitWindow(0, 0, 0))
        assertFalse(LauncherRotation.portraitWindow(1264, 2800, 1))
        assertFalse(LauncherRotation.portraitWindow(1264, 2800, 3))
        assertFalse(LauncherRotation.portraitWindow(2800, 1264, 0))
        assertFalse(LauncherRotation.portraitWindow(1264, 2800, null))
        assertTrue(LauncherRotation.portraitWindow(1264, 2800, 0))
        assertTrue(LauncherRotation.portraitWindow(1264, 2800, 2))
    }

    @Test
    fun leaveOtherLauncherProfilesAlone() {
        val requested = LauncherGrid(5, 7)
        val custom = "phone_5X7_hidden_title"
        assertEquals("phone_5X6_hidden_title", WorkspaceGridHook.iconSizeKey(custom, "5x6", requested))
        assertEquals(custom, WorkspaceGridHook.iconSizeKey(custom, "5x6", null))
        assertEquals(custom, WorkspaceGridHook.iconSizeKey(custom, "7x9", requested))
        for (key in listOf("phone_6X8", "phone_5X6", "phone_unknown", "tablet_5X7")) {
            assertEquals(key, WorkspaceGridHook.iconSizeKey(key, "5x6", requested))
        }
        val saved = "4x6,4x7,5x6"
        assertTrue(WorkspaceGridHook.canRestoreOptions(saved.split(',') + "5x7", saved))
        assertFalse(WorkspaceGridHook.canRestoreOptions(listOf("4x7", "4x6", "5x6"), saved))
        assertFalse(WorkspaceGridHook.canRestoreOptions(saved.split(',') + "7x9", saved))
    }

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
