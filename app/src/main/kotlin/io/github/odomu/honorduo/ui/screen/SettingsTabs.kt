package io.github.odomu.honorduo.ui.screen

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import io.github.libxposed.service.XposedService
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.component.ActivatedContainer
import io.github.odomu.honorduo.ui.component.LocalCompactSettings
import io.github.odomu.honorduo.ui.component.LocalDropdownBackdrop
import io.github.odomu.honorduo.ui.component.ActivatedContainerDark
import io.github.odomu.honorduo.ui.component.ActivatedContent
import io.github.odomu.honorduo.ui.component.GlassDropdownPreference
import io.github.odomu.honorduo.ui.dialog.SectionLink
import io.github.odomu.honorduo.ui.dialog.SettingsSection
import io.github.odomu.honorduo.ui.dialog.editorSections
import io.github.odomu.honorduo.ui.dialog.sizeSectionFor
import io.github.odomu.honorduo.ui.component.SettingTile
import io.github.odomu.honorduo.ui.component.SettingsGroupTitle
import io.github.odomu.honorduo.ui.component.SmartCapsuleThemePicker
import io.github.odomu.honorduo.ui.component.SmartCapsuleMusicProgressPicker
import io.github.odomu.honorduo.ui.component.isDarkTheme
import io.github.odomu.honorduo.ui.control.ContentControl
import io.github.odomu.honorduo.ui.control.ContentControlRow
import io.github.odomu.honorduo.ui.control.SettingsPart
import io.github.odomu.honorduo.ui.control.SliderRow
import io.github.odomu.honorduo.ui.control.contentControlsFor
import io.github.odomu.honorduo.ui.control.geometrySliders
import io.github.odomu.honorduo.ui.control.slidersForEditor
import io.github.odomu.honorduo.ui.manager.isLauncherIconHidden
import io.github.odomu.honorduo.ui.manager.setLauncherIconHidden
import io.github.odomu.honorduo.ui.manager.AppUpdater
import io.github.odomu.honorduo.ui.manager.SettingsStore
import io.github.odomu.honorduo.ui.manager.UpdateState
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.DpSize
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The settings grid: one tile per sheet, two to a row.
 *
 * The order is the reading order of the grid, so a pair is always (left, right).
 */
private class SettingEntry(
    @StringRes val title: Int,
    @StringRes val summary: Int,
    @DrawableRes val icon: Int,
    val part: SettingsPart,
)

private val STATUS_BAR_ENTRIES = listOf(
    SettingEntry(
        R.string.section_appearance, R.string.card_appearance_summary,
        R.drawable.ic_card_appearance, SettingsPart.Appearance,
    ),
    SettingEntry(
        R.string.card_notifications_title, R.string.card_notifications_summary,
        R.drawable.ic_card_notifications, SettingsPart.Notifications,
    ),
    SettingEntry(
        R.string.card_capsule_title, R.string.card_capsule_summary,
        R.drawable.ic_card_capsule, SettingsPart.SmartCapsule,
    ),
    SettingEntry(
        R.string.drawing_part_shade, R.string.card_shade_summary,
        R.drawable.ic_lucide_sliders_horizontal, SettingsPart.Shade,
    ),
    SettingEntry(
        R.string.card_battery_title, R.string.card_battery_summary,
        R.drawable.ic_card_battery, SettingsPart.Battery,
    ),
    SettingEntry(
        R.string.card_wifi_title, R.string.card_wifi_summary,
        R.drawable.ic_card_wifi, SettingsPart.Wifi,
    ),
    SettingEntry(
        R.string.card_mobile_title, R.string.card_mobile_summary,
        R.drawable.ic_card_signal, SettingsPart.Mobile,
    ),
    SettingEntry(
        R.string.card_type_title, R.string.card_type_summary,
        R.drawable.ic_card_type, SettingsPart.Type,
    ),
    SettingEntry(
        R.string.card_readouts_title, R.string.card_readouts_summary,
        R.drawable.ic_card_readouts, SettingsPart.Readouts,
    ),
    SettingEntry(
        R.string.card_clock_title, R.string.card_clock_summary,
        R.drawable.ic_card_clock, SettingsPart.Clock,
    ),
    SettingEntry(
        R.string.card_bluetooth_title, R.string.card_bluetooth_summary,
        R.drawable.ic_card_bluetooth, SettingsPart.Bluetooth,
    ),
    SettingEntry(
        R.string.card_speed_title, R.string.card_speed_summary,
        R.drawable.ic_card_speed, SettingsPart.NetworkSpeed,
    ),
)

private data class SettingsLink(
    @StringRes val title: Int,
    @StringRes val summary: Int,
    @DrawableRes val icon: Int,
    val color: Color = Color(0xFF3485D4),
    val open: () -> Unit,
)

