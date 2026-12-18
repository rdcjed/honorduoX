package io.github.odomu.honorduo.ui.control

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.odomu.honorduo.ui.render.BluetoothMark
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import io.github.odomu.honorduo.model.StatusAppearance
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import io.github.odomu.honorduo.ui.render.DockSurface
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.ui.component.SettingsGroupTitle
import io.github.odomu.honorduo.model.Speed
import io.github.odomu.honorduo.model.SpeedMode
import io.github.odomu.honorduo.model.speedMode
import io.github.odomu.honorduo.ui.render.SpeedLayout
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.res.stringResource
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DockGrid
import io.github.odomu.honorduo.model.dockColumns
import io.github.odomu.honorduo.model.dockHeight
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.ui.component.DependentSettings
import io.github.odomu.honorduo.ui.component.GlassDropdownPreference
import io.github.odomu.honorduo.ui.component.IconColorPreference
import io.github.odomu.honorduo.ui.component.IntSlider
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import io.github.odomu.honorduo.ui.manager.SettingsStore
import top.yukonga.miuix.kmp.preference.SwitchPreference

internal class DecorControls(settings: ModuleSettings, val update: ((SettingsStore) -> Unit) -> Unit) {
    private val values = settings.decor
    private val source = settings
    private val speedScale = settings.networkSpeedScale
    private fun write(key: Decor, value: Int) = update { it.setDecor(key, value) }

    @Composable
    private fun Toggle(key: Decor, title: Int, summary: Int? = null) {
        SwitchPreference(
            checked = values.on(key), title = stringResource(title),
            summary = summary?.let { stringResource(it) }, insideMargin = SettingsItemMargin,
            onCheckedChange = { write(key, if (it) 1 else 0) },
        )
    }

    @Composable
    private fun Slider(key: Decor, title: Int, unit: String = "dp", step: Int = 1) {
        IntSlider(
            value = values[key], min = key.range.first, max = key.range.last, step = step,
            title = stringResource(title), summary = "", enabled = true,
            onValueChange = { write(key, it) }, valueTextSuffix = unit, onReset = { write(key, key.default) },
        )
    }

    @Composable
    private fun Choice(key: Decor, title: Int, vararg options: Int) {
        GlassDropdownPreference(
            items = options.map { stringResource(it) }, selectedIndex = values[key],
            title = stringResource(title), summary = null, insideMargin = SettingsItemMargin,
            enabled = true, onSelectedIndexChange = { write(key, it) },
        )
    }

    @Composable
    private fun Color(key: Decor, title: Int) {
        IconColorPreference(values[key], title, null) { write(key, it) }
    }

    @Composable
    fun BluetoothIcons() {
        if (source.hideBluetoothIcon) return
        Choice(Decor.BtShape, R.string.duo_bt_shape, R.string.duo_bt_original,
            R.string.duo_bt_thin, R.string.duo_bt_round, R.string.duo_bt_frame)
        if (values[Decor.BtShape] != 0) {
            SettingsGroupTitle(R.string.duo_bt_preview)
            val mark = remember { BluetoothMark() }
            val appearance = StatusAppearance.of(source)
            val fg = MiuixTheme.colorScheme.onSurface.toArgb()
            Canvas(Modifier.fillMaxWidth().height(56.dp)) {
                for (index in 0..1) {
                    val connected = index == 1
                    val preset = StatusIconPalette.bluetoothPreset(appearance, false, connected)
                    mark.paint.color = StatusIconPalette.color(preset, appearance, fg) ?: fg
                    mark.draw(drawContext.canvas.nativeCanvas, center.x + (2 * index - 1) * 36.dp.toPx(),
                        center.y, 32.dp.toPx() * values[Decor.BtSize] / 100f, values[Decor.BtShape], connected)
                }
            }
        }
        Slider(Decor.BtSize, R.string.duo_bt_size, "%")
        Slider(Decor.BtDeviceSize, R.string.duo_bt_device_size, "%")
        Toggle(Decor.BtConnected, R.string.duo_bt_connected, R.string.duo_bt_connected_note)
        if (values.on(Decor.BtConnected)) Color(Decor.BtConnectedColor, R.string.duo_bt_connected_color)
    }

    @Composable
    fun HeadsetAlert() {
        Toggle(Decor.BtAlert, R.string.duo_bt_alert, R.string.duo_bt_alert_note)
        if (values.on(Decor.BtAlert)) {
            Slider(Decor.BtThreshold, R.string.duo_bt_threshold, "%")
            Color(Decor.BtAlertColor, R.string.duo_bt_color)
        }
    }

