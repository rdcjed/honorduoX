/*
 * Copyright (C) 2026 odomu and HonorDuo contributors
 *
 * This file is part of HonorDuo, a fork of HyperDuo, released under the GNU
 * General Public License v3.0. See the LICENSE file at the repository root, or
 * <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package io.github.odomu.honorduo.hook.tracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import io.github.odomu.honorduo.hook.core.NotifCenterHook
import io.github.odomu.honorduo.hook.statusbar.BarClockManager
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusState
import java.net.URLDecoder
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Manages real-time weather query from MagicOS TotemWeather ContentProvider,
 * listening for content updates and broadcasts with strict power-saving guards.
 */
internal object WeatherManager {

    private const val TAG = "HonorDuoX-Weather"

    /** Info-level tracing, behind the module's own debug switch; warnings stay unconditional. */
    private fun logDebug(msg: String) {
        if (ModuleConfig.debugLog()) Log.i(TAG, msg)
    }
    private val WEATHER_URI = Prefs.WEATHER_URI.toUri()
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, TAG).apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    private val WEATHER_KEYWORDS = arrayOf(
        "雷阵雨", "冰雹", "暴雨", "大雨", "中雨", "小雨", "雨夹雪", "阵雨", "雨",
        "暴雪", "大雪", "中雪", "小雪", "阵雪", "雪",
        "沙尘暴", "浮尘", "扬沙", "大雾", "雾", "霾", "阴", "多云", "晴",
    )

    data class WeatherData(val condition: String, val tempC: Int) {
        fun text(): String = "$condition ${tempC}°C"
        fun tempText(): String = "${tempC}°C"
    }

    @Volatile
    var data: WeatherData? = null
        private set

    @Volatile
    var currentWeather: String = ""
        private set

    @Volatile private var started = false
    private val cache = WeatherRefresh()
    private var retry: Runnable? = null
    private val expire = Runnable {
        if (cache.expired(SystemClock.elapsedRealtime())) publish(null)
    }

    private fun cancelRetry() {
        main.removeCallbacks(expire)
        retry?.let { main.removeCallbacks(it) }
        retry = null
    }

    fun start(context: Context) {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        val app = context.applicationContext ?: context
        logDebug("WeatherManager starting with context: ${app.packageName}")

        try {
            app.contentResolver.registerContentObserver(WEATHER_URI, true, object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) {
                    logDebug("ContentObserver onChange triggered, screenOn=${ScreenStateTracker.isScreenOn}")
                    fetchAsync(app, force = true)
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to register weather ContentObserver", t)
        }

        try {
            val filter = IntentFilter().apply {
                addAction(Prefs.ACTION_WEATHER_CHANGE)
                addAction(Prefs.ACTION_WIDGET_CHANGE)
                addAction(Prefs.ACTION_TEMPERATURE_FORMAT_CHANGE)
                addAction(Prefs.ACTION_CITYINFO_CHANGE)
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    val act = intent?.action
                    logDebug("Weather broadcast received: $act, status=${intent?.getIntExtra("status", 0)}")
                    if (act == Prefs.ACTION_WEATHER_CHANGE && intent.getIntExtra("status", 0) != 1) return
                    // A query is a provider round trip plus a JSON parse; with the bar hidden
                    // nothing draws it, and the bar's return asks again through onScreenOn.
                    fetchAsync(app, force = true)
                }
            }
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to register weather receiver", t)
        }

        ScreenStateTracker.addListener { on ->
            if (on) onScreenOn(app) else cancelRetry()
        }
        BarVisibility.addListener { shown ->
            if (shown) onScreenOn(app) else cancelRetry()
        }
        fetchAsync(app)
    }

    fun onScreenOn(context: Context) = fetchAsync(context)

    fun onConfigChanged(context: Context) = fetchAsync(context)

    /** Reuse the existing connectivity signal. A healthy cache never queries on Wi-Fi handoff. */
    fun onNetworkRestored(context: Context) {
        if (started && cache.needsRecovery()) fetchAsync(context, force = true)
    }

    private fun wanted(): Boolean {
        val a = ModuleConfig.appearance()
        return ScreenStateTracker.isScreenOn && BarVisibility.shown && a.enabled && (a.clockWeather || a.shadeWeather)
    }

    /** All cache transitions run on the main thread. Only the provider call runs on the worker. */
    fun fetchAsync(context: Context, force: Boolean = false) {
        val app = context.applicationContext ?: context
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { fetchAsync(app, force) }
            return
        }
        if (force) cache.invalidate()
        cancelRetry()
        if (!wanted()) return
        val now = SystemClock.elapsedRealtime()
        if (cache.expired(now)) publish(null)
        if (!cache.begin(now)) {
            scheduleRetry(app, now)
            return
        }
        // Keep the stale-data deadline even if the provider blocks in a binder call.
        scheduleRetry(app, now)
        executor.execute {
            if (!wanted()) {
                main.post {
                    cache.cancel()
                    if (wanted()) fetchAsync(app)
                }
                return@execute
            }
            val answer = runCatching { queryWeather(app) }
                .onFailure { Log.w(TAG, "Weather query failed", it) }.getOrNull()
            main.post {
                val finished = SystemClock.elapsedRealtime()
                cache.finish(finished, answer != null)
                if (answer != null || cache.expired(finished)) publish(answer)
                if (wanted()) scheduleRetry(app, finished)
            }
        }
    }

    private fun scheduleRetry(app: Context, now: Long) {
        cancelRetry()
        if (data != null) cache.expiresIn(now)?.let { main.postDelayed(expire, it.coerceAtLeast(0L)) }
        val delay = cache.retryDelay(now) ?: return
        val task = Runnable { fetchAsync(app) }
        retry = task
        main.postDelayed(task, delay)
    }

    private fun publish(next: WeatherData?) {
        if (data == next) return
        data = next
        currentWeather = next?.text().orEmpty()
        StatusState.sWeather = currentWeather
        if (wanted()) {
            runCatching { BarClockManager.sync(ModuleConfig.appearance()) }
                .onFailure { Log.w(TAG, "Weather clock refresh failed", it) }
            runCatching { NotifCenterHook.onWeatherChanged() }
                .onFailure { Log.w(TAG, "Weather panel refresh failed", it) }
        }
    }

    private fun queryWeather(context: Context): WeatherData? {
        return queryFromCall(context) ?: queryFromCursor(context)
    }

    /** Queries weather via system lockscreen weather plugin call method (MagicOS standard). */
    private fun queryFromCall(context: Context): WeatherData? = runCatching {
        val cr = context.contentResolver ?: return null
        val extras = Bundle().apply {
            putInt("city_type", 10)
            putInt("dayAndNightWeather", 1)
        }
        val bundle = cr.call(WEATHER_URI, "query_home_city_weather", null, extras)
        if (bundle == null) {
            logDebug("queryFromCall: call returned null bundle")
            return null
        }
        val json = bundle.getString("key_home_city_weather")?.takeIf { it.isNotEmpty() }
        if (json == null) {
            logDebug("queryFromCall: key_home_city_weather is null or empty")
            return null
        }
        parseWeather(org.json.JSONObject(json), System.currentTimeMillis())
    }.onFailure {
        Log.w(TAG, "queryFromCall threw exception", it)
    }.getOrNull()

    internal fun parseWeather(root: org.json.JSONObject, now: Long): WeatherData? {
        val days = root.optJSONArray("weather") ?: return null
        val dayItems = (0 until days.length()).mapNotNull { days.optJSONObject(it) }
        val today = dayItems.firstOrNull { it.optInt("day_index") == 1 } ?: return null

        val sunrise = today.optLong("sunrise_time")
        val sunset = today.optLong("sunset_time")
        val isNight = sunrise > 0L && sunset > 0L && (now < sunrise || now > sunset)
        val prefix = if (isNight) "night_" else ""

        val tempC = temperatureC(today.optString("${prefix}current_temperature"), root.optString("temp_unit"))
            ?: return null
        val condition = today.optString("${prefix}weather_native_des").trim()
            .takeIf { it.isNotEmpty() && !it.equals("null", true) }
            ?: mapIconToCondition(today.optInt("${prefix}weather_icon", -1))
            ?: return null

        logDebug("queryFromCall parsed: $condition $tempC°C")
        return WeatherData(condition, tempC)
    }

    // Both sources default to Celsius. A hot day alone is not evidence of Fahrenheit.
    internal fun temperatureC(raw: String?, unit: String? = null): Int? {
        val text = raw?.trim() ?: return null
        val suffix = text.lastOrNull()?.uppercaseChar()
        val fahrenheit = when (suffix) {
            'F', '℉' -> true
            'C', '℃' -> false
            else -> unit?.trim()?.uppercase() in listOf("F", "°F", "℉")
        }
        val value = text.trimEnd('C', 'c', 'F', 'f', '°', '℃', '℉').trimEnd()
            .toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        val degrees = if (fahrenheit) (value - 32.0) * 5.0 / 9.0 else value
        return degrees.roundToInt().takeIf { it in -100..70 }
    }

    /** Fallback query via ContentProvider table cursor. */
    private fun queryFromCursor(context: Context): WeatherData? {
        val cr = context.contentResolver ?: return null
        return runCatching {
            cr.query(
                WEATHER_URI,
                arrayOf("temperature", "weather_text", "weather_icon", "mobile_link"),
                null, null,
                "update_time DESC LIMIT 1",
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val tempIdx = cursor.getColumnIndex("temperature")
                val iconIdx = cursor.getColumnIndex("weather_icon")
                val textIdx = cursor.getColumnIndex("weather_text")
                val linkIdx = cursor.getColumnIndex("mobile_link")

                if (tempIdx < 0 || cursor.isNull(tempIdx)) return null
                val tempC = temperatureC(cursor.getString(tempIdx)) ?: return null

                var condition: String? = null
                if (textIdx >= 0 && !cursor.isNull(textIdx)) {
                    val t = cursor.getString(textIdx)
                    if (!t.isNullOrBlank() && !t.trim().equals("null", true)) condition = t.trim()
                }

                if (condition == null && linkIdx >= 0 && !cursor.isNull(linkIdx)) {
                    condition = parseConditionFromLink(cursor.getString(linkIdx))
                }

                if (condition == null && iconIdx >= 0 && !cursor.isNull(iconIdx)) {
                    condition = mapIconToCondition(cursor.getInt(iconIdx))
                }

                if (condition == null) return null
                logDebug("queryFromCursor parsed: $condition $tempC°C")
                WeatherData(condition, tempC)
            }
        }.onFailure {
            Log.w(TAG, "queryFromCursor threw exception", it)
        }.getOrNull()
    }

    private fun parseConditionFromLink(link: String?): String? {
        if (link == null) return null
        val idx = link.indexOf("diffSummary=")
        if (idx < 0) return null
        val start = idx + 12
        var end = link.indexOf('&', start)
        if (end < 0) end = link.length
        val decoded = runCatching { URLDecoder.decode(link.substring(start, end), "UTF-8") }.getOrNull() ?: return null
        return WEATHER_KEYWORDS.firstOrNull { decoded.contains(it) }
    }

    private fun mapIconToCondition(icon: Int): String? = when (icon) {
        1, 2, 33 -> "晴"
        3, 4, 34, 47 -> "多云"
        7, 8, 35, 46 -> "阴"
        11, 45 -> "雾"
        in 14..15 -> "雷阵雨"
        in 16..20, 12, 13, 75 -> "雨"
        in 21..25 -> "雪"
        in 26..29 -> "沙尘"
        in 30..32 -> "霾"
        else -> null
    }
}
