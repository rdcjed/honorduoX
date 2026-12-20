package io.github.odomu.honorduo.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.OutSignalRenderer
import io.github.odomu.honorduo.ui.view.NativeSignalActivityIcons

internal val signalStyles = listOf(
    Prefs.STACK_STYLE_ROWS to R.string.stack_style_rows,
    Prefs.STACK_STYLE_DOTS to R.string.stack_style_dots,
    Prefs.STACK_STYLE_MINT to R.string.stack_style_mint,
    Prefs.STACK_STYLE_SLANT to R.string.stack_style_slant,
    Prefs.STACK_STYLE_PEAK to R.string.stack_style_peak,
    Prefs.STACK_STYLE_PIXEL to R.string.stack_style_pixel,
    Prefs.STACK_STYLE_STARS to R.string.stack_style_stars,
    Prefs.STACK_STYLE_ENERGY to R.string.stack_style_energy,
    Prefs.STACK_STYLE_PULSE to R.string.stack_style_pulse,
    Prefs.STACK_STYLE_DIAMOND to R.string.stack_style_diamond,
)
private val labels = signalStyles.map { it.second }

@Composable
internal fun SignalStylePicker(settings: ModuleSettings, select: (Int) -> Unit) {
    val context = LocalContext.current
    val activityIcon = remember(context) { NativeSignalActivityIcons.load(context)?.forDirection(3) }
    val samples = remember(settings.signalColumns, settings.showMobileActivity) {
        val sample = ModuleSettings.defaults().apply {
            enabled = true
            showMobileIndicator = true
            signalMode = Prefs.SIGNAL_OUT_RING
            stackedSignal = true
            signalColumns = settings.signalColumns
            showMobileActivity = settings.showMobileActivity
            dataSimOnly = false
            hideNetType = true
        }
        signalStyles.map { (id, _) ->
            sample.stackStyle = id
            sample.screenshotSignal = id != Prefs.STACK_STYLE_DOTS
            StatusAppearance.of(sample)
        }
    }
    SettingsGroupTitle(R.string.stack_style_title)
    StatusIconStyleGrid(
        labels, signalStyles.indexOfFirst { it.first == settings.selectedStackStyle },
        { select(signalStyles[it].first) }, rowSizes = listOf(2, 4, 4),
        enabled = settings.enabled && (settings.screenshotSignal || settings.stackedSignal),
        iconWidth = 42.dp,
    ) { index, ink ->
        OutSignalRenderer.drawOutSignal(
            drawContext.canvas.nativeCanvas, size.width.toInt(), size.height.toInt(),
            4, 2, ink.toArgb(), samples[index],
            activityRow = if (samples[index].screenshotSignal) 0 else -1, activityDirection = 3,
            nativeActivityIcon = activityIcon,
        )
    }
}
