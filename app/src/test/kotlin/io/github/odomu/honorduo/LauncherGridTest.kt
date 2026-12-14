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
    fun x70StockPresetsAllowSwitchAndRestoreWithoutExposingFiveCustomRows() {
        val saved = "4x6,5x5,5x6"
        val original = saved.split(',')
        val extended = original + "6x8"
        for (stock in original) {
            assertTrue(WorkspaceGridHook.supportsOptions(original, stock, stock, original))
            assertTrue(WorkspaceGridHook.supportsOptions(extended, "6x8", stock, original))
        }
        assertTrue(WorkspaceGridHook.canRestoreOptions(extended, saved))
        assertFalse(WorkspaceGridHook.canRestoreOptions(original, "4x6"))
        assertFalse(WorkspaceGridHook.supportsOptions(original + "5x5", "4x6", "4x6", original))
        assertFalse(WorkspaceGridHook.supportsOptions(original + "6x5", "4x6", "4x6", original))
        assertEquals("phone_5X5", WorkspaceGridHook.iconSizeKey("phone_6X8", "5x5", LauncherGrid(6, 8), original))
        assertNull(LauncherGridSettings.parse("5x5", LauncherGridSettings.workspaceColumns, LauncherGridSettings.workspaceRows))
    }

    @Test
    fun phonePresetsCanVaryButTheOriginalSelectionMustStayAvailable() {
        val native = listOf("4x6", "5x6")
        val extended = native + "5x8"
        assertTrue(WorkspaceGridHook.supportsOptions(native, "5x6", "5x6", native))
        assertTrue(WorkspaceGridHook.supportsOptions(extended, "5x8", "5x6", native))
        assertTrue(WorkspaceGridHook.canRestoreOptions(extended, native.joinToString(",")))
        assertFalse(WorkspaceGridHook.supportsOptions(native, "5x8", "5x6", native))
        assertFalse(WorkspaceGridHook.supportsOptions(extended, "5x8", "4x7", native))
        assertFalse(WorkspaceGridHook.supportsOptions(extended, "5x8", "5x8", native))
        assertFalse(WorkspaceGridHook.supportsOptions(native + "7x9", "5x6", "5x6", native))
        assertFalse(WorkspaceGridHook.canRestoreOptions(extended.reversed(), native.joinToString(",")))
    }

    @Test
    fun iconSizeUsesThePresetsOfThisLauncher() {
        val native = listOf("4x6", "5x8")
        assertTrue(WorkspaceGridHook.supportsOptions(native, "5x8", "5x8", native))
        assertEquals("phone_5X8", WorkspaceGridHook.iconSizeKey("phone_5X8", "4x6", LauncherGrid(5, 8), native))
        assertEquals("phone_4X6", WorkspaceGridHook.iconSizeKey("phone_5X6", "4x6", LauncherGrid(5, 6), native))
        assertFalse(WorkspaceGridHook.canRestoreOptions(native + "5x8", "4x6,5x8"))
    }

    @Test
    fun launcherWaitsForPortraitWindowAndDisplay() {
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
        assertEquals("phone_5X6_hidden_title", WorkspaceGridHook.iconSizeKey(custom, "5x6", requested, listOf("5x6")))
        assertEquals(custom, WorkspaceGridHook.iconSizeKey(custom, "5x6", null, listOf("5x6")))
        assertEquals(custom, WorkspaceGridHook.iconSizeKey(custom, "7x9", requested, listOf("5x6")))
        for (key in listOf("phone_6X8", "phone_5X6", "phone_unknown", "tablet_5X7")) {
            assertEquals(key, WorkspaceGridHook.iconSizeKey(key, "5x6", requested, listOf("5x6")))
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
