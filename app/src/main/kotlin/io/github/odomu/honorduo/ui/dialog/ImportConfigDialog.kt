package io.github.odomu.honorduo.ui.dialog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference

/** All import sources share one entry on the settings page. */
@Composable
internal fun ImportConfigDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onImportFile: () -> Unit,
    onUseAuthorConfig: () -> Unit,
    recoveryAvailable: Boolean,
    onRestorePrevious: () -> Unit,
) {
    var confirming by remember(show) { mutableStateOf(false) }
    OverlayDialog(
        show = show,
        title = stringResource(if (confirming) R.string.backup_previous_confirm else R.string.backup_import_title),
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (confirming) {
                TextButton(
                    text = stringResource(R.string.backup_previous_title),
                    onClick = onRestorePrevious,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                ArrowPreference(
                    title = stringResource(R.string.import_config_file_title),
                    summary = stringResource(R.string.import_config_file_summary),
                    insideMargin = SettingsItemMargin,
                    onClick = onImportFile,
                )
                ArrowPreference(
                    title = stringResource(R.string.author_config_title),
                    summary = stringResource(R.string.author_config_summary),
                    insideMargin = SettingsItemMargin,
                    onClick = onUseAuthorConfig,
                )
                if (recoveryAvailable) {
                    ArrowPreference(
                        title = stringResource(R.string.backup_previous_title),
                        summary = stringResource(R.string.backup_previous_summary),
                        insideMargin = SettingsItemMargin,
                        onClick = { confirming = true },
                    )
                }
            }
            TextButton(
                text = stringResource(R.string.cancel),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
