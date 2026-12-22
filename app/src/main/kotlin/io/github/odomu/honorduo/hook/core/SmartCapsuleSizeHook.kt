package io.github.odomu.honorduo.hook.core

import android.graphics.Rect
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import java.util.WeakHashMap
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.model.ModuleConfig
import kotlin.math.roundToInt

/** Adjust only the native compact capsule geometry, never its animated view transform. */
internal object SmartCapsuleSizeHook {
    private const val LAYOUT = "com.hihonor.systemui.dynamicserver.view.dynamiccapsule.HnDynamicCapsuleLayout"
    private const val SET_LAYOUT = "com.hihonor.systemui.dynamicserver.view.dynamiccapsule.HnDynamicCapsuleSetLayout"
    private const val UTILS = "com.hihonor.systemui.dynamicserver.utils.DynamicUtils"

    private val sets = WeakHashMap<View, Unit>()
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var lastWidth = 0
    private var lastHeight = 0
    private var refresh: ((View) -> Unit)? = null
    private var eligible: ((View) -> Boolean)? = null
    private val nativeHeightRead = ThreadLocal<Boolean>()
    private data class Anchor(val margin: Int, var applied: Int, var ownerHeight: Int)
    private val anchors = WeakHashMap<View, Anchor>()
    private data class ClipFlags(val children: Boolean, val padding: Boolean)
    private val clips = WeakHashMap<ViewGroup, ClipFlags>()
    @Volatile private var reserveDp = 0
    fun extraStatusBarHeightDp(): Int = reserveDp
    private val refreshTask = Runnable {
        val all = sets.keys.toList()
        val active = all.any { it.isAttachedToWindow && it.isShown && eligible?.invoke(it) == true }
        val desired = if (active) (ModuleConfig.appearance().smartCapsuleHeightOffset.coerceAtLeast(0) + 1) / 2 else 0
        if (reserveDp != desired) {
            reserveDp = desired
            StatusBarHeightHook.onConfigChanged(ModuleConfig.appearance())
        }
        if (desired == 0) restoreClipping()
        for (set in all) if (set.isAttachedToWindow && set.isShown) {
            if (desired > 0 && eligible?.invoke(set) == true) allowCapsuleOverflow(set)
            runCatching { refresh?.invoke(set) }
        }
    }

    fun onConfigChanged() {
        val a = ModuleConfig.appearance()
        if (lastWidth == a.smartCapsuleWidthOffset && lastHeight == a.smartCapsuleHeightOffset) return
        lastWidth = a.smartCapsuleWidthOffset
        lastHeight = a.smartCapsuleHeightOffset
        handler.removeCallbacks(refreshTask)
        handler.postDelayed(refreshTask, 120L)
    }

    internal fun supportsCategory(category: String?): Boolean =
        category == "NORMAL_CAPSULE" || category == "BIG_CAPSULE"

