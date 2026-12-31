package io.github.odomu.honorduo.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R

/** Keep existing stored opacity percentages and 8-bit alpha values intact. */
internal object Transparency {
    fun complement(percent: Int) = 100 - percent.coerceIn(0, 100)
    fun fromAlpha(alpha: Int) = complement((alpha.coerceIn(0, 255) * 100 + 127) / 255)
    fun toAlpha(percent: Int) = (complement(percent) * 255 + 50) / 100

    // Clock preferences reserve zero for "follow system". Store transparent
    // black as a visually identical zero-alpha color with the low bit set.
    fun clockInk(argb: Int) = if (argb == 0) 1 else argb
    fun clockPreview(ink: Int) = if (ink == 1) 0 else ink
}

// The bundled picker always draws an opacity slider. Keep the seven shades,
// twelve hues and grayscale column, with the same percentage control as the page.
@Composable
internal fun TransparencyPalette(
    color: Color,
    onColorChanged: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember {
        val saturation = floatArrayOf(.1f, .35f, .7f, 1f, 1f, 1f, 1f)
        val brightness = floatArrayOf(1f, 1f, 1f, .85f, .65f, .45f, .2f)
        List(7) { row ->
            List(13) { col ->
                if (col == 0) Color.hsv(0f, 0f, 1f - row / 6f)
                else Color.hsv((col - 1) * 30f, saturation[row], brightness[row])
            }
        }
    }
    val opaque = color.copy(alpha = 1f)
    Column(modifier.fillMaxWidth()) {
        // Preview the actual alpha on both light and dark backgrounds.
        Box(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(8.dp))
            .background(Brush.horizontalGradient(listOf(Color.White, Color.Black))).background(color))
        Column(Modifier.padding(top = 8.dp).clip(RoundedCornerShape(12.dp))) {
            for (row in rows) Row(Modifier.fillMaxWidth()) {
                for (cell in row) {
                    val selected = cell == opaque
                    val hex = remember(cell) { "#" + cell.toArgb().toUInt().toString(16).takeLast(6).uppercase() }
                    val outline = if (!selected) Modifier else Modifier.border(
                        2.dp, if (cell.luminance() > .4f) Color.Black else Color.White, RoundedCornerShape(4.dp)
                    )
                    Box(Modifier.weight(1f).aspectRatio(1f).background(cell).then(outline)
                        .semantics { contentDescription = hex }
                        .selectable(selected) { if (!selected) onColorChanged(cell.copy(alpha = color.alpha)) })
                }
            }
        }
        IntSlider(
            value = Transparency.fromAlpha(color.toArgb() ushr 24), min = 0, max = 100,
            title = stringResource(R.string.palette_transparency), summary = "", enabled = true,
            valueTextSuffix = "%", onValueChange = { onColorChanged(color.copy(alpha = (100 - it) / 100f)) },
        )
    }
}
