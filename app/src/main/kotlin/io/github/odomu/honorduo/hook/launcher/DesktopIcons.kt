package io.github.odomu.honorduo.hook.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.FolderGridSizing
import io.github.odomu.honorduo.model.LauncherGridSettings
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Size and corners are global. Only workspace shortcuts get label changes. */
internal object DesktopIcons {
    private val keys = listOf(Decor.DesktopIconSize, Decor.DesktopLabelSize,
        Decor.DesktopLabelWeight, Decor.DesktopHideLabel, Decor.DesktopLabelGap)
    private var style = DecorSettings.Default
    private var active = false
    private val attached = WeakHashMap<TextView, IconCorners?>()
    private var folderWorkspace: Class<*>? = null
    private var folder: Class<*>? = null
    private var hotseat: Class<*>? = null
    private var rounding = false
    private var stylingIcons = false
    private lateinit var workspace: Class<*>
    private lateinit var grid: Class<*>
    private lateinit var shortcut: Class<*>
    private lateinit var info: Method
    private lateinit var container: Method
    private lateinit var resize: Method
    private var bitmapClass: Class<*>? = null
    private var getBitmap: Method? = null
    private var getIcon: Method? = null

    fun install(module: XposedModule, loader: ClassLoader, initial: DecorSettings) {
        val pkg = LauncherGridSettings.PACKAGE
        val bubble = Refl.cls("$pkg.BubbleTextView", loader) ?: return
        workspace = Refl.cls("$pkg.Workspace", loader) ?: return
        folderWorkspace = Refl.cls("$pkg.FolderWorkspace", loader)
        folder = Refl.cls("$pkg.Folder", loader)
        hotseat = Refl.cls("$pkg.HotseatContentContainer", loader)
        grid = Refl.cls("$pkg.ShortcutAndWidgetContainer", loader) ?: return
        shortcut = Refl.cls("$pkg.ShortcutInfo", loader) ?: return
        info = Refl.method(bubble, "getInfo") ?: return
        getIcon = Refl.method(bubble, "getIcon")
        // getContainer is inherited by ShortcutInfo. Refl.method searches declared methods only.
        container = Refl.method(Refl.cls("$pkg.ItemInfo", loader), "getContainer") ?: return
        val int = Int::class.javaPrimitiveType!!
        resize = Refl.method(bubble, "setIconSizeAndRefresh", int) ?: return
        val layout = Refl.method(bubble, "onLayout", Boolean::class.javaPrimitiveType!!, int, int, int, int)
            ?.takeIf { it.declaringClass == bubble } ?: return
        val detach = Refl.method(bubble, "onDetachedFromWindow")?.takeIf { it.declaringClass == bubble } ?: return
        configure(initial)
        module.launcherHook(detach).setId("honorduox-desktop-release").intercept { chain ->
            val view = chain.thisObject as? TextView
            if (view != null) runCatching { attached.remove(view)?.restore(view) }
            chain.proceed()
        }
        module.launcherHook(layout).setId("honorduox-desktop-layout").intercept { chain ->
            val result = chain.proceed()
            val view = chain.thisObject as? TextView
            if (view != null && view.isAttachedToWindow) reconcile(view)
            result
        }
        // The launcher translates the canvas before drawing the compound icon.
        // Clip there, without touching the label, badge or the view's hit area.
        val fast = Refl.cls("$pkg.FastBitmapDrawable", loader)
        val paint = Refl.method(fast, "draw", Canvas::class.java)?.takeIf { it.declaringClass == fast }
        if (paint != null) {
            module.launcherHook(paint).setId("honorduox-desktop-bitmap").intercept { chain ->
                if (!stylingIcons) return@intercept chain.proceed()
                val icon = chain.thisObject as? Drawable ?: return@intercept chain.proceed()
                if (FolderIconPreview.drawing === icon) return@intercept chain.proceed()
                val owner = icon.callback as? TextView ?: return@intercept chain.proceed()
                val state = attached[owner] ?: return@intercept chain.proceed()
                if (!state.owns(icon)) return@intercept chain.proceed()
                state.draw(chain.getArg(0) as Canvas) { chain.proceed() }
            }
            bitmapClass = fast
            getBitmap = Refl.method(fast, "getBitmap")
        }
        runCatching { FolderIconPreview.install(module, loader) }
        runCatching { installFolderAnimation(module, loader) }
        runCatching { AppIconAnimation.install(module, loader) }
        val draw = Refl.method(bubble, "onDraw", Canvas::class.java)?.takeIf { it.declaringClass == bubble } ?: return
        module.launcherHook(draw).setId("honorduox-desktop-corners").intercept { chain ->
            if (!rounding) return@intercept chain.proceed()
            val view = chain.thisObject as? TextView ?: return@intercept chain.proceed()
            val state = attached[view] ?: return@intercept chain.proceed()
            if (state.localClip) return@intercept chain.proceed()
            state.draw(chain.getArg(0) as Canvas) { chain.proceed() }
        }
    }

