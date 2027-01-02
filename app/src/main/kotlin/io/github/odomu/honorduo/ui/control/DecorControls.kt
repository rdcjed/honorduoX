package io.github.odomu.honorduo.ui.control

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.odomu.honorduo.model.BADGE_CUSTOM
import io.github.odomu.honorduo.ui.component.BadgeStylePicker
import io.github.odomu.honorduo.ui.component.BluetoothStylePicker
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt
import io.github.odomu.honorduo.ui.component.Swatch
import io.github.odomu.honorduo.ui.component.TransparencyPalette
import io.github.odomu.honorduo.ui.component.Transparency
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.ui.component.SettingsGroupTitle
import io.github.odomu.honorduo.model.SpeedMode
import io.github.odomu.honorduo.model.speedMode
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.res.stringResource
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.CardGroup
import io.github.odomu.honorduo.model.dockColumns
import io.github.odomu.honorduo.model.dockSearchOption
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
    private fun Slider(key: Decor, title: Int, unit: String = "dp", step: Int = 1, note: Int? = null) {
        IntSlider(
            value = values[key], min = key.range.first, max = key.range.last, step = step,
            title = stringResource(title), summary = note?.let { stringResource(it) }.orEmpty(), enabled = true,
            onValueChange = { write(key, it) }, valueTextSuffix = unit, onReset = { write(key, key.default) },
        )
    }

    @Composable
    private fun TransparencySlider(key: Decor, title: Int) {
        IntSlider(
            value = Transparency.complement(values[key]), min = 0, max = 100,
            title = stringResource(title), summary = "", enabled = true, valueTextSuffix = "%",
            onValueChange = { write(key, Transparency.complement(it)) },
            onReset = { write(key, key.default) },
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
        BluetoothStylePicker(source, ::write)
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
    }

    @Composable
    private fun CollapsibleControls(title: Int, summary: Int, content: @Composable () -> Unit) {
        // Expansion belongs to this sheet session, not to saved device settings.
        var expanded by remember { mutableStateOf(false) }
        val expansionState = stringResource(if (expanded) R.string.settings_section_expanded
            else R.string.settings_section_collapsed)
        BasicComponent(
            modifier = Modifier.fillMaxWidth().semantics { stateDescription = expansionState },
            title = stringResource(title),
            summary = stringResource(summary),
            endActions = {
                Icon(ImageVector.vectorResource(R.drawable.ic_lucide_chevron_down), null,
                    Modifier.size(20.dp).rotate(if (expanded) 180f else 0f),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
            },
            onClick = { expanded = !expanded },
            role = Role.Button,
            holdDownState = false,
            insideMargin = SettingsItemMargin,
        )
        if (expanded) content()
    }

    @Composable
    fun SpeedAdvancedControls() {
        if (values.speedMode == SpeedMode.Native) return
        CollapsibleControls(R.string.duo_speed_advanced, R.string.duo_speed_sampling) {
            Choice(Decor.Network, R.string.duo_speed_network, R.string.duo_speed_all, R.string.duo_speed_wifi, R.string.duo_speed_cell)
            Slider(Decor.Interval, R.string.duo_speed_interval, "s")
            Toggle(Decor.HideSlow, R.string.duo_speed_hide, R.string.duo_speed_hide_note)
            if (values.on(Decor.HideSlow)) {
                Slider(Decor.Threshold, R.string.duo_speed_threshold, "KB/s")
                Slider(Decor.Delay, R.string.duo_speed_delay, "s")
            }
        }
    }

    @Composable
    fun Dock() {
        Toggle(Decor.Dock, R.string.decor_dock, R.string.decor_dock_detail)
        if (values.on(Decor.Dock)) DependentSettings {
            val double = values[Decor.DockRows] == 2
            Toggle(values.dockSearchOption, R.string.dock_hide_search, R.string.dock_hide_search_detail)
            GlassDropdownPreference(
                items = if (double) listOf(stringResource(R.string.dock_grid_default)) +
                    (3..8).map { it.toString() } else (4..6).map { it.toString() },
                selectedIndex = if (double) values[Decor.DockColumns] else values.dockColumns(5) - 4,
                title = stringResource(R.string.dock_grid_columns),
                summary = null, insideMargin = SettingsItemMargin, enabled = true,
                onSelectedIndexChange = {
                    if (double) write(Decor.DockColumns, it) else write(Decor.DockSingleColumns, it + 1)
                },
            )
            GlassDropdownPreference(
                items = listOf(stringResource(R.string.dock_row_single), stringResource(R.string.dock_row_double)),
                selectedIndex = values[Decor.DockRows] - 1, title = stringResource(R.string.dock_grid_rows),
                summary = null, insideMargin = SettingsItemMargin, enabled = true,
                onSelectedIndexChange = { write(Decor.DockRows, it + 1) },
            )
            if (double) {
                Toggle(Decor.DockAutoHeight, R.string.dock_grid_auto)
                if (!values.on(Decor.DockAutoHeight)) Slider(Decor.DockDoubleHeight, R.string.dock_double_height)
                Slider(Decor.DockGapX, R.string.dock_grid_gap_x)
                Slider(Decor.DockGapY, R.string.dock_grid_gap_y)
            } else Slider(Decor.DockHeight, R.string.decor_height)
            Text(stringResource(if (double) R.string.dock_grid_note else R.string.dock_grid_single_note),
                Modifier.padding(horizontal = 12.dp),
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Slider(Decor.DockWidth, R.string.decor_width, "%")
            Slider(Decor.DockOffset, R.string.decor_offset)
            if (double) Slider(Decor.DockIcons, R.string.duo_dock_icons, "%")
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
                TransparencySlider(Decor.DockEdgeAlpha, R.string.duo_dock_opacity)
            }
        }
    }

    @Composable
    private fun IconCornerPreview(percent: Int) {
        val size = 36.dp
        val shape = RoundedCornerShape(size * (percent / 200f))
        Row(
            Modifier.fillMaxWidth().padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
        ) {
            @Composable
            fun Sample(icon: Int, start: UiColor, end: UiColor) {
                Box(
                    Modifier.size(size).background(Brush.linearGradient(listOf(start, end)), shape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(ImageVector.vectorResource(icon), null, Modifier.size(21.dp), tint = UiColor.White)
                }
            }
            Sample(R.drawable.ic_card_clock, UiColor(0xff479fff), UiColor(0xff2853db))
            Sample(R.drawable.ic_card_notifications, UiColor(0xffffaf49), UiColor(0xfff26832))
            Sample(R.drawable.ic_card_wifi, UiColor(0xff27c9ae), UiColor(0xff008a96))
        }
    }

    @Composable
    fun DesktopIcons() {
        Toggle(Decor.DesktopIconsEnabled, R.string.desktop_icons_enable, R.string.desktop_group_enable_note)
        if (!values.on(Decor.DesktopIconsEnabled)) return
        Slider(Decor.DesktopIconSize, R.string.desktop_icon_size, "%", note = R.string.desktop_icon_size_note)
        Toggle(Decor.GlobalIconCorners, R.string.desktop_custom_radius, R.string.desktop_icon_radius_note)
        if (values.on(Decor.GlobalIconCorners)) {
            val radius = Decor.GlobalIconRadius
            IntSlider(
                value = values[radius], min = 0, max = radius.range.last,
                title = stringResource(R.string.desktop_icon_radius), summary = "", enabled = true,
                onValueChange = { write(radius, it) }, valueTextSuffix = "%",
                preview = { IconCornerPreview(it) }, onReset = { write(radius, radius.default) },
            )
        }
        Toggle(Decor.DesktopHideLabel, R.string.desktop_hide_label, R.string.desktop_icons_note)
        if (!values.on(Decor.DesktopHideLabel)) {
            Slider(Decor.DesktopLabelSize, R.string.desktop_label_size, "%")
            val weight = Decor.DesktopLabelWeight
            IntSlider(
                value = values[weight], min = weight.range.first, max = weight.range.last, step = 100,
                title = stringResource(R.string.desktop_label_weight),
                summary = stringResource(R.string.desktop_label_weight_note), enabled = true,
                onValueChange = { write(weight, it) }, onReset = { write(weight, weight.default) },
            )
            Slider(Decor.DesktopLabelGap, R.string.desktop_label_gap)
        }
    }

    @Composable
    fun FolderStyle() = CardStyle(CardGroup.Folder, R.string.folder_surface, R.string.folder_card_radius,
        R.string.folder_card_transparency, R.string.folder_card_background, R.string.folder_surface_note)

    @Composable
    fun WidgetCardStyle() = CardStyle(CardGroup.Widget, R.string.widget_card_enable, R.string.widget_card_radius,
        R.string.widget_card_transparency, R.string.widget_card_background, R.string.widget_card_note)

    @Composable
    fun BoardCardStyle() = CardStyle(CardGroup.Board, R.string.board_card_enable, R.string.board_card_radius,
        R.string.board_card_transparency, R.string.board_card_background, R.string.board_card_scope)

    @Composable
    private fun CardStyle(group: CardGroup, title: Int, radius: Int, transparency: Int, background: Int, note: Int) {
        Toggle(group.enabled, title, R.string.desktop_group_enable_note)
        if (!values.on(group.enabled)) return
        Toggle(group.radiusEnabled, radius)
        if (values.on(group.radiusEnabled)) DependentSettings {
            Slider(group.radius, R.string.decor_radius)
        }
        Toggle(group.transparencyEnabled, transparency)
        if (values.on(group.transparencyEnabled)) DependentSettings {
            Slider(group.transparency, R.string.decor_transparency, "%")
        }
        Choice(group.background, background, R.string.dock_grid_default, R.string.duo_dock_solid,
            R.string.duo_dock_horizontal, R.string.duo_dock_vertical, R.string.duo_dock_diagonal)
        val mode = values[group.background]
        if (mode != 0) DependentSettings {
            CardColor(group, group.start, if (mode == 1) R.string.panel_tint else R.string.widget_card_start)
            if (mode > 1) CardColor(group, group.end, R.string.widget_card_end)
        }
        Note(note)
    }

    @Composable
    private fun CardColor(group: CardGroup, key: Decor, title: Int) {
        var show by remember(key) { mutableStateOf(false) }
        val label = stringResource(title)
        val color = values[key] or 0xff000000.toInt()
        ArrowPreference(title = label, insideMargin = SettingsItemMargin,
            startAction = { Swatch(color) }, onClick = { show = true })
        if (show) OverlayDialog(show = true, title = label, onDismissRequest = { show = false }) {
            val transparency = group.transparency(values)
            TransparencyPalette(color = UiColor(color).copy(alpha = (100 - transparency) / 100f), onColorChanged = { picked ->
                val rgb = picked.toArgb() and 0xffffff
                val next = (100 - picked.alpha * 100).roundToInt().coerceIn(0, 100)
                if (rgb != values[key] || next != transparency) update {
                    it.setWidgetColor(key, rgb, next.takeIf { value -> value != transparency })
                }
            }, modifier = Modifier.padding(top = 8.dp))
            TextButton(text = stringResource(R.string.color_reset_default),
                onClick = { write(key, key.default) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
    }

    @Composable
    fun StatusBarStyle() {
        Choice(Decor.BarInk, R.string.bar_ink, R.string.dock_grid_default, R.string.bar_ink_auto,
            R.string.bar_ink_light, R.string.bar_ink_dark)
        Note(R.string.bar_ink_note)
        Slider(Decor.BarShadow, R.string.bar_text_shadow)
        Choice(Decor.BarBackdrop, R.string.bar_backdrop, R.string.dock_grid_default,
            R.string.duo_dock_solid, R.string.bar_fade)
        if (values[Decor.BarBackdrop] != 0) DependentSettings {
            Color(Decor.BarFill, R.string.bar_fill)
            TransparencySlider(Decor.BarOpacity, R.string.bar_fill_opacity)
        }
    }

    @Composable
    private fun PanelColor(key: Decor, title: Int, opacityKey: Decor = Decor.PanelOpacity) {
        var show by remember(key) { mutableStateOf(false) }
        val label = stringResource(title)
        val color = values[key] or 0xff000000.toInt()
        ArrowPreference(
            title = label, insideMargin = SettingsItemMargin,
            startAction = { Swatch(color) }, onClick = { show = true },
        )
        if (show) OverlayDialog(
            show = true, title = label, summary = stringResource(if (opacityKey == Decor.ShadeOpacity) R.string.shade_opacity_note else R.string.panel_palette_opacity),
            onDismissRequest = { show = false },
        ) {
            TransparencyPalette(
                color = UiColor(color).copy(alpha = values[opacityKey] / 100f),
                onColorChanged = { picked ->
                    // The palette and the page share a single opacity, including in gradient mode.
                    val opacity = (picked.alpha * 100).roundToInt()
                    val rgb = picked.toArgb() and 0xffffff
                    if (opacity != values[opacityKey]) write(opacityKey, opacity)
                    else if (rgb != values[key]) write(key, rgb)
                },
                modifier = Modifier.padding(top = 8.dp),
            )
            TextButton(
                text = stringResource(R.string.color_reset_default),
                onClick = { write(key, key.default) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }

    @Composable
    fun ShadeStyle() {
        Slider(Decor.ShadeTransparency, R.string.shade_transparency, "%")
        Note(R.string.shade_transparency_note)
        Toggle(Decor.ShadeTint, R.string.shade_tint)
        if (values.on(Decor.ShadeTint)) DependentSettings {
            PanelColor(Decor.ShadeColor, R.string.panel_tint, Decor.ShadeOpacity)
            TransparencySlider(Decor.ShadeOpacity, R.string.shade_opacity)
        }
    }

    @Composable
    fun ShadeCards() {
        Toggle(Decor.ShadeCardStyle, R.string.shade_card_style, R.string.shade_card_note)
        if (values.on(Decor.ShadeCardStyle)) DependentSettings {
            Slider(Decor.ShadeCardRadius, R.string.shade_card_radius)
            Slider(Decor.ShadeCardTransparency, R.string.shade_card_transparency, "%")
        }
    }

    @Composable
    fun PanelBackground() {
        Choice(Decor.PanelBackdrop, R.string.panel_backdrop, R.string.dock_grid_default,
            R.string.duo_dock_solid, R.string.bar_fade, R.string.panel_gradient)
        val mode = values[Decor.PanelBackdrop]
        if (mode != 0) DependentSettings {
            PanelColor(Decor.PanelStart, if (mode == 3) R.string.panel_start else R.string.panel_tint)
            if (mode == 3) PanelColor(Decor.PanelEnd, R.string.panel_end)
            TransparencySlider(Decor.PanelOpacity, R.string.bar_fill_opacity)
        }
    }

    @Composable
    fun PanelColumns() {
        Choice(Decor.PanelColumns, R.string.panel_columns, R.string.dock_grid_default,
            R.string.panel_four, R.string.panel_five, R.string.panel_six)
        Note(R.string.panel_columns_note)
    }

    @Composable
    fun PanelSurface() {
        Toggle(Decor.PanelSurface, R.string.panel_surface, R.string.panel_surface_note)
        if (values.on(Decor.PanelSurface)) DependentSettings {
            Slider(Decor.PanelTransparency, R.string.panel_transparency, "%")
            Slider(Decor.PanelRadius, R.string.panel_radius)
        }
    }

    @Composable
    fun TileInk() {
        Toggle(Decor.TileMonochrome, R.string.tile_monochrome, R.string.tile_monochrome_note)
        if (values.on(Decor.TileMonochrome)) DependentSettings {
            Color(Decor.TileMonoColor, R.string.tile_mono_color)
        }
        Toggle(Decor.TileHideLabel, R.string.tile_hide_label, R.string.tile_hide_label_note)
    }

    @Composable
    fun BadgeStyle() {
        Choice(Decor.BadgeStyle, R.string.badge_style, R.string.badge_style_system,
            R.string.badge_style_dot, R.string.badge_style_hidden, R.string.badge_style_custom)
        Slider(Decor.BadgeSize, R.string.badge_size, "%")
        if (values[Decor.BadgeStyle] == BADGE_CUSTOM) {
            BadgeStylePicker(values[Decor.BadgeDesign], values[Decor.BadgeSize]) { write(Decor.BadgeDesign, it) }
        } else {
            Note(R.string.badge_style_note)
        }
    }

    @Composable
    private fun Note(text: Int) {
        Text(stringResource(text), Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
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
    fun BatteryBar() {
        Toggle(Decor.Bar, R.string.decor_bar_enable, R.string.decor_bar_detail)
        if (values.on(Decor.Bar)) DependentSettings {
            Slider(Decor.Thickness, R.string.decor_thickness, "px")
            TransparencySlider(Decor.Opacity, R.string.decor_opacity)
            Choice(Decor.Bottom, R.string.decor_position, R.string.decor_top, R.string.decor_bottom)
            Choice(Decor.Direction, R.string.decor_direction, R.string.decor_ltr, R.string.decor_rtl, R.string.decor_middle)
            Color(Decor.BarColor, R.string.decor_bar_color)
            Toggle(Decor.ChargingOnly, R.string.decor_only)
        }
    }

    @Composable
    fun ChargeColors() {
        Toggle(Decor.ChargeColors, R.string.decor_charge_enable, R.string.decor_charge_detail)
        if (values.on(Decor.ChargeColors)) DependentSettings {
            Color(Decor.Normal, R.string.decor_normal)
            Color(Decor.Fast, R.string.decor_fast)
            Color(Decor.Super, R.string.decor_super)
            Color(Decor.Ultra, R.string.decor_ultra)
            Color(Decor.Bypass, R.string.decor_bypass)
        }
    }
}
