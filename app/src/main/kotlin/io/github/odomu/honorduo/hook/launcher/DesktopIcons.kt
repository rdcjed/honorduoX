package io.github.odomu.honorduo.hook.launcher

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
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
        val draw = Refl.method(bubble, "onDraw", Canvas::class.java)?.takeIf { it.declaringClass == bubble } ?: return
        module.launcherHook(draw).setId("honorduox-desktop-corners").intercept { chain ->
            if (style[Decor.DesktopIconRadius] == 0) return@intercept chain.proceed()
            val view = chain.thisObject as? TextView ?: return@intercept chain.proceed()
            val corners = attached[view]?.corners ?: return@intercept chain.proceed()
            val canvas = chain.getArg(0) as Canvas
            val save = canvas.save()
            try {
                canvas.clipOutPath(corners)
                chain.proceed()
            } finally {
                canvas.restoreToCount(save)
            }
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
            updateCorners(view, size, d[Decor.DesktopIconRadius] * density)
        }

        // Cut only the four corners of the compound drawable. The label and
        // the launcher badge (drawn separately after onDraw) keep native bounds.
        private fun updateCorners(view: TextView, size: Int, radius: Float) {
            if (radius <= 0f) {
                if (corners != null) view.invalidate()
                corners = null
                return
            }
            val left = view.paddingLeft + (view.width - view.paddingLeft - view.paddingRight - size) / 2f
            val top = view.paddingTop.toFloat()
            val r = minOf(radius, size / 2f)
            if (corners != null && left == clipLeft && top == clipTop && size == clipSize && clipRadius == r) return
            clipLeft = left
            clipTop = top
            clipSize = size
            clipRadius = r
            val path = corners ?: Path().also { corners = it }
            path.rewind()
            path.fillType = Path.FillType.EVEN_ODD
            path.addRect(left, top, left + size, top + size, Path.Direction.CW)
            path.addRoundRect(left, top, left + size, top + size, r, r, Path.Direction.CW)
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
        }
    }
}
