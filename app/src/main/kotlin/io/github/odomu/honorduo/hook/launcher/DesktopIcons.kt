package io.github.odomu.honorduo.hook.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.widget.TextView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Only the launcher's own desktop shortcuts. Never change database rows or cell hit targets. */
internal object DesktopIcons {
    private val keys = listOf(Decor.DesktopIconSize, Decor.DesktopIconRadius, Decor.DesktopLabelSize,
        Decor.DesktopLabelWeight, Decor.DesktopHideLabel, Decor.DesktopLabelGap)
    private var style = DecorSettings.Default
    private var active = false
    private val attached = WeakHashMap<TextView, State?>()
    private lateinit var workspace: Class<*>
    private lateinit var grid: Class<*>
    private lateinit var shortcut: Class<*>
    private lateinit var info: Method
    private lateinit var container: Method
    private lateinit var resize: Method
    private var bitmapClass: Class<*>? = null
    private var getBitmap: Method? = null

    fun install(module: XposedModule, loader: ClassLoader, initial: DecorSettings) {
        val pkg = LauncherGridSettings.PACKAGE
        val bubble = Refl.cls("$pkg.BubbleTextView", loader) ?: return
        workspace = Refl.cls("$pkg.Workspace", loader) ?: return
        grid = Refl.cls("$pkg.ShortcutAndWidgetContainer", loader) ?: return
        shortcut = Refl.cls("$pkg.ShortcutInfo", loader) ?: return
        info = Refl.method(bubble, "getInfo") ?: return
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
                if (style[Decor.DesktopIconRadius] < 0) return@intercept chain.proceed()
                val icon = chain.thisObject as? Drawable ?: return@intercept chain.proceed()
                val owner = icon.callback as? TextView ?: return@intercept chain.proceed()
                val state = attached[owner] ?: return@intercept chain.proceed()
                if (!state.owns(icon)) return@intercept chain.proceed()
                state.draw(chain.getArg(0) as Canvas) { chain.proceed() }
            }
            bitmapClass = fast
            getBitmap = Refl.method(fast, "getBitmap")
        }
        val draw = Refl.method(bubble, "onDraw", Canvas::class.java)?.takeIf { it.declaringClass == bubble } ?: return
        module.launcherHook(draw).setId("honorduox-desktop-corners").intercept { chain ->
            if (style[Decor.DesktopIconRadius] < 0) return@intercept chain.proceed()
            val view = chain.thisObject as? TextView ?: return@intercept chain.proceed()
            val state = attached[view] ?: return@intercept chain.proceed()
            if (state.localClip) return@intercept chain.proceed()
            state.draw(chain.getArg(0) as Canvas) { chain.proceed() }
        }
    }

    fun configure(next: DecorSettings) {
        if (keys.all { style[it] == next[it] }) return
        style = next
        active = keys.any { next[it] != it.default }
        attached.keys.toList().forEach { reconcile(it) }
    }

    private fun reconcile(view: TextView) {
        val previous = attached[view]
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

    // No View, Drawable or Context is retained by the weak map's values.
    internal class State(private val setSize: (TextView, Int) -> Unit) {
        private var originalIcon = 0
        private var appliedIcon = 0
        private var originalText = 0f
        private var appliedText = -1f
        private var originalGap = 0
        private var appliedGap = Int.MIN_VALUE
        private var originalFace: Typeface? = null
        private var appliedFace: Typeface? = null
        private var weight = 0
        private var autoSizes: IntArray? = null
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
            updateCorners(view, current, d[Decor.DesktopIconRadius] * density)
        }

        fun owns(icon: Drawable) = localClip && ownerIcon?.get() === icon

        private fun drawBacking(canvas: Canvas) {
            backing?.draw(canvas)
        }

        inline fun <T> draw(canvas: Canvas, paint: () -> T): T {
            val path = corners ?: return paint()
            val save = canvas.save()
            try {
                canvas.clipPath(path)
                drawBacking(canvas)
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

        internal fun updateCorners(view: TextView, icon: Drawable, radius: Float,
                                   local: Boolean = bitmapClass?.isInstance(icon) == true && icon.callback === view) {
            if (radius < 0f) {
                if (corners != null) view.invalidate()
                corners = null
                ownerIcon = null
                backing = null
                localClip = false
                return
            }
            val changed = ownerIcon?.get() !== icon || localClip != local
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
            val size = icon.bounds.width()
            val padding = inset * size
            val left = padding + if (local) icon.bounds.left else
                view.paddingLeft + (view.width - view.paddingLeft - view.paddingRight - size) / 2
            val top = padding + if (local) icon.bounds.top else view.paddingTop
            val edge = size - 2 * padding
            val r = minOf(radius, edge / 2f)
            if (!changed && corners != null && left == clipLeft && top == clipTop && size == clipSize && clipRadius == r) return
            clipLeft = left
            clipTop = top
            clipSize = size
            clipRadius = r
            backing?.layout(left, top, edge, r)
            val path = corners ?: Path().also { corners = it }
            path.rewind()
            path.addRoundRect(left, top, left + edge, top + edge, r, r, Path.Direction.CW)
            if (!local) {
                // Other drawable types are rendered by the TextView itself.
                path.addRect(0f, top + edge, view.width.toFloat(), view.height.toFloat(), Path.Direction.CW)
            }
            view.invalidate()
        }

        fun restore(view: TextView) {
            updateLabel(view, DecorSettings.Default)
            if (appliedGap != originalGap && view.compoundDrawablePadding == appliedGap)
                view.compoundDrawablePadding = originalGap
            if (originalIcon > 0 && appliedIcon != originalIcon && view.compoundDrawables[1]?.bounds?.width() == appliedIcon)
                setSize(view, originalIcon)
            if (corners != null) view.invalidate()
            corners = null
            ownerIcon = null
            backing = null
            localClip = false
        }
    }
}
