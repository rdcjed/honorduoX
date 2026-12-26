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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class LiveSettingsTest {
    @Test fun twoDaysOfSecondTicksAllocateOnlyOneStaticDayTextPerDay() {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            var previous: ClockTicker.DayText? = null
            var distinct = 0
            repeat(48 * 3600) { second ->
                val current = ClockTicker.dayTextAt(Date(second * 1_000L), Prefs.CLOCK_DATE_SLASH_YMD,
                    "yyyy-MM-dd", Prefs.CLOCK_WEEKDAY_EN_SHORT, true)
                if (current !== previous) distinct++
                previous = current
            }
            assertEquals(2, distinct)
            assertEquals("1970-01-02", previous?.date)
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test fun clockReusesOnlyRequestedStaticFieldsUntilDayOrZoneChanges() {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            fun parts(millis: Long, pattern: String = "yyyy-MM-dd") =
                ClockTicker.dayTextAt(Date(millis), Prefs.CLOCK_DATE_SLASH_YMD, pattern,
                    Prefs.CLOCK_WEEKDAY_EN_SHORT, true)
            val day = parts(0)
            assertEquals("1970-01-01", day.date)
            assertEquals("Thu", day.weekday)
            assertTrue(day.lunar.isNotEmpty())
            for (s in 1..59) assertSame(day, parts(s * 1_000L))
            assertEquals("00:00:01", parts(1_000L, "HH:mm:ss").date)
            assertEquals("00:01:02", parts(62_000L, "HH:mm:ss").date)
            assertEquals("00:02", parts(120_000L, "HH:mm").date)
            assertSame(parts(0, "MM-dd 'seconds'"), parts(12_000, "MM-dd 'seconds'"))
            assertEquals("1970-01-02", parts(86_400_000).date)
            TimeZone.setDefault(TimeZone.getTimeZone("GMT-08:00"))
            assertEquals(day, parts(86_400_000))
            val blank = ClockTicker.dayTextAt(Date(), null, "", null, false)
            assertEquals(ClockTicker.DayText("", "", ""), blank)
            assertEquals("", ClockTicker.dayTextAt(Date(), null, "", Prefs.CLOCK_WEEKDAY_EN_SHORT, false).lunar)
        } finally {
            TimeZone.setDefault(saved)
        }
    }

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
