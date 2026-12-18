package io.github.odomu.honorduo.ui.component

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.ui.render.BatteryIconShape
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val batteryStyles = listOf(
    BatteryIconShape.SYSTEM_DEFAULT to R.string.battery_style_system_default,
    BatteryIconShape.NEON to R.string.battery_style_neon,
    BatteryIconShape.PIXEL to R.string.battery_style_pixel,
    BatteryIconShape.MECH to R.string.battery_style_mech,
    BatteryIconShape.FROST to R.string.battery_style_frost,
    BatteryIconShape.CELL to R.string.battery_style_cell,
    BatteryIconShape.STRIPES to R.string.battery_style_stripes,
    BatteryIconShape.DOUBLE_FRAME to R.string.battery_style_double,
)
private val batteryStyleLabels = batteryStyles.map { it.second }

@Composable
internal fun BatteryStylePicker(settings: ModuleSettings, select: (Int) -> Unit, followSystem: (Boolean) -> Unit) {
    if (!settings.showBatteryIndicator) return
    SettingsGroupTitle(R.string.battery_style_title)
    val preview = remember { BatteryIconShape.Preview() }
    val vertical = settings.batteryIconVertical
    val selected = settings.decor[Decor.BatteryShape]
    val follows = settings.decor.on(Decor.BatteryFollowSystem)
    // Preserve hidden legacy styles in saved settings without falsely selecting a new tile.
    val current = if (selected == 0 && !vertical) BatteryIconShape.SYSTEM_DEFAULT else selected
    StatusIconStyleGrid(batteryStyleLabels, batteryStyles.indexOfFirst { it.first == current },
        { select(batteryStyles[it].first) }) { index, ink ->
        preview.draw(drawContext.canvas.nativeCanvas, size.width, size.height, vertical,
            batteryStyles[index].first, ink.toArgb(), follows)
    }
    if (selected in BatteryIconShape.NEON..BatteryIconShape.DOUBLE_FRAME) {
        SwitchPreference(checked = follows, title = stringResource(R.string.battery_style_follow_system),
            summary = stringResource(R.string.battery_style_follow_system_note), insideMargin = SettingsItemMargin,
            onCheckedChange = followSystem)
    }
    Text(stringResource(R.string.battery_style_default_hint), modifier = Modifier.padding(SettingsItemMargin),
        style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
