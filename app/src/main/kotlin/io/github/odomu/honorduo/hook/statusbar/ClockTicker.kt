/*
 * Copyright (C) 2026 yixing233 and HyperDuo contributors
 * Copyright (C) 2026 odomu and HonorDuo contributors
 *
 * This file is part of HonorDuo, a fork of HyperDuo, released under the GNU
 * General Public License v3.0. See the LICENSE file at the repository root, or
 * <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package io.github.odomu.honorduo.hook.statusbar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.provider.Settings
import android.icu.util.ChineseCalendar
import android.os.Handler
import android.os.Looper
import io.github.odomu.honorduo.hook.core.SystemUiHook
import io.github.odomu.honorduo.hook.tracker.BarVisibility
import io.github.odomu.honorduo.hook.tracker.ScreenStateTracker.addListener
import io.github.odomu.honorduo.hook.tracker.ScreenStateTracker.isScreenOn
import io.github.odomu.honorduo.model.ClockPattern
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusState
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import android.text.format.DateFormat as AndroidDateFormat

/**
 * The time of day the capsule arrangement draws, and the repaint that keeps it
 * current.
 *
 * Nothing else in the module needs to know the time: every other reading
 * arrives as an event - a battery broadcast, a signal level, an ink change - and
 * repaints what moved. A clock has no such event; it is correct exactly until the
 * minute rolls over, so something has to wake on that boundary.
 *
 * Two decisions worth stating:
 *
 * - **Aligned to the minute boundary, not a flat 60 s.** A fixed delay from
 *   whenever the module started would leave the displayed minute changing a
 *   fraction of a second after the real one, drifting further every tick.
 * - **Nothing is formatted unless the time is on screen.** The ticker runs once
 *   per process, but each tick asks what is drawn first, so an install on any
 *   other style leaves the glyph ticker stopped until visibility or settings change.
 */
internal object ClockTicker {

    private val main = Handler(Looper.getMainLooper())

    private var started = false

    private var timeFormat: DateFormat? = null

    private var is24Hour = true

    private val ZH_DAYS = arrayOf("日", "一", "二", "三", "四", "五", "六")

    // The date formats take their numerals and separators from the system locale, so they are
    // rebuilt when that locale changes rather than captured once: a static SimpleDateFormat
    // built from `Locale.getDefault()` keeps formatting in the locale the process started in.
    private var dateLocale: Locale = Locale.getDefault()
    private var FMT_SLASH_YMD = SimpleDateFormat("yyyy/MM/dd", dateLocale)
    private var FMT_ZH_MD = SimpleDateFormat("M月d日", dateLocale)
    private var FMT_ZH_YMD = SimpleDateFormat("yyyy年M月d日", dateLocale)
    private var FMT_DEF_MD = SimpleDateFormat("MM/dd", dateLocale)

    /** Rebuilds the locale-dependent date formats if the system locale moved under us. */
    @Synchronized
    private fun refreshDateFormats() {
        val locale = Locale.getDefault()
        if (locale == dateLocale) return
        dateLocale = locale
        FMT_SLASH_YMD = SimpleDateFormat("yyyy/MM/dd", locale)
        FMT_ZH_MD = SimpleDateFormat("M月d日", locale)
        FMT_ZH_YMD = SimpleDateFormat("yyyy年M月d日", locale)
        FMT_DEF_MD = SimpleDateFormat("MM/dd", locale)
    }

