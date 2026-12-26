package io.github.odomu.honorduo
import io.github.odomu.honorduo.hook.core.SmartCapsuleMusicProgressHook
import org.junit.Assert.*
import org.junit.Test
class SmartCapsuleMusicProgressTest {
    @Test fun transientErrorsBackOffAndStopUntilSessionOrSettingChanges() {
        val recovery = SmartCapsuleMusicProgressHook.Recovery()
        val error = IllegalStateException("stale media session")
        assertEquals(500L, recovery.failed(error, 0L))
        assertEquals(2_000L, recovery.failed(error, 600L))
        assertNull(recovery.failed(error, 2800L))
        assertTrue(recovery.paused)
        assertNull(recovery.failed(error, 60_000L))
        recovery.resetSession()
        assertFalse(recovery.paused)
        assertEquals(500L, recovery.failed(error, 61_000L))
        assertEquals(500L, recovery.failed(error, 100_000L))
    }

    @Test fun missingNativeMembersNeverTriggerARetryLoop() {
        val recovery = SmartCapsuleMusicProgressHook.Recovery()
        assertNull(recovery.failed(NoSuchFieldException(), 1L))
        recovery.resetSession()
        assertTrue(recovery.incompatible)
        assertNull(recovery.failed(IllegalStateException(), 2L))
    }

    @Test fun ringFitsNativeWaveSlot() {
        val ring = SmartCapsuleMusicProgressHook.ringGeometry(80f,42f,2.8f)!!
        assertEquals(40f,ring.cx,.001f)
        assertEquals(21f,ring.cy,.001f)
        assertTrue(ring.radius+ring.stroke/2f < 21f)
        val scale = SmartCapsuleMusicProgressHook.ringWaveScale(51f,29f,ring.innerRadius)
        assertTrue(scale in 0.1f..1f)
        assertTrue(kotlin.math.sqrt((51f*scale/2)*(51f*scale/2)+(29f*scale/2)*(29f*scale/2)) <= ring.innerRadius+.001f)
        assertNull(SmartCapsuleMusicProgressHook.ringGeometry(80f,4f,2.8f))
        assertEquals(0f,SmartCapsuleMusicProgressHook.ringWaveScale(0f,20f,8f),.001f)
    }
    @Test fun largeRingFitsPillWithoutExpandingWaveSlot() {
        assertEquals(42f,SmartCapsuleMusicProgressHook.ringDiameter(80f,42f,42f,2.8f),.001f)
        val diameter = SmartCapsuleMusicProgressHook.ringDiameter(80f,42f,92f,2.8f)
        assertTrue(diameter in 55f..65f)
        assertTrue(diameter < 80f && diameter < 92f)
    }
    @Test fun linearAndRingAreCompatibleDefaults() {
        val settings = io.github.odomu.honorduo.model.ModuleSettings()
        assertEquals(0,settings.smartCapsuleMusicProgressStyle)
        assertEquals(0,io.github.odomu.honorduo.model.Prefs.normalizeSmartCapsuleProgressStyle(-1))
        assertEquals(1,io.github.odomu.honorduo.model.Prefs.normalizeSmartCapsuleProgressStyle(1))
    }
    @Test fun waveRingFitsSameOuterBoundsAndProtectsSpectrum() {
        val normal = SmartCapsuleMusicProgressHook.ringGeometry(58f,58f,2.8f)!!
        val wave = SmartCapsuleMusicProgressHook.ringGeometry(58f,58f,2.8f,true)!!
        assertEquals(normal.radius,wave.radius,.001f)
        assertTrue(wave.innerRadius < normal.innerRadius && wave.innerRadius > 0f)
        val shape = io.github.odomu.honorduo.model.SmartCapsuleProgressShape
        assertEquals(wave.radius,shape.waveRadius(wave.radius,0.0),.001f)
        assertEquals(shape.waveInnerCenterRadius(wave.radius),shape.waveRadius(wave.radius,Math.PI/10),.001f)
        for (i in 0..360) {
            val r = shape.waveRadius(wave.radius,i*Math.PI/180)
            assertTrue(r <= wave.radius+.001f && r >= wave.innerRadius)
        }
        assertEquals(2,io.github.odomu.honorduo.model.Prefs.normalizeSmartCapsuleProgressStyle(2))
        assertEquals(0,io.github.odomu.honorduo.model.Prefs.normalizeSmartCapsuleProgressStyle(3))
    }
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
    @Test fun nativeVisibilityMayLeadOrLagActiveHostDuringSwitch() {
        assertTrue(SmartCapsuleMusicProgressHook.nativeMediaVisible(false,true))
        assertTrue(SmartCapsuleMusicProgressHook.nativeMediaVisible(true,false))
        assertFalse(SmartCapsuleMusicProgressHook.nativeMediaVisible(false,false))
    }
    @Test fun staleMediaDataCannotReplaceSelectedPlayer() {
        assertTrue(SmartCapsuleMusicProgressHook.matchesNativeSelection("player.a",0,"player.a",0))
        assertFalse(SmartCapsuleMusicProgressHook.matchesNativeSelection("player.a",0,"player.b",0))
        assertFalse(SmartCapsuleMusicProgressHook.matchesNativeSelection("player.a",0,"player.a",10))
        assertFalse(SmartCapsuleMusicProgressHook.matchesNativeSelection("",0,"player.a",0))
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
