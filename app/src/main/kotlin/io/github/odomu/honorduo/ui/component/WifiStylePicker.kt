package io.github.odomu.honorduo.ui.component

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import io.github.odomu.honorduo.ui.render.WifiIconRenderer
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val wifiPickerRows = listOf(
    listOf(Prefs.WIFI_STYLE_SYSTEM, Prefs.WIFI_STYLE_ORIGINAL, 8, 10),
    listOf(11, 12, 13, Prefs.WIFI_STYLE_DOTS),
    listOf(0, 2, Prefs.WIFI_STYLE_CHEVRON, Prefs.WIFI_STYLE_SPLIT),
)
private val wifiPickerLabels = listOf(
    R.string.wifi_system_default, R.string.wifi_style_original, R.string.wifi_theme_neon,
    R.string.wifi_theme_badge,
    R.string.wifi_theme_orbit, R.string.wifi_theme_rainbow, R.string.wifi_theme_angular,
    R.string.wifi_style_dots,
    R.string.wifi_style_round, R.string.wifi_style_fan, R.string.wifi_style_chevron,
    R.string.wifi_style_split,
)
private val wifiPickerIds = wifiPickerRows.flatten()

@Composable
internal fun WifiStylePicker(
    settings: ModuleSettings, select: (Int) -> Unit, setThemeColors: (Boolean) -> Unit,
) {
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val box = remember { RectF() }
    val foreground = MiuixTheme.colorScheme.onSurface.toArgb()
    val appearance = StatusAppearance.of(settings)
    val customColor = StatusIconPalette.color(settings.wifiIconColor, appearance, foreground)
    SettingsGroupTitle(R.string.wifi_icon_style_title)
    StatusIconStyleGrid(
        wifiPickerLabels, wifiPickerIds.indexOf(appearance.wifiIconStyle),
        { select(wifiPickerIds[it]) }, rowSizes = wifiPickerRows.map { it.size },
    ) { index, ink ->
        val width = minOf(size.width, 28.dp.toPx())
        val height = width * 0.75f
        val style = wifiPickerIds[index]
        val themed = Prefs.usesWifiTheme(style)
        box.set(center.x - width / 2f, center.y - height / 2f,
            center.x + width / 2f, center.y + height / 2f)
        WifiIconRenderer.draw(drawContext.canvas.nativeCanvas, box,
            if (style == Prefs.WIFI_STYLE_SYSTEM) Prefs.WIFI_STYLE_ORIGINAL else style,
            settings.wifiStyleSwitch && !themed &&
                style != Prefs.WIFI_STYLE_SYSTEM && style != Prefs.WIFI_STYLE_ORIGINAL,
            4, customColor ?: if (themed) foreground else ink.toArgb(), 65, settings.arcStroke, paint,
            themed && customColor == null && settings.decor.on(Decor.WifiThemeColors))
    }
    SwitchPreference(
        checked = settings.decor.on(Decor.WifiThemeColors),
        title = stringResource(R.string.wifi_theme_colors),
        summary = stringResource(R.string.wifi_theme_colors_note),
        insideMargin = SettingsItemMargin,
        onCheckedChange = setThemeColors,
    )
}
