package io.github.odomu.honorduo.ui.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.ui.component.SettingsItemMargin
import io.github.odomu.honorduo.ui.manager.SmallestDisplayWidth
import io.github.odomu.honorduo.ui.manager.smallestWidthRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SmallestWidthPreference(controller: SmallestDisplayWidth) {
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var current by remember(controller, configuration) { mutableStateOf(controller.currentSize()) }
    var saved by remember(controller) { mutableStateOf(controller.savedWidth()) }
    var open by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // A density change can recreate this screen before the background write finishes.
    DisposableEffect(controller) {
        val unsubscribe = controller.observeSavedWidth { saved = it }
        onDispose { unsubscribe() }
    }
    val title = stringResource(R.string.smallest_width_title)
    val currentLabel = current?.let {
        stringResource(R.string.smallest_width_current, it.widthDp, it.densityDpi)
    } ?: stringResource(R.string.smallest_width_unavailable)
    val savedLabel = saved?.let { stringResource(R.string.smallest_width_saved, it) }
    ArrowPreference(
        title = title,
        summary = listOfNotNull(currentLabel, savedLabel).joinToString(" · "),
        insideMargin = SettingsItemMargin,
        onClick = {
            current = controller.currentSize()
            saved = controller.savedWidth()
            draft = (saved ?: current?.widthDp)?.toString().orEmpty()
            error = null
            open = true
        },
    )
    if (!open) return

    fun perform(action: () -> Unit) {
        if (running) return
        running = true
        error = null
        focus.clearFocus()
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(action) }
            running = false
            result.onSuccess {
                current = controller.currentSize()
                open = false
            }.onFailure { error = it.message ?: it.javaClass.simpleName }
        }
    }

    val width = draft.toIntOrNull()?.takeIf { it in smallestWidthRange }
    val colors = MiuixTheme.colorScheme
    OverlayDialog(
        show = true,
        title = title,
        summary = stringResource(R.string.smallest_width_summary),
        onDismissRequest = { if (!running) open = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(currentLabel, style = MiuixTheme.textStyles.footnote1)
            BasicTextField(
                value = draft,
                onValueChange = { draft = it.filter { char -> char in '0'..'9' }.take(4) },
                singleLine = true,
                enabled = !running,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = MiuixTheme.textStyles.body1.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                modifier = Modifier.fillMaxWidth()
                    .semantics { contentDescription = title }
                    .background(colors.surfaceContainerHigh, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
            val failure = error
            if (width == null || failure != null) {
                Text(
                    text = if (failure != null) stringResource(R.string.smallest_width_failed, failure)
                    else stringResource(R.string.smallest_width_range, smallestWidthRange.first, smallestWidthRange.last),
                    style = MiuixTheme.textStyles.footnote1,
                    color = colors.error,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    text = stringResource(R.string.smallest_width_reset),
                    onClick = { perform(controller::restoreDefault) },
                    enabled = !running,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { width?.let { perform { controller.apply(it) } } },
                    enabled = !running && width != null && current != null,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(if (running) R.string.smallest_width_running else R.string.smallest_width_apply))
                }
            }
        }
    }
}
