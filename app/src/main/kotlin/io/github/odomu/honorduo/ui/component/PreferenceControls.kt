package io.github.odomu.honorduo.ui.component

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import io.github.odomu.honorduo.R
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal val LocalCompactSettings = staticCompositionLocalOf { false }

@Composable
internal fun SettingsGroupTitle(@StringRes title: Int) {
    SmallTitle(
        text = stringResource(title),
        insideMargin = PaddingValues(start = 8.dp, top = 7.dp, end = 8.dp, bottom = 2.dp),
    )
}

val SettingsItemMargin: PaddingValues
    @Composable get() = PaddingValues(horizontal = 16.dp, vertical = if (LocalCompactSettings.current) 4.dp else 8.dp)

@Composable
internal fun DependentSettings(content: @Composable () -> Unit) {
    val lineColor = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val inset = 16.dp.toPx()
                val x = if (layoutDirection == LayoutDirection.Ltr) inset else size.width - inset
                val endPadding = 4.dp.toPx()
                if (size.height > 2 * endPadding) {
                    drawLine(lineColor, Offset(x, endPadding), Offset(x, size.height - endPadding), 1.dp.toPx())
                }
            }
            .padding(start = 16.dp),
    ) {
        content()
    }
}

internal val ActivatedContainer = Color(0xFFE4F9E5)
internal val ActivatedContent = Color(0xFF101010)
internal val ActivatedBadge = Color(0xFF7FD78A)

internal val ActivatedContainerDark = Color(0xFF1D2A1F)
internal val ActivatedBadgeDark = Color(0xFF6FC77C)

/**
 * Whether the active theme is dark mode.
 */
@Composable
fun isDarkTheme(): Boolean = MiuixTheme.colorSchemeMode == ColorSchemeMode.Dark ||
    (MiuixTheme.colorSchemeMode == ColorSchemeMode.System && isSystemInDarkTheme())

/**
 * Common list container for settings tabs. Resets scroll offset on tab visit.
 */
@Composable
fun SectionList(
    contentPadding: PaddingValues,
    isTop: Boolean,
    listState: LazyListState,
    content: LazyListScope.() -> Unit,
) {
    LaunchedEffect(isTop) {
        if (isTop) listState.scrollToItem(0)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        content()
    }
}

@Composable
fun SettingTile(
    title: String,
    summary: String,
    icon: ImageVector,
    iconColor: Color = MiuixTheme.colorScheme.primary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showChevron: Boolean = false,
) {
    Card(modifier = modifier, onClick = onClick) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 66.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(30.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp),
                    tint = iconColor)
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(summary, style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (showChevron) {
                Icon(
                    ImageVector.vectorResource(R.drawable.ic_lucide_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

/**
 * Translucent circular icon button matching Miuix glass styling.
 */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Selectable background theme button chip.
 */
@Composable
fun BackgroundChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = if (selected) {
        ButtonDefaults.buttonColors()
    } else {
        ButtonDefaults.buttonColors(
            color = MiuixTheme.colorScheme.surfaceContainerHigh,
            contentColor = MiuixTheme.colorScheme.onSurfaceContainerHigh,
        )
    }
    Button(onClick = onClick, modifier = modifier, colors = colors) {
        Text(text = label, style = MiuixTheme.textStyles.button)
    }
}

/**
 * Circular color preview swatch.
 */
@Composable
fun Swatch(color: Int) {
    if (color == 0) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .border(1.dp, MiuixTheme.colorScheme.onSurfaceVariantSummary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp, 1.5.dp)
                    .background(MiuixTheme.colorScheme.onSurfaceVariantSummary),
            )
        }
    } else {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(Color(color)),
        )
    }
}

private const val SLIDER_PREVIEW_INTERVAL_MS = 100L

/**
 * Integer slider over a closed range, showing the current value at the end.
 */
@Composable
fun IntSlider(
    value: Int,
    min: Int,
    max: Int,
    title: String,
    summary: String,
    enabled: Boolean,
    onValueChange: (Int) -> Unit,
    step: Int = 1,
    valueTextSuffix: String? = null,
    onReset: (() -> Unit)? = null,
) {
    var showResetConfirm by remember { mutableStateOf(false) }
    val hasReset = onReset != null && enabled
    var pending by remember { mutableStateOf<Int?>(null) }
    var lastPublishedAt by remember { mutableLongStateOf(0L) }
    var lastPublishedValue by remember(value) { mutableIntStateOf(value) }
    val publishValue by rememberUpdatedState(onValueChange)

    fun publishPending() {
        val next = pending ?: return
        pending = null
        lastPublishedAt = SystemClock.uptimeMillis()
        lastPublishedValue = next
        publishValue(next)
    }

    // A tap or an accessibility action can change the value without ending a drag.
    // Flush its last value too. The update callback writes to disk and SystemUI.
    LaunchedEffect(pending) {
        if (pending != null) {
            delay((SLIDER_PREVIEW_INTERVAL_MS - (SystemClock.uptimeMillis() - lastPublishedAt)).coerceAtLeast(0))
            publishPending()
        }
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
    ) {
        SliderPreference(
            value = (pending ?: value).toFloat(),
            onValueChange = { raw: Float ->
                val snapped = ((raw / step).roundToInt() * step).coerceIn(min, max)
                if (snapped != (pending ?: lastPublishedValue)) {
                    pending = snapped.takeUnless { it == lastPublishedValue }
                    if (SystemClock.uptimeMillis() - lastPublishedAt >= SLIDER_PREVIEW_INTERVAL_MS) {
                        publishPending()
                    }
                }
            },
            onValueChangeFinished = { publishPending() },
            title = title,
            summary = summary,
            valueText = (pending ?: value).toString() + (valueTextSuffix ?: ""),
            enabled = enabled,
            valueRange = min.toFloat()..max.toFloat(),
            steps = ((max - min) / step - 1).coerceAtLeast(0),
            insideMargin = PaddingValues(
                start = 16.dp,
                top = if (LocalCompactSettings.current) 3.dp else 7.dp,
                end = if (hasReset) 48.dp else 16.dp,
                bottom = if (LocalCompactSettings.current) 3.dp else 7.dp,
            ),
        )

        if (hasReset) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 9.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                IconButton(
                    onClick = { showResetConfirm = true },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.ic_lucide_rotate_ccw),
                        contentDescription = stringResource(R.string.reset_setting_title),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }

    if (showResetConfirm) {
        OverlayDialog(
            show = true,
            title = stringResource(R.string.reset_setting_title),
            summary = stringResource(R.string.color_reset_dialog_summary),
            onDismissRequest = { showResetConfirm = false },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    text = stringResource(R.string.cancel),
                    onClick = { showResetConfirm = false },
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        showResetConfirm = false
                        pending = null
                        onReset?.invoke()
                    },
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.color_reset_confirm))
                }
            }
        }
    }
}
