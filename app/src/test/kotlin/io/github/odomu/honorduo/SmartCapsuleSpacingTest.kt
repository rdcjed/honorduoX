package io.github.odomu.honorduo
import io.github.odomu.honorduo.hook.core.SmartCapsuleSpacingHook
import org.junit.Assert.*
import org.junit.Test
class SmartCapsuleSpacingTest {
    @Test fun gapFollowsOverallWidth() {
        assertEquals(8f,SmartCapsuleSpacingHook.desiredGapDp(0),.001f)
        assertEquals(5f,SmartCapsuleSpacingHook.desiredGapDp(-20),.001f)
        assertEquals(12f,SmartCapsuleSpacingHook.desiredGapDp(20),.001f)
        assertEquals(5f,SmartCapsuleSpacingHook.desiredGapDp(-100),.001f)
        assertEquals(6.5f,SmartCapsuleSpacingHook.desiredGapDp(-10),.001f)
    }
    @Test fun equalGapPreservesNativeDimensionsAndCutout() {
        assertEquals(24f,SmartCapsuleSpacingHook.commonGap(310f,80f,42f,51f,24f,12f,9f)!!,.001f)
        assertEquals(15f,SmartCapsuleSpacingHook.commonGap(230f,80f,42f,51f,24f,12f,9f)!!,.001f)
    }
    @Test fun insufficientRoomDoesNotForcePlacement() {
        assertNull(SmartCapsuleSpacingHook.commonGap(200f,80f,42f,51f,24f,12f,9f))
        assertNull(SmartCapsuleSpacingHook.commonGap(200f,0f,42f,51f,24f,12f,9f))
        assertNull(SmartCapsuleSpacingHook.commonGap(Float.NaN,80f,42f,51f,24f,12f,9f))
    }
    @Test fun mixedTextAndImageMoveAsGroups() {
        val gap = SmartCapsuleSpacingHook.commonGap(320f,80f,44f,70f,15f,15f,9f)!!
        assertEquals(-15 to 15,SmartCapsuleSpacingHook.groupShifts(320f,30f,290f,gap))
        assertEquals(0 to 0,SmartCapsuleSpacingHook.groupShifts(320f,15f,305f,gap))
    }
    @Test fun initialAndRepeatedLayoutUseSameGeometry() {
        val first = SmartCapsuleSpacingHook.groupShifts(290f,30f,260f,15f)
        val next = SmartCapsuleSpacingHook.groupShifts(290f,30f,260f,15f)
        assertEquals(first,next)
        assertEquals(-15 to 15,first)
    }
}
