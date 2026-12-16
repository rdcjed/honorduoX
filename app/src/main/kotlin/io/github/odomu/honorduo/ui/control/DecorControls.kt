package io.github.odomu.honorduo.ui.control

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Decor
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
    private fun Slider(key: Decor, title: Int, unit: String = "dp") {
        IntSlider(
            value = values[key], min = key.range.first, max = key.range.last,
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
    fun Dock() {
        Toggle(Decor.Dock, R.string.decor_dock, R.string.decor_dock_detail)
        if (values.on(Decor.Dock)) DependentSettings {
            Slider(Decor.DockHeight, R.string.decor_height)
            Slider(Decor.DockWidth, R.string.decor_width, "%")
            Slider(Decor.DockRadius, R.string.decor_radius)
            Slider(Decor.DockTransparency, R.string.decor_transparency, "%")
            Slider(Decor.DockOffset, R.string.decor_offset)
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
        }
    }
}
