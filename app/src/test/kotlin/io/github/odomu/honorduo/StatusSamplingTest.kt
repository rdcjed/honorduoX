package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager
import io.github.odomu.honorduo.hook.tracker.FpsTicker
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.hook.tracker.BarVisibility
import io.github.odomu.honorduo.hook.tracker.BatteryPresence
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.CellSignalStrengthLteBuilder
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSubscriptionManager
import org.robolectric.shadows.SignalStrengthBuilder
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class StatusSamplingTest {
    @Before
    fun resetSettings() {
        // Robolectric clears the looper between tests, but these Kotlin objects
        // can outlive it. Cancel pending polls before publishing fresh settings.
        BarVisibility.update(false)
        ModuleConfig::class.java.getDeclaredMethod("publish", ModuleSettings::class.java)
            .apply { isAccessible = true }
            .invoke(ModuleConfig, ModuleSettings())
    }

    @Test
    fun signalChangesAfterCollapseWithoutFpsOrBatteryOrBarChanges() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.READ_PHONE_STATE)
        val tm = app.getSystemService(TelephonyManager::class.java)!!
        val subs = app.getSystemService(SubscriptionManager::class.java)!!
        ShadowSubscriptionManager.setDefaultDataSubscriptionId(5)
        shadowOf(subs).setActiveSubscriptionInfos(
            ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(5).setSimSlotIndex(0)
                .buildSubscriptionInfo(),
        )
        shadowOf(tm).setTelephonyManagerForSubscriptionId(5, tm)
        fun signal(dbm: Int) {
            val lte = CellSignalStrengthLteBuilder.newBuilder().setRsrp(dbm).build()
            shadowOf(tm).setSignalStrength(
                SignalStrengthBuilder.newBuilder().setCellSignalStrengths(listOf(lte)).build(),
            )
        }
        setConfig {
            enabled = true
            effectiveScope = Prefs.SCOPE_BIT_CC or Prefs.SCOPE_BIT_SHADE
            perfSignal = true
            perfFps = false
            screenshotSignal = false
            stackedSignal = false
        }
        val field = StatusState::class.java.getDeclaredField("sContextRef").apply { isAccessible = true }
        val previous = field.get(null)
        field.set(null, WeakReference(app))
        StatusState::class.java.getDeclaredField("sSimsDueAt").apply { isAccessible = true }.setLong(null, 0L)
        val main = shadowOf(Looper.getMainLooper())
        try {
            signal(-89)
            BarVisibility.update(true)
            val state = StatusState.Companion
            state.javaClass.getDeclaredMethod("startDataActivityTracking", Context::class.java)
                .apply { isAccessible = true }.invoke(state, app)
            val handler = privateField(StatusState::class.java, "sMainHandler") as Handler
            assertTrue(handler.hasCallbacks(privateField(StatusState::class.java, "dataActivityTick") as Runnable))
            main.idle()
            assertEquals("-89dBm", StatusState.signalText())
            ScopeTracker.onPanelType(1)
            signal(-90)
            main.idleFor(2100, TimeUnit.MILLISECONDS)
            assertEquals("-89dBm", StatusState.signalText())
            ScopeTracker.onPanelType(0)
            main.idle()
            assertEquals("-90dBm", StatusState.signalText())
            signal(-91)
            main.idleFor(2100, TimeUnit.MILLISECONDS)
            assertEquals("-91dBm", StatusState.signalText())
        } finally {
            setConfig { enabled = false }
            ScopeTracker.onPanelType(0)
            StatusState.onDataActivityDemandChanged()
            field.set(null, previous)
        }
    }

    @Test
    fun excludedPanelsResumeLeftReadoutsEvenIfTheNativeRowNeverHid() {
        val context = RuntimeEnvironment.getApplication()
        val state = StatusState.Companion
        val main = shadowOf(Looper.getMainLooper())
        setConfig {
            enabled = true
            effectiveScope = Prefs.SCOPE_BIT_CC or Prefs.SCOPE_BIT_SHADE
            leftReadouts = 36864
            perfSignal = true
            perfFps = true
            showMobileIndicator = false
            screenshotSignal = false
            stackedSignal = false
            perfRunning = true
            perfTemp = true
        }
        assertTrue(ModuleConfig.appearance().readoutOnLeft(Prefs.PART_FPS))
        assertTrue(ModuleConfig.appearance().readoutOnLeft(Prefs.PART_SIGNAL))
        BarVisibility.update(true)
        ShadowChoreographer.setPaused(true)
        FpsTicker.start(context)
        state.javaClass.getDeclaredMethod("startDataActivityTracking", Context::class.java)
            .apply { isAccessible = true }.invoke(state, context)
        fun checkPolling(fps: Boolean, signal: Boolean) {
            main.idle()
            val fpsHandler = privateField(FpsTicker::class.java, "main") as Handler
            val radioHandler = privateField(StatusState::class.java, "sMainHandler") as Handler
            assertEquals(fps, fpsHandler.hasCallbacks(privateField(FpsTicker::class.java, "pollRunnable") as Runnable))
            assertEquals(fps, privateField(FpsTicker::class.java, "callbackRunning"))
            assertEquals(signal, radioHandler.hasCallbacks(privateField(StatusState::class.java, "dataActivityTick") as Runnable))
            assertFalse(privateField(StatusState::class.java, "dataActivityListenerAttempted") as Boolean)
        }
        try {
            checkPolling(true, true)
            for (panel in listOf(1, 2, 3, 4, 1)) {
                ScopeTracker.onPanelType(panel)
                assertTrue(StatusBarRowManager.suppressed)
                checkPolling(false, false)
                ScopeTracker.onPanelType(0)
                assertFalse(StatusBarRowManager.suppressed)
                checkPolling(true, true)
            }
            ScopeTracker.onPanelType(1)
            BarVisibility.update(false)
            ScopeTracker.onPanelType(0)
            checkPolling(false, false)
            BarVisibility.update(true)
            checkPolling(true, true)
            setConfig { perfFps = false }
            FpsTicker.onDemandChanged()
            checkPolling(false, true)
        } finally {
            setConfig { enabled = false }
            ScopeTracker.onPanelType(0)
            BarVisibility.update(true)
            FpsTicker.onDemandChanged()
            StatusState.onDataActivityDemandChanged()
            ShadowChoreographer.setPaused(false)
        }
    }

    @Test
    fun trafficPollIsCancelledWhenHiddenAndOnlyRestartsForVisibleArrows() {
        BarVisibility.update(true)
        val state = StatusState.Companion
        val context = RuntimeEnvironment.getApplication()
        val handler = privateField(StatusState::class.java, "sMainHandler") as Handler
        val tick = privateField(StatusState::class.java, "dataActivityTick") as Runnable
        setConfig {
            enabled = true
            screenshotSignal = false
            signalMode = Prefs.SIGNAL_OUT_RING
            stackedSignal = true
            showMobileActivity = false
        }
        state.javaClass.getDeclaredMethod("startDataActivityTracking", Context::class.java)
            .apply { isAccessible = true }
            .invoke(state, context)
        try {
            assertFalse(handler.hasCallbacks(tick))
            setConfig { showMobileActivity = true }
            StatusState.onDataActivityDemandChanged()
            assertTrue(handler.hasCallbacks(tick))

            BarVisibility.update(false)
            assertFalse(handler.hasCallbacks(tick))
            BarVisibility.update(true)
            assertTrue(handler.hasCallbacks(tick))

            setConfig { showMobileActivity = false }
            StatusState.onDataActivityDemandChanged()
            assertFalse(handler.hasCallbacks(tick))
            setConfig { screenshotSignal = true }
            StatusState.onDataActivityDemandChanged()
            assertTrue(handler.hasCallbacks(tick))
        } finally {
            setConfig { enabled = false }
            StatusState.onDataActivityDemandChanged()
            BarVisibility.update(true)
        }
    }

    @Test
    fun bluetoothAndSignalReadoutsDoNotScheduleBatterySampling() {
        BarVisibility.update(true)
        val handler = privateField(BatteryPresence::class.java, "main") as Handler
        val tick = privateField(BatteryPresence::class.java, "watchdogTick") as Runnable
        setConfig {
            enabled = true
            btBatteryMode = Prefs.BT_BATTERY_DIGIT
            perfSignal = true
        }
        BatteryPresence.start(RuntimeEnvironment.getApplication())
        try {
            assertFalse(handler.hasCallbacks(tick))
            setConfig { perfVoltage = true }
            BatteryPresence.onVisibilityChanged()
            assertTrue(handler.hasCallbacks(tick))

            BarVisibility.update(false)
            assertFalse(handler.hasCallbacks(tick))
            BarVisibility.update(true)
            assertTrue(handler.hasCallbacks(tick))

            setConfig { perfVoltage = false }
            BatteryPresence.onVisibilityChanged()
            assertFalse(handler.hasCallbacks(tick))
        } finally {
            setConfig { enabled = false }
            BatteryPresence.onVisibilityChanged()
            BarVisibility.update(true)
        }
    }

    private fun setConfig(change: ModuleSettings.() -> Unit) {
        val settings = ModuleConfig.get().copy().apply(change)
        ModuleConfig::class.java.getDeclaredMethod("publish", ModuleSettings::class.java)
            .apply { isAccessible = true }
            .invoke(ModuleConfig, settings)
    }

    private fun privateField(owner: Class<*>, name: String): Any? =
        owner.getDeclaredField(name).apply { isAccessible = true }.get(null)
}
