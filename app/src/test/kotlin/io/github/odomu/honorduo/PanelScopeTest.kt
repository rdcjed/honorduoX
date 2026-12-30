package io.github.odomu.honorduo

import android.app.Application
import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import android.view.View
import io.github.odomu.honorduo.hook.core.NotifCenterHook
import io.github.odomu.honorduo.hook.tracker.HiddenViews
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class PanelScopeTest {
    private val settings = ModuleSettings().apply {
        enabled = true
        shadeHidePower = true
        ccSliderLongPress = true
        shadeHideBell = true
        shadeSeconds = true
        shadeWeather = true
        shadeLunar = true
        shadeHideChargeNotif = true
        shadeHideHotspotNotif = true
        shadeHideAdbNotif = true
    }

    @Test fun eachPanelRespectsItsOwnScopeWithoutOverwritingSwitches() {
        for (scope in listOf(3, Prefs.SCOPE_BIT_CC, Prefs.SCOPE_BIT_SHADE, 0)) {
            settings.effectiveScope = scope
            val a = StatusAppearance(settings)
            val controls = scope and Prefs.SCOPE_BIT_CC == 0
            val shade = scope and Prefs.SCOPE_BIT_SHADE == 0
            assertEquals(controls, a.shadeHidePower)
            assertEquals(controls, a.ccSliderLongPress)
            for (value in listOf(a.shadeHideBell, a.shadeSeconds, a.shadeWeather, a.shadeLunar,
                    a.shadeHideChargeNotif, a.shadeHideHotspotNotif, a.shadeHideAdbNotif)) {
                assertEquals(shade, value)
            }
        }
    }

    @Test fun keyguardOriginStaysExcludedDuringSwipe() {
        try {
            for (type in listOf(4, 5, 0)) {
                ScopeTracker.onPanelType(type)
                for (panel in listOf(Prefs.SCOPE_BIT_CC, Prefs.SCOPE_BIT_SHADE)) {
                    assertEquals(type == 0, ScopeTracker.allowsPanel(Prefs.SCOPE_BIT_KEYGUARD, panel))
                }
            }
        } finally {
            ScopeTracker.onPanelType(0)
        }
    }

    @Test fun hiddenButtonsRestoreOnlyTheVisibilityTheyOwned() {
        val a = StatusAppearance(settings)
        for (original in listOf(View.GONE, View.INVISIBLE, View.VISIBLE)) {
            val button = View(RuntimeEnvironment.getApplication()).apply { visibility = original }
            var hide = false
            HiddenViews.register(button) { hide }
            assertEquals(original, button.visibility)
            hide = true
            repeat(2) { HiddenViews.applyAll(a) }
            assertEquals(View.GONE, button.visibility)
            hide = false
            HiddenViews.applyAll(a)
            assertEquals(original, button.visibility)
        }
    }

    @Test fun nativeVisibilityChangesTakePriorityWhenDisabling() {
        val button = View(RuntimeEnvironment.getApplication())
        var hide = true
        HiddenViews.register(button) { hide }
        assertEquals(View.GONE, button.visibility)
        button.visibility = View.INVISIBLE
        hide = false
        HiddenViews.applyAll(StatusAppearance(settings))
        assertEquals(View.INVISIBLE, button.visibility)
    }

    @Suppress("DEPRECATION")
    @Test fun usbFilterLeavesWirelessAndOtherSystemNoticesAlone() {
        fun hidden(id: Int, channel: String = "DEVELOPER_IMPORTANT", pkg: String = "android"): Boolean {
            val notification = Notification.Builder(RuntimeEnvironment.getApplication(), channel).build()
            val sbn = StatusBarNotification(pkg, pkg, id, null, 1000, 77, 0, notification,
                Process.myUserHandle(), 0L)
            return NotifCenterHook.matchesHiddenNotif(sbn, StatusAppearance(settings))
        }
        assertTrue(hidden(26))
        assertFalse(hidden(62))
        assertFalse(hidden(987654))
        assertFalse(hidden(26, "another_channel"))
        assertFalse(hidden(26, pkg = "another.app"))
        settings.effectiveScope = Prefs.SCOPE_BIT_SHADE
        assertFalse(hidden(26))
    }
}
