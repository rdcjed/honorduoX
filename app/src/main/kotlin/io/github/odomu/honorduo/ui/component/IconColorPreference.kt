package io.github.odomu.honorduo.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val IconColors = listOf(
    Prefs.ICON_COLOR_SYSTEM to R.string.wifi_color_auto,
    Prefs.ICON_COLOR_BLACK to R.string.icon_color_black,
    Prefs.ICON_COLOR_DEEP_BLUE to R.string.wifi_color_blue,
    Prefs.ICON_COLOR_SKY_BLUE to R.string.wifi_color_sky_blue,
    Prefs.ICON_COLOR_GREEN to R.string.wifi_color_green,
    Prefs.ICON_COLOR_YELLOW to R.string.icon_color_yellow,
    Prefs.ICON_COLOR_ORANGE to R.string.icon_color_orange,
    Prefs.ICON_COLOR_RED to R.string.icon_color_red,
    Prefs.ICON_COLOR_PINK to R.string.wifi_color_pink,
    Prefs.ICON_COLOR_PURPLE to R.string.icon_color_purple,
)

private fun Modifier.swatch(color: Color): Modifier {
    val fill = background(color, CircleShape)
    return if (color == Color.Black) fill.border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape) else fill
}

/** A shared palette with visible samples, labels and accessible single selection. */
@Composable
internal fun IconColorPreference(color: Int, title: Int, summary: Int? = null, onChange: (Int) -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    val selection = IconColors.firstOrNull { it.first == color } ?: IconColors.first()
    val selectionColor = StatusIconPalette.presetColor(selection.first)?.let { Color(it) }
        ?: MiuixTheme.colorScheme.surfaceContainerHigh
    val selectionName = stringResource(selection.second)
    val expandState = stringResource(if (expanded) R.string.icon_colors_expanded else R.string.icon_colors_collapsed)
    Column(Modifier.fillMaxWidth()) {
        BasicComponent(
            modifier = Modifier.fillMaxWidth().semantics {
                stateDescription = "$selectionName, $expandState"
            },
            interactionSource = remember { MutableInteractionSource() },
            title = stringResource(title),
            summary = summary?.let { stringResource(it) },
            endActions = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp).swatch(selectionColor))
                    Icon(ImageVector.vectorResource(R.drawable.ic_lucide_chevron_down), null,
                        Modifier.size(20.dp).rotate(if (expanded) 180f else 0f),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
                }
            },
            onClick = { expanded = !expanded },
            role = Role.Button,
            holdDownState = false,
            insideMargin = SettingsItemMargin,
        )
        if (expanded) {
            Column(Modifier.padding(SettingsItemMargin).selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                IconColors.chunked(5).forEach { colors ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        colors.forEach { (value, label) ->
                            val selected = color == value
                            val swatch = StatusIconPalette.presetColor(value)?.let { Color(it) }
                                ?: MiuixTheme.colorScheme.surfaceContainerHigh
                            val check = if (swatch.luminance() > 0.179f) Color.Black else Color.White
                            Column(
                                Modifier.weight(1f).selectable(selected, role = Role.RadioButton,
                                    onClick = { if (!selected) onChange(value) }).padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(Modifier.size(32.dp).swatch(swatch), contentAlignment = Alignment.Center) {
                                    if (selected) Icon(ImageVector.vectorResource(R.drawable.ic_lucide_check), null,
                                        Modifier.size(20.dp), tint = check)
                                    else if (value == Prefs.ICON_COLOR_SYSTEM) Text("A", color = MiuixTheme.colorScheme.onSurface,
                                        style = MiuixTheme.textStyles.body1)
                                }
                                Text(stringResource(label), style = MiuixTheme.textStyles.footnote2,
                                    color = MiuixTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}
