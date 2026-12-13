package io.github.odomu.honorduo.ui.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.StatusState
import io.github.odomu.honorduo.ui.component.BackgroundChip
import io.github.odomu.honorduo.ui.component.DependentSettings
import io.github.odomu.honorduo.ui.component.IntSlider
import io.github.odomu.honorduo.ui.component.LocalDropdownBackdrop
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import io.github.odomu.honorduo.ui.component.LocalCompactSettings
import io.github.odomu.honorduo.ui.component.Swatch
import io.github.odomu.honorduo.ui.control.ContentControlRow
import io.github.odomu.honorduo.ui.control.DecorControls
import io.github.odomu.honorduo.ui.control.SettingsPart
import io.github.odomu.honorduo.ui.control.SliderRow
import io.github.odomu.honorduo.ui.control.ContentControl
import io.github.odomu.honorduo.ui.control.contentControlsFor
import io.github.odomu.honorduo.ui.control.roleColorsForPart
import io.github.odomu.honorduo.ui.control.slidersForEditor
import io.github.odomu.honorduo.ui.manager.SettingsStore
import top.yukonga.miuix.kmp.basic.ColorPalette
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val dependentControls = mapOf(
    ContentControl.BoltAnimEnabled to listOf(ContentControl.BoltAnim),
    ContentControl.Temperature to listOf(ContentControl.TempChargingOnly),
    ContentControl.Current to listOf(ContentControl.CurrentUnit, ContentControl.CurrentPositive),
    ContentControl.BtBatteryMode to listOf(ContentControl.BtBatteryStyle),
    ContentControl.ClockWeekday to listOf(ContentControl.ClockWeekdayFormat),
    ContentControl.ClockWeather to listOf(ContentControl.ClockWeatherStyle),
    ContentControl.ShadeWeather to listOf(ContentControl.ShadeWeatherStyle, ContentControl.ShadeWeatherClick),
)
private val childControls = dependentControls.values.flatten().toSet()