    @Composable
    fun SpeedControls() {
        Choice(Decor.SpeedMode, R.string.duo_speed_mode, R.string.duo_speed_native, R.string.duo_speed_down, R.string.duo_speed_up, R.string.duo_speed_stack, R.string.duo_speed_inline, R.string.duo_speed_smart)
        Text(stringResource(R.string.duo_speed_note), Modifier.padding(horizontal = 12.dp),
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        val mode = values.speedMode
        if (mode == SpeedMode.Native) return
        SettingsGroupTitle(R.string.duo_speed_example)
        val fg = MiuixTheme.colorScheme.onSurface.toArgb()
        Canvas(Modifier.fillMaxWidth().height(64.dp)) {
            val sample = SpeedLayout(Speed(320.0, 1280.0), values, density, 18.dp.toPx() * speedScale / 100f, fg)
            val scale = minOf(1f, size.width / sample.width, size.height / sample.height)
            sample.draw(drawContext.canvas.nativeCanvas, (size.width - sample.width * scale) / 2,
                (size.height - sample.height * scale) / 2, scale)
        }
        if (mode == SpeedMode.Stack || mode == SpeedMode.Inline) Toggle(Decor.DownloadFirst, R.string.duo_speed_order)
        Choice(Decor.Arrow, R.string.duo_speed_arrow, R.string.duo_speed_left, R.string.duo_speed_right, R.string.duo_speed_none)
        if (mode == SpeedMode.Stack) {
            Choice(Decor.Align, R.string.duo_speed_align, R.string.duo_speed_left, R.string.duo_speed_center, R.string.duo_speed_right)
            Slider(Decor.LineGap, R.string.duo_speed_line_gap)
        }
        SettingsGroupTitle(R.string.duo_speed_style)
        Choice(Decor.SpeedUnit, R.string.duo_speed_unit, R.string.duo_speed_auto, R.string.duo_speed_kb, R.string.duo_speed_mb)
        Toggle(Decor.ShortUnit, R.string.duo_speed_short)
        Choice(Decor.Decimals, R.string.duo_speed_decimals, R.string.duo_speed_auto, R.string.duo_speed_zero, R.string.duo_speed_one, R.string.duo_speed_two)
        Slider(Decor.SpeedWeight, R.string.duo_speed_weight, "", step = WEIGHT_STEP)
        Slider(Decor.UnitSize, R.string.duo_speed_unit_size, "%")
        Slider(Decor.UnitGap, R.string.duo_speed_unit_gap)
        SettingsGroupTitle(R.string.duo_speed_colors)
        if (mode != SpeedMode.Download) Color(Decor.UpColor, R.string.duo_speed_up_color)
        if (mode != SpeedMode.Upload) Color(Decor.DownColor, R.string.duo_speed_down_color)
        if (values[Decor.Arrow] != 2) Color(Decor.ArrowColor, R.string.duo_speed_arrow_color)
        SettingsGroupTitle(R.string.duo_speed_sampling)
        Choice(Decor.Network, R.string.duo_speed_network, R.string.duo_speed_all, R.string.duo_speed_wifi, R.string.duo_speed_cell)
        Slider(Decor.Interval, R.string.duo_speed_interval, "s")
        Toggle(Decor.HideSlow, R.string.duo_speed_hide, R.string.duo_speed_hide_note)
        if (values.on(Decor.HideSlow)) {
            Slider(Decor.Threshold, R.string.duo_speed_threshold, "KB/s")
            Slider(Decor.Delay, R.string.duo_speed_delay, "s")
        }
    }

    @Composable
    private fun DockPreview() {
        val surface = remember { DockSurface() }
        val dark = isSystemInDarkTheme()
        val icons = remember { listOf(0xff3699fa, 0xff37c89f, 0xffffad44, 0xff9366eb, 0xffef6278) }
        SettingsGroupTitle(R.string.duo_dock_preview)
        Canvas(Modifier.fillMaxWidth().height(128.dp)) {
            val unit = minOf(density, size.width / 360f, size.height / 202f)
            val width = size.width * values[Decor.DockWidth] / 100f
            val height = unit * values.dockHeight()
            val top = size.height - height - unit * (6 + values[Decor.DockOffset])
            drawRoundRect(androidx.compose.ui.graphics.Color(if (dark) 0xff394355 else 0xffbbc8db),
                cornerRadius = CornerRadius(14.dp.toPx()))
            surface.update(values, width, height, unit, dark)
            surface.draw(drawContext.canvas.nativeCanvas, center.x - width / 2, top)
            val rows = values[Decor.DockRows]
            val count = rows * values.dockColumns(5)
            val grid = DockGrid(count, rows, width, height, values[Decor.DockGapX] * unit,
                values[Decor.DockGapY] * unit)
            val factor = values[Decor.DockIcons] / 100f
            val side = minOf(44 * unit, grid.cell * 0.8f) * factor
            repeat(count) { index ->
                val x = center.x + (grid.x(index) - width / 2) * factor
                val y = top + height / 2 + (grid.y(index) - height / 2) * factor
                drawRoundRect(androidx.compose.ui.graphics.Color(icons[index % icons.size]),
                    Offset(x - side / 2, y - side / 2), Size(side, side), CornerRadius(side * 0.28f))
            }
        }
    }

    @Composable
    fun Dock() {
        Toggle(Decor.Dock, R.string.decor_dock, R.string.decor_dock_detail)
        if (values.on(Decor.Dock)) DependentSettings {
            DockPreview()
            Toggle(Decor.DockHideSearch, R.string.dock_hide_search, R.string.dock_hide_search_detail)
            GlassDropdownPreference(
                items = listOf(stringResource(R.string.dock_grid_default)) + (3..8).map { it.toString() },
                selectedIndex = values[Decor.DockColumns], title = stringResource(R.string.dock_grid_columns),
                summary = null, insideMargin = SettingsItemMargin, enabled = true,
                onSelectedIndexChange = { write(Decor.DockColumns, it) },
            )
            GlassDropdownPreference(
                items = listOf(stringResource(R.string.dock_row_single), stringResource(R.string.dock_row_double)),
                selectedIndex = values[Decor.DockRows] - 1, title = stringResource(R.string.dock_grid_rows),
                summary = null, insideMargin = SettingsItemMargin, enabled = true,
                onSelectedIndexChange = { write(Decor.DockRows, it + 1) },
            )
            val double = values[Decor.DockRows] == 2
            if (double) Toggle(Decor.DockAutoHeight, R.string.dock_grid_auto)
            if (!double) Slider(Decor.DockHeight, R.string.decor_height)
            else if (!values.on(Decor.DockAutoHeight)) Slider(Decor.DockDoubleHeight, R.string.dock_double_height)
            Slider(Decor.DockGapX, R.string.dock_grid_gap_x)
            if (double) Slider(Decor.DockGapY, R.string.dock_grid_gap_y)
            Text(stringResource(R.string.dock_grid_note), Modifier.padding(horizontal = 12.dp),
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Slider(Decor.DockWidth, R.string.decor_width, "%")
            Slider(Decor.DockOffset, R.string.decor_offset)
            Slider(Decor.DockIcons, R.string.duo_dock_icons, "%")
            SettingsGroupTitle(R.string.duo_dock_background)
            Slider(Decor.DockRadius, R.string.decor_radius)
            Slider(Decor.DockTransparency, R.string.decor_transparency, "%")
            Color(Decor.DockFill, R.string.duo_dock_fill)
            Choice(Decor.DockGradient, R.string.duo_dock_gradient, R.string.duo_dock_solid,
                R.string.duo_dock_horizontal, R.string.duo_dock_vertical, R.string.duo_dock_diagonal)
            if (values[Decor.DockGradient] != 0) Color(Decor.DockEnd, R.string.duo_dock_end)
            Slider(Decor.DockOutline, R.string.duo_dock_outline)
            if (values[Decor.DockOutline] > 0) {
                Color(Decor.DockEdge, R.string.duo_dock_edge)
                Slider(Decor.DockEdgeAlpha, R.string.duo_dock_opacity, "%")
            }
        }
    }

    @Composable
    fun Notifications() {
        Toggle(Decor.TwoRows, R.string.decor_two_rows, R.string.decor_two_rows_detail)
        if (values.on(Decor.TwoRows)) DependentSettings {
            Slider(Decor.Columns, R.string.decor_columns, "")
            Slider(Decor.GapX, R.string.decor_gap_x)
            Slider(Decor.GapY, R.string.decor_gap_y)
            Choice(Decor.VerticalFirst, R.string.decor_order, R.string.decor_rows_first, R.string.decor_columns_first)
            Toggle(Decor.OverflowDot, R.string.decor_overflow)
        }
        Toggle(Decor.Colored, R.string.decor_colored, R.string.decor_colored_detail)
        if (values.on(Decor.TwoRows) || values.on(Decor.Colored)) {
            Slider(Decor.Size, R.string.decor_size, "%")
        }
    }

    @Composable
    fun Battery() {
        Toggle(Decor.Bar, R.string.decor_bar, R.string.decor_bar_detail)
        if (values.on(Decor.Bar)) DependentSettings {
            Slider(Decor.Thickness, R.string.decor_thickness, "px")
            Slider(Decor.Opacity, R.string.decor_opacity, "%")
            Choice(Decor.Bottom, R.string.decor_position, R.string.decor_top, R.string.decor_bottom)
            Choice(Decor.Direction, R.string.decor_direction, R.string.decor_ltr, R.string.decor_rtl, R.string.decor_middle)
            Color(Decor.BarColor, R.string.decor_bar_color)
            Toggle(Decor.ChargingOnly, R.string.decor_only)
        }
        Toggle(Decor.ChargeColors, R.string.decor_charge, R.string.decor_charge_detail)
        if (values.on(Decor.ChargeColors)) DependentSettings {
            Color(Decor.Normal, R.string.decor_normal)
            Color(Decor.Fast, R.string.decor_fast)
            Color(Decor.Super, R.string.decor_super)
            Color(Decor.Ultra, R.string.decor_ultra)
            Color(Decor.Bypass, R.string.decor_bypass)
        }
    }
}
