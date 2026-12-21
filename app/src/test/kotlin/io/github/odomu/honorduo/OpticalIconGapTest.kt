package io.github.odomu.honorduo

import io.github.odomu.honorduo.hook.statusbar.StatusIconSpacing
import org.junit.Assert.assertEquals
import org.junit.Test

class OpticalIconGapTest {
    @Test
    fun unequalOpticalGapsShrinkToTheSameTargetWithoutAddingSpace() {
        assertEquals(7, StatusIconSpacing.excessGap(0, -15, 8))
        assertEquals(3, StatusIconSpacing.excessGap(2, -9, 8))
        assertEquals(0, StatusIconSpacing.excessGap(0, -6, 8))
        assertEquals(0, StatusIconSpacing.excessGap(0, 0, 8))
    }
}