    fun install(module: XposedModule, cl: ClassLoader): Int {
        val layout = Refl.cls(LAYOUT, cl) ?: return 0
        val utils = Refl.cls(UTILS, cl) ?: return 0
        val cutoutField = Refl.field(Refl.cls("com.android.systemui.utils.HwNotchUtils", cl), "sCutoutRect")
        val category = Refl.field(layout, "mCapsuleCategoryType") ?: return 0
        val variableIcons = Refl.field(layout, "isIconCountChangeable") ?: return 0
        val configuredWidth = Refl.field(layout, "mIsSupportCapsuleSwitchByUser") ?: return 0
        val width = Refl.methodNamed(layout, "getFullContentWidth", 1)
            ?.takeIf { it.returnType == Int::class.javaPrimitiveType } ?: return 0
        val padding = Refl.methodNamed(utils, "getCapsuleNotchPaddingResource", 4)
            ?.takeIf { it.returnType == Int::class.javaPrimitiveType &&
                it.parameterTypes.firstOrNull() == Resources::class.java } ?: return 0
        var count = SystemUiHook.hook(module, width, "honorduo-smart-capsule-width") { chain ->
            val native = chain.proceed()
            runCatching {
                val delta = ModuleConfig.appearance().smartCapsuleWidthOffset
                val view = chain.thisObject as? View ?: return@runCatching native
                val original = native as? Int ?: return@runCatching native
                if (delta == 0 || view.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
                    !supportsCategory((Refl.get(category, view) as? Enum<*>)?.name) ||
                    Refl.getBool(variableIcons, view, true) || Refl.getBool(configuredWidth, view, true)) {
                    return@runCatching native
                }
                adjustWidth(original, delta, view.resources.displayMetrics.density)
            }.getOrDefault(native)
        }
        val fullWidth = Refl.methodNamed(layout, "getFullWidth", 0)
        val widthField = Refl.field(layout, "mFullWidth")
        val holeField = Refl.field(layout, "mDrawHoleWidth")
        if (fullWidth != null && widthField != null && holeField != null) {
            count += SystemUiHook.hook(module, fullWidth, "honorduo-smart-capsule-config-width") { chain ->
                val native = chain.proceed()
                runCatching {
                    val delta = ModuleConfig.appearance().smartCapsuleWidthOffset
                    val view = chain.thisObject as? View ?: return@runCatching native
                    val original = native as? Int ?: return@runCatching native
                    if (delta == 0 || view.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
                        !supportsCategory((Refl.get(category, view) as? Enum<*>)?.name) ||
                        Refl.getBool(variableIcons, view, true) || !Refl.getBool(configuredWidth, view, false)) {
                        return@runCatching native
                    }
                    val hole = Refl.getInt(holeField, view, 0)
                    if (hole <= 0 || original <= hole) return@runCatching native
                    val target = hole + adjustWidth(original - hole, delta, view.resources.displayMetrics.density)
                    widthField.setInt(view, target)
                    target
                }.getOrDefault(native)
            }
        }
        count += SystemUiHook.hook(module, padding, "honorduo-smart-capsule-height") { chain ->
            val native = chain.proceed()
            runCatching {
                val delta = if (nativeHeightRead.get() == true) 0 else ModuleConfig.appearance().smartCapsuleHeightOffset
                val res = chain.getArg(0) as? Resources ?: return@runCatching native
                val original = native as? Int ?: return@runCatching native
                if (delta == 0 || res.configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
                    chain.getArg(1) != false) return@runCatching native
                val top = chain.getArg(2) == true
                val cutout = Refl.get(cutoutField, null) as? Rect
                val large = chain.getArg(3) == true
                val nativeTopId = Refl.resId(res, if (large) "capsule_padding_top_large" else "capsule_padding_top", "dimen")
                val nativeBottomId = Refl.resId(res, if (large) "capsule_padding_bottom_large" else "capsule_padding_bottom", "dimen")
                val nativeTop = if (nativeTopId > 0) res.getDimensionPixelSize(nativeTopId) else original
                val nativeBottom = if (nativeBottomId > 0) res.getDimensionPixelSize(nativeBottomId) else original
                val density = res.displayMetrics.density
                val floor = density.roundToInt().coerceAtLeast(1)
                val maxGrowth = if (cutout != null && cutout.top > 0)
                    (cutout.top - nativeTop - floor).coerceAtLeast(0) else Int.MAX_VALUE / 4
                val maxReduction = (minOf(nativeTop, nativeBottom) - floor).coerceAtLeast(0)
                adjustSymmetricPadding(original, delta, density, top, maxGrowth, maxReduction)
            }.getOrDefault(native)
        }
        val setClass = Refl.cls(SET_LAYOUT, cl)
        val onLayout = Refl.methodNamed(setClass, "onLayout", 5)
        val visible = Refl.field(setClass, "mVisibleCapsule")
        val state = Refl.field(setClass, "mDisplayState")
        val nativeHeight = Refl.field(setClass, "mCapsuleHeight")
        val isAnimating = Refl.methodNamed(setClass, "isAnimStarted", 0)
        val isCollapsing = Refl.methodNamed(setClass, "isCollapseAnimRunning", 0)
        val setVisible = Refl.methodNamed(layout, "setCapsuleVisible", 0)
        val getHeight = Refl.methodNamed(utils, "getCapsuleHeight", 1)
        if (onLayout != null && visible != null && state != null && nativeHeight != null &&
            isAnimating != null && isCollapsing != null && setVisible != null && getHeight != null) {
            eligible = { set ->
                val child = Refl.get(visible, set) as? View
                child != null && child.isShown && Refl.getInt(state, set, -1) == 0 &&
                    child.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
                    supportsCategory((Refl.get(category, child) as? Enum<*>)?.name)
            }
            refresh = { set ->
                val child = Refl.get(visible, set) as? View
                if (child != null && child.isShown && child.alpha == 1f &&
                    child.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
                    supportsCategory((Refl.get(category, child) as? Enum<*>)?.name) &&
                    Refl.getInt(state, set, -1) == 0 &&
                    isAnimating.invoke(set) == false && isCollapsing.invoke(set) == false) {
                    // Recalculate the native size, without replacing the view or touching an animation.
                    val height = getHeight.invoke(null, set.context) as? Int
                    if (height != null && height > 0) {
                        nativeHeight.setInt(set, height)
                        val baseline = try {
                            nativeHeightRead.set(true)
                            getHeight.invoke(null, set.context) as? Int
                        } finally { nativeHeightRead.remove() }
                        if (baseline != null && baseline > 0) syncParent(set, baseline, height)
                    }
                    setVisible.invoke(child)
                }
            }
            count += SystemUiHook.hook(module, onLayout, "honorduo-smart-capsule-observe") { chain ->
                val result = chain.proceed()
                (chain.thisObject as? View)?.let { set ->
                    val first = !sets.containsKey(set)
                    sets[set] = Unit
                    val active = sets.keys.any { it.isAttachedToWindow && it.isShown && eligible?.invoke(it) == true }
                    val want = if (active) (ModuleConfig.appearance().smartCapsuleHeightOffset.coerceAtLeast(0) + 1) / 2 else 0
                    if (first || want != reserveDp) { handler.removeCallbacks(refreshTask); handler.post(refreshTask) }
                }
                result
            }
        }
        val parentClass = Refl.cls("com.hihonor.systemui.dynamicserver.view.CapsuleParentView", cl)
        count += SystemUiHook.hook(module, Refl.methodNamed(parentClass, "setVisibility", 1),
            "honorduo-smart-capsule-parent-visibility") { chain ->
            val parent = chain.thisObject as? View
            val old = parent?.visibility
            val result = chain.proceed()
            if (parent != null && old != parent.visibility) {
                handler.removeCallbacks(refreshTask)
                handler.post(refreshTask)
            }
            result
        }
        return count
    }

