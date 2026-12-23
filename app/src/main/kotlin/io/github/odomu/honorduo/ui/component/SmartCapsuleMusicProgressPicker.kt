package io.github.odomu.honorduo.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.SmartCapsuleProgressShape
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SmartCapsuleMusicProgressPicker(settings: ModuleSettings, select: (Int) -> Unit) {
    val palette = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val ids = listOf(Prefs.SMART_CAPSULE_PROGRESS_LINEAR,Prefs.SMART_CAPSULE_PROGRESS_RING,Prefs.SMART_CAPSULE_PROGRESS_WAVE_RING)
    val labels = listOf(R.string.smart_capsule_music_progress_linear,R.string.smart_capsule_music_progress_ring,R.string.smart_capsule_music_progress_wave_ring)
    Column(Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,bottom=10.dp).selectableGroup(),
        verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.smart_capsule_music_progress_style),color=palette.onSurface)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            for (i in ids.indices) {
                val chosen = settings.smartCapsuleMusicProgressStyle == ids[i]
                val color = if (chosen) palette.primary else palette.onSurface
                Column(Modifier.weight(1f).clip(shape)
                    .background(color.copy(alpha=if(chosen) .12f else .045f))
                    .border(1.5.dp,if(chosen) color else Color.Transparent,shape)
                    .selectable(chosen,role=Role.RadioButton) { select(ids[i]) }.padding(6.dp),
                    horizontalAlignment=Alignment.CenterHorizontally) {
                    Canvas(Modifier.fillMaxWidth().height(38.dp)) {
                        val cx = size.width/2f
                        val cy = size.height/2f
                        val ring = ids[i] != Prefs.SMART_CAPSULE_PROGRESS_LINEAR
                        val waveRing = ids[i] == Prefs.SMART_CAPSULE_PROGRESS_WAVE_RING
                        val radius = 15.dp.toPx()
                        val stroke = 1.8.dp.toPx()
                        if (waveRing) {
                            fun wavePath(fraction: Float): Path = Path().apply {
                                val steps = (SmartCapsuleProgressShape.WAVE_SEGMENTS*fraction).toInt()
                                for (j in 0..steps) {
                                    val a = -Math.PI/2 + Math.PI*2*j/SmartCapsuleProgressShape.WAVE_SEGMENTS
                                    val r = SmartCapsuleProgressShape.waveRadius(radius,a)
                                    val x = cx+r*kotlin.math.cos(a).toFloat()
                                    val y = cy+r*kotlin.math.sin(a).toFloat()
                                    if(j==0) moveTo(x,y) else lineTo(x,y)
                                }
                                if(fraction == 1f) close()
                            }
                            drawPath(wavePath(1f),color.copy(alpha=.25f),style=Stroke(stroke,cap=StrokeCap.Round))
                            drawPath(wavePath(.625f),color,style=Stroke(stroke,cap=StrokeCap.Round))
                        } else if (ring) {
                            drawCircle(color.copy(alpha=.25f),radius,Offset(cx,cy),style=Stroke(stroke))
                            drawArc(color,-90f,225f,false,Offset(cx-radius,cy-radius),Size(radius*2,radius*2),
                                style=Stroke(stroke,cap=StrokeCap.Round))
                        }
                        val waveY = if (ring) cy else cy-3.dp.toPx()
                        val gap = if (ring) 3.dp.toPx() else 5.dp.toPx()
                        val heights = if (ring) listOf(5f,8f,13f,9f,6f) else listOf(8f,14f,21f,15f,10f)
                        heights.forEachIndexed { n, height ->
                            val x = cx+(n-2)*gap
                            val hh = height.dp.toPx()/2
                            drawLine(color,Offset(x,waveY-hh),Offset(x,waveY+hh),
                                if(ring) 1.9.dp.toPx() else 2.5.dp.toPx(),StrokeCap.Round)
                        }
                        if(!ring) {
                            val y = cy+12.dp.toPx()
                            drawLine(color.copy(alpha=.25f),Offset(cx-14.dp.toPx(),y),Offset(cx+14.dp.toPx(),y),stroke,StrokeCap.Round)
                            drawLine(color,Offset(cx-14.dp.toPx(),y),Offset(cx+3.5.dp.toPx(),y),stroke,StrokeCap.Round)
                        }
                    }
                    Text(stringResource(labels[i]),color=color,style=MiuixTheme.textStyles.footnote2)
                }
            }
        }
    }
}
