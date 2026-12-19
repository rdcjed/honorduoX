package io.github.odomu.honorduo.model

import java.util.Locale

internal enum class SpeedMode { Native, Download, Upload, Stack, Inline, Smart }
internal val DecorSettings.speedMode get() = SpeedMode.entries[get(Decor.SpeedMode)]
internal data class Speed(val up: Double, val down: Double, val preferUp: Boolean = up > down)
internal data class Counters(val network: Long, val time: Long, val tx: Long, val rx: Long)

// Styling and other features share the same preferences blob. Only changes to
// sampling or the quiet period require a fresh counter baseline.
internal fun DecorSettings.sameSpeedSampling(other: DecorSettings): Boolean =
    this[Decor.Network] == other[Decor.Network] && this[Decor.Interval] == other[Decor.Interval] &&
        this[Decor.HideSlow] == other[Decor.HideSlow] && this[Decor.Threshold] == other[Decor.Threshold] &&
        this[Decor.Delay] == other[Decor.Delay]

internal class SpeedMeter {
    private var last: Counters? = null
    private var quietSince: Long? = null
    private var preferUp = false

    fun sample(next: Counters?, options: DecorSettings): Speed? {
        val prev = last
        last = next?.takeIf { it.tx >= 0 && it.rx >= 0 }
        if (prev == null || next == null || next.network != prev.network ||
            next.tx < prev.tx || next.rx < prev.rx ||
            next.time - prev.time !in 1L..options[Decor.Interval] * 3000L
        ) {
            quietSince = null
            preferUp = false
            return null
        }
        val factor = 1000.0 / (next.time - prev.time) / 1024
        val up = (next.tx - prev.tx) * factor
        val down = (next.rx - prev.rx) * factor
        if (up > down * 1.2) preferUp = true
        if (down > up * 1.2) preferUp = false
        if (options.on(Decor.HideSlow) && maxOf(up, down) < options[Decor.Threshold]) {
            val start = quietSince ?: prev.time.also { quietSince = it }
            if (next.time - start >= options[Decor.Delay] * 1000L) return null
        } else quietSince = null
        return Speed(up, down, preferUp)
    }
}

internal fun speedParts(kbps: Double, options: DecorSettings): Pair<String, String> {
    val mb = when (options[Decor.SpeedUnit]) {
        1 -> false
        2 -> true
        else -> kbps >= 1024
    }
    val value = if (mb) kbps / 1024 else kbps
    val decimals = when (val mode = options[Decor.Decimals]) {
        0 -> when {
            value == 0.0 || value >= 100 -> 0
            value >= 10 -> 1
            else -> 2
        }
        else -> mode - 1
    }
    val unit = if (mb) "M" else "K"
    return String.format(Locale.US, "%." + decimals + "f", value) to
        if (options.on(Decor.ShortUnit)) unit else unit + "B/s"
}
