package io.github.odomu.honorduo.hook.launcher

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.LauncherGridSettings
import java.lang.reflect.Field
import java.util.WeakHashMap

/** Closed folders paint shortcuts directly, without calling BubbleTextView.onDraw. */
internal object FolderIconPreview {
    private val previews = WeakHashMap<View, Unit>()
    private val masks = WeakHashMap<Drawable, PreviewDrawable>()
    private var stackedPreview: Field? = null
    private var radius = -1
    private var size = 100
    var drawing: Drawable? = null
        private set

    fun configure(next: Int, percent: Int) {
        if (radius == next && size == percent) return
        radius = next
        size = percent
        if (next < 0 && size == 100) masks.clear()
        previews.keys.forEach { refreshPreview(it, stackedPreview) }
    }

    // CardFolderIcon caches the entire overflow stack. dispatchDraw rebuilds
    // it on demand when null, including when a detached page becomes visible.
    internal fun refreshPreview(owner: View, cache: Field?) {
        if (cache != null && cache.declaringClass.isInstance(owner)) {
            // The bitmap belongs to the launcher. Never recycle or edit it.
            runCatching { cache.set(owner, null) }
        }
        if (owner.isAttachedToWindow) owner.invalidate()
    }

    fun install(module: XposedModule, loader: ClassLoader) {
        val type = Refl.cls("${LauncherGridSettings.PACKAGE}.FolderIcon", loader) ?: return
        val draw = Refl.methodNamed(type, "drawPreviewItem", 5)
            ?.takeIf { it.declaringClass == type && it.parameterTypes[0] == Canvas::class.java } ?: return
        val field = Refl.field(draw.parameterTypes[1], "drawable")
            ?.takeIf { it.type == Drawable::class.java } ?: return
        val width = Refl.field(type, "mPreViewItemWidth")
        val gap = Refl.field(type, "sIconGapInPreview")
        val calculator = Refl.field(type, "mCalculator")
        val cardGap = Refl.method(calculator?.type, "calculatePreviewGap")
        val card = Refl.cls("${LauncherGridSettings.PACKAGE}.cardstyle.cardfolder.CardFolderIcon", loader)
        stackedPreview = Refl.field(card, "mPreviewDrawable")?.takeIf {
            it.declaringClass == card && it.type == BitmapDrawable::class.java &&
                !java.lang.reflect.Modifier.isStatic(it.modifiers)
        }
        module.launcherHook(draw).setId("honorduox-folder-preview-corners").intercept { chain ->
            val owner = chain.thisObject as? View ?: return@intercept chain.proceed()
            if (!previews.containsKey(owner)) previews[owner] = Unit
            if ((radius < 0 && size == 100) || drawing != null) return@intercept chain.proceed()
            val params = chain.getArg(1) ?: return@intercept chain.proceed()
            val icon = field.get(params) as? Drawable ?: return@intercept chain.proceed()
            val mask = masks.getOrPut(icon) { PreviewDrawable() }
            val scale = if (size <= 100) size / 100f else runCatching {
                val side = width?.getInt(owner) ?: return@runCatching 1f
                val space = if (card?.isInstance(owner) == true) {
                    (Refl.invoke(cardGap, calculator?.get(owner)) as? Number)?.toInt()
                } else gap?.getInt(null)
                // Leave at least one pixel between adjacent preview items.
                DesktopIcons.cellScale(side, side + (space ?: 0) - 1, size)
            }.getOrDefault(1f)
            // Only substitute the transient drawing parameter. The launcher's
            // own translation, scaling, RTL and paging animation still apply.
            field.set(params, mask)
            try {
                mask.withIcon(icon, radius, scale) { chain.proceed() }
            } finally {
                field.set(params, icon)
            }
        }
    }

    internal class PreviewDrawable : Drawable() {
        private val corners = DesktopIcons.IconCorners()
        private val original = Rect()
        private var radiusPercent = 0
        private var factor = 1f
        private var pendingAlpha = 255
        private var pendingFilter: ColorFilter? = null

        inline fun <T> withIcon(icon: Drawable, radius: Int, scale: Float = 1f, paint: () -> T): T {
            begin(icon, radius, scale)
            try {
                return paint()
            } finally {
                end()
            }
        }

        fun begin(icon: Drawable, radius: Int, scale: Float) {
            drawing = icon
            radiusPercent = radius
            factor = scale
        }

        fun end() {
            drawing = null
        }

        override fun draw(canvas: Canvas) {
            val icon = drawing ?: return
            icon.copyBounds(original)
            // The launcher dims and fades preview items through this drawable.
            // Apply its alpha and filter only for this draw, then restore the
            // launcher's own icon state so other surfaces are unaffected.
            val iconAlpha = icon.alpha
            val iconFilter = icon.colorFilter
            val alpha = if (pendingAlpha == 255) iconAlpha
                else (iconAlpha * pendingAlpha + 127) / 255
            val applyAlpha = alpha != iconAlpha
            val applyFilter = pendingFilter != null
            try {
                if (applyAlpha) icon.alpha = alpha
                if (applyFilter) icon.colorFilter = pendingFilter
                icon.bounds = bounds
                if (bounds.isEmpty || bounds.width() != bounds.height()) {
                    icon.draw(canvas)
                    return
                }
                corners.updateCorners(null, icon, radiusPercent, local = true, scale = factor)
                corners.draw(canvas) { icon.draw(canvas) }
            } finally {
                icon.bounds = original
                if (applyAlpha) icon.alpha = iconAlpha
                if (applyFilter) icon.colorFilter = iconFilter
            }
        }

        override fun setFilterBitmap(filter: Boolean) { drawing?.setFilterBitmap(filter) }
        override fun setAlpha(alpha: Int) { pendingAlpha = alpha.coerceIn(0, 255) }
        override fun setColorFilter(colorFilter: ColorFilter?) { pendingFilter = colorFilter }
        @Deprecated("Deprecated in Android")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