    // Honor animates temporary images, including cached bitmaps that never go
    // through FastBitmapDrawable.draw. Prepare their local mask before frame one.
    private fun installFolderAnimation(module: XposedModule, loader: ClassLoader) {
        val type = Refl.cls("${LauncherGridSettings.PACKAGE}.cardstyle.cardfolder.anim.CardFolderImage", loader) ?: return
        val setup = Refl.method(type, "setupOpenFolderIconRectF", RectF::class.java) ?: return
        val draw = Refl.method(type, "onDraw", Canvas::class.java) ?: return
        val source = Refl.method(type, "getBubbleTextView") ?: return
        val sourceIcon = getIcon ?: return
        val clip = Refl.method(type.superclass, "setClipPath", Path::class.java) ?: return
        val masks = WeakHashMap<View, IconCorners>()
        module.launcherHook(draw).setId("honorduox-folder-animation-draw").intercept { chain ->
            if (!stylingIcons) return@intercept chain.proceed()
            val image = chain.thisObject as? View ?: return@intercept chain.proceed()
            val mask = masks[image] ?: return@intercept chain.proceed()
            mask.draw(chain.getArg(0) as Canvas) { chain.proceed() }
        }
        module.launcherHook(setup).setId("honorduox-folder-animation-setup").intercept { chain ->
            val result = chain.proceed()
            val image = chain.thisObject as? View ?: return@intercept result
            masks.remove(image)
            if (!stylingIcons) return@intercept result
            val bounds = chain.getArg(0) as? RectF ?: return@intercept result
            val view = Refl.invoke(source, image) as? TextView ?: return@intercept result
            if (!shortcut.isInstance(Refl.invoke(info, view))) return@intercept result
            val icon = Refl.invoke(sourceIcon, view) as? Drawable ?: return@intercept result
            val scale = attached[view]?.factor ?: style[Decor.DesktopIconSize] / 100f
            val mask = animationMask(icon, bounds, style.iconRadiusPercent, scale) ?: return@intercept result
            masks[image] = mask
            // Keep the native edge light and blur aligned with the icon.
            mask.corners?.let { Refl.invoke(clip, image, it) }
            result
        }
    }

    internal fun animationMask(icon: Drawable, bounds: RectF, percent: Int, scale: Float = 1f): IconCorners? {
        val size = bounds.width().toInt()
        if ((percent < 0 && scale == 1f) || size <= 0 || size != bounds.height().toInt()) return null
        return IconCorners().apply {
            updateCorners(null, icon, percent, local = true, animationSize = size, scale = scale)
        }
    }

    fun configure(settings: DecorSettings) {
        val next = settings.desktopIconStyle
        val radius = next.iconRadiusPercent
        if (style.iconRadiusPercent == radius && keys.all { style[it] == next[it] }) return
        style = next
        rounding = radius >= 0
        stylingIcons = rounding || next[Decor.DesktopIconSize] != 100
        FolderIconPreview.configure(radius, next[Decor.DesktopIconSize])
        active = rounding || keys.any { next[it] != it.default }
        attached.keys.toList().forEach { reconcile(it) }
    }

