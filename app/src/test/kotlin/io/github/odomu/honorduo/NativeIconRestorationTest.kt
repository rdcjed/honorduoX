package io.github.odomu.honorduo

import android.app.Application
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import io.github.odomu.honorduo.hook.statusbar.StatusBarIconManager
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class NativeIconRestorationTest {
    private class TestStatusBarIconView(@JvmField val mSlot: String) :
        View(RuntimeEnvironment.getApplication())

    @Test fun saverMarkerDoesNotChangeBatteryVisibilityOrPowerState() {
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            decor = decor.change(Decor.HidePowerSaveIcon, 1)
        }
        val on = StatusAppearance(settings)
        val inner = ImageView(RuntimeEnvironment.getApplication()).apply { imageAlpha = 175 }
        val outer = ImageView(RuntimeEnvironment.getApplication()).apply { visibility = View.GONE }
        val slot = TestStatusBarIconView("powersavingmode")
        val battery = TestStatusBarIconView("battery")
        StatusBarIconManager.settleSlotIcon(slot, on)
        StatusBarIconManager.settleSlotIcon(battery, on)
        assertEquals(View.VISIBLE, battery.visibility)
        assertEquals(View.GONE, slot.visibility)
        repeat(2) {
            StatusBarIconManager.trackSaverImage(inner, on)
            StatusBarIconManager.trackSaverImage(outer, on)
        }
        assertEquals(0, inner.imageAlpha)
        assertEquals(0, outer.imageAlpha)
        assertEquals(View.VISIBLE, inner.visibility)
        assertEquals(View.GONE, outer.visibility)
        inner.visibility = View.GONE
        outer.visibility = View.VISIBLE
        settings.enabled = false
        StatusBarIconManager.applyIconVisibility(StatusAppearance(settings))
        assertEquals(175, inner.imageAlpha)
        assertEquals(255, outer.imageAlpha)
        assertEquals(View.GONE, inner.visibility)
        assertEquals(View.VISIBLE, outer.visibility)
        assertEquals(View.VISIBLE, slot.visibility)
    }

    @Test
    fun geekOnlyHidesItsOwnSlotAndRestoresHostVisibility() {
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            replaceStatusIcon = false
            hideGeekIcon = true
        }
        val on = StatusAppearance(settings)
        listOf("coolingfan", "performance_turbo", "alarm_clock", "geekmode_extra").forEach { slot ->
            val other = TestStatusBarIconView(slot)
            StatusBarIconManager.settleSlotIcon(other, on)
            assertEquals(slot, View.VISIBLE, other.visibility)
        }
        for (initial in listOf(View.VISIBLE, View.INVISIBLE, View.GONE)) {
            val geek = TestStatusBarIconView("geekmode").apply { visibility = initial }
            repeat(2) { StatusBarIconManager.settleSlotIcon(geek, on) }
            assertEquals(View.GONE, geek.visibility)
            StatusBarIconManager.settleSlotIcon(geek, StatusAppearance(settings.copy().apply { hideGeekIcon = false }))
            assertEquals(initial, geek.visibility)
            StatusBarIconManager.settleSlotIcon(geek, on)
            StatusBarIconManager.settleSlotIcon(geek, StatusAppearance(settings.copy().apply { enabled = false }))
            assertEquals(initial, geek.visibility)
        }
    }

    @Test
    fun fanCanBeHiddenAloneOrWithGeekAndRestoresIndependently() {
        val settings = ModuleSettings.defaults().apply { enabled = true }
        val fan = TestStatusBarIconView("coolingfan")
        val geek = TestStatusBarIconView("geekmode")
        fun verify(hideFan: Boolean, hideGeek: Boolean) {
            settings.hideFanIcon = hideFan
            settings.hideGeekIcon = hideGeek
            val appearance = StatusAppearance(settings)
            StatusBarIconManager.settleSlotIcon(fan, appearance)
            StatusBarIconManager.settleSlotIcon(geek, appearance)
            assertEquals(if (hideFan) View.GONE else View.VISIBLE, fan.visibility)
            assertEquals(if (hideGeek) View.GONE else View.VISIBLE, geek.visibility)
        }
        verify(true, false)
        verify(true, true)
        verify(false, true)
        verify(false, false)
    }

    @Test
    fun geekAndFanSettingsDefaultOffAndSurviveSync() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("geek-test", 0)
        prefs.edit().clear().commit()
        val base = ModuleSettings.from(prefs)
        assertEquals(false, base.hideGeekIcon)
        assertEquals(false, base.hideFanIcon)
        prefs.edit().putBoolean(Prefs.KEY_HIDE_GEEK_ICON, true).putBoolean(Prefs.KEY_HIDE_FAN_ICON, true).commit()
        val updated = ModuleSettings.fromBundle(ModuleSettings.from(prefs).copy().toBundle())
        assertEquals(true, updated.hideGeekIcon)
        assertEquals(true, updated.hideFanIcon)
        assertNotEquals(base, updated)
        assertEquals(true, base.applyKeyFrom(updated, Prefs.KEY_HIDE_GEEK_ICON))
        assertEquals(true, base.hideGeekIcon)
        assertEquals(false, base.hideFanIcon)
        assertNotEquals(base, updated)
        assertEquals(true, base.applyKeyFrom(updated, Prefs.KEY_HIDE_FAN_ICON))
        assertEquals(true, base.hideFanIcon)
    }

    @After
    fun releaseTrackedViews() {
        StatusBarIconManager.handBackAll()
    }

    @Test
    fun masterOffRestoresClockAndBatteryWithoutResolvedLayout() {
        val context = RuntimeEnvironment.getApplication()
        val clock = TextView(context).apply { text = "12:34" }
        val battery = View(context)
        StatusBarIconManager.hide(clock)
        StatusBarIconManager.hide(battery)
        val off = StatusAppearance(ModuleSettings.defaults().also { it.enabled = false })
        StatusBarIconManager.applyIconVisibility(off)
        assertEquals(View.VISIBLE, clock.visibility)
        assertEquals(View.VISIBLE, battery.visibility)
        assertEquals("12:34", clock.text.toString())
    }

    @Test
    fun hostHiddenIconMustRemainHiddenAcrossModuleCycle() {
        val context = RuntimeEnvironment.getApplication()
        val invisible = View(context).apply { visibility = View.INVISIBLE }
        val gone = View(context).apply { visibility = View.GONE }
        StatusBarIconManager.hide(invisible)
        StatusBarIconManager.hide(gone)
        StatusBarIconManager.handBackAll()
        assertEquals(View.INVISIBLE, invisible.visibility)
        assertEquals(View.GONE, gone.visibility)
    }

    @Test
    fun secondModuleCycleRecordsNewHostStateNotFirstCycleState() {
        val view = View(RuntimeEnvironment.getApplication())
        StatusBarIconManager.hide(view)
        StatusBarIconManager.release(view)
        assertEquals(View.VISIBLE, view.visibility)
        view.visibility = View.INVISIBLE
        StatusBarIconManager.hide(view)
        StatusBarIconManager.release(view)
        assertEquals(View.INVISIBLE, view.visibility)
        view.visibility = View.GONE
        StatusBarIconManager.release(view)
        assertEquals(View.GONE, view.visibility)
    }
}
