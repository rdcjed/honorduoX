package io.github.odomu.honorduo.model

import android.content.SharedPreferences

internal object DisplayWidthSettings {
    val range = 320..720

    fun read(preferences: SharedPreferences): Int? = runCatching {
        preferences.getInt(Prefs.KEY_SMALLEST_DISPLAY_WIDTH, 0).takeIf { it in range }
    }.getOrNull()

    fun densityFor(shortEdgePx: Int, widthDp: Int): Int? {
        if (shortEdgePx <= 0 || widthDp !in range) return null
        val density = shortEdgePx.toLong() * 160 / widthDp
        return density.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
    }
}

/** One event-driven attempt. A second read rejects a width changed while querying the display. */
internal class DisplayWidthRestore(
    private val savedWidth: () -> Int?,
    private val displaySize: () -> DisplaySize?,
    private val applyDensity: (Int) -> Unit,
) {
    data class DisplaySize(val widthPx: Int, val heightPx: Int, val densityDpi: Int)

    fun restore(): Int? {
        val width = savedWidth()?.takeIf { it in DisplayWidthSettings.range } ?: return null
        val display = displaySize() ?: return null
        if (display.densityDpi <= 0) return null
        val density = DisplayWidthSettings.densityFor(minOf(display.widthPx, display.heightPx), width) ?: return null
        if (density == display.densityDpi || savedWidth() != width) return null
        applyDensity(density)
        return density
    }
}
