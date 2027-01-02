package io.github.odomu.honorduo.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.BadgePattern
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.ui.render.BadgeMark
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val badgePatternTitles = intArrayOf(
    R.string.badge_rounded, R.string.badge_glass, R.string.badge_gradient,
    R.string.badge_crystal, R.string.badge_candy, R.string.badge_pixel,
)

@Composable
internal fun BadgeStylePicker(selected: Int, sizePercent: Int, select: (Int) -> Unit) {
    val mark = remember { BadgeMark() }
    val palette = MiuixTheme.colorScheme
    val dark = palette.onSurface.luminance() > .5f
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in BadgePattern.entries.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (pattern in row) {
                    val index = pattern.ordinal
                    val chosen = selected == index
                    val ink = if (chosen) palette.primary else palette.onSurface
                    Column(
                        Modifier.weight(1f).clip(shape)
                            .background(ink.copy(alpha = if (chosen) .12f else .045f))
                            .border(1.5.dp, if (chosen) ink else Color.Transparent, shape)
                            .selectable(chosen, role = Role.RadioButton) { if (!chosen) select(index) }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(stringResource(badgePatternTitles[index]), color = ink,
                            style = MiuixTheme.textStyles.footnote2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                            // At 120% the badges occupy 1 + 1.4 + 1.8 units plus four equal gaps.
                            val slot = minOf(26.dp.toPx(), size.width / 5.2f)
                            val gap = (size.width - 4.2f * slot) / 4f
                            val h = slot * sizePercent / Decor.BadgeSize.range.last
                            val canvas = drawContext.canvas.nativeCanvas
                            mark.draw(canvas, gap + .5f * slot, center.y, h, h, pattern, 1, dark)
                            mark.draw(canvas, 2f * gap + 1.7f * slot, center.y, 1.4f * h, h, pattern, 12, dark)
                            mark.draw(canvas, 3f * gap + 3.3f * slot, center.y, 1.8f * h, h, pattern, 100, dark)
                        }
                    }
                }
            }
        }
    }
}
