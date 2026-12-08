package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Color
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.GlyphInk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class BatteryGreenTest {
    @Test
    fun selectedBatteryColorAppliesOnBothBackgroundsAndWhileCharging() {
        val appearance = StatusAppearance.of(ModuleSettings.defaults().apply {
            enabled = true
            batteryIconColor = Prefs.ICON_COLOR_ORANGE
            roleColors = true
        })
        for (background in listOf(Color.BLACK, Color.WHITE)) {
            for (charging in listOf(false, true)) {
                assertEquals(0xffee7800.toInt(), GlyphInk.roleColor(appearance, 75, charging, false, false, background))
            }
        }
        assertEquals(appearance.lowOnLight, GlyphInk.roleColor(appearance, 20, false, false, true, Color.BLACK))
        assertEquals(appearance.lowOnLight, GlyphInk.roleColor(appearance, 75, false, true, false, Color.BLACK))
    }

    @Test
    fun greenSettingDefaultsOffAndSurvivesConfigDelivery() {
        val defaults = ModuleSettings.defaults()
        assertFalse(defaults.batteryGreenAbove20)
        val enabled = defaults.copy().apply { batteryGreenAbove20 = true }
        val received = ModuleSettings.fromBundle(enabled.toBundle())
        assertTrue(defaults.applyKeyFrom(received, Prefs.KEY_BATTERY_GREEN_ABOVE_20))
        assertTrue(defaults.batteryGreenAbove20)
    }

    @Test
    fun greenStartsAtTwentyOneAndUsesTheSameColorOnBothBackgrounds() {
        val appearance = StatusAppearance.of(ModuleSettings.defaults().apply {
            enabled = true
            batteryGreenAbove20 = true
            roleColors = false
        })
        assertEquals(Color.BLACK, GlyphInk.roleColor(appearance, 20, false, false, false, Color.BLACK))
        assertEquals(Prefs.COLOR_BATTERY_CHARGING, GlyphInk.roleColor(appearance, 21, false, false, false, Color.BLACK))
        assertEquals(Prefs.COLOR_BATTERY_CHARGING, GlyphInk.roleColor(appearance, 21, false, false, false, Color.WHITE))
    }

    @Test
    fun chargingAndPowerWarningsKeepTheirOwnColors() {
        val appearance = StatusAppearance.of(ModuleSettings.defaults().apply {
            enabled = true
            batteryGreenAbove20 = true
            roleColors = true
            chargingOnLight = Color.BLUE
        })
        assertEquals(Color.BLUE, GlyphInk.roleColor(appearance, 40, true, false, false, Color.BLACK))
        assertEquals(appearance.lowOnLight, GlyphInk.roleColor(appearance, 40, false, true, false, Color.BLACK))
        assertEquals(appearance.lowOnLight, GlyphInk.roleColor(appearance, 40, false, false, true, Color.BLACK))
    }
}