    private fun inFolderOrDock(view: TextView): Boolean {
        var parent = view.parent
        while (parent is View) {
            if (hotseat?.isInstance(parent) == true || folderWorkspace?.isInstance(parent) == true ||
                folder?.isInstance(parent) == true) return true
            if (workspace.isInstance(parent)) break
            parent = parent.parent
        }
        return false
    }

    private fun reconcile(view: TextView) {
        var previous = attached[view]
        if (inFolderOrDock(view)) {
            if (previous is State) {
                previous.restore(view)
                previous = null
                attached[view] = null
            }
            val radius = style.iconRadiusPercent
            val drawable = if (stylingIcons && shortcut.isInstance(Refl.invoke(info, view)))
                view.compoundDrawables[1] else null
            if (drawable == null || drawable.bounds.isEmpty || drawable.bounds.width() != drawable.bounds.height()) {
                previous?.restore(view)
                if (previous != null || !attached.containsKey(view)) attached[view] = null
                return
            }
            val mask = previous as? CellIcon ?: CellIcon().also { attached[view] = it }
            runCatching { mask.apply(view, drawable, radius, style[Decor.DesktopIconSize]) }.onFailure {
                attached.remove(view)
                runCatching { mask.restore(view) }
            }
            return
        }
        if (previous != null && previous !is State) {
            previous.restore(view)
            attached.remove(view)
            previous = null
        }
        // isInWorkspace() on Honor includes the hotseat. Check the actual
        // workspace parent as well as the item, including during drag/reuse.
        val parent = view.parent
        if (!grid.isInstance(parent) || !workspace.isInstance(parent?.parent?.parent)) {
            if (previous != null) runCatching { previous.restore(view) }
            attached.remove(view)
            return
        }
        if (!active) {
            if (previous != null) runCatching { previous.restore(view) }
            if (previous != null || !attached.containsKey(view)) attached[view] = null
            return
        }
        val item = Refl.invoke(info, view)
        if (!shortcut.isInstance(item) || (Refl.invoke(container, item) as? Number)?.toLong() != -100L) {
            if (previous != null) runCatching { previous.restore(view) }
            attached.remove(view)
            return
        }
        val state = previous ?: State { node, size -> resize.invoke(node, size) }.also { attached[view] = it }
        runCatching { state.apply(view, style) }.onFailure {
            attached.remove(view)
            runCatching { state.restore(view) }
        }
    }

    // Keep native cell dimensions for Dock hit testing and folder transitions.
    // Only fall back to a native resize for drawables with no local draw hook.
    internal class CellIcon : IconCorners() {
        private var fallback: FolderGridSizing.BoundIcon? = null

        fun apply(view: TextView, icon: Drawable, radius: Int, percent: Int) {
            if (isTransitionPlaceholder(view, icon)) return
            val side = icon.bounds.width()
            val local = bitmapClass?.isInstance(icon) == true && icon.callback === view
            val hasText = view.textSize > 0f && !view.text.isNullOrEmpty()
            val bottom = if (hasText) view.compoundDrawablePadding else view.height - view.paddingTop - side
            val room = minOf(view.paddingTop, bottom).coerceAtLeast(0)
            val limit = minOf(view.width, side + 2 * room)
            if (local) {
                fallback = null
                val factor = cellScale(side, limit, percent)
                updateCorners(view, icon, radius, local = true, scale = factor)
            } else {
                if (percent != 100 || fallback != null) {
                    val original = fallback ?: FolderGridSizing.BoundIcon().also { fallback = it }
                    val size = original.resolve(side, percent, minOf(view.width, side + bottom))
                    if (size != side) resize.invoke(view, size)
                }
                updateCorners(view, view.compoundDrawables[1] ?: icon, radius, local = false)
            }
        }

        override fun restore(view: TextView) {
            super.restore(view)
            val original = fallback ?: return
            val bound = view.compoundDrawables[1]?.bounds?.width() ?: return
            val size = original.resolve(bound, 100, bound)
            if (size != bound) resize.invoke(view, size)
        }
    }

