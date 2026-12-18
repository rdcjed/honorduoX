package io.github.odomu.honorduo.ui.render

import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ChargeMode
import io.github.odomu.honorduo.model.StatusAppearance

internal object StatusIconPalette {
    fun headsetAlert(a: StatusAppearance, level: Int): Int? =
        if (a.decor.on(Decor.BtAlert) && level in 0..a.decor[Decor.BtThreshold])
            presetColor(a.decor[Decor.BtAlertColor]) else null

    fun bluetoothPreset(a: StatusAppearance, device: Boolean, connected: Boolean): Int = when {
        device -> a.bluetoothDeviceIconColor
        connected && a.decor.on(Decor.BtConnected) -> a.decor[Decor.BtConnectedColor]
        else -> a.bluetoothIconColor
    }

    fun barColor(a: StatusAppearance, mode: ChargeMode, level: Int, low: Boolean, saving: Boolean, fg: Int): Int =
        when {
            low -> if (a.roleColors) {
                if (GlyphInk.isDarkBackground(fg)) a.lowOnDark else a.lowOnLight
            } else 0xfff44336.toInt()
            saving -> 0xffd59a28.toInt()
            else -> chargeColor(a, mode, level, low, saving) ?: presetColor(a.decor[Decor.BarColor]) ?: fg
        }

    fun chargeColor(a: StatusAppearance, mode: ChargeMode, level: Int, low: Boolean, saving: Boolean): Int? {
        val key = mode.color ?: return null
        if (!a.decor.on(Decor.ChargeColors) || saving || low || level <= a.lowThreshold) return null
        return presetColor(a.decor[key])
    }

    fun presetColor(preset: Int): Int? = when (preset) {
        Prefs.ICON_COLOR_DEEP_BLUE -> 0xff005fb5.toInt()
        Prefs.ICON_COLOR_SKY_BLUE -> 0xff0c80f6.toInt()
        Prefs.ICON_COLOR_GREEN -> Prefs.COLOR_BATTERY_CHARGING
        Prefs.ICON_COLOR_PINK -> 0xffef4999.toInt()
        Prefs.ICON_COLOR_YELLOW -> 0xfffff2ab.toInt()
        Prefs.ICON_COLOR_ORANGE -> 0xffee7800.toInt()
        Prefs.ICON_COLOR_RED -> 0xfff44336.toInt()
        Prefs.ICON_COLOR_BLACK -> 0xff000000.toInt()
        Prefs.ICON_COLOR_PURPLE -> 0xff9c5cff.toInt()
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
