package io.github.odomu.honorduo.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.BluetoothMark
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Indices are stored in existing backups. Append new styles at the end.
private val symbols = listOf(
    R.string.duo_bt_original, R.string.duo_bt_thin, R.string.duo_bt_round, R.string.duo_bt_frame,
    R.string.duo_bt_disc, R.string.duo_bt_wave, R.string.duo_bt_shield, R.string.duo_bt_arrows,
    R.string.duo_bt_circle, R.string.duo_bt_nodes, R.string.duo_bt_echo, R.string.duo_bt_equalizer,
)
private val devices = listOf(
    R.string.duo_bt_original, R.string.duo_bt_phones, R.string.duo_bt_stems, R.string.duo_bt_buds,
    R.string.duo_bt_speaker, R.string.duo_bt_watch, R.string.duo_bt_car, R.string.duo_bt_pad,
)

@Composable
internal fun BluetoothStylePicker(settings: ModuleSettings, write: (Decor, Int) -> Unit) {
    val mark = remember { BluetoothMark() }
    val appearance = StatusAppearance.of(settings)
    val fg = MiuixTheme.colorScheme.onSurface.toArgb()
    val values = settings.decor
    val device = values[Decor.BtDeviceShape]
    val shape = values[Decor.BtShape]
    SettingsGroupTitle(R.string.duo_bt_preview)
    Canvas(Modifier.fillMaxWidth().height(44.dp)) {
        val canvas = drawContext.canvas.nativeCanvas
        for (i in 0..2) {
            val preset = StatusIconPalette.bluetoothPreset(appearance, i == 2, i != 0)
            mark.paint.color = StatusIconPalette.color(preset, appearance, fg) ?: fg
            val side = 32.dp.toPx() * values[if (i == 2) Decor.BtDeviceSize else Decor.BtSize] / 100f
            val x = center.x + (i - 1) * 64.dp.toPx()
            if (i == 2) mark.drawDevice(canvas, x, center.y, side, device)
            else mark.draw(canvas, x, center.y, side, shape, i == 1)
        }
    }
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
    StatusIconStyleGrid(labels, selected, select) { i, ink ->
        mark.paint.color = ink.toArgb()
        if (device) mark.drawDevice(drawContext.canvas.nativeCanvas, center.x, center.y, size.width, i)
        else mark.draw(drawContext.canvas.nativeCanvas, center.x, center.y, size.width, i, false)
    }
}

@Composable
internal fun StatusIconStyleGrid(
    labels: List<Int>, selected: Int, select: (Int) -> Unit,
    rowSizes: List<Int> = labels.chunked(4).map { it.size },
    renderIcon: DrawScope.(Int, Color) -> Unit,
) {
    val palette = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            .selectable(chosen, role = Role.RadioButton) { if (!chosen) select(i) }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Canvas(Modifier.size(25.dp)) { renderIcon(i, ink) }
                        Text(stringResource(labels[i]), color = ink, style = MiuixTheme.textStyles.footnote2,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(columns - count) { Spacer(Modifier.weight(1f)) }
            }
            start += count
        }
    }
}