@Composable
internal fun PartSettingsSheet(
    show: Boolean,
    part: SettingsPart,
    settings: ModuleSettings,
    update: ((SettingsStore) -> Unit) -> Unit,
    onEditColor: (RoleColor) -> Unit,
    onResetColors: () -> Unit,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
    onOpenTrioLayout: (() -> Unit)? = null,
    preview: (@Composable () -> Unit)? = null,
    ringSettings: ModuleSettings = settings,
) {
    val a = StatusAppearance.of(settings)
    val rows = slidersForEditor(part)
    val controls = contentControlsFor(part)
    var showDigitColorDialog by remember { mutableStateOf(false) }
    val colors = when (part) {
        SettingsPart.Battery ->
            listOf(RoleColor.Low, RoleColor.Charging, RoleColor.Critical)
        else -> part.part?.let(::roleColorsForPart).orEmpty()
    }
    val density = LocalDensity.current
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val maxHeight = (windowHeight - topInset - 64.dp).coerceAtLeast(0.dp)
    val bottomInset = WindowInsets.navigationBars.asPaddingValues()
        .calculateBottomPadding()
    val sheetBackdrop = rememberLayerBackdrop()

    OverlayBottomSheet(
        show = show,
        modifier = Modifier.layerBackdrop(sheetBackdrop),
        title = stringResource(R.string.drawing_settings_title, stringResource(part.labelRes)),
        insideMargin = DpSize(12.dp, 6.dp),
        onDismissRequest = onDismiss,
        onDismissFinished = onDismissFinished,
    ) {
        CompositionLocalProvider(
            LocalDropdownBackdrop provides sheetBackdrop,
            LocalCompactSettings provides true,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .padding(bottom = bottomInset),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp),
                ) {
                    preview?.invoke()
                    if (part == SettingsPart.Shade) {
                        rows.forEach { SliderRow(it, settings, update) }
                    }
                    controls.filterNot {
                        it == ContentControl.WifiStyleSwitch || it in childControls
                    }.forEach { control ->
                        ContentControlRow(control, settings, update, ringSettings)
                        val children = dependentControls[control]
                        if (children != null) {
                            DependentSettings {
                                children.forEach { ContentControlRow(it, settings, update, ringSettings) }
                                if (control == ContentControl.Temperature && settings.perfTemp) {
                                    TemperatureAlertSettings(settings, a.roleColorsTemp, update, onEditColor)
                                }
                            }
                        }
                    }
                    if (onOpenTrioLayout != null) {
                        ArrowPreference(
                            title = stringResource(R.string.settings_trio_layout_title),
                            summary = stringResource(R.string.settings_trio_layout_summary),
                            insideMargin = SettingsItemMargin,
                            onClick = onOpenTrioLayout,
                        )
                    }
                    if (rows.isEmpty() && colors.isEmpty() && controls.isEmpty()) {
                        Text(
                            text = stringResource(R.string.drawing_settings_none),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }

                    if (part == SettingsPart.Battery) DecorControls(settings, update).Battery()
                    if (colors.isNotEmpty() && part == SettingsPart.Battery) {
                        SwitchPreference(
                            checked = a.roleColors,
                            title = stringResource(R.string.color_role_title),
                            insideMargin = SettingsItemMargin,
                            onCheckedChange = { value -> update { it.setRoleColors(value) } },
                        )
                        if (a.roleColors) {
                            DependentSettings {
                                IntSlider(
                                    value = settings.lowThreshold,
                                    min = Prefs.MIN_LOW_THRESHOLD,
                                    max = Prefs.MAX_LOW_THRESHOLD,
                                    title = stringResource(R.string.low_threshold_title),
                                    summary = stringResource(R.string.low_threshold_summary),
                                    enabled = true,
                                    onValueChange = { value -> update { it.setLowThreshold(value) } },
                                    onReset = { update { it.setLowThreshold(Prefs.DEF_LOW_THRESHOLD) } },
                                )
                                if (a.glyph) colors.forEach { RoleColorRow(it, settings, onEditColor) }
                            }
                        }
                    }

                    if (part != SettingsPart.Shade) {
                        rows.forEach { spec ->
                            if (spec.enabled(a)) {
                                SliderRow(spec, settings, update)
                            }
                        }
                    }

                    if (part == SettingsPart.Clock || part == SettingsPart.Bolt) {
                        if (part == SettingsPart.Clock) {
                            ArrowPreference(
                                title = stringResource(R.string.clock_digit_colors_title),
                                summary = stringResource(R.string.color_field_summary),
                                insideMargin = SettingsItemMargin,
                                onClick = { showDigitColorDialog = true },
                            )
                        }
                        colors.forEach { RoleColorRow(it, settings, onEditColor) }
                    }

                    if (part == SettingsPart.Battery || part == SettingsPart.Clock || part == SettingsPart.Bolt || (part == SettingsPart.Readouts && a.roleColorsTemp)) {
                        ArrowPreference(
                            title = stringResource(R.string.color_reset),
                            summary = stringResource(R.string.color_reset_summary),
                            insideMargin = SettingsItemMargin,
                            onClick = onResetColors,
                        )
                    }
                    if (part == SettingsPart.Wifi) {
                        ContentControlRow(ContentControl.WifiStyleSwitch, settings, update, ringSettings)
                    }
                }
            }

            if (showDigitColorDialog) {
                ClockDigitColorDialog(
                    settings = settings,
                    update = update,
                    onDismiss = { showDigitColorDialog = false },
                )
            }
        }
    }
}

