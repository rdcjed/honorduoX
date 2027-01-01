package io.github.odomu.honorduo.ui.dialog

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.component.DependentSettings
import io.github.odomu.honorduo.ui.component.IntSlider
import io.github.odomu.honorduo.ui.component.LocalDropdownBackdrop
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import io.github.odomu.honorduo.ui.component.LocalCompactSettings
import io.github.odomu.honorduo.ui.control.ContentControlRow
import io.github.odomu.honorduo.ui.control.DecorControls
import io.github.odomu.honorduo.ui.control.SettingsPart
import io.github.odomu.honorduo.ui.control.SliderRow
import io.github.odomu.honorduo.ui.control.roleColorsForPart
import io.github.odomu.honorduo.ui.control.slidersForEditor
import io.github.odomu.honorduo.ui.manager.SettingsStore
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

internal enum class SettingsSection(val part: SettingsPart, @StringRes val title: Int) {
    StatusBar(SettingsPart.Appearance, R.string.bar_style),
    StatusIcons(SettingsPart.Appearance, R.string.settings_appearance_icons),
    NotificationIcons(SettingsPart.Appearance, R.string.decor_notifications),
    ShadeBackground(SettingsPart.Notifications, R.string.shade_background),
    ShadeCards(SettingsPart.Notifications, R.string.section_notification_cards),
    HiddenNotifications(SettingsPart.Notifications, R.string.settings_group_notifications),
    PanelBackground(SettingsPart.Shade, R.string.panel_backdrop),
    PanelSurface(SettingsPart.Shade, R.string.section_panel_surface),
    TileInk(SettingsPart.Shade, R.string.section_tile_ink),
    ChargingAnimation(SettingsPart.Battery, R.string.settings_group_charging),
    BatterySize(SettingsPart.Battery, R.string.settings_group_size_motion),
    BatteryColors(SettingsPart.Battery, R.string.color_role_title),
    BatteryBar(SettingsPart.Battery, R.string.decor_bar),
    ChargeColors(SettingsPart.Battery, R.string.decor_charge),
    ClockSize(SettingsPart.Clock, R.string.settings_appearance_size),
    ClockColors(SettingsPart.Clock, R.string.section_clock_colors),
}

internal fun sizeSectionFor(part: SettingsPart): SettingsSection? = when (part) {
    SettingsPart.Battery -> SettingsSection.BatterySize
    SettingsPart.Clock -> SettingsSection.ClockSize
    else -> null
}

@Composable
private fun SettingsSection.summary(settings: ModuleSettings): String {
    val d = settings.decor
    val off = stringResource(R.string.settings_section_off)
    val on = stringResource(R.string.settings_section_on)
    val system = stringResource(R.string.dock_grid_default)
    return when (this) {
        SettingsSection.StatusBar -> {
            val ink = stringResource(when (d[Decor.BarInk]) {
                1 -> R.string.bar_ink_auto
                2 -> R.string.bar_ink_light
                3 -> R.string.bar_ink_dark
                else -> R.string.dock_grid_default
            })
            val background = stringResource(when (d[Decor.BarBackdrop]) {
                1 -> R.string.duo_dock_solid
                2 -> R.string.bar_fade
                else -> R.string.dock_grid_default
            })
            if (ink == system && background == system) system else "$ink · $background"
        }
        SettingsSection.StatusIcons -> {
            val count = listOf(
                settings.hideAlarmIcon, settings.hideGeekIcon, settings.hideFanIcon,
                d.on(Decor.HidePowerSaveIcon), settings.hidePrivacyChip,
            ).count { it }
            listOfNotNull(
                if (settings.replaceStatusIcon) stringResource(R.string.replace_status_icon_title) else null,
                if (count > 0) stringResource(R.string.section_hidden_count, count) else null,
            ).joinToString(" · ").ifEmpty { system }
        }
        SettingsSection.NotificationIcons -> listOfNotNull(
            if (d.on(Decor.TwoRows)) stringResource(R.string.section_rows, d[Decor.Columns]) else null,
            if (d.on(Decor.Colored)) stringResource(R.string.decor_colored) else null,
        ).joinToString(" · ").ifEmpty { system }
        SettingsSection.ShadeBackground -> {
            val transparency = stringResource(R.string.section_transparency, d[Decor.ShadeTransparency])
            if (d.on(Decor.ShadeTint)) "$transparency · ${stringResource(R.string.shade_tint)}" else transparency
        }
        SettingsSection.ShadeCards -> if (d.on(Decor.ShadeCardStyle))
            stringResource(R.string.section_surface_summary, d[Decor.ShadeCardRadius], d[Decor.ShadeCardTransparency])
        else system
        SettingsSection.HiddenNotifications -> stringResource(R.string.section_hidden_count, listOf(
            settings.shadeHideBell, settings.shadeHideChargeNotif, settings.shadeHideHotspotNotif,
            settings.shadeHideAdbNotif, settings.hideHdVolte, settings.hideHdVowifi,
        ).count { it })
        SettingsSection.PanelBackground -> stringResource(when (d[Decor.PanelBackdrop]) {
            1 -> R.string.duo_dock_solid
            2 -> R.string.bar_fade
            3 -> R.string.panel_gradient
            else -> R.string.dock_grid_default
        })
        SettingsSection.PanelSurface -> if (d.on(Decor.PanelSurface))
            stringResource(R.string.section_surface_summary, d[Decor.PanelRadius], d[Decor.PanelTransparency])
        else system
        SettingsSection.TileInk -> listOfNotNull(
            if (d.on(Decor.TileMonochrome)) stringResource(R.string.tile_monochrome) else null,
            if (d.on(Decor.TileHideLabel)) stringResource(R.string.tile_hide_label) else null,
        ).joinToString(" · ").ifEmpty { system }
        SettingsSection.ChargingAnimation -> when (settings.boltAnim) {
            Prefs.BOLT_ANIM_PULSE -> stringResource(R.string.bolt_anim_pulse)
            Prefs.BOLT_ANIM_FLOW -> stringResource(R.string.bolt_anim_flow)
            Prefs.BOLT_ANIM_SPARK -> stringResource(R.string.bolt_anim_spark)
            else -> off
        }
        SettingsSection.BatterySize -> {
            val size = "${stringResource(R.string.battery_icon_scale_title)} ${settings.batteryIconScale}%"
            if (settings.boltAnim == Prefs.BOLT_ANIM_OFF) size
            else "$size · ${stringResource(R.string.bolt_speed_title)} ${settings.boltSpeed}%"
        }
        SettingsSection.ClockSize ->
            "${stringResource(R.string.clock_size_title)} ${settings.clockSize} · " +
                "${stringResource(R.string.clock_row_gap_title)} ${settings.clockRowGap} dp"
        SettingsSection.BatteryColors -> if (StatusAppearance.of(settings).roleColors)
            stringResource(R.string.section_battery_threshold, settings.lowThreshold) else off
        SettingsSection.BatteryBar -> if (d.on(Decor.Bar)) "$on · ${d[Decor.Thickness]} px" else off
        SettingsSection.ChargeColors -> if (d.on(Decor.ChargeColors)) on else off
        SettingsSection.ClockColors -> stringResource(R.string.section_clock_summary)
    }
}

