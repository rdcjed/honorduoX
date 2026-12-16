package io.github.odomu.honorduo

import android.app.Application
import android.os.Bundle
import io.github.odomu.honorduo.hook.statusbar.BatteryBar
import io.github.odomu.honorduo.hook.statusbar.NotificationGrid
import io.github.odomu.honorduo.model.ChargeMode
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class DecorSettingsTest {
    private val defaults = DecorSettings.Default
    private val toggles = listOf(Decor.Dock, Decor.Bar, Decor.TwoRows, Decor.Colored, Decor.ChargeColors)

    @Test fun optionalFeaturesDefaultOffAndRespectTheMasterSwitch() {
        val settings = ModuleSettings.defaults()
        for (key in toggles) {
            assertFalse(settings.decor.on(key))
            settings.decor = settings.decor.change(key, 1)
        }
        settings.enabled = false
        assertEquals(defaults, StatusAppearance.of(settings).decor)
        settings.enabled = true
        assertTrue(toggles.all { StatusAppearance.of(settings).decor.on(it) })
    }

    @Test fun everyOptionSurvivesCopyAndPartialDelivery() {
        val changed = ModuleSettings.defaults()
        for (key in Decor.entries) {
            changed.decor = changed.decor.change(key, if (key.default == key.range.last) key.range.first else key.range.last)
        }
        val restored = ModuleSettings.fromBundle(changed.toBundle(), ModuleSettings.defaults())
        assertEquals(changed.decor, restored.decor)
        assertEquals(changed.decor, restored.copy().decor)
        assertEquals(changed.decor, ModuleSettings.fromBundle(Bundle(), restored).decor)
        assertNotEquals(ModuleSettings.defaults(), changed)
    }

    @Test fun invalidBackupDoesNotBreakLayout() {
        assertEquals(defaults, DecorSettings.read("unknown=1;gapY=-10;columns=0;dock=ab;shape=15;bar=2"))
        assertEquals(70, defaults.change(Decor.DockWidth, -3)[Decor.DockWidth])
        assertEquals(100, defaults.change(Decor.DockHeight, 400)[Decor.DockHeight])
    }

    @Test fun cableRemovalAndTurboOverrideStaleFastChargeFlags() {
        assertEquals(ChargeMode.Off, ChargeMode.of(false, true, true))
        assertEquals(ChargeMode.Super, ChargeMode.of(true, true, true))
        assertEquals(ChargeMode.Fast, ChargeMode.of(true, true, false))
        assertEquals(ChargeMode.Normal, ChargeMode.of(true, false, false))
    }

    @Test fun chargingPresetsYieldToLowAndSaver() {
        val a = StatusAppearance.of(ModuleSettings.defaults().apply {
            decor = defaults.change(Decor.ChargeColors, 1)
        })
        fun tint(mode: ChargeMode, low: Boolean = false, saving: Boolean = false) =
            StatusIconPalette.chargeColor(a, mode, 70, low, saving)
        assertEquals(StatusIconPalette.presetColor(Prefs.ICON_COLOR_GREEN), tint(ChargeMode.Normal))
        assertEquals(StatusIconPalette.presetColor(Prefs.ICON_COLOR_SKY_BLUE), tint(ChargeMode.Fast))
        assertEquals(StatusIconPalette.presetColor(Prefs.ICON_COLOR_ORANGE), tint(ChargeMode.Super))
        assertEquals(StatusIconPalette.presetColor(Prefs.ICON_COLOR_RED), tint(ChargeMode.Ultra))
        assertNull(tint(ChargeMode.Ultra, low = true))
        assertNull(tint(ChargeMode.Off))
        assertNull(tint(ChargeMode.Super, saving = true))
        assertNull(tint(ChargeMode.Fast, low = true))
    }

    @Test fun batteryBarStaysInsideBoundsInAllDirections() {
        assertEquals(0, BatteryBar.start(1272, 400, 0))
        assertEquals(872, BatteryBar.start(1272, 400, 1))
        assertEquals(436, BatteryBar.start(1272, 400, 2))
    }

    @Test fun gridFitsBothOrdersAndContractsAroundCapsule() {
        val d = defaults.change(Decor.TwoRows, 1)
        val fit = requireNotNull(NotificationGrid.fit(339, 88, 44, 2.65f, d, 5))
        assertEquals(8, fit.capacity)
        assertEquals(1, fit.row(1, true))
        assertEquals(1, fit.column(1, false))
        for (width in 12..339) {
            val grid = NotificationGrid.fit(width, 88, 44, 2.65f, d, 5) ?: continue
            for (vertical in listOf(false, true)) {
                val positions = (0 until grid.capacity).map {
                    val x = grid.column(it, vertical) * grid.dx
                    val y = grid.row(it, vertical) * grid.dy
                    assertTrue(x + grid.size <= width && y + grid.size <= 88)
                    x to y
                }
                assertEquals(grid.capacity, positions.distinct().size)
            }
        }
        assertNull(NotificationGrid.fit(12, 88, 44, 2.65f, d, 5))
    }

    @Test fun minimumNotificationScaleWorksForSingleAndDoubleRows() {
        val smallest = defaults.change(Decor.Size, 0).change(Decor.Colored, 1)
        assertEquals(30, smallest[Decor.Size])
        assertEquals(30, DecorSettings.read("size=30")[Decor.Size])
        for (rows in 1..2) {
            val grid = requireNotNull(NotificationGrid.fit(339, 88, 44, 2.65f,
                smallest.change(Decor.TwoRows, rows - 1), 5))
            assertEquals(13, grid.size)
            assertEquals(rows, grid.rows)
            assertTrue(grid.dx >= grid.size)
        }
    }

    @Test fun singleRowRetainsSystemLimit() {
        val fit = requireNotNull(NotificationGrid.fit(339, 88, 44, 2.65f, defaults, 5))
        assertEquals(1, fit.rows)
        assertEquals(5, fit.capacity)
    }
    @Test fun chargingPowerUsesStrictBoundaries() {
        val mode = ChargeMode.Super
        assertEquals(ChargeMode.Off, ChargeMode.Off.forPower(80f))
        assertEquals(mode, mode.forPower(Float.NaN))
        assertEquals(ChargeMode.Normal, mode.forPower(18f))
        assertEquals(ChargeMode.Fast, mode.forPower(18.01f))
        assertEquals(ChargeMode.Fast, mode.forPower(40f))
        assertEquals(ChargeMode.Super, ChargeMode.Normal.forPower(40.01f))
        assertEquals(ChargeMode.Super, mode.forPower(60f))
        assertEquals(ChargeMode.Ultra, mode.forPower(60.01f))
    }
}