@Composable
private fun TemperatureAlertSettings(
    settings: ModuleSettings,
    alertEnabled: Boolean,
    update: ((SettingsStore) -> Unit) -> Unit,
    onEditColor: (RoleColor) -> Unit,
) {
    SwitchPreference(
        checked = alertEnabled,
        title = stringResource(R.string.color_role_temp_title),
        summary = stringResource(R.string.color_role_temp_summary),
        insideMargin = SettingsItemMargin,
        onCheckedChange = { value -> update { it.setRoleColorsTemp(value) } },
    )
    if (alertEnabled) {
        DependentSettings {
            IntSlider(
                value = settings.tempThreshold,
                min = Prefs.MIN_TEMP_THRESHOLD,
                max = Prefs.MAX_TEMP_THRESHOLD,
                title = stringResource(R.string.temp_threshold_title),
                summary = stringResource(R.string.temp_threshold_summary),
                valueTextSuffix = "℃",
                enabled = true,
                onValueChange = { value -> update { it.setTempThreshold(value) } },
                onReset = { update { it.setTempThreshold(Prefs.DEF_TEMP_THRESHOLD) } },
            )
            RoleColorRow(RoleColor.HighTemp, settings, onEditColor)
        }
    }
}

@Composable
private fun RoleColorRow(role: RoleColor, settings: ModuleSettings, onEditColor: (RoleColor) -> Unit) {
    ArrowPreference(
        title = stringResource(role.labelRes),
        summary = stringResource(R.string.color_field_summary),
        insideMargin = SettingsItemMargin,
        startAction = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Swatch(colorFor(settings, role, onDark = true))
                Swatch(colorFor(settings, role, onDark = false))
            }
        },
        onClick = { onEditColor(role) },
    )
}

/**
 * Dedicated modal dialog for customizing per-character time colors.
 */
@Composable
internal fun ClockDigitColorDialog(
    settings: ModuleSettings,
    update: ((SettingsStore) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var onDark by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(0) }
    val sample = StatusState.sClockBarText.ifEmpty { StatusState.sClockText }.ifEmpty { "19:41:05" }
    val colors = if (onDark) settings.clockDigitColorsOnDark else settings.clockDigitColorsOnLight
    val selectedColor = colors.getOrElse(selected) { 0 }
    val timeColor = colorFor(settings, RoleColor.ClockTime, onDark)
    val defaultInk = when {
        timeColor != Prefs.DEF_COLOR_CLOCK -> Color(timeColor)
        onDark -> Color.White
        else -> Color.Black
    }

    OverlayDialog(
        show = true,
        title = stringResource(R.string.clock_digit_colors_title),
        summary = stringResource(R.string.clock_digit_colors_summary),
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BackgroundChip(
                    label = stringResource(R.string.color_on_light),
                    selected = !onDark,
                    modifier = Modifier.weight(1f),
                ) { onDark = false }
                BackgroundChip(
                    label = stringResource(R.string.color_on_dark),
                    selected = onDark,
                    modifier = Modifier.weight(1f),
                ) { onDark = true }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sample.forEachIndexed { index, glyph ->
                        val picked = colors.getOrElse(index) { 0 }
                        val isSelected = index == selected
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isSelected) {
                                        MiuixTheme.colorScheme.primary.copy(alpha = 0.22f)
                                    } else {
                                        MiuixTheme.colorScheme.surfaceContainerHigh
                                    },
                                )
                                .clickable(role = Role.Button) { selected = index },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = glyph.toString(),
                                style = MiuixTheme.textStyles.headline2,
                                color = if (picked != 0) Color(picked) else defaultInk,
                            )
                        }
                    }
                }
            }

            ColorPalette(
                color = if (selectedColor != 0) Color(selectedColor) else defaultInk,
                onColorChanged = { picked ->
                    update { it.setClockDigitColor(selected, onDark, picked.toArgb()) }
                },
                modifier = Modifier.padding(top = 10.dp),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    text = stringResource(R.string.clock_digit_color_clear_one),
                    onClick = {
                        update { it.setClockDigitColor(selected, onDark, 0) }
                    },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = stringResource(R.string.clock_digit_color_clear_all),
                    onClick = {
                        update { it.clearClockDigitColors() }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
