package io.github.odomu.honorduo

import android.app.Application
import android.provider.Settings
import io.github.odomu.honorduo.hook.statusbar.ClockTicker
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import java.util.Date
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class LiveSettingsTest {
    @Test fun currentUnitsSurviveBroadcastAndRemoteChanges() {
        for (unit in listOf(Prefs.CURRENT_UNIT_MA, Prefs.CURRENT_UNIT_A)) {
            val src = ModuleSettings.defaults().apply { currentUnit = unit }
            val base = ModuleSettings.defaults().apply { currentUnit = 1 - unit }
            assertEquals(unit, ModuleSettings.fromBundle(src.toBundle(), base).currentUnit)
            base.applyKeyFrom(src, Prefs.KEY_CURRENT_UNIT)
            assertEquals(unit, base.currentUnit)
        }
    }

    @Test fun clockFollowsSystemHourMode() {
        val app = RuntimeEnvironment.getApplication()
        val appearance = StatusAppearance.of(ModuleSettings.defaults().apply {
            clockSeconds = false
            clockTimePattern = ""
        })
        for (mode in listOf("24", "12")) {
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, mode)
            ClockTicker.reloadTimeFormat(app)
            val fmt = android.text.format.DateFormat.getTimeFormat(app)
            val before = fmt.format(Date())
            val actual = ClockTicker.barTexts(false, false, appearance = appearance)[0]
            if (actual != before) assertEquals(fmt.format(Date()), actual)
        }
    }

    @Test fun dateAndEnglishWeekdayFollowZoneAcrossMidnight() {
        val saved = TimeZone.getDefault()
        try {
            for ((zone, date, day) in listOf(Triple("UTC", "1970/01/01", "Thu"),
                Triple("GMT-08:00", "1969/12/31", "Wed"))) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                assertEquals(date, ClockTicker.formatDate(Date(0), Prefs.CLOCK_DATE_SLASH_YMD))
                assertEquals(day, ClockTicker.formatWeekday(Date(0), Prefs.CLOCK_WEEKDAY_EN_SHORT))
            }
        } finally {
            TimeZone.setDefault(saved)
        }
    }
}
