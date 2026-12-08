package io.github.odomu.honorduo.ui.render

import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance

internal object StatusIconPalette {
    fun presetColor(preset: Int): Int? = when (preset) {
        Prefs.ICON_COLOR_DEEP_BLUE -> 0xff005fb5.toInt()
        Prefs.ICON_COLOR_SKY_BLUE -> 0xff0c80f6.toInt()
        Prefs.ICON_COLOR_GREEN -> Prefs.COLOR_BATTERY_CHARGING
        Prefs.ICON_COLOR_PINK -> 0xffef4999.toInt()
        Prefs.ICON_COLOR_YELLOW -> 0xfffff2ab.toInt()
        Prefs.ICON_COLOR_ORANGE -> 0xffee7800.toInt()
        Prefs.ICON_COLOR_RED -> 0xfff44336.toInt()
        else -> null
    }

    /** The normal tint yields to the platform's low-battery and power-save indicators. */
    fun batteryColor(preset: Int, level: Int, low: Boolean, powerSave: Boolean): Int? =
        if (level in (Prefs.BATTERY_GREEN_THRESHOLD + 1)..100 && !low && !powerSave) presetColor(preset) else null

    /** A null color leaves the system tint in charge. */
    fun color(preset: Int, appearance: StatusAppearance, foreground: Int): Int? = when (preset) {
        Prefs.ICON_COLOR_DEEP_BLUE -> 0xff005fb5.toInt()
        Prefs.ICON_COLOR_SKY_BLUE -> 0xff0c80f6.toInt()
        Prefs.ICON_COLOR_GREEN -> if (appearance.glyph && appearance.roleColors) {
            if (GlyphInk.isDarkBackground(foreground)) appearance.chargingOnDark else appearance.chargingOnLight
        } else Prefs.COLOR_BATTERY_CHARGING
        Prefs.ICON_COLOR_PINK -> 0xffef4999.toInt()
        else -> presetColor(preset)
    }
}
