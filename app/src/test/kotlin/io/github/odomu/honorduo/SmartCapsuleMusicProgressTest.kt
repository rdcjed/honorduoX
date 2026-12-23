package io.github.odomu.honorduo
import io.github.odomu.honorduo.hook.core.SmartCapsuleMusicProgressHook
import org.junit.Assert.*
import org.junit.Test
class SmartCapsuleMusicProgressTest {
    @Test fun progressTrackMatchesWaveNotImageSlot() {
        assertEquals(51f,SmartCapsuleMusicProgressHook.progressTrackWidth(80f,51f),.001f)
        assertEquals(51.2f,SmartCapsuleMusicProgressHook.progressTrackWidth(80f,80f),.001f)
        assertEquals(51.2f,SmartCapsuleMusicProgressHook.progressTrackWidth(80f,0f),.001f)
        assertEquals(0f,SmartCapsuleMusicProgressHook.progressTrackWidth(0f,50f),.001f)
    }
    @Test fun nativeMediaKeyAllowsWinNullButRejectsOtherCapsules() {
        assertTrue(SmartCapsuleMusicProgressHook.acceptsNativeMediaKey(null))
        assertTrue(SmartCapsuleMusicProgressHook.acceptsNativeMediaKey("MediaCard"))
        assertFalse(SmartCapsuleMusicProgressHook.acceptsNativeMediaKey("TimerCard"))
        assertFalse(SmartCapsuleMusicProgressHook.acceptsNativeMediaKey("RecordingCard"))
    }
    @Test fun playingUsesMonotonicClockAndSpeed() {
        assertEquals(.25f, SmartCapsuleMusicProgressHook.fraction(10000,1000,1000,2500,1f,true)!!, .00001f)
        assertEquals(.4f, SmartCapsuleMusicProgressHook.fraction(10000,1000,1000,2500,2f,true)!!, .00001f)
    }
    @Test fun pausedDoesNotAdvance() {
        assertEquals(.1f, SmartCapsuleMusicProgressHook.fraction(10000,1000,1000,2500,1f,false)!!, .00001f)
    }
    @Test fun unknownAndOutOfRangeAreSafe() {
        assertNull(SmartCapsuleMusicProgressHook.fraction(0,0,100,200,1f,true))
        assertNull(SmartCapsuleMusicProgressHook.fraction(10000,-1,100,200,1f,true))
        assertEquals(1f, SmartCapsuleMusicProgressHook.fraction(10000,12000,100,200,1f,true)!!, .00001f)
        assertEquals(.1f, SmartCapsuleMusicProgressHook.fraction(10000,1000,200,100,1f,true)!!, .00001f)
    }
}