    // Weekdays spelled in English are locale constants, not the system locale's words.
    private val FMT_EN_SHORT = SimpleDateFormat("EEE", Locale.ENGLISH)
    private val FMT_EN_FULL = SimpleDateFormat("EEEE", Locale.ENGLISH)
    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext ?: context
        reloadTimeFormat(app)
        // SystemUI can outlive changes to the system clock and user preferences.
        fun resync() {
            reloadTimeFormat(app)
            main.removeCallbacks(tickRunnable)
            if (isScreenOn) {
                main.post(tickRunnable)
                runCatching { BarClockManager.sync() }
            }
        }
        runCatching {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = resync()
            }, IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_LOCALE_CHANGED)
            })
        }
        runCatching {
            app.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.TIME_12_24), false,
                object : ContentObserver(main) {
                    override fun onChange(selfChange: Boolean) = resync()
                },
            )
        }
        addListener { screenOn ->
            main.post {
                if (screenOn) {
                    main.removeCallbacks(tickRunnable)
                    main.post(tickRunnable)
                } else {
                    main.removeCallbacks(tickRunnable)
                }
            }
        }
        BarVisibility.addListener { shown ->
            main.removeCallbacks(tickRunnable)
            if (shown && isScreenOn) main.post(tickRunnable)
        }
        main.post(tickRunnable)
    }

    internal fun reloadTimeFormat(context: Context) {
        timeFormat = AndroidDateFormat.getTimeFormat(context)
        is24Hour = AndroidDateFormat.is24HourFormat(context)
    }

    private fun DateFormat.localText(now: Date): String = synchronized(this) {
        timeZone = TimeZone.getDefault()
        format(now)
    }

    fun formatDate(now: Date, format: Int, custom: String = ""): String {
        ClockPattern.format(custom, now)?.let { return it }
        refreshDateFormats()
        val fmt = when (format) {
            Prefs.CLOCK_DATE_SLASH_YMD -> FMT_SLASH_YMD
            Prefs.CLOCK_DATE_ZH_MD -> FMT_ZH_MD
            Prefs.CLOCK_DATE_ZH_YMD -> FMT_ZH_YMD
            else -> FMT_DEF_MD
        }
        return fmt.localText(now)
    }

    fun formatWeekday(now: Date, format: Int): String {
        val cal = Calendar.getInstance().apply { time = now }
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        val idx = (dayOfWeek - 1).coerceIn(0, 6)
        return when (format) {
            Prefs.CLOCK_WEEKDAY_ZH_SHORT -> "周" + ZH_DAYS[idx]
            Prefs.CLOCK_WEEKDAY_ZH_FULL -> "星期" + ZH_DAYS[idx]
            Prefs.CLOCK_WEEKDAY_EN_SHORT -> FMT_EN_SHORT.localText(now)
            Prefs.CLOCK_WEEKDAY_EN_FULL -> FMT_EN_FULL.localText(now)
            else -> "周" + ZH_DAYS[idx]
        }
    }

    fun formatLunar(now: Date): String {
        return try {
            // ICU can retain the previous zone after the Java default has changed.
            val zone = android.icu.util.TimeZone.getTimeZone(TimeZone.getDefault().id)
            val cal = ChineseCalendar(zone)
            cal.time = now
            val month = cal.get(ChineseCalendar.MONTH)
            val day = cal.get(ChineseCalendar.DAY_OF_MONTH)
            val isLeap = cal.get(ChineseCalendar.IS_LEAP_MONTH) == 1
            val months = arrayOf("正月", "二月", "三月", "四月", "五月", "六月", "七月", "八月", "九月", "十月", "冬月", "腊月")
            val days = arrayOf(
                "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
                "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
                "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十"
            )
            val m = if (month in months.indices) months[month] else "${month + 1}月"
            val d = if (day in 1..30) days[day - 1] else "${day}日"
            (if (isLeap) "闰" else "") + m + d
        } catch (_: Throwable) {
            ""
        }
    }

    internal data class DayText(val date: String, val weekday: String, val lunar: String)
    private val emptyDay = DayText("", "", "")
    private var dayText = emptyDay
    private var cachedDay = Long.MIN_VALUE
    private var cachedZone = ""
    private var cachedLocale: Locale? = null
    private var cachedDateFormat: Int? = null
    private var cachedDatePattern = ""
    private var cachedWeekdayFormat: Int? = null

    /** Shared by the glyph, the bar and the preview. Keep only the last local day. */
    @Synchronized
    internal fun dayTextAt(now: Date, dateFormat: Int?, pattern: String, weekdayFormat: Int?, lunar: Boolean): DayText {
        if (dateFormat == null && weekdayFormat == null && !lunar) return emptyDay
        val zone = TimeZone.getDefault()
        val day = Math.floorDiv(now.time + zone.getOffset(now.time), 86_400_000L)
        val locale = Locale.getDefault()
        val sameDay = day == cachedDay && cachedZone == zone.id && cachedLocale == locale
        val dynamic = dateFormat != null && ClockPattern.changesWithinDay(pattern)
        val sameDate = sameDay && !dynamic && cachedDateFormat == dateFormat && cachedDatePattern == pattern
        val sameWeekday = sameDay && cachedWeekdayFormat == weekdayFormat
        val sameLunar = sameDay && lunar == dayText.lunar.isNotEmpty()
        if (sameDate && sameWeekday && sameLunar) return dayText
        dayText = DayText(
            if (sameDate) dayText.date else dateFormat?.let { formatDate(now, it, pattern) }.orEmpty(),
            if (sameWeekday) dayText.weekday else weekdayFormat?.let { formatWeekday(now, it) }.orEmpty(),
            if (!lunar) "" else if (sameLunar) dayText.lunar else formatLunar(now),
        )
        cachedDay = day
        cachedZone = zone.id
        cachedLocale = locale
        cachedDateFormat = dateFormat
        cachedDatePattern = pattern
        cachedWeekdayFormat = weekdayFormat
        return dayText
    }

    /**
     * `[time, date, weekday, lunar]` for the module's bar clock; an entry is empty when it was
     * not asked for. `lunar` defaults to false so callers that don't need it skip the
     * `ChineseCalendar` allocation entirely.
     */
    @JvmStatic
    fun barTexts(
        date: Boolean,
        weekday: Boolean,
        dateFormatType: Int = Prefs.DEF_CLOCK_DATE_FORMAT,
        weekdayFormatType: Int = Prefs.DEF_CLOCK_WEEKDAY_FORMAT,
        lunar: Boolean = false,
        appearance: StatusAppearance = ModuleConfig.appearance(),
    ): Array<String> {
        val now = Date()
        val day = dayTextAt(now, dateFormatType.takeIf { date }, appearance.clockDatePattern,
            weekdayFormatType.takeIf { weekday }, lunar)
        return arrayOf(format(now, appearance), day.date, day.weekday, day.lunar)
    }

    /** Formats and repaints now, so a just-placed clock is not blank for a minute. */
    fun refresh() {
        try {
            publishNow()
            if (started && isScreenOn && BarVisibility.shown && usesClock()) {
                main.removeCallbacks(tickRunnable)
                main.postDelayed(tickRunnable, millisToNextTick())
            }
        } catch (_: Throwable) {
        }
    }

    private val tickRunnable = Runnable { tick() }

    private fun tick() {
        if (!isScreenOn || !BarVisibility.shown || !usesClock()) return
        var delay = MAX_LATENESS_MS
        try {
            if (!StatusBarRowManager.suppressed && timeFormat != null) publishNow()
            // Recomputed either way: the style can be switched at any moment and
            // the next tick should already be aligned to the boundary.
            delay = millisToNextTick()
        } catch (_: Throwable) {
            // keep ticking
        } finally {
            // In a finally, deliberately: a ticker that died on one bad frame
            // would leave the clock frozen for the life of the process.
            main.postDelayed(tickRunnable, delay.coerceAtLeast(1L))
        }
    }

    /**
     * Whether anything on screen wants the time.
     *
     * Asks the same rule the suppression asks, so the renderer drawing the time
     * and the hook hiding the bar's own copy cannot disagree.
     */
    private fun usesClock(): Boolean = ModuleConfig.appearance().hidesStatusClock()

    /**
     * The time in the user's own locale format.
     *
     * `getTimeFormat` rather than a pattern of this module's own: the bar's
     * clock follows the system setting, and a second clock that disagreed with
     * every other one on the phone would read as a bug.
     */
    private fun format(now: Date, a: StatusAppearance): String {
        ClockPattern.format(a.clockTimePattern, now)?.let { return it }
        if (!a.clockSeconds) {
            return timeFormat?.localText(now).orEmpty()
        }
        // A separate pattern rather than a flag on the locale formatter: the system
        // format is "the time without seconds", and there is no portable way to ask it
        // for one more field. The 24-hour choice is still the system's.
        return ClockPattern.format(ClockPattern.timeWithSeconds(is24Hour), now).orEmpty()
    }

    /** Milliseconds from now to the top of the next minute. */
    private fun millisToNextTick(): Long {
        val period = if (ModuleConfig.appearance().clockTicksEverySecond) 1_000L else MINUTE_MS
        return period - System.currentTimeMillis() % period
    }

    /**
     * The glyph keeps its compact default. An explicit pattern can include seconds.
     */
    private fun publishNow() {
        val now = Date()
        val a = ModuleConfig.appearance()
        val day = dayTextAt(now, a.clockDateFormat.takeIf { a.clockDate }, a.clockDatePattern,
            a.clockWeekdayFormat.takeIf { a.clockWeekday }, a.clockLunar)
        StatusState.sClockDate = day.date
        StatusState.sClockWeekday = day.weekday
        StatusState.sClockLunar = day.lunar
        if (timeFormat == null) return
        val format = timeFormat ?: return
        val time = ClockPattern.format(a.clockTimePattern, now) ?: format.localText(now)
        StatusState.sClockText = time
        SystemUiHook.invalidateHosts()
    }

    /** The longest a tick may be late before the boundary is recomputed. */
    private const val MAX_LATENESS_MS = 60_000L
    private const val MINUTE_MS = 60_000L

    /** The date line's size, relative to the time's, in the module's bar clock. */
    internal const val BAR_DATE_SCALE = 0.74f
}
