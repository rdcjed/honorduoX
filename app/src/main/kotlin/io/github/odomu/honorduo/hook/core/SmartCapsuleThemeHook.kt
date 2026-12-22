package io.github.odomu.honorduo.hook.core

import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.ui.render.SmartCapsuleThemeRenderer
import java.util.WeakHashMap

/** Theme the host's native drawing path and brush for this frame only. */
internal object SmartCapsuleThemeHook {
    private data class Key(val style: Int, val w: Int, val h: Int, val hole: Int, val density: Float)
    private class Entry(var key: Key? = null, var art: SmartCapsuleThemeRenderer.Artwork? = null) {
        val backup = Path()
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
    }
    private val views = WeakHashMap<View, Entry>()
    private var lastTheme = 0

    fun onConfigChanged() {
        val theme = ModuleConfig.appearance().smartCapsuleTheme
        if (lastTheme == theme) return
        lastTheme = theme
        for (view in views.keys.toList()) if (view.isAttachedToWindow) view.invalidate()
    }

    fun install(module: XposedModule, cl: ClassLoader): Int {
        val cls = Refl.cls("com.hihonor.systemui.dynamicserver.view.dynamiccapsule.HnDynamicCapsuleLayout", cl)
            ?: return 0
        val draw = Refl.method(cls, "dispatchDraw", Canvas::class.java) ?: return 0
        val boundaryPath = Refl.field(cls, "mBoundaryPath") ?: return 0
        val paintField = Refl.field(cls, "mBackgroundPaint") ?: return 0
        val boundaryEnabled = Refl.field(cls, "mIsBoundaryEnabled") ?: return 0
        val category = Refl.field(cls, "mCapsuleCategoryType") ?: return 0
        val holeHeight = Refl.field(cls, "mHoleHeight") ?: return 0
        val holeWidth = Refl.field(cls, "mDrawHoleWidth") ?: return 0
        val empty = Refl.field(cls, "mIsEmpty") ?: return 0
        val specialCharge = Refl.field(cls, "mIsChargeNewCapsule") ?: return 0
        return SystemUiHook.hook(module, draw, "honorduo-smart-capsule-theme") { chain ->
            val view = chain.thisObject as? View ?: return@hook chain.proceed()
            val entry = views.getOrPut(view) { Entry() }
            val style = ModuleConfig.appearance().smartCapsuleTheme
            if (style == 0 || style !in SmartCapsuleThemeRenderer.ids || view.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
                !SmartCapsuleSizeHook.supportsCategory((Refl.get(category,view) as? Enum<*>)?.name) ||
                Refl.getBool(empty,view,true) || Refl.getBool(specialCharge,view,true)) return@hook chain.proceed()
            val w = view.width
            val h = view.height
            val density = view.resources.displayMetrics.density
            val hole = Refl.getInt(holeHeight,view,0)
            val cutoutWidth = Refl.getInt(holeWidth,view,0)
            if (w <= 0 || h <= 0 || hole <= 0 || cutoutWidth <= 0 ||
                w < cutoutWidth + 12*density || h < hole) return@hook chain.proceed()
            val canvas = chain.getArg(0) as? Canvas ?: return@hook chain.proceed()
            val path = Refl.get(boundaryPath,view) as? Path ?: return@hook chain.proceed()
            val paint = Refl.get(paintField,view) as? Paint ?: return@hook chain.proceed()
            val key = Key(style,w,h,hole,density)
            val art = runCatching {
                if (entry.key != key || entry.art == null) {
                    entry.art = SmartCapsuleThemeRenderer.Artwork(style,w.toFloat(),h.toFloat(),hole.toFloat(),density)
                    entry.key = key
                }
                entry.art
            }.getOrNull() ?: return@hook chain.proceed()
            val oldShader = paint.shader
            val oldBoundary = Refl.getBool(boundaryEnabled,view,false)
            entry.backup.set(path)
            val save = canvas.save()
            try {
                path.set(art.path)
                paint.shader = art.fill
                // Native draws the rounded boundary itself. Use our matching gradient edge
                // instead, while its children/touch handling and animations remain native.
                Refl.set(boundaryEnabled, view, false)
                val result = chain.proceed()
                art.drawBorder(canvas,entry.stroke,density*.85f)
                result
            } finally {
                Refl.set(boundaryEnabled,view,oldBoundary)
                paint.shader = oldShader
                path.set(entry.backup)
                canvas.restoreToCount(save)
            }
        }
    }
}
