package io.github.odomu.honorduo.ui.manager

import android.content.Context
import android.provider.Settings
import io.github.odomu.honorduo.model.Decor
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The system's three animation duration scales. Rotating or resuming an app
 * reads them directly from [Settings.Global], so no hook is involved: the
 * manager writes the values and verifies them.
 */
internal object AnimationScale {
    /** 0.5x, 0.75x, 1.0x, 1.25x and 1.5x, stored in percent. */
    val presets = intArrayOf(50, 75, 100, 125, 150)

    private val keys = listOf(
        Settings.Global.WINDOW_ANIMATION_SCALE,
        Settings.Global.TRANSITION_ANIMATION_SCALE,
        Settings.Global.ANIMATOR_DURATION_SCALE,
    )

    fun value(percent: Int): Float = percent.coerceIn(Decor.AnimScale.range) / 100f

    fun label(percent: Int): String {
        val clamped = percent.coerceIn(Decor.AnimScale.range)
        return if (clamped % 10 == 0) "${clamped / 100}.${(clamped / 10) % 10}x"
        else String.format(Locale.US, "%.2fx", value(clamped))
    }

    fun command(percent: Int): String {
        val text = String.format(Locale.US, "%.2f", value(percent))
        return keys.joinToString(" && ") { "settings put global $it $text" }
    }

    /** The current scale in percent, or null when the three values differ or are out of range. */
    fun current(context: Context): Int? {
        val values = keys.map { key ->
            runCatching { Settings.Global.getFloat(context.contentResolver, key, -1f) }.getOrDefault(-1f)
        }
        if (values.any { it < 0f } || values.any { abs(it - values[0]) > 0.001f }) return null
        return (values[0] * 100f).roundToInt().takeIf { it in Decor.AnimScale.range }
    }

    /** Writes all three scales directly when permitted, otherwise through a root shell. */
    fun apply(context: Context, percent: Int) {
        val value = value(percent)
        val direct = runCatching {
            for (key in keys) Settings.Global.putFloat(context.contentResolver, key, value)
        }.isSuccess && matches(context, value)
        if (direct) return
        runRootCommand(command(percent))
        check(matches(context, value)) { "Animation scale was not applied" }
    }

    private fun matches(context: Context, value: Float): Boolean = keys.all { key ->
        abs(Settings.Global.getFloat(context.contentResolver, key, -1f) - value) < 0.001f
    }
}
