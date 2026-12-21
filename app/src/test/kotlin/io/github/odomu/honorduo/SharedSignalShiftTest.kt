package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.GroupHorizontalShift
import io.github.odomu.honorduo.model.SharedSignalShift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedSignalShiftTest {
    @Test fun alternateHostsCannotAdvanceThePhaseTwiceDuringAHandoff() {
        val shift = SharedSignalShift(30_000)
        assertEquals(0, shift.offset)
        assertTrue(shift.advance(30_000))
        assertEquals(1, shift.offset)
        assertFalse(shift.advance(30_200))
        assertFalse(shift.advance(59_999))
        assertFalse(shift.advance(60_000)) // next cell has the same x coordinate
        assertFalse(shift.advance(60_200))
        assertEquals(1, shift.offset)
        assertTrue(shift.advance(90_000))
        assertEquals(0, shift.offset)
        assertFalse(shift.advance(90_150))
        assertTrue(shift.advance(120_000))
        assertEquals(-1, shift.offset)
    }

    @Test fun disablingBurnInReturnsEveryHostToTheNativeAnchor() {
        val shift = SharedSignalShift(30_000)
        shift.advance(30_000)
        shift.reset()
        assertEquals(0, shift.offset)
        assertTrue(shift.advance(90_000))
        assertEquals(1, shift.offset)
    }
    @Test fun groupShiftDoesNotAccumulateAndRestoresTheHostTranslation() {
        val shift = GroupHorizontalShift()
        assertEquals(13f, shift.update(10f, 3f), 0f)
        assertEquals(13f, shift.update(13f, 3f), 0f)
        assertEquals(7f, shift.update(13f, -3f), 0f)
        assertEquals(10f, shift.update(7f, 0f), 0f)
    }

    @Test fun hostAnimationCanTakeBackTheTransform() {
        val shift = GroupHorizontalShift()
        assertEquals(3f, shift.update(0f, 3f), 0f)
        assertEquals(23f, shift.update(20f, 3f), 0f)
        assertEquals(40f, shift.update(40f, 0f), 0f)
    }
}
