package io.github.odomu.honorduo.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.libxposed.service.XposedService
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.ui.component.badgePatternTitles
import io.github.odomu.honorduo.BuildConfig
import io.github.odomu.honorduo.log.LogManager
import io.github.odomu.honorduo.model.LauncherGrid
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.ui.dialog.CenteredSettingsDialog
import io.github.odomu.honorduo.ui.dialog.SmallestWidthPreference
import io.github.odomu.honorduo.ui.manager.SmallestDisplayWidth
import io.github.odomu.honorduo.ui.component.GlassDropdownPreference
import io.github.odomu.honorduo.ui.component.DependentSettings
import io.github.odomu.honorduo.ui.component.LocalDropdownBackdrop
import io.github.odomu.honorduo.ui.component.LocalCompactSettings
import io.github.odomu.honorduo.ui.component.SettingsGroupTitle
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import io.github.odomu.honorduo.ui.manager.SettingsStore
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.ui.control.DecorControls
import io.github.odomu.honorduo.ui.manager.GridRollbackFailure
import io.github.odomu.honorduo.ui.manager.runRootCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class DesktopAppearance(val title: Int, val summary: Int, vararg options: Int) {
    Icons(R.string.desktop_icons, R.string.desktop_icons_summary,
        R.string.desktop_icons_enable,
        R.string.desktop_icon_size, R.string.desktop_custom_radius, R.string.desktop_icon_radius,
        R.string.desktop_label_size, R.string.desktop_label_weight,
        R.string.desktop_hide_label, R.string.desktop_label_gap),
    Folder(R.string.folder_style, R.string.folder_style_summary,
        R.string.folder_surface, R.string.folder_card_radius, R.string.folder_card_transparency,
        R.string.folder_card_background, R.string.decor_radius, R.string.decor_transparency),
    Widget(R.string.widget_card_style, R.string.card_style_summary,
        R.string.widget_card_enable,
        R.string.widget_card_radius, R.string.widget_card_transparency, R.string.widget_card_background),
    Board(R.string.board_settings_title, R.string.card_style_summary,
        R.string.board_card_enable,
        R.string.board_card_radius, R.string.board_card_transparency, R.string.board_card_background),
    Badges(R.string.badges_style, R.string.badges_style_summary,
        R.string.badge_style, R.string.badge_style_system,
        R.string.badge_style_dot, R.string.badge_style_hidden, R.string.badge_style_custom,
        R.string.badge_size, *badgePatternTitles);

    val searchTitles = listOf(title) + options.toList()
}

