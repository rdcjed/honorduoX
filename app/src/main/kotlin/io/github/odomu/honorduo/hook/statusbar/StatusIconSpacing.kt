package io.github.odomu.honorduo.hook.statusbar

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.ui.view.OutSignalView
import io.github.odomu.honorduo.ui.view.StandaloneBatteryView
import java.lang.ref.WeakReference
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
    private class ResourceIds(val groups: IntArray, val notifications: Int, resources: Resources) {
        val statusIcons = groups[0]
        val gutterGroups = groups + listOf(
            "wifi_combo", "wifi_group", "mobile_combo", "mobile_combo_card", "mobile_group", "inout_container",
            "signal_cluster", "signal_cluster_container",
        ).map { Refl.resId(resources, it) }.toIntArray()
        val wifiSignal = Refl.resId(resources, "wifi_signal")
        val wifiInOut = Refl.resId(resources, "wifi_inout")
        val spacers = listOf("wifi_signal_spacer", "wifi_airplane_spacer", "mobile_roaming_space")
            .map { Refl.resId(resources, it) }.toIntArray()
    }
    private val resourceIds = WeakHashMap<Resources, ResourceIds>()

    private fun ids(resources: Resources): ResourceIds = resourceIds.getOrPut(resources) {
        // Cache missing vendor IDs too: retrying their resource-table scans on
        // every layout was a substantial part of the spacing CPU cost.
        ResourceIds(
            groupNames.map { Refl.resId(resources, it) }.toIntArray(),
            Refl.resId(resources, "notification_icon_area"),
            resources,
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

    fun restoreRight(root: ViewGroup) {
        if (rightMargins.isNotEmpty()) applyRight(root, 0, balanceWifi = false)
    }

    fun applyRight(root: ViewGroup, spacingDp: Int, balanceWifi: Boolean = true) {
        val resources = root.resources
        val extra = (spacingDp * resources.displayMetrics.density).roundToInt()
        val ids = ids(resources)
        val statusId = if (balanceWifi) ids.statusIcons else 0
        if (extra == 0 && statusId == 0 && rightMargins.isEmpty()) return
        val groups = buildList {
            for (id in ids.groups) {
                if (id != 0) root.findViewById<ViewGroup>(id)?.let(::add)
            }
        }
        // A gap belongs between siblings, never before the first icon of a nested
        // group. Negative leading margins used to move that icon outside its clip.
        for (group in groups.distinct()) applyChildren(group, extra, ids, statusId)
        if (root !in groups) applyChildren(root, extra, ids, statusId)
    }

    private fun widthOf(view: View): Int = view.measuredWidth.takeIf { it > 0 }
        ?: (view.layoutParams?.width ?: 0).coerceAtLeast(0)

    private fun applyChildren(parent: ViewGroup, extra: Int, ids: ResourceIds, statusId: Int) {
        var previous: View? = null
        var previousGutters: Gutters? = null
        val targetGap = (3f * parent.resources.displayMetrics.density).roundToInt()
        for (index in 0 until parent.childCount) {
            val view = parent.getChildAt(index)
            if (view.visibility != View.VISIBLE || widthOf(view) <= 0) {
                updateMargin(rightMargins, view, 0)
                continue
            }
            val before = previous
            // At zero and positive spacing, only inspect the status/Wi-Fi boundary.
            val afterStatus = statusId > 0 && before?.id == statusId
            val gutters = if (extra < 0 || afterStatus) nativeGutters(view, ids) else null
            val balance = afterStatus && gutters?.wifiOnly == true
            val afterWifi = statusId > 0 && previousGutters?.wifiOnly == true && gutters?.wifiOnly != true
            // Normalize only the known adjacent pairs; native spacer and animation
            // slots keep their existing rules when we cannot measure reliable ink.
            val withinStatus = statusId > 0 && parent.id == statusId
            val nfcBluetooth = withinStatus && before is ImageView && view is ImageView &&
                StatusBarIconManager.isNfcIcon(before) && StatusBarIconManager.isBluetoothSpacingIcon(view)
            val signalBattery = statusId > 0 && before is OutSignalView &&
                (view is StandaloneBatteryView || (view.id > 0 && view.id == StatusBarIconManager.batteryId))
            val opticalPair = nfcBluetooth || (balance && index + 1 < parent.childCount) ||
                (afterWifi && view is OutSignalView) || signalBattery
            if (before != null && opticalPair && applyOpticalPair(before, view, extra, parent)) {
                previous = view
                previousGutters = gutters
                continue
            }
            val afterDnd = statusId > 0 && parent.id == statusId &&
                before is ImageView && view is ImageView && StatusBarIconManager.isDoNotDisturbIcon(before)
            val dndInk = if (afterDnd) iconGutters(before, ids, status = true) else null
            val nextInk = if (afterDnd) iconGutters(view, ids, status = true) else null
            if (before == null || (extra == 0 && !balance && !afterWifi && dndInk == null)) {
                updateMargin(rightMargins, view, 0)
            } else {
                // Reserve the actual scaled footprint. The scale manager already
                // compensates marginEnd for the unscaled layout width, so subtracting
                // another arbitrary negative gap would overlap the next icon.
                val previousWidth = widthOf(before)
                val previousEnd = (before.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd ?: 0
                val leading = dndInk ?: if (balance && extra >= 0) nativeGutters(before, ids) else previousGutters
                val beforeEndGutter = (leading?.end ?: 0) * before.scaleX
                val afterStartGutter = (nextInk?.start ?: gutters?.start ?: 0) * view.scaleX
                val minimum = ceil((visualEnd(before, previousWidth) - beforeEndGutter - previousWidth -
                    previousEnd - visualStart(view, widthOf(view)) - afterStartGutter - 0.001f).toDouble()).toInt()
                // Balance transparent padding first, then apply the slider equally
                // on both sides. The footprint limit still protects visible pixels.
                val trim = if (balance || afterWifi || dndInk != null) {
                    val params = view.layoutParams as? ViewGroup.MarginLayoutParams
                    val current = params?.marginStart ?: 0
                    val previousMargin = rightMargins[view]
                    val base = if (previousMargin?.applied == current) previousMargin.original else current
                    val optical = excessGap(base, minimum, targetGap)
                    if (balance && leading != null) {
                        val excess = beforeEndGutter + (gutters.start - gutters.end) * view.scaleX
                        // Preserve legacy symmetry for a standalone Wi-Fi at the end of the row.
                        if (index + 1 == parent.childCount) excess.roundToInt().coerceAtLeast(0) else optical
                    } else optical
                } else 0
                updateMargin(rightMargins, view, extra - trim, minimum)
            }
            previous = view
            previousGutters = gutters
        }
    }


    internal fun excessGap(base: Int, minimum: Int, target: Int): Int =
        (base - minimum - target).coerceAtLeast(0)

    private class PairInk(
        val width: Int, val height: Int, val geometry: Any, val direction: Int, val gutters: Gutters?,
    )
    private val opticalInk = WeakHashMap<View, PairInk>()

    private fun opticalGutters(view: View): Gutters? {
        if (view.width !in 1..192 || view.height !in 1..160 ||
            view.background != null || view.foreground != null) return null
        val appearance = ModuleConfig.appearance()
        val geometry = when (view) {
            is OutSignalView -> listOf(appearance, view.type, view.type2, view.dots >= 0, view.activityRow)
            is ImageView -> {
                val drawable = view.drawable ?: return null
                if (drawable is Animatable && drawable.isRunning) return null
                // The drawable/state can change the outline, but not ordinary tint.
                listOf(appearance, System.identityHashCode(drawable), drawable.level, drawable.state.contentHashCode())
            }
            else -> appearance
        }
        val last = opticalInk[view]
        if (last != null && last.width == view.width && last.height == view.height &&
            last.geometry == geometry && last.direction == view.layoutDirection) return last.gutters
        // Avoid caching an incompletely measured or faded transition copy.
        if (view.alpha < 1f || view.width != view.measuredWidth || view.height != view.measuredHeight ||
            view.rotation != 0f || view.rotationY != 0f) return null
        val bounds = measureInk(view, inOut = false, guard = 0)
        val known = bounds?.takeUnless { it.empty }
        if (known != null) opticalInk[view] = PairInk(view.width, view.height, geometry, view.layoutDirection, known)
        return known
    }

    private fun applyOpticalPair(before: View, after: View, extra: Int, parent: ViewGroup): Boolean {
        val first = opticalGutters(before) ?: return false
        val second = opticalGutters(after) ?: return false
        val lp = after.layoutParams as? ViewGroup.MarginLayoutParams ?: return false
        val current = lp.marginStart
        val recorded = rightMargins[after]
        val base = if (recorded?.applied == current) recorded.original else current
        val firstWidth = widthOf(before)
        val endMargin = (before.layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd ?: 0
        // A whole-strip OLED transform does not alter the space between children.
        val noGap = visualEnd(before, firstWidth) - first.end * before.scaleX - firstWidth - endMargin -
            visualStart(after, widthOf(after)) - second.start * after.scaleX
        val density = parent.resources.displayMetrics.density
        // The Wi-Fi wrapper can reserve a traffic mark outside the fan; its
        // transparent side must not count as another full visible interval.
        val targetDp = when {
            after is OutSignalView -> 2.75f
            else -> 4.25f
        }
        val target = (targetDp * density).roundToInt()
        val cap = (4f * density).roundToInt()
        val correction = opticalCorrection(base - noGap, target, cap)
        updateMargin(rightMargins, after, extra + correction, ceil(noGap + 2f).toInt())
        return true
    }

    internal fun opticalCorrection(currentGap: Float, target: Int, cap: Int): Int =
        (target - currentGap).roundToInt().coerceIn(-cap, cap)

    private data class Gutters(
        val start: Int = 0, val end: Int = 0, val empty: Boolean = false, val wifiOnly: Boolean = false,
    )
    private data class IconInk(
        val drawable: WeakReference<Drawable>,
        val width: Int,
        val height: Int,
        val state: Int,
        val level: Int,
        val geometry: Int,
        val gutters: Gutters?,
    )
    private val iconInk = WeakHashMap<ImageView, IconInk>()

    // Main-thread scratch storage shared by both Wi-Fi views. Only cache misses
    // draw here, and neither the canvas nor the pixels retain the measured view.
    private class Scratch(width: Int, height: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(width * height)
        val canvas = Canvas(bitmap)
    }
    private var scratch: Scratch? = null
    private var measuring = false

    private fun measureInk(view: View, inOut: Boolean, guard: Int = 2): Gutters? {
        if (measuring) return null
        measuring = true
        try {
            val width = view.width
            val height = view.height
            val old = scratch
            val buffer = if (old != null && old.bitmap.width >= width && old.bitmap.height >= height) old
            else Scratch(maxOf(width, old?.bitmap?.width ?: 0), maxOf(height, old?.bitmap?.height ?: 0))
                .also { scratch = it }
            buffer.bitmap.eraseColor(0)
            val save = buffer.canvas.save()
            try {
                buffer.canvas.clipRect(0, 0, width, height)
                view.draw(buffer.canvas)
            } finally {
                buffer.canvas.restoreToCount(save)
            }
            val pixels = buffer.pixels
            buffer.bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            var left = width
            var right = -1
            for (y in 0 until height) {
                val offset = y * width
                var x = 0
                while (x < left && pixels[offset + x] ushr 24 == 0) x++
                left = x
                x = width - 1
                while (x > right && pixels[offset + x] ushr 24 == 0) x--
                right = x
                if (left <= 2 && right >= width - 3) break
            }
            if (left > right) return if (guard == 0) null else Gutters(empty = inOut)
            val l = (left - guard).coerceAtLeast(0)
            val r = (width - 1 - right - guard).coerceAtLeast(0)
            return if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) Gutters(r, l) else Gutters(l, r)
        } catch (_: RuntimeException) {
            return null // Hardware-only drawables keep their full slot.
        } finally {
            measuring = false
        }
    }

    private fun iconGutters(view: ImageView, ids: ResourceIds, status: Boolean = false): Gutters? {
        if (!status && (view.id <= 0 || (view.id != ids.wifiSignal && view.id != ids.wifiInOut))) return null
        if (view.background != null || view.foreground != null ||
            view.width !in 1..160 || view.height !in 1..160
        ) return null
        val drawable = view.drawable
        val inOut = !status && view.id == ids.wifiInOut
        if (inOut && (view.alpha == 0f || drawable == null || drawable.alpha == 0)) {
            return Gutters(empty = true)
        }
        if (drawable == null || (drawable is Animatable && drawable.isRunning) ||
            drawable.alpha < 128 || drawable.bounds.isEmpty || view.alpha < 1f
        ) return null
        val a = ModuleConfig.appearance()
        val geometry = if (status) System.identityHashCode(a) * 31 + view.layoutDirection
        else (((a.wifiIconStyle * 31 + a.wifiScaleFactor().toBits()) * 31 +
            a.arcStroke.hashCode()) * 31 + a.wifiStyleSwitch.hashCode()) * 31 + view.layoutDirection
        val state = drawable.state.contentHashCode()
        val cached = iconInk[view]
        if (cached != null && cached.drawable.get() === drawable && cached.width == view.width &&
            cached.height == view.height && cached.state == state && cached.level == drawable.level &&
            cached.geometry == geometry
        ) return cached.gutters

        val gutters = measureInk(view, inOut)?.copy(wifiOnly = !status)
        iconInk[view] = IconInk(WeakReference(drawable), view.width, view.height, state, drawable.level, geometry, gutters)
        return gutters
    }

    // MagicOS includes real gaps inside the Wi-Fi/mobile wrappers (for example
    // wifi_group starts with a 2.5sp margin). Use laid-out bounds instead of a
    // fixed negative overlap: only known, empty edges may share a neighbour's box.
    private fun nativeGutters(view: View, ids: ResourceIds): Gutters? {
        if (view is ImageView) return iconGutters(view, ids)
        if (view !is ViewGroup || view.id == View.NO_ID || view.id !in ids.gutterGroups ||
            !view.isLaidOut || view.width <= 0 || view.width != view.measuredWidth ||
            view.background != null || view.foreground != null
        ) return null

        val width = view.width
        val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        var first = width
        var last = 0
        var wifiOnly = true
        var trailingIcon: ImageView? = null
        for (index in 0 until view.childCount) {
            val child = view.getChildAt(index)
            if (child.visibility != View.VISIBLE ||
                (child.javaClass == View::class.java && child.id != View.NO_ID &&
                    child.id in ids.spacers && child.background == null && child.foreground == null)
            ) continue
            // During visibility or layout transitions, prefer the full slot.
            if (child.width != child.measuredWidth || child.translationX != 0f ||
                child.scaleX != 1f || child.rotation != 0f || child.rotationY != 0f
            ) return null
            if (child.width <= 0) continue
            val inner = if (child.layoutDirection == view.layoutDirection) nativeGutters(child, ids) else null
            if (inner?.empty == true) continue
            if (inner?.wifiOnly != true) wifiOnly = false
            val start = (if (rtl) width - child.right else child.left) + (inner?.start ?: 0)
            val end = (if (rtl) width - child.left else child.right) - (inner?.end ?: 0)
            first = minOf(first, start)
            if (view.id == ids.statusIcons && end >= last) trailingIcon = child as? ImageView
            last = maxOf(last, end)
        }
        if (first >= last) return null
        val tail = trailingIcon?.takeIf { it.layoutDirection == view.layoutDirection }
            ?.let { iconGutters(it, ids, status = true)?.end } ?: 0
        return Gutters(first.coerceAtLeast(0), (width - last + tail).coerceAtLeast(0), wifiOnly = wifiOnly)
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
        val target = when {
            extra == 0 -> original
            extra < 0 -> (original + extra).coerceAtLeast(minOf(original, minimum))
            else -> (original + extra).coerceAtLeast(minimum)
        }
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
