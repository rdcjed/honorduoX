package io.github.odomu.honorduo

import io.github.odomu.honorduo.hook.statusbar.StatusIconSpacing
import org.junit.Assert.assertEquals
import org.junit.Test

class RightIconOpticalBalanceTest {
    @Test fun narrowsWideGapsAndWidensTightOnesRatherThanScalingIcons() {
        assertEquals(-3, StatusIconSpacing.opticalCorrection(14f, 11, 10))
        assertEquals(2, StatusIconSpacing.opticalCorrection(9f, 11, 10))
        assertEquals(0, StatusIconSpacing.opticalCorrection(11.4f, 11, 10))
    }

    @Test fun boundsCorrectionsForUnusualLayouts() {
        assertEquals(-10, StatusIconSpacing.opticalCorrection(31f, 11, 10))
        assertEquals(10, StatusIconSpacing.opticalCorrection(-4f, 11, 10))
    }
}
