package io.github.odomu.honorduo

import android.app.Application
import io.github.odomu.honorduo.ui.control.SettingsPart
import io.github.odomu.honorduo.ui.screen.folderSearchTitles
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
    @Test fun newAppearanceOptionsOpenTheirOwnSection() {
        val entries = searchableSettings(RuntimeEnvironment.getApplication())
        fun check(part: SettingsPart, vararg titles: Int) {
            for (title in titles) assertTrue(entries.any { it.titleRes == title && it.part == part })
        }
        check(SettingsPart.Shade, R.string.panel_columns, R.string.panel_surface,
            R.string.panel_radius, R.string.panel_transparency, R.string.panel_backdrop)
        check(SettingsPart.Appearance, R.string.bar_text_shadow, R.string.bar_backdrop, R.string.bar_ink)
        check(SettingsPart.Notifications, R.string.shade_card_radius, R.string.shade_opacity)
        assertTrue(R.string.folder_icon_size in folderSearchTitles)
        assertTrue(R.string.folder_surface in folderSearchTitles)
        assertTrue(R.string.board_card_radius in folderSearchTitles)
        assertTrue(R.string.board_card_transparency in folderSearchTitles)
        assertTrue(R.string.board_card_background in folderSearchTitles)
    }
}
