package io.github.odomu.honorduo.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.DesktopLayoutArchive
import io.github.odomu.honorduo.model.DesktopLayoutProgress
import io.github.odomu.honorduo.model.DesktopLayoutStage
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import io.github.odomu.honorduo.ui.component.DependentSettings
import io.github.odomu.honorduo.ui.component.isDarkTheme
import io.github.odomu.honorduo.ui.manager.DesktopLayoutManager
import io.github.odomu.honorduo.ui.manager.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.DateFormat
import java.util.Date

// Display-only compatibility hint. Backup and restore do not depend on this version.
internal const val TESTED_DESKTOP_VERSION = "18.0.0.363"

internal fun desktopVersionMismatch(installed: String?): Boolean =
    !installed.isNullOrBlank() && installed.trim() != TESTED_DESKTOP_VERSION

@Composable
internal fun DesktopLayoutControls(
    busy: Boolean, repository: SettingsStore, onRestored: (LauncherGridSettings) -> Unit, onBusy: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val manager = remember(context, repository) { DesktopLayoutManager(context, repository, repository::getDebugLog) }
    val launcherInfo = remember(context) {
        runCatching { context.packageManager.getPackageInfo(LauncherGridSettings.PACKAGE, 0) }.getOrNull()
    }
    val installed = launcherInfo?.versionName?.trim()?.takeIf { it.isNotEmpty() }
    val launcherVersion = installed ?: stringResource(R.string.desktop_layout_version_unknown)
    val mismatch = desktopVersionMismatch(installed)
    val scope = rememberCoroutineScope()
    // Keep the result, not its translation. An operation can outlive a locale change.
    var messageId by remember { mutableStateOf<Int?>(null) }
    var failure by remember { mutableStateOf("") }
    val message = messageId?.let { id ->
        if (id != R.string.desktop_layout_failed) stringResource(id)
        else {
            val detail = when (failure.substringBefore(": ")) {
                "Desktop schema differs from backup", "Unsupported native layout table" ->
                    stringResource(R.string.desktop_layout_incompatible, failure.substringAfter(": ", ""))
                "Invalid saved folder grid", "Invalid saved desktop grid" -> stringResource(R.string.desktop_layout_invalid_grid)
                "Grid rollback failed" -> stringResource(R.string.desktop_layout_rollback_failed)
                else -> failure
            }
            stringResource(id, detail)
        }
    }
    var pending by remember { mutableStateOf<JSONObject?>(null) }
    var chooseRestore by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    val progressEvents = remember { MutableStateFlow<DesktopLayoutProgress?>(null) }
    val progress by progressEvents.collectAsState()
    var progressTitle by remember { mutableStateOf<Int?>(null) }

    fun runOperation(success: Int, title: Int? = null, block: () -> Unit) {
        onBusy(true)
        messageId = R.string.desktop_layout_working
        progressTitle = title
        progressEvents.value = title?.let { DesktopLayoutProgress(DesktopLayoutStage.CHECKING, 0) }
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(block) }
            if (result.isSuccess && title == R.string.desktop_layout_restore) onRestored(repository.readLauncherGrid())
            onBusy(false)
            restoring = false
            failure = result.exceptionOrNull()?.message.orEmpty().substringBefore(" [")
            messageId = if (result.isSuccess) success else R.string.desktop_layout_failed
            if (result.isFailure && title != null) {
                progressEvents.value = DesktopLayoutProgress(DesktopLayoutStage.FAILED, progressEvents.value?.percent?.coerceAtMost(99) ?: 0)
            }
        }
    }
    fun select(uri: android.net.Uri?) {
        runOperation(R.string.desktop_layout_ready) { pending = manager.select(uri) }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runOperation(R.string.desktop_layout_backup_done, R.string.desktop_layout_backup) {
            manager.export(uri) { progressEvents.value = it }
        }
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) select(uri) }

    Card(Modifier.fillMaxWidth()) {
        BasicComponent(
            title = stringResource(R.string.desktop_layout_group),
            insideMargin = SettingsItemMargin,
        )
        DependentSettings {
            ArrowPreference(
                title = stringResource(R.string.desktop_layout_backup),
                summary = stringResource(R.string.desktop_layout_backup_summary),
                insideMargin = SettingsItemMargin,
                enabled = !busy,
                onClick = { export.launch(manager.fileName()) },
            )
            ArrowPreference(
                title = stringResource(R.string.desktop_layout_restore),
                summary = stringResource(R.string.desktop_layout_restore_summary),
                insideMargin = SettingsItemMargin,
                enabled = !busy,
                onClick = { chooseRestore = true },
            )
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
            val style = MiuixTheme.textStyles.footnote1
            val normal = MiuixTheme.colorScheme.onSurfaceVariantSummary
            val tested = stringResource(R.string.desktop_layout_tested_version, TESTED_DESKTOP_VERSION)
            val current = stringResource(R.string.desktop_layout_current_version, launcherVersion)
            val currentColor = when {
                !mismatch -> normal
                isDarkTheme() -> Color(0xFFFFB547)
                else -> Color(0xFFB65A00)
            }
            BasicText(
                text = buildAnnotatedString {
                    append(tested)
                    append("    ")
                    withStyle(SpanStyle(color = currentColor)) { append(current) }
                },
                style = style.copy(color = normal),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize),
            )
            Text(stringResource(R.string.desktop_layout_compatibility), style = style, color = normal)
        }
    }
    message?.let {
        Text(it, modifier = Modifier.padding(horizontal = 8.dp), style = MiuixTheme.textStyles.footnote1)
    }
    OverlayDialog(show = chooseRestore, title = stringResource(R.string.desktop_layout_restore), onDismissRequest = { chooseRestore = false }) {
        Column {
            ArrowPreference(title = stringResource(R.string.desktop_layout_from_file), insideMargin = SettingsItemMargin,
                onClick = { chooseRestore = false; importPicker.launch(arrayOf("application/json", "application/octet-stream")) })
            ArrowPreference(title = stringResource(R.string.desktop_layout_rescue), insideMargin = SettingsItemMargin,
                summary = stringResource(R.string.desktop_layout_rescue_summary), enabled = manager.rescue.isFile,
                onClick = { chooseRestore = false; select(null) })
            TextButton(text = stringResource(R.string.cancel), onClick = { chooseRestore = false }, modifier = Modifier.fillMaxWidth())
        }
    }
    OverlayDialog(show = pending != null, title = stringResource(R.string.desktop_layout_restore),
        onDismissRequest = { if (!restoring) { pending = null; manager.discardSelection() } }) {
        pending?.let { info ->
            val current = remember(info) { repository.readLauncherGrid() }
            val target = DesktopLayoutArchive.grids(info, current)
            val system = stringResource(R.string.desktop_grid_system)
            val home = info.getString("grid")
            val homeLabel = if (target.workspace == null) "$home ($system)" else home
            val folder = current.folder?.storedValue() ?: system
            val folderLabel = if (info.has(DesktopLayoutArchive.GRID_SETTINGS)) {
                "$folder → ${target.folder?.storedValue() ?: system}"
            } else stringResource(R.string.desktop_grid_legacy, folder)
            Column {
                Text(stringResource(R.string.desktop_layout_confirmation,
                    DateFormat.getDateTimeInstance().format(Date(info.getLong("createdAt"))),
                    info.getString("currentGrid") + " → " + homeLabel, info.getInt("items"), info.getLong("launcherVersion"),
                    launcherInfo?.let { "$launcherVersion (${it.longVersionCode})" } ?: launcherVersion,
                    folderLabel), Modifier.padding(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        text = stringResource(R.string.cancel), enabled = !busy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        onClick = { pending = null; manager.discardSelection() },
                    )
                    Button(
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        onClick = {
                            restoring = true
                            pending = null
                            runOperation(R.string.desktop_layout_restore_done, R.string.desktop_layout_restore) {
                                manager.restore() { progressEvents.value = it }
                            }
                        },
                    ) { Text(stringResource(R.string.desktop_layout_restore)) }
                }
            }
        }
    }
    progress?.let { state ->
        val terminal = state.stage == DesktopLayoutStage.COMPLETE || state.stage == DesktopLayoutStage.FAILED
        val stageText = when (state.stage) {
            DesktopLayoutStage.CHECKING -> R.string.desktop_layout_stage_checking
            DesktopLayoutStage.READING -> R.string.desktop_layout_stage_reading
            DesktopLayoutStage.ROLLBACK -> R.string.desktop_layout_stage_rollback
            DesktopLayoutStage.SAVING -> R.string.desktop_layout_stage_saving
            DesktopLayoutStage.RESTORING -> R.string.desktop_layout_stage_restoring
            DesktopLayoutStage.FINALIZING -> R.string.desktop_layout_stage_finalizing
            DesktopLayoutStage.COMPLETE -> if (progressTitle == R.string.desktop_layout_backup) R.string.desktop_layout_backup_complete else R.string.desktop_layout_restore_complete
            DesktopLayoutStage.FAILED -> R.string.desktop_layout_incomplete
        }
        OverlayDialog(
            show = progressTitle != null,
            title = stringResource(if (terminal) stageText else progressTitle ?: R.string.desktop_layout_working),
            onDismissRequest = { if (!busy) { progressTitle = null; progressEvents.value = null } },
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(stageText), style = MiuixTheme.textStyles.footnote1)
                    Text("${state.percent}%", style = MiuixTheme.textStyles.footnote1)
                }
                LinearProgressIndicator(progress = state.percent / 100f, modifier = Modifier.fillMaxWidth())
                if (terminal && !busy) {
                    Text(message.orEmpty(), style = MiuixTheme.textStyles.footnote1)
                    Button(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        onClick = { progressTitle = null; progressEvents.value = null },
                    ) { Text(stringResource(R.string.desktop_layout_finish)) }
                }
            }
        }
    }
}
