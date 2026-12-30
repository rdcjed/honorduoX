package io.github.odomu.honorduo

import android.app.Application
import io.github.odomu.honorduo.ui.control.SettingsPart
import io.github.odomu.honorduo.ui.dialog.SettingsSection
import io.github.odomu.honorduo.ui.dialog.editorSections
import io.github.odomu.honorduo.ui.screen.DesktopAppearance
import io.github.odomu.honorduo.ui.screen.searchableSettings
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class SettingsSearchTest {
    @Test fun desktopSearchLinksOpenOnlyTheirOwnDialog() {
        fun check(section: DesktopAppearance, vararg titles: Int) {
            for (title in titles) {
                assertTrue(DesktopAppearance.entries.single { title in it.searchTitles } == section)
            }
        }
        check(DesktopAppearance.Folder, R.string.folder_style, R.string.folder_surface,
            R.string.folder_icon_size, R.string.decor_radius, R.string.decor_transparency)
        check(DesktopAppearance.Widget, R.string.widget_card_style, R.string.widget_card_radius,
            R.string.widget_card_transparency, R.string.widget_card_background)
        check(DesktopAppearance.Board, R.string.board_settings_title, R.string.board_card_radius,
            R.string.board_card_transparency, R.string.board_card_background)
    }

    @Test fun sectionSearchOpensTheRightDialogEvenWhenLabelsAreShared() {
        val entries = searchableSettings(RuntimeEnvironment.getApplication())
        fun check(section: SettingsSection, vararg titles: Int) {
            for (title in listOf(section.title) + titles.toList()) {
                val result = entries.single { it.part == section.part && it.titleRes == title }
                assertTrue(result.section == section)
            }
        }
        check(SettingsSection.StatusBar, R.string.bar_fill_opacity, R.string.bar_text_shadow)
        check(SettingsSection.NotificationIcons, R.string.decor_gap_y, R.string.decor_colored)
        check(SettingsSection.ShadeBackground, R.string.panel_tint, R.string.shade_opacity)
        check(SettingsSection.ShadeCards, R.string.shade_card_radius)
        check(SettingsSection.HiddenNotifications, R.string.hide_hd_vowifi_title, R.string.shade_hide_bell_title)
        check(SettingsSection.PanelBackground, R.string.panel_tint, R.string.bar_fill_opacity)
        check(SettingsSection.PanelSurface, R.string.panel_radius, R.string.panel_surface)
        check(SettingsSection.BatteryBar, R.string.decor_thickness)
        check(SettingsSection.ChargeColors, R.string.decor_ultra, R.string.decor_bypass)
        check(SettingsSection.BatteryColors, R.string.low_threshold_title, R.string.color_charging_title)
        check(SettingsSection.ClockColors, R.string.color_clock_time_title, R.string.color_clock_weather_title)
        assertTrue(entries.single { it.titleRes == R.string.panel_columns }.section == null)
        assertTrue(entries.single { it.titleRes == R.string.duo_dock_background }.section == null)
        assertTrue(entries.single { it.titleRes == R.string.duo_speed_weight }.section == null)
        val hidden = SettingsSection.HiddenNotifications
        val controls = editorSections(hidden.part).getValue(hidden.title)
        assertTrue(controls.size == 6)
        assertTrue(controls.all { control ->
            entries.single { it.key == "control-${control.name}" }.section == hidden
        })
    }

    @Test fun newAppearanceOptionsOpenTheirOwnSection() {
        val entries = searchableSettings(RuntimeEnvironment.getApplication())
        fun check(part: SettingsPart, vararg titles: Int) {
            for (title in titles) assertTrue(entries.any { it.titleRes == title && it.part == part })
        }
        check(SettingsPart.Shade, R.string.panel_columns, R.string.panel_surface,
            R.string.panel_radius, R.string.panel_transparency, R.string.panel_backdrop)
        check(SettingsPart.Appearance, R.string.bar_text_shadow, R.string.bar_backdrop, R.string.bar_ink)
        check(SettingsPart.Notifications, R.string.shade_card_radius, R.string.shade_opacity)
    }
}
