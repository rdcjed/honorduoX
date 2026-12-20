package io.github.odomu.honorduo.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.BluetoothStyles
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.BluetoothMark
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Keep these labels keyed by persisted style ID, not by grid position.
private val symbolLabels = mapOf(
    0 to R.string.duo_bt_original, 3 to R.string.duo_bt_frame,
    4 to R.string.duo_bt_disc, 5 to R.string.duo_bt_wave,
    6 to R.string.duo_bt_shield, 8 to R.string.duo_bt_circle,
    10 to R.string.duo_bt_echo, 11 to R.string.duo_bt_equalizer,
)
private val deviceLabels = mapOf(
    BluetoothStyles.HEADSET to R.string.duo_bt_phones,
    BluetoothStyles.NEON to R.string.duo_bt_neon,
    BluetoothStyles.CANDY to R.string.duo_bt_candy,
    2 to R.string.duo_bt_stems, 3 to R.string.duo_bt_buds, 4 to R.string.duo_bt_speaker,
    5 to R.string.duo_bt_watch, 6 to R.string.duo_bt_car,
)
private val symbols = BluetoothStyles.symbolOrder.map(symbolLabels::getValue)
private val devices = BluetoothStyles.deviceOrder.map(deviceLabels::getValue)

@Composable
internal fun BluetoothTemplatePreview(settings: ModuleSettings, foreground: Int, modifier: Modifier) {
    val mark = remember { BluetoothMark() }
    val appearance = StatusAppearance.of(settings)
    val values = settings.decor
    val device = BluetoothStyles.device(values[Decor.BtDeviceShape])
    val shape = BluetoothStyles.symbol(values[Decor.BtShape])
    Canvas(modifier) {
        val spacing = minOf(64.dp.toPx(), size.width / 3f)
        val canvas = drawContext.canvas.nativeCanvas
        for (i in 0..2) {
            val preset = StatusIconPalette.bluetoothPreset(appearance, i == 2, i != 0)
            val color = StatusIconPalette.color(preset, appearance, foreground)
            mark.paint.color = color ?: foreground
            val side = minOf(32.dp.toPx() * values[if (i == 2) Decor.BtDeviceSize else Decor.BtSize] / 100f,
                size.height, spacing)
            val x = center.x + (i - 1) * spacing
            if (i == 2) mark.drawDevice(canvas, x, center.y, side, device)
            else mark.draw(canvas, x, center.y, side, shape, i == 1)
        }
    }
}

@Composable
internal fun BluetoothStylePicker(settings: ModuleSettings, write: (Decor, Int) -> Unit) {
    val values = settings.decor
    val device = BluetoothStyles.device(values[Decor.BtDeviceShape])
    val shape = BluetoothStyles.symbol(values[Decor.BtShape])
    SettingsGroupTitle(R.string.duo_bt_shape)
    StyleGrid(symbols, shape, false) { write(Decor.BtShape, it) }
    SettingsGroupTitle(R.string.duo_bt_device_shape)
    StyleGrid(devices, device, true) { write(Decor.BtDeviceShape, it) }
    Text(stringResource(R.string.duo_bt_device_hint), modifier = Modifier.padding(SettingsItemMargin),
        style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
private fun StyleGrid(labels: List<Int>, selected: Int, device: Boolean, select: (Int) -> Unit) {
    val mark = remember { BluetoothMark() }
    val order = if (device) BluetoothStyles.deviceOrder else BluetoothStyles.symbolOrder
    StatusIconStyleGrid(labels, order.indexOf(selected), { select(order[it]) }) { index, ink ->
        val i = order[index]
        mark.paint.color = ink.toArgb()
        if (device) mark.drawDevice(drawContext.canvas.nativeCanvas, center.x, center.y, size.width, i)
        else mark.draw(drawContext.canvas.nativeCanvas, center.x, center.y, size.width, i, false)
    }
}

@Composable
internal fun StatusIconStyleGrid(
    labels: List<Int>, selected: Int, select: (Int) -> Unit,
    rowSizes: List<Int> = labels.chunked(4).map { it.size },
    enabled: Boolean = true,
    iconWidth: Dp = 25.dp,
    renderIcon: DrawScope.(Int, Color) -> Unit,
) {
    val palette = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val compact = LocalCompactSettings.current
    Column(Modifier.fillMaxWidth().alpha(if (enabled) 1f else .45f)
        .padding(horizontal = 8.dp, vertical = if (compact) 2.dp else 4.dp).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
        var start = 0
        val columns = maxOf(4, rowSizes.maxOrNull() ?: 0)
        for (count in rowSizes) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in start until start + count) {
                    val chosen = i == selected
                    val ink = if (chosen) palette.primary else palette.onSurface
                    val fill = if (chosen) ink.copy(alpha = 0.12f) else ink.copy(alpha = 0.045f)
                    Column(
                        Modifier.weight(1f).clip(shape).background(fill)
                            .border(1.5.dp, if (chosen) ink else Color.Transparent, shape)
                            .selectable(chosen, enabled = enabled, role = Role.RadioButton) { if (!chosen) select(i) }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Canvas(Modifier.size(iconWidth, 25.dp)) { renderIcon(i, ink) }
                        Text(stringResource(labels[i]), color = ink, style = MiuixTheme.textStyles.footnote2,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (start + count == labels.size) repeat(columns - count) { Spacer(Modifier.weight(1f)) }
            }
            start += count
        }
    }
}
