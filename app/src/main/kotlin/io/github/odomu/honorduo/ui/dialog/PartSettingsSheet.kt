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
import androidx.compose.runtime.saveable.rememberSaveable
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
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.StatusState
import io.github.odomu.honorduo.ui.component.BackgroundChip
import io.github.odomu.honorduo.ui.component.DependentSettings
import io.github.odomu.honorduo.ui.component.IntSlider
import io.github.odomu.honorduo.ui.component.LocalDropdownBackdrop
import io.github.odomu.honorduo.ui.component.BatteryStylePicker
import io.github.odomu.honorduo.ui.component.SettingsGroupTitle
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
import io.github.odomu.honorduo.ui.component.Transparency
import io.github.odomu.honorduo.ui.component.TransparencyPalette
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val dependentControls = mapOf(
    ContentControl.BoltAnimEnabled to listOf(ContentControl.BoltAnim),
    ContentControl.Temperature to listOf(ContentControl.TempChargingOnly),
    ContentControl.Current to listOf(ContentControl.CurrentUnit, ContentControl.CurrentPositive),
    ContentControl.BtBatteryMode to listOf(ContentControl.BtBatteryStyle),
    ContentControl.ClockWeekday to listOf(ContentControl.ClockWeekdayFormat),
    ContentControl.ClockWeather to listOf(ContentControl.ClockWeatherStyle),
    ContentControl.ShadeWeather to listOf(ContentControl.ShadeWeatherStyle, ContentControl.ShadeWeatherClick),
)
private val childControls = dependentControls.values.flatten().toSet()

