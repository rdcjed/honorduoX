package io.github.odomu.honorduo.ui.component

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.ui.render.SmartCapsuleThemeRenderer
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SmartCapsuleThemePicker(settings: ModuleSettings, select: (Int) -> Unit) {
    val labels = listOf(R.string.smart_capsule_theme_system, R.string.smart_capsule_theme_c13,
        R.string.smart_capsule_theme_c14, R.string.smart_capsule_theme_c15,
        R.string.smart_capsule_theme_c21, R.string.smart_capsule_theme_c17, R.string.smart_capsule_theme_c18,
        R.string.smart_capsule_theme_c24, R.string.smart_capsule_theme_c20)
    val ids = SmartCapsuleThemeRenderer.ids
    val palette = MiuixTheme.colorScheme
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().padding(10.dp).selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.smart_capsule_theme_title), color = palette.onSurface)
        for (row in ids.indices.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in row) {
                    val chosen = ids[i] == settings.smartCapsuleTheme
                    val color = if (chosen) palette.primary else palette.onSurface
                    Column(Modifier.weight(1f).clip(shape).background(color.copy(alpha=if(chosen) .12f else .045f))
                        .border(1.5.dp, if(chosen) color else Color.Transparent, shape)
                        .selectable(chosen, role=Role.RadioButton) { select(ids[i]) }.padding(6.dp),
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
                            val w = minOf(size.width-8.dp.toPx(), 108.dp.toPx()).coerceAtLeast(1f)
                            val h = w * .25f
                            val native = drawContext.canvas.nativeCanvas
                            val saved = native.save()
                            try {
                                native.translate((size.width-w)/2f,(size.height-h)/2f)
                                SmartCapsuleThemeRenderer.Artwork(ids[i],w,h,h*.30f).drawPreview(native,paint,w,h)
                            } finally { native.restoreToCount(saved) }
                        }
                        Text(stringResource(labels[i]), color=color, style=MiuixTheme.textStyles.footnote2)
                    }
                }
            }
        }
        Text(stringResource(R.string.smart_capsule_theme_note), color=palette.onSurfaceVariantSummary,
            style=MiuixTheme.textStyles.footnote2)
    }
}