@Composable
internal fun SectionLink(section: SettingsSection, settings: ModuleSettings, open: (SettingsSection) -> Unit) {
    ArrowPreference(
        title = stringResource(section.title),
        summary = section.summary(settings),
        insideMargin = SettingsItemMargin,
        onClick = { open(section) },
    )
}

@Composable
internal fun CenteredSettingsDialog(
    @StringRes title: Int,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    OverlayDialog(
        show = true,
        title = stringResource(title),
        // Miuix uses its centered dialog layout when largeScreen is true.
        largeScreen = true,
        onDismissRequest = onDismiss,
    ) {
        val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        val backdrop = rememberLayerBackdrop()
        CompositionLocalProvider(
            LocalCompactSettings provides true,
            LocalDropdownBackdrop provides backdrop,
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = height * 0.68f).layerBackdrop(backdrop)) {
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    content()
                }
                Button(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    onClick = onDismiss,
                ) {
                    Text(stringResource(R.string.desktop_layout_finish))
                }
            }
        }
    }
}

@Composable
internal fun SettingsSectionDialog(
    section: SettingsSection,
    settings: ModuleSettings,
    update: ((SettingsStore) -> Unit) -> Unit,
    onEditColor: (RoleColor) -> Unit,
    ringSettings: ModuleSettings = settings,
    onDismiss: () -> Unit,
) {
    CenteredSettingsDialog(section.title, onDismiss) {
        val decor = DecorControls(settings, update)
        when (section) {
            SettingsSection.StatusBar -> decor.StatusBarStyle()
            SettingsSection.NotificationIcons -> decor.Notifications()
            SettingsSection.ShadeBackground -> decor.ShadeStyle()
            SettingsSection.ShadeCards -> decor.ShadeCards()
            SettingsSection.StatusIcons, SettingsSection.HiddenNotifications, SettingsSection.ChargingAnimation ->
                remember(section) { editorSections(section.part).getValue(section.title) }.forEach { control ->
                    ContentControlRow(control, settings, update, ringSettings)
                    dependentControls[control]?.let { children ->
                        DependentSettings {
                            children.forEach { ContentControlRow(it, settings, update, ringSettings) }
                        }
                    }
                }
            SettingsSection.BatterySize, SettingsSection.ClockSize -> {
                val appearance = StatusAppearance.of(settings)
                remember(section) { slidersForEditor(section.part) }.forEach { slider ->
                    if (slider.enabled(appearance)) SliderRow(slider, settings, update)
                }
            }
            SettingsSection.PanelBackground -> decor.PanelBackground()
            SettingsSection.PanelSurface -> decor.PanelSurface()
            SettingsSection.TileInk -> decor.TileInk()
            SettingsSection.BatteryBar -> decor.BatteryBar()
            SettingsSection.ChargeColors -> decor.ChargeColors()
            SettingsSection.BatteryColors -> BatteryColors(settings, update, onEditColor)
            SettingsSection.ClockColors -> roleColorsForPart(requireNotNull(section.part.part)).forEach {
                RoleColorRow(it, settings, onEditColor)
            }
        }
    }
}

@Composable
private fun BatteryColors(
    settings: ModuleSettings,
    update: ((SettingsStore) -> Unit) -> Unit,
    onEditColor: (RoleColor) -> Unit,
) {
    val a = StatusAppearance.of(settings)
    SwitchPreference(
        checked = a.roleColors,
        title = stringResource(R.string.color_role_title),
        summary = stringResource(R.string.color_role_summary),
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
            if (a.glyph) {
                listOf(RoleColor.Low, RoleColor.Charging, RoleColor.Critical).forEach {
                    RoleColorRow(it, settings, onEditColor)
                }
            }
        }
    }
}
