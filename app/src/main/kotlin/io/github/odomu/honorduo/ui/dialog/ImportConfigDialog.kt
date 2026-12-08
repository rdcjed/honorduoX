package io.github.odomu.honorduo.ui.dialog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference

/** Both import sources share one entry on the settings page. */
@Composable
internal fun ImportConfigDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onImportFile: () -> Unit,
    onUseAuthorConfig: () -> Unit,
) {
    OverlayDialog(
        show = show,
        title = stringResource(R.string.backup_import_title),
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth()) {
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
            TextButton(
                text = stringResource(R.string.cancel),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
