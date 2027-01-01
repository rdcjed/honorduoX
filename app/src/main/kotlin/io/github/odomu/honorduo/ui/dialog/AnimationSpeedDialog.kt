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
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.ui.component.GlassDropdownPreference
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import io.github.odomu.honorduo.ui.manager.AnimationScale
import io.github.odomu.honorduo.ui.manager.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AnimationSpeedDialog(
    settings: ModuleSettings,
    update: ((SettingsStore) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val presets = AnimationScale.presets
    var selected by remember { mutableStateOf(settings.decor[Decor.AnimScale]) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // The system page can change these values too; adopt what is actually live.
    LaunchedEffect(Unit) {
        val system = withContext(Dispatchers.IO) {
            runCatching { AnimationScale.current(context) }.getOrNull()
        }
        if (system != null && system != selected) {
            selected = system
            update { it.setDecor(Decor.AnimScale, system) }
        }
    }

    CenteredSettingsDialog(R.string.anim_speed_title, onDismiss) {
        GlassDropdownPreference(
            items = presets.map(AnimationScale::label),
            selectedIndex = presets.indexOf(selected).coerceAtLeast(0),
            title = stringResource(R.string.anim_speed_scale),
            summary = null,
            insideMargin = SettingsItemMargin,
            enabled = !running,
            onSelectedIndexChange = { index ->
                val choice = presets.getOrNull(index) ?: return@GlassDropdownPreference
                if (choice == selected && error == null) return@GlassDropdownPreference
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
            },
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