// Group only the current sheet's top-level rows. Children still follow their parent.
internal fun editorSections(part: SettingsPart) = contentControlsFor(part)
    .filterNot { it in childControls }
    .let { controls ->
        if (part != SettingsPart.Notifications) controls else controls.sortedBy {
            when (it) {
                ContentControl.ShadeSeconds, ContentControl.ShadeLunar, ContentControl.ShadeWeather -> 1
                else -> 2
            }
        }
    }
    .groupBy { control ->
        when (control) {
            ContentControl.ReplaceStatusIcon, ContentControl.HideAlarmIcon,
            ContentControl.HideGeekIcon, ContentControl.HideFanIcon,
            ContentControl.HidePowerSaveIcon, ContentControl.HidePrivacyChip -> R.string.settings_appearance_icons
            ContentControl.MergeIcons, ContentControl.Style, ContentControl.CapsuleThreeCentre ->
                R.string.settings_group_style_layout
            ContentControl.ShowBatteryIndicator, ContentControl.BatteryGreenAbove20,
            ContentControl.BatteryIconColor, ContentControl.BatteryIconVertical -> R.string.settings_group_battery
            ContentControl.Value, ContentControl.Percent, ContentControl.ChargingShowsValue -> R.string.settings_group_value
            ContentControl.Bolt, ContentControl.BoltAnimEnabled -> R.string.settings_group_charging
            ContentControl.ShowWifiIndicator, ContentControl.Wifi, ContentControl.Type, ContentControl.ShowOutType,
            ContentControl.TypeHideOnWifi, ContentControl.HideNetType -> R.string.settings_group_position
            ContentControl.StackLabel, ContentControl.FiveGaStyle -> R.string.settings_group_text_style
            ContentControl.ReplaceWifiIcon, ContentControl.WifiIconStyle, ContentControl.WifiIconColor,
            ContentControl.WifiStyleSwitch -> R.string.settings_group_icon_style
            ContentControl.ShowMobileIndicator, ContentControl.SignalColumns, ContentControl.Mobile ->
                R.string.settings_group_signal
            ContentControl.MobileActivity, ContentControl.DataSim, ContentControl.HideSim2 -> R.string.settings_group_sim
            ContentControl.NetworkSpeedPosition -> R.string.settings_group_position
            ContentControl.Fps, ContentControl.PerfSignal -> R.string.settings_group_readouts
            ContentControl.BtBatteryMode -> R.string.bt_battery_title
            ContentControl.HideBluetoothIcon, ContentControl.BluetoothIconColor,
            ContentControl.BluetoothDeviceIconColor -> R.string.settings_group_icon_style
            ContentControl.Power, ContentControl.RunningPower, ContentControl.Temperature,
            ContentControl.Current, ContentControl.Voltage -> R.string.settings_group_power
            ContentControl.Clock, ContentControl.HideStatusClock, ContentControl.ClockSeconds,
            ContentControl.ClockTimeFormat -> R.string.settings_group_clock
            ContentControl.ClockLunar, ContentControl.ClockDate, ContentControl.ClockDateFormat,
            ContentControl.ClockWeekday -> R.string.settings_group_date
            ContentControl.ClockWeather, ContentControl.ClockStyle -> R.string.settings_group_weather_layout
            ContentControl.CcSliderLongPress, ContentControl.ShadeHidePower -> R.string.settings_group_panel
            ContentControl.CapsuleNoScale -> R.string.smart_capsule_settings_title
            ContentControl.ShadeHideBell, ContentControl.ShadeHideChargeNotif,
            ContentControl.ShadeHideHotspotNotif, ContentControl.ShadeHideAdbNotif,
            ContentControl.HideHdVolte, ContentControl.HideHdVowifi -> R.string.settings_group_notifications
            ContentControl.ShadeSeconds, ContentControl.ShadeLunar, ContentControl.ShadeWeather ->
                R.string.settings_group_calendar_weather
            else -> null
        }
    }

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
    val rows = remember(part) { slidersForEditor(part) }
    val colors = part.part?.let(::roleColorsForPart).orEmpty()
    val sections = remember(part) { editorSections(part) }
    var showDigitColorDialog by remember { mutableStateOf(false) }
    var section by rememberSaveable(part) { mutableStateOf<SettingsSection?>(null) }
    val openSection: (SettingsSection) -> Unit = { section = it }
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
        title = when (part) {
            SettingsPart.Bluetooth, SettingsPart.NetworkSpeed, SettingsPart.Dock -> stringResource(part.labelRes)
            else -> stringResource(R.string.drawing_settings_title, stringResource(part.labelRes))
        },
        insideMargin = DpSize(12.dp, 4.dp),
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
                    if (part == SettingsPart.Notifications) {
                        SectionLink(SettingsSection.ShadeBackground, settings, openSection)
                        SectionLink(SettingsSection.ShadeCards, settings, openSection)
                    }
                    if (part == SettingsPart.NetworkSpeed) DecorControls(settings, update).SpeedControls()
                    sections.forEach { (title, controls) ->
                        if (part == SettingsPart.Battery && title == R.string.settings_group_charging) {
                            SectionLink(SettingsSection.ChargingAnimation, settings, openSection)
                            return@forEach
                        }
                        if (title == R.string.settings_group_notifications) {
                            SectionLink(SettingsSection.HiddenNotifications, settings, openSection)
                            return@forEach
                        }
                        title?.let { SettingsGroupTitle(it) }
                        if (title == R.string.settings_group_panel) {
                            rows.forEach { SliderRow(it, settings, update) }
                            SectionLink(SettingsSection.PanelBackground, settings, openSection)
                            DecorControls(settings, update).PanelColumns()
                            SectionLink(SettingsSection.PanelSurface, settings, openSection)
                            SectionLink(SettingsSection.TileInk, settings, openSection)
                        }
                        controls.forEach { control ->
                            ContentControlRow(control, settings, update, ringSettings)
                            if (control == ContentControl.BatteryIconVertical) {
                                BatteryStylePicker(settings,
                                    select = { shape -> update { it.setDecor(Decor.BatteryShape, shape) } },
                                    followSystem = { follow -> update { it.setDecor(Decor.BatteryFollowSystem, if (follow) 1 else 0) } },
                                )
                            }
                            if (control == ContentControl.HideBluetoothIcon) {
                                DecorControls(settings, update).BluetoothIcons()
                            }
                            val children = dependentControls[control]
                            if (children != null) {
                                DependentSettings {
                                    children.forEach { ContentControlRow(it, settings, update, ringSettings) }
                                    if (control == ContentControl.Temperature && settings.perfTemp) {
                                        TemperatureAlertSettings(settings, a.roleColorsTemp, update, onEditColor)
                                    }
                                }
                            }
                            if (control == ContentControl.BtBatteryMode) {
                                DecorControls(settings, update).HeadsetAlert()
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
                    if (part == SettingsPart.Dock) {
                        DecorControls(settings, update).Dock()
                    } else if (rows.isEmpty() && colors.isEmpty() && sections.isEmpty()) {
                        Text(
                            text = stringResource(R.string.drawing_settings_none),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }

                    if (part == SettingsPart.Battery) {
                        SettingsGroupTitle(R.string.settings_group_bar_colors)
                        SectionLink(SettingsSection.BatteryBar, settings, openSection)
                        SectionLink(SettingsSection.ChargeColors, settings, openSection)
                        SectionLink(SettingsSection.BatteryColors, settings, openSection)
                    }

                    val sizeSection = sizeSectionFor(part)
                    if (sizeSection != null) {
                        SectionLink(sizeSection, settings, openSection)
                    } else if (part != SettingsPart.Shade) {
                        val visibleRows = rows.filter { it.enabled(a) }
                        if (visibleRows.isNotEmpty() && part != SettingsPart.Wifi && part != SettingsPart.Type) {
                            val title = when (part) {
                                SettingsPart.Readouts -> R.string.settings_group_readout_style
                                SettingsPart.Bolt ->
                                    if (a.boltAnimates()) R.string.settings_group_size_motion else R.string.group_scale
                                else -> R.string.settings_appearance_size
                            }
                            SettingsGroupTitle(title)
                        }
                        visibleRows.forEach { SliderRow(it, settings, update) }
                    }

                    if (part == SettingsPart.Clock) {
                        SettingsGroupTitle(R.string.settings_group_colors)
                        ArrowPreference(
                            title = stringResource(R.string.clock_digit_colors_title),
                            summary = stringResource(R.string.color_field_summary),
                            insideMargin = SettingsItemMargin,
                            onClick = { showDigitColorDialog = true },
                        )
                        SectionLink(SettingsSection.ClockColors, settings, openSection)
                    } else if (part == SettingsPart.Bolt) {
                        colors.forEach { RoleColorRow(it, settings, onEditColor) }
                    }

                    if (part == SettingsPart.NetworkSpeed) {
                        DecorControls(settings, update).SpeedAdvancedControls()
                    }
                    if (part == SettingsPart.Battery || part == SettingsPart.Clock || part == SettingsPart.Bolt || (part == SettingsPart.Readouts && a.roleColorsTemp)) {
                        ArrowPreference(
                            title = stringResource(R.string.color_reset),
                            summary = stringResource(R.string.color_reset_summary),
                            insideMargin = SettingsItemMargin,
                            onClick = onResetColors,
                        )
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
    if (show) section?.let { selected ->
        SettingsSectionDialog(selected, settings, update, onEditColor, ringSettings) { section = null }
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
internal fun RoleColorRow(role: RoleColor, settings: ModuleSettings, onEditColor: (RoleColor) -> Unit) {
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
        timeColor != Prefs.DEF_COLOR_CLOCK -> Color(Transparency.clockPreview(timeColor))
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

            TransparencyPalette(
                color = if (selectedColor != 0) Color(Transparency.clockPreview(selectedColor)) else defaultInk,
                onColorChanged = { picked ->
                    update { it.setClockDigitColor(selected, onDark, Transparency.clockInk(picked.toArgb())) }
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