internal fun LazyListScope.settingsTab(
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenPart: (SettingsPart) -> Unit,
    onOpenSection: (SettingsSection) -> Unit,
    onOpenLauncherGrid: () -> Unit,
    onOpenAppearance: (DesktopAppearance) -> Unit,
    onOpenAnimation: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
) {
    val trio = SettingsLink(
        R.string.settings_trio_title, R.string.settings_trio_summary, R.drawable.ic_card_trio,
    ) { onOpenPart(SettingsPart.Trio) }
    val launcherGrid = SettingsLink(
        R.string.launcher_grid_title, R.string.launcher_grid_summary, R.drawable.ic_lucide_home,
        open = onOpenLauncherGrid,
    )
    val dock = SettingsLink(
        R.string.card_dock_title, R.string.card_dock_summary, R.drawable.ic_card_dock,
        color = Color(0xFF735DC2),
    ) { onOpenPart(SettingsPart.Dock) }
    val backup = listOf(
        SettingsLink(R.string.backup_export_title, R.string.settings_export_summary,
            R.drawable.ic_lucide_share, open = onExportBackup),
        SettingsLink(R.string.backup_import_title, R.string.settings_import_summary,
            R.drawable.ic_lucide_rotate_ccw, color = Color(0xFF21A28E), open = onImportBackup),
    )
    val animation = SettingsLink(
        R.string.anim_speed_title, R.string.anim_speed_summary,
        R.drawable.ic_lucide_gauge, color = Color(0xFF5B6ABF), open = onOpenAnimation,
    )

    item(key = "settings-search") {
        SettingsSearchField(query, onQueryChange)
    }
    if (query.isNotBlank()) {
        item(key = "settings-search-results") {
            val context = LocalContext.current
            val needle = query.trim()
            val resources = LocalResources.current
            // Resources can keep their identity across an in-place language change.
            val results = remember(needle, LocalConfiguration.current.locales, resources) {
                searchableSettings(context).filter { entry ->
                    settingSearchMatches(
                        needle,
                        resources.getString(entry.titleRes),
                        entry.summaryRes?.let(resources::getString).orEmpty(),
                        resources.getString(entry.part.labelRes),
                    )
                }
            }
            val desktopLinks = listOf(
                launcherGrid,
                launcherGrid.copy(title = R.string.smallest_width_title, summary = R.string.smallest_width_summary),
                dock,
            )
            val appearanceLinks = DesktopAppearance.entries.flatMap { section ->
                section.searchTitles.map { title ->
                    launcherGrid.copy(title = title, summary = R.string.launcher_grid_title,
                        open = { onOpenAppearance(section) })
                }
            }
            val links = (listOf(trio, animation) + desktopLinks + appearanceLinks + backup).filter {
                settingSearchMatches(needle, resources.getString(it.title), resources.getString(it.summary))
            }
            if (results.isEmpty() && links.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 56.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.settings_search_empty),
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            } else {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    results.forEachIndexed { index, entry ->
                        if (index > 0) {
                            Box(
                                Modifier.fillMaxWidth().padding(start = 16.dp)
                                    .height(0.5.dp).background(MiuixTheme.colorScheme.outline.copy(alpha = 0.12f)),
                            )
                        }
                        SearchResultRow(
                            title = stringResource(entry.titleRes),
                            summary = entry.summaryRes?.let { stringResource(it) }
                                ?: stringResource(entry.part.labelRes),
                            query = needle,
                            onClick = { entry.section?.let(onOpenSection) ?: onOpenPart(entry.part) },
                        )
                    }
                    links.forEach { entry ->
                        SearchResultRow(
                            title = stringResource(entry.title),
                            summary = stringResource(entry.summary),
                            query = needle,
                            onClick = entry.open,
                        )
                    }
                }
            }
        }
        return
    }
    val statusBar = STATUS_BAR_ENTRIES.map { entry ->
        val color = when (entry.part) {
            SettingsPart.Battery -> Color(0xFF258044)
            SettingsPart.Wifi -> Color(0xFF168C9E)
            SettingsPart.Mobile -> Color(0xFFDC7541)
            SettingsPart.Clock -> Color(0xFF9953C7)
            SettingsPart.Readouts -> Color(0xFFC4841E)
            SettingsPart.NetworkSpeed -> Color(0xFF168C9E)
            SettingsPart.Type -> Color(0xFF735DC2)
            SettingsPart.SmartCapsule -> Color(0xFF9953C7)
            SettingsPart.Notifications -> Color(0xFFC4841E)
            SettingsPart.Shade -> Color(0xFF21A28E)
            else -> Color(0xFF3485D4)
        }
        SettingsLink(entry.title, entry.summary, entry.icon, color) { onOpenPart(entry.part) }
    }
    settingsLinkSection(R.string.settings_group_trio, listOf(trio), columns = 1)
    settingsLinkSection(R.string.settings_group_status_bar, statusBar, columns = 2)
    settingsLinkSection(R.string.launcher_grid_group, listOf(launcherGrid, dock), columns = 2)
    settingsLinkSection(R.string.settings_group_system, listOf(animation), columns = 1)
    settingsLinkSection(R.string.settings_group_backup, backup, columns = 2)
}

