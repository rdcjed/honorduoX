package io.github.odomu.honorduo.ui.dialog

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.ui.component.GlassDropdownPreference
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import io.github.odomu.honorduo.ui.manager.AnimationScale
import io.github.odomu.honorduo.ui.manager.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AnimationSpeedDialog(
    update: ((SettingsStore) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val presets = AnimationScale.presets
    var selected by remember { mutableStateOf<Int?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // The system page can change these values too; adopt what is actually live.
    LaunchedEffect(Unit) {
        val system = withContext(Dispatchers.IO) {
            runCatching { AnimationScale.current(context) }.getOrNull()
        }
        selected = system
        loaded = true
    }

    CenteredSettingsDialog(R.string.anim_speed_title, onDismiss) {
        val current = selected
        val applyChoice: (Int) -> Unit = { choice ->
            if (loaded && !running && (choice != selected || error != null)) {
                running = true
                error = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { AnimationScale.apply(context, choice) }
                    }
                    running = false
                    result.onSuccess {
                        selected = choice
                        update { it.setDecor(Decor.AnimScale, choice) }
                    }.onFailure {
                        error = it.message?.takeIf(String::isNotBlank) ?: it.javaClass.simpleName
                    }
                }
            }
        }
        GlassDropdownPreference(
            entry = DropdownEntry(presets.map { choice ->
                DropdownItem(text = AnimationScale.label(choice), selected = choice == current,
                    onClick = { applyChoice(choice) })
            }),
            title = stringResource(R.string.anim_speed_scale),
            summary = when {
                !loaded -> null
                current == null -> stringResource(R.string.anim_speed_custom)
                current !in presets -> AnimationScale.label(current)
                else -> null
            },
            insideMargin = SettingsItemMargin,
            enabled = loaded && !running,
        )
        Text(
            text = error?.let { stringResource(R.string.anim_speed_failed, it) }
                ?: stringResource(R.string.anim_speed_note),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = if (error != null) MiuixTheme.colorScheme.error
            else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}