    internal fun cellScale(side: Int, limit: Int, percent: Int): Float =
        if (side <= 0) 1f else minOf(percent / 100f, maxOf(side, limit).toFloat() / side)

    internal val currentRadius get() = style.iconRadiusPercent

    internal fun animationState(view: TextView): IconCorners? = if (stylingIcons) attached[view] else null
    // LauncherAnimUtils.hideIcon temporarily binds a blank BitmapDrawable.
    // Resizing it would rebind mIcon before the moving copy has landed.
    private fun isTransitionPlaceholder(view: TextView, displayed: Drawable): Boolean {
        if (displayed !is BitmapDrawable) return false
        val original = Refl.invoke(getIcon, view) as? Drawable ?: return false
        return displayed !== original
    }

    internal fun iconBitmap(view: TextView): Bitmap? {
        val icon = Refl.invoke(getIcon, view) as? Drawable ?: return null
        return if (icon is BitmapDrawable) icon.bitmap else Refl.invoke(getBitmap, icon) as? Bitmap
    }

    // No View, Drawable or Context is retained by the weak map's values.
    internal class State(private val setSize: (TextView, Int) -> Unit) : IconCorners() {
        private var originalIcon = 0
        private var appliedIcon = 0
        val sizeRatio: Float get() = if (originalIcon > 0 && appliedIcon > 0) appliedIcon.toFloat() / originalIcon else 1f

        fun alignPlaceholder(view: TextView) {
            if (sizeRatio == 1f) return
            val drawables = view.compoundDrawables
            val blank = drawables[1] as? BitmapDrawable ?: return
            if (blank.bounds.width() == appliedIcon || !isTransitionPlaceholder(view, blank)) return
            blank.setBounds(0, 0, appliedIcon, appliedIcon)
            view.setCompoundDrawables(drawables[0], blank, drawables[2], drawables[3])
        }

        private var originalText = 0f
        private var appliedText = -1f
        private var originalGap = 0
        private var appliedGap = Int.MIN_VALUE
        private var originalFace: Typeface? = null
        private var appliedFace: Typeface? = null
        private var weight = 0
        private var autoSizes: IntArray? = null
        private fun updateLabel(view: TextView, d: DecorSettings) {
            val scale = d[Decor.DesktopLabelSize]
            val hidden = d.on(Decor.DesktopHideLabel)
            val requested = if (hidden) 0 else d[Decor.DesktopLabelWeight]
            if (view.typeface !== appliedFace || appliedFace == null) {
                originalFace = view.typeface
                weight = 0
            }
            if (weight != requested) {
                appliedFace = if (requested == 0) originalFace
                    else Typeface.create(originalFace, requested, originalFace?.isItalic == true)
                view.typeface = appliedFace
                weight = requested
            }
            if (view.textSize != appliedText) originalText = view.textSize
            if ((hidden || scale != 100) && view.autoSizeTextType != TextView.AUTO_SIZE_TEXT_TYPE_NONE) {
                autoSizes = view.autoSizeTextAvailableSizes
                view.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
            }
            val target = when {
                hidden -> 0f
                scale == 100 -> originalText
                else -> originalText * scale / 100f
            }
            if (view.textSize != target) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, target)
            if (!hidden && scale == 100) {
                autoSizes?.takeIf { it.isNotEmpty() }?.let {
                    view.setAutoSizeTextTypeUniformWithPresetSizes(it, TypedValue.COMPLEX_UNIT_PX)
                }
                autoSizes = null
            }
            appliedText = view.textSize
        }