@Composable
internal fun DesktopAppearanceDialog(
    section: DesktopAppearance,
    settings: ModuleSettings,
    update: ((SettingsStore) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    CenteredSettingsDialog(section.title, onDismiss) {
        val controls = DecorControls(settings, update)
        when (section) {
            DesktopAppearance.Icons -> controls.DesktopIcons()
            DesktopAppearance.Folder -> controls.FolderStyle()
            DesktopAppearance.Widget -> controls.WidgetCardStyle()
            DesktopAppearance.Board -> controls.BoardCardStyle()
            DesktopAppearance.Badges -> controls.BadgeStyle()
        }
    }
}

@Composable
internal fun LauncherGridSheet(
    repository: SettingsStore,
    service: XposedService?,
    settings: ModuleSettings,
    smallestWidth: SmallestDisplayWidth,
    onOpenAppearance: (DesktopAppearance) -> Unit,
    onOpenAnimation: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val initial = remember(repository) { repository.readLauncherGrid() }
    var customWorkspace by remember { mutableStateOf(initial.workspace != null) }
    var workspaceColumns by remember { mutableStateOf(initial.workspace?.columns ?: 5) }
    var workspaceRows by remember { mutableStateOf(initial.workspace?.rows ?: 7) }
    var custom by remember { mutableStateOf(initial.folder != null) }
    var columns by remember { mutableStateOf(initial.folder?.columns ?: 5) }
    var rows by remember { mutableStateOf(initial.folder?.rows ?: 7) }
    var hasScope by remember(service) {
        mutableStateOf(runCatching { service?.scope?.contains(LauncherGridSettings.PACKAGE) == true }.getOrDefault(false))
    }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val backdrop = rememberLayerBackdrop()

    OverlayBottomSheet(
        show = true,
        modifier = Modifier.layerBackdrop(backdrop),
        title = stringResource(R.string.launcher_grid_title),
        insideMargin = DpSize(12.dp, 6.dp),
        onDismissRequest = { if (!working) onDismiss() },
        onDismissFinished = onDismiss,
    ) {
        CompositionLocalProvider(
            LocalDropdownBackdrop provides backdrop,
            LocalCompactSettings provides true,
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SettingsGroupTitle(R.string.launcher_grid_customization)
                Card(Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = stringResource(R.string.launcher_workspace_title),
                        summary = stringResource(R.string.launcher_workspace_summary),
                        checked = customWorkspace,
                        insideMargin = SettingsItemMargin,
                        enabled = !working,
                        onCheckedChange = { customWorkspace = it },
                    )
                    if (customWorkspace) {
                        DependentSettings {
                            LauncherGridOptions(
                                LauncherGridSettings.workspaceColumns, LauncherGridSettings.workspaceRows,
                                workspaceColumns, workspaceRows, !working,
                                onColumnsChange = { workspaceColumns = it },
                                onRowsChange = { workspaceRows = it },
                            )
                        }
                    }
                }
                Card(Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = stringResource(R.string.launcher_folder_grid_title),
                        summary = stringResource(R.string.launcher_folder_grid_summary),
                        checked = custom,
                        insideMargin = SettingsItemMargin,
                        enabled = !working,
                        onCheckedChange = { custom = it },
                    )
                    if (custom) {
                        DependentSettings {
                            LauncherGridOptions(
                                LauncherGridSettings.folderColumns, LauncherGridSettings.folderRows,
                                columns, rows, !working,
                                onColumnsChange = { columns = it },
                                onRowsChange = { rows = it },
                            )
                        }
                    }
                }

                Card(Modifier.fillMaxWidth()) {
                    SmallestWidthPreference(smallestWidth)
                }
                SettingsGroupTitle(R.string.desktop_appearance)
                Card(Modifier.fillMaxWidth()) {
                    DesktopAppearance.entries.forEach { section ->
                        ArrowPreference(
                            title = stringResource(section.title),
                            summary = stringResource(section.summary),
                            insideMargin = SettingsItemMargin,
                            enabled = !working,
                            onClick = { onOpenAppearance(section) },
                        )
                    }
                }
                SettingsGroupTitle(R.string.settings_group_system)
                Card(Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = stringResource(R.string.anim_speed_title),
                        summary = stringResource(R.string.anim_speed_summary),
                        insideMargin = SettingsItemMargin,
                        enabled = !working,
                        onClick = onOpenAnimation,
                    )
                }
                SettingsGroupTitle(R.string.settings_group_backup)
                DesktopLayoutControls(working, repository, onRestored = { restored ->
                    customWorkspace = restored.workspace != null
                    restored.workspace?.let { workspaceColumns = it.columns; workspaceRows = it.rows }
                    custom = restored.folder != null
                    restored.folder?.let { columns = it.columns; rows = it.rows }
                    message = null
                }) { working = it }
                message?.let { Text(stringResource(it), style = MiuixTheme.textStyles.footnote1) }
                if (service == null) {
                    Text(stringResource(R.string.launcher_grid_framework_required), style = MiuixTheme.textStyles.footnote1)
                } else if (!hasScope) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !working,
                        onClick = {
                            hasScope = runCatching {
                                LauncherGridSettings.PACKAGE in service.scope
                            }.getOrDefault(false)
                            if (!hasScope) {
                                val request = runCatching {
                                    service.requestScope(
                                        listOf(LauncherGridSettings.PACKAGE),
                                        object : XposedService.OnScopeEventListener {
                                            override fun onScopeRequestApproved(approved: List<String>) {
                                                scope.launch {
                                                    hasScope = LauncherGridSettings.PACKAGE in approved
                                                }
                                            }
                                        },
                                    )
                                }
                                if (request.isFailure) message = R.string.launcher_grid_scope_required
                            }
                        },
                    ) { Text(stringResource(R.string.launcher_grid_check_scope)) }
                    Text(stringResource(R.string.launcher_grid_scope_required), style = MiuixTheme.textStyles.footnote1)
                } else {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        enabled = !working,
                        onClick = {
                            if (!settings.enabled) {
                                message = R.string.launcher_grid_module_disabled
                                return@Button
                            }
                            working = true
                            message = null
                            val settings = LauncherGridSettings(
                                folder = LauncherGrid(columns, rows).takeIf { custom },
                                workspace = LauncherGrid(workspaceColumns, workspaceRows).takeIf { customWorkspace },
                            )
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    val recording = repository.getDebugLog()
                                    fun record(message: String) {
                                        if (recording) LogManager.recordAppEvent(context, message)
                                    }
                                    runCatching {
                                        val launcher = LauncherGridSettings.PACKAGE
                                        val inScope = launcher in service.scope
                                        record("HonorDuoX ${BuildConfig.VERSION_NAME} 申请应用网格，桌面作用域=$inScope，" +
                                            "桌面=${settings.workspace?.storedValue() ?: "系统"}，文件夹=${settings.folder?.storedValue() ?: "系统"}")
                                        check(inScope)
                                        val status = repository.applyLauncherGrid(settings) {
                                            runRootCommand("if pidof $launcher >/dev/null; then killall -TERM $launcher && echo requested; else echo absent; fi")
                                                .also { check(it.endsWith("requested") || it.endsWith("absent")) }
                                        }
                                        record(if (status.endsWith("requested")) "已写入网格并请求重启桌面" else "已写入网格，等待桌面进程启动")
                                    }.onFailure { record("应用桌面网格失败：${it.javaClass.simpleName}") }
                                }
                                working = false
                                message = when (result.exceptionOrNull()) {
                                    null -> R.string.launcher_grid_applied
                                    is GridRollbackFailure -> R.string.launcher_grid_rollback_failed
                                    else -> R.string.launcher_grid_apply_failed
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.launcher_grid_apply)) }
                }
            }
        }
    }
}

@Composable
private fun LauncherGridOptions(
    supportedColumns: IntRange,
    supportedRows: IntRange,
    columns: Int,
    rows: Int,
    enabled: Boolean,
    onColumnsChange: (Int) -> Unit,
    onRowsChange: (Int) -> Unit,
) {
    GlassDropdownPreference(
        items = supportedColumns.map(Int::toString),
        selectedIndex = columns - supportedColumns.first,
        title = stringResource(R.string.launcher_grid_columns),
        insideMargin = SettingsItemMargin,
        enabled = enabled,
    ) { onColumnsChange(supportedColumns.first + it) }
    GlassDropdownPreference(
        items = supportedRows.map(Int::toString),
        selectedIndex = rows - supportedRows.first,
        title = stringResource(R.string.launcher_grid_rows),
        insideMargin = SettingsItemMargin,
        enabled = enabled,
    ) { onRowsChange(supportedRows.first + it) }
}
