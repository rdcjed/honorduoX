package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.os.Handler
import io.github.odomu.honorduo.hook.tracker.BarVisibility
import io.github.odomu.honorduo.hook.tracker.BatteryPresence
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class StatusSamplingTest {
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
