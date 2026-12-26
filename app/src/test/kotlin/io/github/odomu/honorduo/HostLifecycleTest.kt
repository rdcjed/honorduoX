package io.github.odomu.honorduo

import android.app.Application
import android.media.session.MediaController
import android.media.session.MediaSession
import android.os.Handler
import android.view.Display
import android.widget.ImageView
import io.github.odomu.honorduo.hook.core.SmartCapsuleMusicProgressHook
import io.github.odomu.honorduo.hook.tracker.SpeedSampler
import io.github.odomu.honorduo.hook.tracker.WeatherManager
import io.github.odomu.honorduo.hook.tracker.WifiPresence
import io.github.odomu.honorduo.hook.tracker.ScreenStateTracker
import org.json.JSONObject
import org.json.JSONArray
import org.robolectric.Shadows.shadowOf
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.Speed
import java.lang.ref.WeakReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class HostLifecycleTest {
    @Test fun virtualDisplayWakefulnessDoesNotOverrideASleepingPrimaryScreen() {
        for (state in listOf(Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND,
            Display.STATE_ON_SUSPEND)) {
            assertFalse(ScreenStateTracker.screenActive(state, true))
        }
        assertTrue(ScreenStateTracker.screenActive(Display.STATE_ON, false))
        assertTrue(ScreenStateTracker.screenActive(null, true))
        assertFalse(ScreenStateTracker.screenActive(Display.STATE_UNKNOWN, false))
    }

    @Test fun weatherRejectsMalformedProviderValuesAndConvertsExplicitUnits() {
        val today = JSONObject().put("day_index", 1).put("current_temperature", 32)
        val data = JSONObject().put("weather", JSONArray().put(today)).put("temp_unit", "F")
        assertNull(WeatherManager.parseWeather(data, 0))
        today.put("weather_icon", 7)
        assertEquals(WeatherManager.WeatherData("阴", 0), WeatherManager.parseWeather(data, 0))
        today.put("current_temperature", "Infinity")
        assertNull(WeatherManager.parseWeather(data, 0))
        today.put("current_temperature", -999)
        assertNull(WeatherManager.parseWeather(data, 0))
        data.put("temp_unit", "C")
        today.put("current_temperature", 46).put("weather_native_des", "晴")
        assertEquals(46, WeatherManager.parseWeather(data, 0)?.tempC)
    }

    @Test fun weatherFallbackDoesNotConfuseHighCelsiusWithFahrenheit() {
        assertEquals(46, WeatherManager.temperatureC("46"))
        assertEquals(46, WeatherManager.temperatureC("46°C"))
        assertEquals(8, WeatherManager.temperatureC("46°F"))
        assertEquals(0, WeatherManager.temperatureC("32 ℉"))
        assertNull(WeatherManager.temperatureC("999"))
        assertNull(WeatherManager.temperatureC("NaN"))
    }

    @Test fun repeatedStartsRegisterOneWifiListenerAndScreenOffCancelsDelayedWork() {
        val app = RuntimeEnvironment.getApplication()
        val listeners = ScreenStateTracker.javaClass.getDeclaredField("listeners").apply { isAccessible = true }
            .get(ScreenStateTracker) as Collection<*>
        WifiPresence.start(app)
        val size = listeners.size
        repeat(1_000) { WifiPresence.start(app) }
        assertEquals(size, listeners.size)
        val type = WifiPresence.javaClass
        val schedule = type.getDeclaredMethod("scheduleRefresh").apply { isAccessible = true }
        val handler = type.getDeclaredField("main").apply { isAccessible = true }.get(WifiPresence) as Handler
        val recheck = type.getDeclaredField("recheck").apply { isAccessible = true }.get(WifiPresence) as Runnable
        val reconcile = type.getDeclaredField("reconcile").apply { isAccessible = true }.get(WifiPresence) as Runnable
        repeat(10_000) { schedule.invoke(WifiPresence) }
        assertTrue(handler.hasCallbacks(reconcile))
        shadowOf(handler.looper).idle()
        assertTrue(handler.hasCallbacks(recheck))
        schedule.invoke(WifiPresence)
        ScreenStateTracker.javaClass.getDeclaredMethod("notifyListeners", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(ScreenStateTracker, false)
        assertFalse(handler.hasCallbacks(recheck))
        assertFalse(handler.hasCallbacks(reconcile))
    }

    @Test fun detachingAndFailingNetworkListenersDoNotBreakDeliveryOrLeaveTicks() {
        val context = RuntimeEnvironment.getApplication()
        val sampler = SpeedSampler
        val type = sampler.javaClass
        val tick = type.getDeclaredField("tick").apply { isAccessible = true }.get(sampler) as Runnable
        val handler = type.getDeclaredField("main").apply { isAccessible = true }.get(sampler) as Handler
        var received = 0
        val clients = List(8) { index ->
            object : SpeedSampler.Listener {
                override fun onSpeed(value: Speed?) {
                    if (value == null) return
                    received++
                    sampler.unsubscribe(this)
                    if (index % 2 == 0) error("view already removed")
                }
            }
        }
        clients.forEach { sampler.subscribe(it, context, DecorSettings.Default) }
        assertTrue(handler.hasCallbacks(tick))
        type.getDeclaredMethod("dispatch", Speed::class.java).apply { isAccessible = true }
            .invoke(sampler, Speed(1.0, 2.0))
        assertEquals(clients.size, received)
        assertFalse(handler.hasCallbacks(tick))
    }

    @Test fun lateSessionDestructionKeepsTheNewTokenAndCurrentSessionCanStillDetach() {
        val app = RuntimeEnvironment.getApplication()
        val first = MediaSession(app, "first")
        val next = MediaSession(app, "next")
        val hook = SmartCapsuleMusicProgressHook
        val type = hook.javaClass
        fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }
        val token = field("token")
        val ref = field("bindingRef")
        val oldRef = ref.get(hook)
        val oldToken = token.get(hook)
        try {
            val lineType = type.declaredClasses.single { it.simpleName == "ProgressLine" }
            val line = lineType.getDeclaredConstructor(Float::class.javaPrimitiveType).apply { isAccessible = true }
                .newInstance(1f)
            val bindingType = type.declaredClasses.single { it.simpleName == "Binding" }
            val binding = bindingType.declaredConstructors.single().apply { isAccessible = true }
                .newInstance(ImageView(app), first.sessionToken, first.controller, line)
            val callback = bindingType.getDeclaredField("callback").apply { isAccessible = true }
                .get(binding) as MediaController.Callback
            val active = WeakReference(binding)
            ref.set(hook, active)
            token.set(hook, next.sessionToken)
            callback.onSessionDestroyed()
            assertEquals(next.sessionToken, token.get(hook))
            token.set(hook, first.sessionToken)
            callback.onSessionDestroyed()
            assertNull(token.get(hook))
            assertNull(active.get())
        } finally {
            ref.set(hook, oldRef)
            token.set(hook, oldToken)
            first.release()
            next.release()
        }
    }
}