private fun LazyListScope.settingsLinkSection(
    @StringRes title: Int,
    links: List<SettingsLink>,
    columns: Int,
) {
    item(key = "settings-group-$title") {
        CompositionLocalProvider(LocalCompactSettings provides true) { SettingsGroupTitle(title) }
    }
    links.chunked(columns).forEach { pair ->
        item(key = "tile-${pair[0].title}") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pair.forEach { entry ->
                    SettingTile(
                        title = stringResource(entry.title),
                        summary = stringResource(entry.summary),
                        icon = ImageVector.vectorResource(entry.icon),
                        iconColor = entry.color,
                        onClick = entry.open,
                        modifier = Modifier.weight(1f),
                        showChevron = columns == 1,
                    )
                }
                // An odd count would leave the last tile stretched across the row; a spacer
                // keeps it half-width and in its column.
                if (pair.size < columns) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun LazyListScope.settingsGroupTitle(@StringRes title: Int) {
    item(key = "settings-group-$title") {
        SettingsGroupTitle(title)
    }
}

@Composable
internal fun AppearanceSettingsSheet(
    part: SettingsPart,
    onOpenSection: (SettingsSection) -> Unit,
    settings: ModuleSettings,
    onDismiss: () -> Unit,
    update: ((SettingsStore) -> Unit) -> Unit,
) {
    val density = LocalDensity.current
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val backdrop = rememberLayerBackdrop()
    OverlayBottomSheet(
        show = true,
        modifier = Modifier.layerBackdrop(backdrop),
        title = stringResource(part.labelRes),
        insideMargin = DpSize(12.dp, 6.dp),
        onDismissRequest = onDismiss,
        onDismissFinished = onDismiss,
    ) {
        CompositionLocalProvider(
            LocalDropdownBackdrop provides backdrop,
            LocalCompactSettings provides true,
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(max = (windowHeight - topInset - 64.dp).coerceAtLeast(0.dp))
                    .padding(bottom = bottomInset),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (part == SettingsPart.SmartCapsule) smartCapsuleSettingsTab(settings, update)
                else appearanceSettingsTab(settings, update, onOpenSection)
            }
        }
    }
}

internal fun LazyListScope.appearanceSettingsTab(
    settings: ModuleSettings,
    update: ((SettingsStore) -> Unit) -> Unit,
    onOpenSection: (SettingsSection) -> Unit,
) {
    val controls = contentControlsFor(SettingsPart.Appearance) - ContentControl.Enabled
    val displayControls = setOf(ContentControl.AntiBurnIn, ContentControl.EffectiveScope)
    item(key = "appearance-master") {
        Card(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            ContentControlRow(ContentControl.Enabled, settings, update)
        }
    }
    settingsGroupTitle(R.string.settings_appearance_size)
    appearanceSizeRows(SettingsPart.Appearance, settings, update)
    item(key = "appearance-bar-style") {
        Card(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            SectionLink(SettingsSection.StatusBar, settings, onOpenSection)
        }
    }
    settingsGroupTitle(R.string.settings_appearance_display)
    item(key = "appearance-icons") {
        Card(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            SectionLink(SettingsSection.StatusIcons, settings, onOpenSection)
        }
    }
    item(key = "appearance-display") {
        Card(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            displayControls.filter { it in controls }.forEach { ContentControlRow(it, settings, update) }
        }
    }
    item(key = "appearance-notifications") {
        Card(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            SectionLink(SettingsSection.NotificationIcons, settings, onOpenSection)
        }
    }
}

private fun LazyListScope.smartCapsuleSettingsTab(
    settings: ModuleSettings,
    update: ((SettingsStore) -> Unit) -> Unit,
) {
    item(key = "appearance-smart-capsule-theme") {
        Card(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            SmartCapsuleThemePicker(settings) { value -> update { it.setSmartCapsuleTheme(value) } }
        }
    }
    item(key = "appearance-smart-capsule-music-progress") {
        Card(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Column {
                SwitchPreference(checked = settings.smartCapsuleMusicProgress,
                    onCheckedChange = { value -> update { it.setSmartCapsuleMusicProgress(value) } },
                    title = stringResource(R.string.smart_capsule_music_progress_title),
                    summary = stringResource(R.string.smart_capsule_music_progress_summary))
                if (settings.smartCapsuleMusicProgress) {
                    SmartCapsuleMusicProgressPicker(settings) { value -> update { it.setSmartCapsuleMusicProgressStyle(value) } }
                }
            }
        }
    }
    appearanceSizeRows(SettingsPart.SmartCapsule, settings, update)
    item(key = "capsule-no-scale") {
        Card(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            ContentControlRow(ContentControl.CapsuleNoScale, settings, update)
        }
    }
}

private fun LazyListScope.appearanceSizeRows(
    part: SettingsPart,
    settings: ModuleSettings,
    update: ((SettingsStore) -> Unit) -> Unit,
) {
    val appearance = StatusAppearance.of(settings)
    item(key = "appearance-size") {
        Card(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Column {
                slidersForEditor(part).filter { it.enabled(appearance) }.forEach { slider ->
                    SliderRow(slider, settings, update)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 48.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        for (bound in listOf(slider.min, slider.maxFor(appearance))) {
                            Text(
                                text = "$bound${slider.suffix.orEmpty()}",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        }
    }
}

internal data class SearchSetting(
    val key: String,
    @StringRes val titleRes: Int,
    @StringRes val summaryRes: Int?,
    val part: SettingsPart,
    val section: SettingsSection? = null,
)

/** Only names whose strings do not follow the enum name; the rest resolve by convention. */
private val CONTROL_TITLE_ALIASES = mapOf(
    ContentControl.Enabled to "master_module_title",
    ContentControl.MergeIcons to "master_title",
    ContentControl.Style to "trio_style_title",
    ContentControl.Mobile to "ring_position_mobile",
    ContentControl.Stacked to "stacked_signal_title",
    ContentControl.RingStackStyle to "ring_stack_style_title",
    ContentControl.MobileActivity to "show_mobile_activity_title",
    ContentControl.Sim1 to "show_sim_1_title",
    ContentControl.Sim2 to "show_sim_2_title",
    ContentControl.Value to "show_value_title",
    ContentControl.Bolt to "show_bolt_title",
    ContentControl.BoltAnim to "bolt_anim_style_title",
    ContentControl.BatteryIconVertical to "battery_icon_vertical_title",
    ContentControl.BatteryGreenAbove20 to "battery_green_above_20_title",
    ContentControl.Clock to "drawing_occupant_clock",
    ContentControl.BtBatteryMode to "bt_battery_title",
    ContentControl.NetworkSpeedPosition to "network_speed_position_title",
    ContentControl.ShadeWeatherStyle to "weather_style_title",
    ContentControl.ShadeWeatherClick to "shade_weather_click_title",
)

private fun camelToSnake(name: String): String =
    name.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").lowercase()

/** Every control and size row, derived from the definitions themselves so new rows are searchable. */
internal fun searchableSettings(context: Context): List<SearchSetting> {
    val resources = context.resources
    fun stringId(name: String): Int =
        resources.getIdentifier(name, "string", context.packageName)

    val hiddenTitles = mapOf(
        ContentControl.ShadeHideBell to R.string.shade_hide_bell_title,
        ContentControl.ShadeHideChargeNotif to R.string.shade_hide_charge_notif_title,
        ContentControl.ShadeHideHotspotNotif to R.string.shade_hide_hotspot_notif_title,
        ContentControl.ShadeHideAdbNotif to R.string.shade_hide_adb_notif_title,
        ContentControl.HideHdVolte to R.string.hide_hd_volte_title,
        ContentControl.HideHdVowifi to R.string.hide_hd_vowifi_title,
    )
    val statusIcons = editorSections(SettingsPart.Appearance).getValue(SettingsSection.StatusIcons.title)
    val controls = ContentControl.entries.map { control ->
        val name = camelToSnake(control.name)
        val titleName = CONTROL_TITLE_ALIASES[control] ?: "${name}_title"
        val title = hiddenTitles[control] ?: stringId(titleName).takeIf { it != 0 } ?: control.owner.labelRes
        val summary = stringId(titleName.removeSuffix("_title") + "_summary").takeIf { it != 0 }
        val section = when {
            control in hiddenTitles -> SettingsSection.HiddenNotifications
            control in statusIcons -> SettingsSection.StatusIcons
            control.owner == SettingsPart.Bolt -> SettingsSection.ChargingAnimation
            else -> null
        }
        SearchSetting("control-${control.name}", title, summary, section?.part ?: control.owner, section)
    }

    val appearance = StatusAppearance.of(ModuleSettings.defaults())
    val sliders = geometrySliders().map { slider ->
        val title = slider.titleRes(appearance)
        SearchSetting(
            key = "slider-${slider.editorOwner.name}-$title",
            titleRes = title,
            summaryRes = slider.summaryRes(appearance).takeIf { it != 0 },
            part = slider.editorOwner,
            section = sizeSectionFor(slider.editorOwner),
        )
    }
    val decor = listOf(
        SearchSetting("dockHideSearch", R.string.dock_hide_search, R.string.dock_hide_search_detail, SettingsPart.Dock),
        SearchSetting("dockRows", R.string.dock_grid_rows, R.string.dock_grid_columns, SettingsPart.Dock),
        SearchSetting("dockSpacing", R.string.dock_grid_gap_x, R.string.dock_grid_gap_y, SettingsPart.Dock),
        SearchSetting("dockFill", R.string.duo_dock_background, R.string.duo_dock_fill, SettingsPart.Dock),
        SearchSetting("dockGradient", R.string.duo_dock_gradient, R.string.duo_dock_end, SettingsPart.Dock),
        SearchSetting("dockOutline", R.string.duo_dock_outline, R.string.duo_dock_edge, SettingsPart.Dock),
        SearchSetting("dockIcons", R.string.duo_dock_icons, R.string.card_dock_title, SettingsPart.Dock),
        SearchSetting("btShape", R.string.duo_bt_shape, R.string.duo_bt_size, SettingsPart.Bluetooth),
        SearchSetting("btDeviceShape", R.string.duo_bt_device_shape, R.string.duo_bt_device_size, SettingsPart.Bluetooth),
        SearchSetting("btConnected", R.string.duo_bt_connected, R.string.duo_bt_connected_note, SettingsPart.Bluetooth),
        SearchSetting("btAlert", R.string.duo_bt_alert, R.string.duo_bt_alert_note, SettingsPart.Bluetooth),
        SearchSetting("speedMode", R.string.duo_speed_mode, R.string.card_speed_summary, SettingsPart.NetworkSpeed),
        SearchSetting("speedColors", R.string.duo_speed_colors, R.string.duo_speed_arrow_color, SettingsPart.NetworkSpeed),
        SearchSetting("speedHide", R.string.duo_speed_hide, R.string.duo_speed_hide_note, SettingsPart.NetworkSpeed),
        SearchSetting("speedWeight", R.string.duo_speed_weight, R.string.duo_speed_style, SettingsPart.NetworkSpeed),
        SearchSetting("speedUnit", R.string.duo_speed_unit, R.string.duo_speed_decimals, SettingsPart.NetworkSpeed),
        SearchSetting("capsuleTheme", R.string.smart_capsule_theme_title, R.string.card_capsule_summary, SettingsPart.SmartCapsule),
        SearchSetting("capsuleMusic", R.string.smart_capsule_music_progress_title, R.string.smart_capsule_music_progress_summary, SettingsPart.SmartCapsule),
        SearchSetting("panelColumns", R.string.panel_columns, R.string.panel_columns_note, SettingsPart.Shade),
    )
    val sections = buildList {
        fun group(section: SettingsSection, vararg options: Int) {
            val part = section.part
            add(SearchSetting("section-${section.name}", section.title, part.labelRes, part, section))
            options.forEach { title ->
                add(SearchSetting("section-${section.name}-$title", title, section.title, part, section))
            }
        }
        group(SettingsSection.StatusBar, R.string.bar_ink, R.string.bar_text_shadow,
            R.string.bar_backdrop, R.string.bar_fill, R.string.bar_fill_opacity)
        group(SettingsSection.StatusIcons)
        group(SettingsSection.NotificationIcons, R.string.decor_two_rows, R.string.decor_columns,
            R.string.decor_gap_x, R.string.decor_gap_y, R.string.decor_order, R.string.decor_overflow,
            R.string.decor_colored, R.string.decor_size)
        group(SettingsSection.ShadeBackground, R.string.shade_transparency, R.string.shade_tint,
            R.string.panel_tint, R.string.shade_opacity)
        group(SettingsSection.ShadeCards, R.string.shade_card_style, R.string.shade_card_radius,
            R.string.shade_card_transparency)
        group(SettingsSection.HiddenNotifications)
        group(SettingsSection.PanelBackground, R.string.panel_start, R.string.panel_end,
            R.string.panel_tint, R.string.bar_fill_opacity)
        group(SettingsSection.PanelSurface, R.string.panel_surface, R.string.panel_transparency, R.string.panel_radius)
        group(SettingsSection.TileInk, R.string.tile_monochrome, R.string.tile_mono_color, R.string.tile_hide_label)
        group(SettingsSection.ChargingAnimation)
        group(SettingsSection.BatterySize)
        group(SettingsSection.ClockSize)
        group(SettingsSection.BatteryBar, R.string.decor_bar_enable, R.string.decor_thickness, R.string.decor_opacity,
            R.string.decor_position, R.string.decor_direction, R.string.decor_bar_color, R.string.decor_only)
        group(SettingsSection.ChargeColors, R.string.decor_charge_enable, R.string.decor_normal, R.string.decor_fast,
            R.string.decor_super, R.string.decor_ultra, R.string.decor_bypass)
        group(SettingsSection.BatteryColors, R.string.low_threshold_title, R.string.color_low_title,
            R.string.color_charging_title, R.string.color_critical_title)
        group(SettingsSection.ClockColors, R.string.color_clock_time_title, R.string.color_clock_weekday_title,
            R.string.color_clock_date_title, R.string.color_clock_lunar_title, R.string.color_clock_weather_title)
    }
    return controls + sliders + decor + sections
}

internal fun settingSearchMatches(query: String, vararg values: String): Boolean =
    query.isNotBlank() && values.any { it.contains(query.trim(), ignoreCase = true) }

@Composable
private fun SettingsSearchField(query: String, onQueryChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focusManager.clearFocus() }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)
            .background(MiuixTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(28.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = ImageVector.vectorResource(R.drawable.ic_lucide_search),
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.size(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(stringResource(R.string.settings_search_hint), color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MiuixTheme.textStyles.body1.copy(color = MiuixTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(32.dp)) {
            Icon(ImageVector.vectorResource(R.drawable.ic_lucide_x), stringResource(R.string.settings_search_clear), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

/** One search hit: matched text is tinted, the trailing chevron mirrors a preference row. */
@Composable
private fun SearchResultRow(title: String, summary: String?, query: String, onClick: () -> Unit) {
    val accent = MiuixTheme.colorScheme.primary
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                text = highlightMatch(title, query, accent),
                style = MiuixTheme.textStyles.body1.copy(
                    color = MiuixTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium,
                ),
            )
            if (!summary.isNullOrBlank()) {
                BasicText(
                    text = highlightMatch(summary, query, accent),
                    style = MiuixTheme.textStyles.footnote2.copy(
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    ),
                )
            }
        }
        Icon(
            imageVector = ImageVector.vectorResource(R.drawable.ic_lucide_chevron_right),
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Case-insensitive match highlighting; every hit is tinted, not just the first. */
internal fun highlightMatch(text: String, query: String, accent: Color): AnnotatedString = buildAnnotatedString {
    if (query.isEmpty()) {
        append(text)
        return@buildAnnotatedString
    }
    var cursor = 0
    while (true) {
        val at = text.indexOf(query, cursor, ignoreCase = true)
        if (at < 0) {
            append(text.substring(cursor))
            break
        }
        append(text.substring(cursor, at))
        withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) {
            append(text.substring(at, at + query.length))
        }
        cursor = at + query.length
    }
}

/** About tab: activation, navigation styles, updates and logs. */
internal fun LazyListScope.aboutTab(
    settings: ModuleSettings,
    repository: SettingsStore,
    service: XposedService?,
    updater: AppUpdater,
    onOpenLogs: () -> Unit,
    onOpenAboutPage: () -> Unit,
    installingFont: Boolean,
    onChooseFont: () -> Unit,
    onClearFont: (String) -> Unit,
    update: ((SettingsStore) -> Unit) -> Unit,
) {
    val isActivated = service != null
    val rowMargin = PaddingValues(horizontal = 16.dp, vertical = 7.dp)
    val scopes = runCatching { service?.scope }.getOrNull() ?: emptyList()
    val hasSystemUiScope = scopes.contains("com.android.systemui")
    if (!isActivated) {
        item {
            ActivationBanner(
                title = stringResource(R.string.home_banner_inactive_title),
                summary = stringResource(R.string.home_banner_inactive_summary),
                isWarning = true,
            )
        }
    } else if (!hasSystemUiScope) {
        item {
            ActivationBanner(
                title = stringResource(R.string.home_banner_noscope_title),
                summary = stringResource(R.string.home_banner_noscope_summary),
                isWarning = true,
            )
        }
    }

    settingsGroupTitle(R.string.settings_group_device)
    item { ActivatedRow(settings = settings, service = service) }
    item { InfoCard(service = service) }

    settingsGroupTitle(R.string.settings_group_interface)
    item {
        val activity = LocalActivity.current
        Card {
            GlassDropdownPreference(
                title = stringResource(R.string.language_title),
                items = listOf(
                    stringResource(R.string.language_system),
                    stringResource(R.string.language_zh),
                    stringResource(R.string.language_en),
                ),
                selectedIndex = repository.getAppLanguage(),
                insideMargin = rowMargin,
            ) { index ->
                if (index != repository.getAppLanguage()) {
                    repository.setAppLanguage(index)
                    activity?.recreate()
                }
            }
            GlassDropdownPreference(
                title = stringResource(R.string.nav_style_title),
                items = listOf(
                    stringResource(R.string.nav_style_docked),
                    stringResource(R.string.nav_style_floating),
                    stringResource(R.string.nav_style_liquid),
                ),
                selectedIndex = Prefs.normalizeNavStyle(settings.navStyle),
                insideMargin = rowMargin,
            ) { index -> update { it.setNavStyle(index) } }
            GlassDropdownPreference(
                title = stringResource(R.string.nav_labels_title),
                items = listOf(
                    stringResource(R.string.nav_labels_both),
                    stringResource(R.string.nav_labels_icon),
                    stringResource(R.string.nav_labels_text),
                ),
                selectedIndex = Prefs.normalizeNavLabels(settings.navLabels),
                insideMargin = rowMargin,
            ) { index -> update { it.setNavLabels(index) } }
            val fontPath = settings.fontPath
            ArrowPreference(
                title = stringResource(R.string.font_title),
                summary = when {
                    installingFont -> stringResource(R.string.font_installing)
                    fontPath.isEmpty() -> stringResource(R.string.font_summary_system)
                    else -> java.io.File(fontPath).name
                },
                insideMargin = rowMargin,
                enabled = !installingFont,
                onClick = onChooseFont,
            )
            ArrowPreference(
                title = stringResource(R.string.font_clear_title),
                summary = stringResource(
                    if (fontPath.isEmpty()) R.string.font_clear_summary_idle else R.string.font_clear_summary,
                ),
                insideMargin = rowMargin,
                enabled = fontPath.isNotEmpty() && !installingFont,
                onClick = { onClearFont(fontPath) },
            )
        }
    }

    settingsGroupTitle(R.string.settings_group_app)
    item {
        Card {
            LauncherIconEntry(rowMargin)
            ArrowPreference(
                title = stringResource(R.string.log_viewer_title),
                summary = stringResource(if (repository.getDebugLog()) R.string.log_viewer_recording else R.string.log_viewer_summary),
                insideMargin = rowMargin,
                onClick = onOpenLogs,
            )
            val aboutSummary = when (val s = updater.state) {
                is UpdateState.Checking -> stringResource(R.string.update_checking)
                is UpdateState.UpToDate -> stringResource(R.string.update_uptodate, s.current)
                is UpdateState.Available -> stringResource(R.string.update_available, s.info.version)
                is UpdateState.Downloading -> "正在下载 ${(s.progress * 100).toInt()}%"
                is UpdateState.Ready -> "新版本已下载完成，点击安装"
                is UpdateState.NoRelease -> stringResource(R.string.update_no_release)
                else -> stringResource(R.string.view_repository_summary)
            }
            ArrowPreference(
                title = stringResource(R.string.about_title),
                summary = aboutSummary,
                insideMargin = rowMargin,
                endActions = {
                    if (updater.state is UpdateState.Checking || updater.state is UpdateState.Downloading) {
                        CircularProgressIndicator(size = 18.dp, modifier = Modifier.padding(end = 4.dp))
                    }
                },
                onClick = onOpenAboutPage,
            )
        }
    }
}

@Composable
fun ActivationBanner(
    title: String,
    summary: String,
    isWarning: Boolean = true,
) {
    val bg = if (isWarning) Color(0xFFFFEBEE) else Color(0xFFE8F5E9)
    val titleColor = if (isWarning) Color(0xFFC62828) else Color(0xFF2E7D32)
    val contentColor = if (isWarning) Color(0xFFB71C1C) else Color(0xFF1B5E20)
    Card(
        modifier = Modifier
            .fillMaxWidth(),
        colors = CardDefaults.defaultColors(
            color = if (isDarkTheme()) Color(0xFF2C1E1E) else bg,
            contentColor = contentColor,
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.headline2,
                color = if (isDarkTheme()) Color(0xFFEF9A9A) else titleColor,
            )
            Text(
                text = summary,
                style = MiuixTheme.textStyles.footnote1,
                color = if (isDarkTheme()) Color(0xFFE57373) else contentColor,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ActivatedRow(settings: ModuleSettings, service: XposedService?) {
    val context = LocalContext.current
    val module = remember(context) { readModuleInfo(context) }
    val dark = isDarkTheme()
    val content = if (dark) MiuixTheme.colorScheme.onSurface else ActivatedContent
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(
            color = if (dark) ActivatedContainerDark else ActivatedContainer,
            contentColor = content,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1.35f)) {
                Text(
                    text = stringResource(if (service != null) R.string.about_activated else R.string.about_inactive),
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (service != null) {
                        stringResource(R.string.about_module_version, module.moduleVersion)
                    } else {
                        stringResource(R.string.about_inactive_hint)
                    },
                    style = MiuixTheme.textStyles.footnote2,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            AboutStat(stringResource(R.string.about_hook_count), hookCount(settings), Modifier.weight(1f))
            AboutStat(stringResource(R.string.about_enabled_count), enabledCount(settings), Modifier.weight(1f))
        }
    }
}

@Composable
private fun AboutStat(label: String, value: Int, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
        Text(label, style = MiuixTheme.textStyles.footnote2)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MiuixTheme.textStyles.footnote1, modifier = Modifier.weight(0.9f))
        Text(
            value, style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(2.1f),
        )
    }
}

@Composable
private fun LauncherIconEntry(rowMargin: PaddingValues) {
    val context = LocalContext.current
    var hidden by remember(context) { mutableStateOf(isLauncherIconHidden(context)) }
    var showConfirm by remember { mutableStateOf(false) }

    SwitchPreference(
        checked = hidden,
        onCheckedChange = { value ->
            if (value) {
                showConfirm = true
            } else {
                setLauncherIconHidden(context, false)
                hidden = isLauncherIconHidden(context)
            }
        },
        title = stringResource(R.string.about_hide_icon),
        summary = stringResource(R.string.about_hide_icon_summary),
        insideMargin = rowMargin,
    )

    if (showConfirm) {
        OverlayDialog(
            show = true,
            title = stringResource(R.string.hide_icon_confirm_title),
            summary = stringResource(R.string.hide_icon_confirm_summary),
            onDismissRequest = { showConfirm = false },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    text = stringResource(R.string.cancel),
                    onClick = { showConfirm = false },
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        showConfirm = false
                        setLauncherIconHidden(context, true)
                        hidden = isLauncherIconHidden(context)
                    },
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.hide_icon_confirm_action))
                }
            }
        }
    }
}

@Composable
private fun InfoCard(service: XposedService?) {
    val context = LocalContext.current
    val unknown = stringResource(R.string.info_unknown)
    val module = remember(context) { readModuleInfo(context) }
    val framework = remember(service, unknown) { readFrameworkInfo(service, unknown) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            InfoRow(stringResource(R.string.info_module_version), module.moduleVersion)
            InfoRow(stringResource(R.string.info_xposed_version), framework)
            InfoRow(stringResource(R.string.info_device_model), module.deviceModel)
            InfoRow(stringResource(R.string.info_android_version), module.androidVersion)
            InfoRow(
                label = stringResource(R.string.info_system_fingerprint),
                value = module.systemFingerprint,
            )
        }
    }
}

data class ModuleInfo(
    val moduleVersion: String,
    val systemFingerprint: String,
    val androidVersion: String,
    val deviceModel: String,
)

fun readModuleInfo(context: Context): ModuleInfo {
    val packageInfo = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0)
    }.getOrNull()
    val versionName = packageInfo?.versionName ?: "?"
    val versionCode = packageInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
    val systemVersion = listOf(Build.VERSION.INCREMENTAL, Build.DISPLAY)
        .filter { !it.isNullOrBlank() }
        .distinct()
        .joinToString(" · ")
    return ModuleInfo(
        moduleVersion = "$versionName ($versionCode)",
        systemFingerprint = Build.FINGERPRINT.ifBlank { "?" },
        androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        deviceModel = readDeviceName(context),
    )
}

fun readDeviceName(context: Context): String {
    val name = runCatching {
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
    }.getOrNull()
    return name?.takeIf { it.isNotBlank() } ?: Build.MODEL.orEmpty()
}

/**
 * The hooks the switched-on features install: one per hooked surface in use.
 *
 * Counted from the settings in this process. The install count lives in SystemUI, and
 * every write from there is lost the next time this process saves the same preference
 * file, so the number the screen showed was always zero.
 */
fun hookCount(settings: ModuleSettings): Int {
    val a = StatusAppearance.of(settings)
    if (!a.enabled) return 0
    return 1 + listOf( // the bar and row hooks every enabled module installs
        a.mobile,
        a.replaceStatusIcon || a.hideAlarmIcon || a.hideGeekIcon || a.hideFanIcon ||
            a.hidePowerSaveIcon || a.hideBluetoothIcon || a.hidePrivacyChip,
        a.shadeHidePower || a.shadeHideBell || a.shadeSeconds || a.shadeLunar || a.shadeWeather || a.shadeHideChargeNotif || a.shadeHideHotspotNotif || a.shadeHideAdbNotif,
        a.btBatteryMode != 0,
        a.capsuleNoScale,
        a.hideSim2 || a.hideNetType,
    ).count { it }
}

fun enabledCount(settings: ModuleSettings): Int {
    val a = StatusAppearance.of(settings)
    if (!a.enabled) return 0
    return listOf(
        a.wifi || a.replaceWifiIcon,
        a.mobile,
        a.dualSim,
        a.value,
        a.drawsBolt(),
        a.typeAnywhere(),
        a.perfPower || a.perfRunning,
        a.perfTemp,
        a.perfCurrent,
        a.perfFps,
        a.clockTimePattern.isNotEmpty() || a.clockSeconds || a.clockDate || a.clockWeekday || a.clockLunar || a.clockWeather,
        a.shadeHidePower || a.shadeHideBell || a.shadeSeconds || a.shadeLunar || a.shadeWeather,
        a.replaceStatusIcon || a.hideAlarmIcon || a.hideGeekIcon || a.hideFanIcon || a.hidePowerSaveIcon || a.hideBluetoothIcon,
    ).count { it }
}

fun readFrameworkInfo(service: XposedService?, unknown: String): String {
    if (service == null) return unknown
    return runCatching {
        val name = service.frameworkName
        val version = service.frameworkVersion
        val code = service.frameworkVersionCode
        "$name $version ($code) API ${service.apiVersion}"
    }.getOrDefault(unknown)
}

