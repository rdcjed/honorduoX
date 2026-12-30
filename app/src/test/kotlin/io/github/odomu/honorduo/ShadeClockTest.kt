package io.github.odomu.honorduo

import android.app.Application
import android.os.Handler
import android.os.Looper
import io.github.odomu.honorduo.hook.core.ClockSlot
import io.github.odomu.honorduo.hook.core.ShadeClock
import io.github.odomu.honorduo.hook.core.ShadeClockTicker
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.hook.core.ShadeClockLayout
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class ShadeClockTest {
    @Test fun secondsFollowTheVisibleHeaderThroughSwipesAndRebounds() {
        val handler = Handler(Looper.getMainLooper())
        val calls = mutableListOf<Boolean>()
        val ticker = ShadeClockTicker(handler) { calls.add(it) }
        fun change(type: Int, screenOn: Boolean = true, enabled: Boolean = true) {
            ScopeTracker.onPanelType(type)
            ticker.setActive(ShadeClock.shouldShowSeconds(screenOn, enabled))
        }
        try {
            change(3)
            assertTrue(calls.isEmpty())
            assertFalse(handler.hasCallbacks(ticker))
            for ((shade, controls) in listOf(1 to 2, 1 to 4)) {
                calls.clear()
                change(shade)
                change(5)
                change(shade) // Cancel a swipe out of notifications.
                change(5)
                assertEquals(listOf(true), calls)
                assertTrue(handler.hasCallbacks(ticker))
                change(controls)
                assertEquals(listOf(true, false), calls)
                assertFalse(handler.hasCallbacks(ticker))

                change(5) // Prepare the clock before the notification page settles.
                assertTrue(handler.hasCallbacks(ticker))
                change(controls)
                assertFalse(handler.hasCallbacks(ticker))
                change(5)
                ticker.refresh() // A minute change arrives during the swipe.
                change(shade)
                assertEquals(listOf(true, false, true, false, true, true), calls)
                change(0)
                assertFalse(handler.hasCallbacks(ticker))
            }
            change(5)
            change(5, screenOn = false)
            assertFalse(handler.hasCallbacks(ticker))
            change(5)
            assertTrue(handler.hasCallbacks(ticker))
            change(5, enabled = false)
            assertFalse(handler.hasCallbacks(ticker))
        } finally {
            ticker.setActive(false)
            ScopeTracker.onPanelType(0)
        }
    }

    @Test fun closingOrReopeningInsideDisplayDoesNotLeaveAnOrphanTick() {
        val handler = Handler(Looper.getMainLooper())
        lateinit var ticker: ShadeClockTicker
        var close = true
        var calls = 0
        ticker = ShadeClockTicker(handler) { seconds ->
            if (seconds) {
                calls++
                if (close) ticker.setActive(false)
            }
            true
        }
        repeat(50) { ticker.setActive(true) }
        assertEquals(50, calls)
        assertFalse(handler.hasCallbacks(ticker))
        close = false
        ticker.setActive(true)
        assertTrue(handler.hasCallbacks(ticker))
        ticker.setActive(false)
        assertFalse(handler.hasCallbacks(ticker))
    }

    @Test fun excludedShadeStopsSecondsWithoutChangingTheStoredSwitch() {
        val settings = ModuleSettings.defaults().apply { enabled = true; shadeSeconds = true }
        val handler = Handler(Looper.getMainLooper())
        val ticker = ShadeClockTicker(handler) { true }
        fun change(type: Int, scope: Int) {
            settings.effectiveScope = scope
            ScopeTracker.onPanelType(type)
            val a = StatusAppearance.of(settings)
            ticker.setActive(ShadeClock.shouldShowSeconds(true, ShadeClock.secondsEnabled(a)))
        }
        try {
            change(1, Prefs.SCOPE_BIT_CC)
            assertTrue(handler.hasCallbacks(ticker))
            change(1, Prefs.SCOPE_BIT_SHADE)
            assertFalse(handler.hasCallbacks(ticker))
            change(5, Prefs.SCOPE_BIT_SHADE)
            assertFalse(handler.hasCallbacks(ticker))
            change(4, Prefs.SCOPE_BIT_KEYGUARD)
            change(5, Prefs.SCOPE_BIT_KEYGUARD)
            assertFalse(handler.hasCallbacks(ticker))
            change(1, Prefs.SCOPE_ALL)
            assertTrue(handler.hasCallbacks(ticker))
            assertTrue(settings.shadeSeconds)
        } finally {
            ticker.setActive(false)
            ScopeTracker.onPanelType(0)
        }
    }

    @Test fun shadeSecondsAreIndependentAndSurvivePreferenceAndBundleChanges() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("shadeClock", 0)
        prefs.edit().putBoolean(Prefs.KEY_CLOCK_SECONDS, true).commit()
        val baseline = ModuleSettings.from(prefs)
        assertFalse(baseline.shadeSeconds)
        prefs.edit().putBoolean(Prefs.KEY_SHADE_SECONDS, true).commit()
        val settings = ModuleSettings.from(prefs)
        assertNotEquals(baseline, settings)
        assertTrue(settings.copy().shadeSeconds)
        assertTrue(ModuleSettings.fromBundle(settings.toBundle()).shadeSeconds)
        assertTrue(baseline.applyKeyFrom(settings, Prefs.KEY_SHADE_SECONDS))
        assertTrue(baseline.shadeSeconds)
        baseline.enabled = true
        baseline.clockSeconds = false
        assertTrue(StatusAppearance.of(baseline).shadeSeconds)
        baseline.enabled = false
        assertFalse(StatusAppearance.of(baseline).shadeSeconds)
    }

    @Test fun opensImmediatelyAndSchedulesOnlyOneTickUntilClosed() {
        val handler = Handler(Looper.getMainLooper())
        val calls = mutableListOf<Boolean>()
        val ticker = ShadeClockTicker(handler) { calls.add(it) }
        repeat(20) { ticker.setActive(true) }
        assertEquals(listOf(true), calls)
        assertTrue(handler.hasCallbacks(ticker))
        shadowOf(handler.looper).runOneTask()
        assertEquals(listOf(true, true), calls)
        ticker.refresh()
        ticker.setActive(false)
        assertFalse(handler.hasCallbacks(ticker))
        ticker.refresh()
        shadowOf(handler.looper).idleFor(2, TimeUnit.SECONDS)
        assertEquals(listOf(true, true, true, false), calls)
        ticker.setActive(true)
        assertTrue(handler.hasCallbacks(ticker))
        ticker.setActive(false)
        assertFalse(handler.hasCallbacks(ticker))
    }

    @Test fun preservesNativeSizeWhenThereIsRoomAndFitsDateOnNarrowerPanels() {
        assertEquals(1f, ShadeClockLayout.scaleFor(1150, 400f, 450f, 3f), 0f)
        val fitted = ShadeClockLayout.scaleFor(960, 545f, 430f, 2.65f)
        assertTrue(fitted in 0.70f..0.87f)
        assertEquals(fitted, ShadeClockLayout.scaleFor(1920, 1090f, 860f, 5.3f), 0.001f)
        assertEquals(0.625f, ShadeClockLayout.scaleFor(600, 550f, 430f, 2.65f), 0f)
        assertEquals(1f, ShadeClockLayout.scaleFor(0, 550f, 430f, 2.65f), 0f)
    }

    @Test fun secondsReuseOneWidthAndRestoreOriginalModifier() {
        val original = Any()
        var builds = 0
        val slot = ClockSlot { base, dp ->
            assertSame(original, base)
            builds++
            base to dp
        }
        val fixed = slot.applyTo(original, 144f)
        repeat(60) {
            assertSame(fixed, slot.applyTo(original, 144f))
            assertSame(fixed, slot.applyTo(fixed, 144f))
        }
        assertEquals(1, builds)
        val rotated = slot.applyTo(fixed, 120f)
        assertNotSame(fixed, rotated)
        assertEquals(2, builds)
        assertSame(original, slot.applyTo(rotated, null))
    }

    @Test fun unsupportedWidthModifierFallsBackToNativeLayout() {
        val original = Any()
        val slot = ClockSlot { _, _ -> null }
        assertSame(original, slot.applyTo(original, 144f))
    }

    @Test fun incompatibleFormatterStopsWithoutRetrying() {
        val handler = Handler(Looper.getMainLooper())
        val ticker = ShadeClockTicker(handler) { error("unsupported host") }
        ticker.setActive(true)
        assertFalse(handler.hasCallbacks(ticker))
    }
}