        fun apply(view: TextView, d: DecorSettings) {
            val drawable = view.compoundDrawables[1] ?: return
            if (isTransitionPlaceholder(view, drawable)) return
            val bound = drawable.bounds.width()
            if (bound <= 0 || bound != drawable.bounds.height() || view.width <= 0 || view.height <= 0) return
            if (bound != appliedIcon) originalIcon = bound
            if (view.compoundDrawablePadding != appliedGap) originalGap = view.compoundDrawablePadding
            updateLabel(view, d)
            val density = view.resources.displayMetrics.density
            val showText = view.textSize > 0f && !view.text.isNullOrEmpty()
            val lines = view.lineCount.coerceIn(1, 2)
            val textHeight = if (showText) ceil(view.paint.fontSpacing * lines).toInt() else 0
            val available = view.height - view.paddingTop - view.paddingBottom - textHeight
            val width = view.width - view.paddingLeft - view.paddingRight
            val desired = (originalIcon * d[Decor.DesktopIconSize] / 100f).roundToInt()
            val gap = if (!showText) 0 else (originalGap + (d[Decor.DesktopLabelGap] * density).roundToInt())
                .coerceIn(0, maxOf(0, originalGap, available - minOf(originalIcon, desired)))
            val size = desired.coerceIn(1, maxOf(originalIcon, minOf(width, available - gap)))
            if (size != bound) setSize(view, size)
            appliedIcon = size
            appliedGap = if (d[Decor.DesktopLabelGap] == 0 && !d.on(Decor.DesktopHideLabel)) originalGap else gap
            if (view.compoundDrawablePadding != appliedGap) view.compoundDrawablePadding = appliedGap
            val current = if (size == bound) drawable else view.compoundDrawables[1] ?: return
            updateCorners(view, current, d.iconRadiusPercent)
        }

