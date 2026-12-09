package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.DisplayWidthRestore
import io.github.odomu.honorduo.model.DisplayWidthSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DisplayWidthRestoreTest {
    @Test
    fun missingOrInvalidSettingDoesNotReadOrChangeTheDisplay() {
        for (saved in listOf(null, 0, 319, 721)) {
            val restore = DisplayWidthRestore({ saved }, { error("No display query expected") }, { error("No change expected") })
            assertNull(restore.restore())
        }
    }

    @Test
    fun restores460AfterAStartupResetAndSkipsSubsequentMatchingChecks() {
        var density = 476
        val writes = mutableListOf<Int>()
        val restore = DisplayWidthRestore({ 460 }, { DisplayWidthRestore.DisplaySize(1272, 2800, density) }, {
            density = it
            writes.add(it)
        })
        assertEquals(442, restore.restore())
        repeat(7) { assertNull(restore.restore()) }
        assertEquals(listOf(442), writes)
    }

    @Test
    fun alreadyCorrectWidthDoesNotWrite() {
        val restore = DisplayWidthRestore({ 460 }, { DisplayWidthRestore.DisplaySize(1272, 2800, 442) }, {
            error("Correct density must be left alone")
        })
        assertNull(restore.restore())
    }

    @Test
    fun respectsRotationResolutionAndOtherSavedWidths() {
        for ((width, expected) in listOf(427 to 476, 460 to 442, 480 to 424)) {
            var applied = 0
            val restore = DisplayWidthRestore({ width }, { DisplayWidthRestore.DisplaySize(2800, 1272, 560) }, { applied = it })
            assertEquals(expected, restore.restore())
            assertEquals(expected, applied)
        }
        assertEquals(360, DisplayWidthSettings.densityFor(1080, 480))
    }

    @Test
    fun resetToDefaultDuringDisplayQueryCancelsTheOldRequest() {
        var saved: Int? = 460
        val restore = DisplayWidthRestore({ saved }, {
            saved = null
            DisplayWidthRestore.DisplaySize(1272, 2800, 560)
        }, { error("A removed setting must not be restored") })
        assertNull(restore.restore())
    }

    @Test
    fun updatedWidthDuringDisplayQueryCancelsTheStaleRequest() {
        var saved = 460
        val writes = mutableListOf<Int>()
        val restore = DisplayWidthRestore({ saved }, {
            saved = 480
            DisplayWidthRestore.DisplaySize(1272, 2800, 560)
        }, { writes.add(it) })
        assertNull(restore.restore())
        assertEquals(424, restore.restore())
        assertEquals(listOf(424), writes)
    }

    @Test
    fun unavailableDisplayAndInvalidDimensionsAreIgnored() {
        assertNull(DisplayWidthRestore({ 460 }, { null }, { error("No display") }).restore())
        for (display in listOf(DisplayWidthRestore.DisplaySize(0, 2800, 560),
            DisplayWidthRestore.DisplaySize(1272, 2800, 0))) {
            assertNull(DisplayWidthRestore({ 460 }, { display }, { error("Invalid display") }).restore())
        }
        assertEquals(Int.MAX_VALUE / 2, DisplayWidthSettings.densityFor(Int.MAX_VALUE, 320))
    }

    @Test
    fun failedServiceCallCanRecoverAtTheNextStartupEvent() {
        var unavailable = true
        val restore = DisplayWidthRestore({ 460 }, { DisplayWidthRestore.DisplaySize(1272, 2800, 560) }, {
            if (unavailable) error("Window service not ready")
        })
        assertThrows(IllegalStateException::class.java) { restore.restore() }
        unavailable = false
        assertEquals(442, restore.restore())
    }
}
