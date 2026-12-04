package io.github.odomu.honorduo.hook.statusbar

import android.content.res.Resources
import android.view.View
import android.view.ViewGroup
import io.github.odomu.honorduo.hook.core.Refl
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Preserves native margins while applying spacing adjustments to status-bar components. */
internal object StatusIconSpacing {
    private data class Margin(val original: Int, val applied: Int)
    private val rightMargins = WeakHashMap<View, Margin>()
    private data class Translation(val original: Float, val applied: Float)
    private val leftTranslations = WeakHashMap<View, Translation>()
    private val groupNames = listOf("statusIcons", "network_area_icons", "signalIcons")
    private data class ResourceIds(val groups: IntArray, val notifications: Int)
    private val resourceIds = WeakHashMap<Resources, ResourceIds>()

    private fun ids(resources: Resources): ResourceIds = resourceIds.getOrPut(resources) {
        // Cache missing vendor IDs too: retrying their resource-table scans on
        // every layout was a substantial part of the spacing CPU cost.
        ResourceIds(
            groupNames.map { Refl.resId(resources, it) }.toIntArray(),
            Refl.resId(resources, "notification_icon_area"),
        )
    }

    /** Keep a component's own layout writer and the spacing pass on the same final margin. */
    fun withRightSpacing(view: View, baseStart: Int): Int {
        val previous = rightMargins[view] ?: return baseStart
        val target = baseStart + (previous.applied - previous.original)
        if (previous.original != baseStart || previous.applied != target) {
            rightMargins[view] = Margin(baseStart, target)
        }
        return target
    }

    fun applyRight(root: ViewGroup, spacingDp: Int) {
        val resources = root.resources
        val extra = (spacingDp * resources.displayMetrics.density).roundToInt()
        if (extra == 0 && rightMargins.isEmpty()) return
        val groups = buildList {
            for (id in ids(resources).groups) {
                if (id != 0) root.findViewById<ViewGroup>(id)?.let(::add)
            }
        }
        // A gap belongs between siblings, never before the first icon of a nested
        // group. Negative leading margins used to move that icon outside its clip.
        for (group in groups.distinct()) applyChildren(group, extra)
        if (root !in groups) applyChildren(root, extra)
    }

    private fun widthOf(view: View): Int = view.measuredWidth.takeIf { it > 0 }
        ?: (view.layoutParams?.width ?: 0).coerceAtLeast(0)

    private fun applyChildren(parent: ViewGroup, extra: Int) {
        var previous: View? = null
        for (index in 0 until parent.childCount) {
            val view = parent.getChildAt(index)
            if (view.visibility != View.VISIBLE || widthOf(view) <= 0) {
                updateMargin(rightMargins, view, 0)
                continue
            }
            val before = previous
            if (before == null || extra == 0) {
                updateMargin(rightMargins, view, 0)
            } else {
                // Reserve the actual scaled footprint. The scale manager already
                // compensates marginEnd for the unscaled layout width, so subtracting
                // another arbitrary negative gap would overlap the next icon.
                val previousWidth = widthOf(before)
                val previousEnd = (before.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd ?: 0
                val minimum = ceil((visualEnd(before, previousWidth) - previousWidth - previousEnd -
                    visualStart(view, widthOf(view)) - 0.001f).toDouble()).toInt()
                updateMargin(rightMargins, view, extra, minimum)
            }
            previous = view
        }
    }

    private fun visualStart(view: View, width: Int): Float {
        val left = view.pivotX * (1f - view.scaleX)
        return if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) width - left - width * view.scaleX else left
    }

    private fun visualEnd(view: View, width: Int): Float {
        val left = view.pivotX * (1f - view.scaleX)
        return if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) width - left else left + width * view.scaleX
    }

    fun applyLeft(row: ViewGroup, spacingDp: Int, readouts: View? = null) {
        if (spacingDp == 0 && leftTranslations.isEmpty()) return
        val contents = StatusBarIconManager.contentsOf(row) ?: return
        if (StatusBarIconManager.isKeyguardTree(contents)) return
        val id = ids(contents.resources).notifications
        if (id == 0) return
        val notifications = contents.findViewById<View>(id) ?: return
        val clock = contents.findViewById<View>(StatusBarIconManager.clockId)
        // Only adjust the gap ahead of the notification area when a clock or reading precedes it.
        val hasLeadingContent = clock?.visibility == View.VISIBLE || readouts?.visibility == View.VISIBLE
        val direction = if (notifications.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
        val extra = if (hasLeadingContent) spacingDp * direction * contents.resources.displayMetrics.density else 0f
        // MagicOS lays out this notification view itself and ignores its start margin.
        val current = notifications.translationX
        val previous = leftTranslations[notifications]
        val original = if (previous?.applied == current) previous.original else current
        val target = original + extra
        if (extra == 0f) leftTranslations.remove(notifications)
        else leftTranslations[notifications] = Translation(original, target)
        if (target != current) notifications.translationX = target
    }

    private fun updateMargin(margins: MutableMap<View, Margin>, view: View, extra: Int, minimum: Int = Int.MIN_VALUE) {
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val current = params.marginStart
        val previous = margins[view]
        val original = if (previous?.applied == current) previous.original else current
        val target = if (extra == 0) original else (original + extra).coerceAtLeast(minimum)
        if (extra == 0) margins.remove(view)
        else if (previous?.original != original || previous.applied != target) {
            margins[view] = Margin(original, target)
        }
        if (target != current) {
            params.marginStart = target
            view.layoutParams = params
        }
    }
}