        override fun restore(view: TextView) {
            updateLabel(view, DecorSettings.Default)
            if (appliedGap != originalGap && view.compoundDrawablePadding == appliedGap)
                view.compoundDrawablePadding = originalGap
            if (originalIcon > 0 && appliedIcon != originalIcon && view.compoundDrawables[1]?.bounds?.width() == appliedIcon)
                setSize(view, originalIcon)
            super.restore(view)
        }
    }

    internal open class IconCorners {
        var corners: Path? = null
            private set
        private var ownerIcon: WeakReference<Drawable>? = null
        var localClip = false
            private set
        private var inset = 0f
        private var backing: CornerFill? = null
        private var clipLeft = 0f
        private var clipTop = 0f
        private var clipSize = 0
        private var clipRadius = 0f
        var factor = 1f
            private set
        private var pivotX = 0f
        private var pivotY = 0f

        fun owns(icon: Drawable) = localClip && ownerIcon?.get() === icon

        private fun drawBacking(canvas: Canvas) {
            backing?.draw(canvas)
        }

        inline fun <T> draw(canvas: Canvas, paint: () -> T): T {
            val path = corners
            if (path == null && factor == 1f) return paint()
            val save = canvas.save()
            try {
                if (factor != 1f) canvas.scale(factor, factor, pivotX, pivotY)
                if (path != null) {
                    canvas.clipPath(path)
                    drawBacking(canvas)
                }
                return paint()
            } finally {
                canvas.restoreToCount(save)
            }
        }

        // Some themes bake transparent margins into the bitmap. Read only
        // matching borders, once per icon, never on the frame drawing path.
        private fun margin(bitmap: Bitmap?): Float {
            if (bitmap == null || bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE ||
                bitmap.width != bitmap.height) return 0f
            val n = bitmap.width
            val mid = n / 2
            for (i in 0 until n / 4) {
                val end = n - i - 1
                if ((bitmap.getPixel(i, mid) or bitmap.getPixel(end, mid) or
                        bitmap.getPixel(mid, i) or bitmap.getPixel(mid, end)) ushr 24 >= 128)
                    return i.toFloat() / n
            }
            return 0f
        }

        // Honor supplies a flattened themed bitmap. A wider clip alone cannot
        // restore transparent corners. Fill only outside the central diamond,
        // behind the original pixels, without modifying the launcher's cache.
        private class CornerFill(private val colors: IntArray) {
            private val paint = Paint()
            private val patches = Array(4) { Path() }
            private var visible = false

            fun layout(left: Float, top: Float, edge: Float, radius: Float) {
                val half = edge / 2
                visible = radius < half
                if (!visible) return
                patches.forEachIndexed { index, path ->
                    val x = if (index % 2 == 0) left else left + edge
                    val y = if (index < 2) top else top + edge
                    path.rewind()
                    path.moveTo(x, y)
                    path.lineTo(left + half, y)
                    path.lineTo(x, top + half)
                    path.close()
                }
            }

            fun draw(canvas: Canvas) {
                if (!visible) return
                patches.forEachIndexed { index, path ->
                    paint.color = colors[index]
                    canvas.drawPath(path, paint)
                }
            }
        }

        private fun cornerFill(bitmap: Bitmap, padding: Int): CornerFill? {
            val end = bitmap.width - 1 - padding
            val edge = end - padding + 1
            if (edge < 8) return null
            val colors = IntArray(4)
            for (i in colors.indices) {
                // Sample the first opaque pixel just inside each rounded edge.
                // Leave irregular/transparent artwork alone if an edge is missing.
                for (step in 0..edge / 5) {
                    val x = if (i % 2 == 0) padding + step else end - step
                    val y = if (i < 2) padding + step else end - step
                    val color = bitmap.getPixel(x, y)
                    if (color ushr 24 >= 244) {
                        colors[i] = color or 0xff000000.toInt()
                        break
                    }
                }
                if (colors[i] == 0) return null
            }
            return CornerFill(colors)
        }

        internal fun updateCorners(view: TextView?, icon: Drawable, percent: Int,
                                   local: Boolean = bitmapClass?.isInstance(icon) == true && view != null && icon.callback === view,
                                   animationSize: Int = 0, scale: Float = 1f) {
            val x = if (animationSize > 0) animationSize / 2f else icon.bounds.exactCenterX()
            val y = if (animationSize > 0) animationSize / 2f else icon.bounds.exactCenterY()
            val scaled = scale != factor || (scale != 1f && (pivotX != x || pivotY != y))
            factor = scale
            pivotX = x
            pivotY = y
            if (percent < 0) {
                if (corners != null || scaled) view?.invalidate()
                corners = null
                localClip = local && scale != 1f
                if (!localClip) ownerIcon = null
                else if (ownerIcon?.get() !== icon) ownerIcon = WeakReference(icon)
                backing = null
                return
            }
            if (!local) requireNotNull(view)
            val changed = corners == null || ownerIcon?.get() !== icon || localClip != local
            if (changed) {
                ownerIcon = WeakReference(icon)
                localClip = local
                val bitmap = if (icon is BitmapDrawable) icon.bitmap else Refl.invoke(getBitmap, icon) as? Bitmap
                inset = runCatching { margin(bitmap) }.getOrDefault(0f)
                backing = if (bitmap == null || bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE ||
                    bitmap.width != bitmap.height) null else runCatching {
                    cornerFill(bitmap, (inset * bitmap.width).roundToInt())
                }.getOrNull()
            }
            // The animation view applies its own transform to the shared icon.
            val size = if (animationSize > 0) animationSize else icon.bounds.width()
            val padding = inset * size
            val left = padding + if (animationSize > 0) 0 else if (local || view == null) icon.bounds.left else
                view.paddingLeft + (view.width - view.paddingLeft - view.paddingRight - size) / 2
            val top = padding + if (animationSize > 0) 0 else if (local || view == null) icon.bounds.top else view.paddingTop
            val edge = size - 2 * padding
            val r = edge * percent.coerceAtMost(100) / 200f
            if (!changed && left == clipLeft && top == clipTop && size == clipSize && clipRadius == r) {
                if (scaled) view?.invalidate()
                return
            }
            clipLeft = left
            clipTop = top
            clipSize = size
            clipRadius = r
            backing?.layout(left, top, edge, r)
            val path = corners ?: Path().also { corners = it }
            path.rewind()
            path.addRoundRect(left, top, left + edge, top + edge, r, r, Path.Direction.CW)
            if (!local && view != null) {
                // Other drawable types are rendered by the TextView itself.
                path.addRect(0f, top + edge, view.width.toFloat(), view.height.toFloat(), Path.Direction.CW)
            }
            view?.invalidate()
        }

        open fun restore(view: TextView) {
            if (corners != null || factor != 1f) view.invalidate()
            factor = 1f
            corners = null
            ownerIcon = null
            backing = null
            localClip = false
        }
    }
}