    // The vendor allocates an explicit height for CapsuleParentView when first
    // inflated. Updating the capsule alone clips its lower edge at that height.
    private fun syncParent(set: View, native: Int, target: Int) {
        val parent = set.parent as? View ?: return
        if (parent.javaClass.name != "com.hihonor.systemui.dynamicserver.view.CapsuleParentView") return
        val lp = parent.layoutParams as? FrameLayout.LayoutParams ?: return
        if ((lp.gravity and Gravity.VERTICAL_GRAVITY_MASK) != Gravity.BOTTOM) return
        val owner = parent.parent as? View ?: return
        val anchor = anchors[parent]?.takeIf { it.applied == lp.bottomMargin }
            ?: Anchor(lp.bottomMargin, lp.bottomMargin, owner.height).also { anchors[parent] = it }
        if (reserveDp == 0 && owner.height > 0) anchor.ownerHeight = owner.height
        val reserve = (reserveDp * parent.resources.displayMetrics.density).roundToInt()
        // Bottom-gravity host: compensate for extra window height, and place the
        // extra capsule height equally above and below the original center.
        // On some MagicOS builds the window becomes taller but the phone status
        // bar view remains its native height; only compensate actual host growth.
        val actualOwnerGrowth = (owner.height - anchor.ownerHeight).coerceIn(0, reserve)
        val margin = centeredBottomMargin(anchor.margin, actualOwnerGrowth, native, target)
        if (lp.height != target || lp.bottomMargin != margin) {
            anchor.applied = margin
            lp.height = target
            lp.bottomMargin = margin
            parent.layoutParams = lp
        }
    }

    // MagicOS can keep the phone-bar child at its old height even after the
    // actual status-bar window grows. Let only the capsule's host ancestry
    // draw into that reserved window space. Restore vendor flags after use.
    private fun allowCapsuleOverflow(set: View) {
        var node = set as? ViewGroup
        repeat(8) {
            val group = node ?: return
            if (group.clipChildren || group.clipToPadding) {
                if (!clips.containsKey(group)) clips[group] = ClipFlags(group.clipChildren, group.clipToPadding)
                group.clipChildren = false
                group.clipToPadding = false
            }
            node = group.parent as? ViewGroup
        }
    }

    private fun restoreClipping() {
        for ((group, flags) in clips.toMap()) {
            if (!group.clipChildren) group.clipChildren = flags.children
            if (!group.clipToPadding) group.clipToPadding = flags.padding
        }
        clips.clear()
    }

    internal fun centeredBottomMargin(base: Int, ownerGrowth: Int, native: Int, target: Int): Int =
        base + ownerGrowth - (target - native) / 2

    internal fun adjustWidth(native: Int, dp: Int, density: Float): Int {
        if (native <= 0 || dp == 0 || density <= 0f || !density.isFinite()) return native
        val delta = (dp * density).roundToInt()
        // The returned size excludes the physical cutout. A modest reduction
        // leaves vendor text measurement and ellipsizing in charge.
        return (native + delta).coerceAtLeast((native * 0.75f).roundToInt())
    }

    internal fun adjustSymmetricPadding(
        native: Int, dp: Int, density: Float, top: Boolean,
        maxGrowth: Int = Int.MAX_VALUE / 4, maxReduction: Int = native,
    ): Int {
        if (native <= 0 || dp == 0 || density <= 0f || !density.isFinite()) return native
        val total = (dp * density).roundToInt().coerceIn(-2 * maxReduction, 2 * maxGrowth)
        val half = total / 2
        // Both edges move out/in around the physical camera center, with at most
        // one pixel of rounding difference at fractional densities.
        val change = if (top) half else total - half
        return (native + change).coerceAtLeast(minOf(native, density.roundToInt().coerceAtLeast(1)))
    }
}
