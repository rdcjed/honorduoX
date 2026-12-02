package io.github.odomu.honorduo.ui.render

import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance

internal object StatusIconPalette {
    /** A null color leaves the system tint in charge. */
    fun color(preset: Int, appearance: StatusAppearance, foreground: Int): Int? = when (preset) {
        Prefs.ICON_COLOR_DEEP_BLUE -> 0xff005fb5.toInt()
        Prefs.ICON_COLOR_SKY_BLUE -> 0xff0c80f6.toInt()
        Prefs.ICON_COLOR_GREEN -> if (appearance.glyph && appearance.roleColors) {
            if (GlyphInk.isDarkBackground(foreground)) appearance.chargingOnDark else appearance.chargingOnLight
        } else Prefs.COLOR_BATTERY_CHARGING
        Prefs.ICON_COLOR_PINK -> 0xffef4999.toInt()
        else -> null
    }
}
