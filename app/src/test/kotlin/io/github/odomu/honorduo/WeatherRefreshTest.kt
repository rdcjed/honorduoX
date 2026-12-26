package io.github.odomu.honorduo

import io.github.odomu.honorduo.hook.tracker.WeatherRefresh
import org.junit.Assert.*
import org.junit.Test

class WeatherRefreshTest {
    @Test fun readNotificationsCannotCauseUnboundedRequeryAndRecoveryIsNotLost() {
        val cache = WeatherRefresh()
        assertTrue(cache.begin(0))
        repeat(1000) { cache.invalidate() }
        cache.finish(2, true)
        assertTrue(cache.begin(5_002))
        repeat(1000) { cache.invalidate() }
        cache.finish(5_003, true)
        assertNull(cache.retryDelay(5_003))
        assertFalse(cache.needsRecovery())
        for (i in 1..3) {
            cache.invalidate()
            assertTrue(cache.begin(i * 60_000L))
            cache.finish(i * 60_000L, false)
        }
        assertTrue(cache.needsRecovery())
        assertNull(cache.retryDelay(180_001))
        cache.invalidate()
        assertEquals(4_999L, cache.retryDelay(180_001))
        assertTrue(cache.begin(185_000))
        cache.finish(185_001, true)
        assertFalse(cache.needsRecovery())
        assertNull(cache.retryDelay(185_002))
    }

    @Test fun successCachesForThirtyMinutesAndFailureCannotExtendTheOldReading() {
        val cache = WeatherRefresh()
        assertTrue(cache.begin(0))
        assertFalse(cache.begin(1))
        cache.finish(10, true)
        assertNull(cache.retryDelay(11))
        assertFalse(cache.begin(1_800_009))
        assertTrue(cache.begin(1_800_010))
        cache.finish(1_800_020, false)
        assertEquals(60_000L, cache.retryDelay(1_800_020))
        assertFalse(cache.expired(3_600_009))
        assertTrue(cache.expired(3_600_010))
        assertTrue(cache.begin(3_600_010))
        cache.finish(3_600_011, true)
        assertFalse(cache.expired(3_600_012))
        assertNull(cache.retryDelay(3_600_012))
    }

    @Test fun failureRetriesOnlyTwiceAndVisibilityChangesCannotBypassCooldown() {
        val cache = WeatherRefresh()
        assertTrue(cache.begin(0))
        cache.finish(0, false)
        assertFalse(cache.begin(59_999))
        assertTrue(cache.begin(60_000))
        cache.finish(60_000, false)
        assertEquals(300_000L, cache.retryDelay(60_000))
        assertTrue(cache.begin(360_000))
        cache.finish(360_000, false)
        assertNull(cache.retryDelay(360_000))
        assertFalse(cache.begin(360_001))
        cache.invalidate()
        assertTrue(cache.begin(366_000))
    }

    @Test fun coalescesProviderEventsAndAllowsInterruptedReadsToResume() {
        val cache = WeatherRefresh()
        assertTrue(cache.begin(1))
        repeat(20) {
            cache.invalidate()
            assertFalse(cache.begin(2))
        }
        cache.finish(3, true)
        assertEquals(5_000L, cache.retryDelay(3))
        assertTrue(cache.begin(5_003))
        cache.cancel()
        assertTrue(cache.begin(5_004))
        cache.finish(5_005, true)
        cache.invalidate()
        assertFalse(cache.begin(5_006))
        assertTrue(cache.begin(10_004))
    }
}
