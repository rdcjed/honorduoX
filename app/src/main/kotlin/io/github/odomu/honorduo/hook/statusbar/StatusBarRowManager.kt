/*
 * Copyright (C) 2026 yixing233 and HyperDuo contributors
 * Copyright (C) 2026 odomu and HonorDuo contributors
 *
 * This file is part of HonorDuo, a fork of HyperDuo, released under the GNU
 * General Public License v3.0. See the LICENSE file at the repository root, or
 * <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package io.github.odomu.honorduo.hook.statusbar

import android.annotation.SuppressLint
import android.content.res.Resources
import android.graphics.Paint
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.hook.core.SystemBarHook
import io.github.odomu.honorduo.hook.core.SystemUiHook
import io.github.odomu.honorduo.hook.core.StatusBarHeightHook
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager.PERF_MIN_SIZE_RATIO
import io.github.odomu.honorduo.hook.tracker.BarVisibility
import io.github.odomu.honorduo.hook.tracker.BatteryPresence
import io.github.odomu.honorduo.hook.tracker.FpsTicker
import io.github.odomu.honorduo.hook.tracker.ScreenStateTracker
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.StatusState
import io.github.odomu.honorduo.model.GroupHorizontalShift
import io.github.odomu.honorduo.model.SharedSignalShift
import io.github.odomu.honorduo.model.SignalActivity
import io.github.odomu.honorduo.ui.render.GlyphInk
import io.github.odomu.honorduo.ui.render.IconZones
import io.github.odomu.honorduo.ui.render.OutSignalRenderer
import io.github.odomu.honorduo.ui.render.geometry.IconGeometry
import io.github.odomu.honorduo.ui.view.GlyphView
import io.github.odomu.honorduo.ui.view.OutSignalView
import io.github.odomu.honorduo.ui.view.OutTypeLabel
import io.github.odomu.honorduo.ui.render.BatteryIconShape
import io.github.odomu.honorduo.ui.view.StandaloneBatteryView
import io.github.odomu.honorduo.ui.view.PerfLabel
import java.lang.reflect.Field
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Manages status-bar icon rows (`HwSystemIcons`), out-of-ring custom components
 * (signal, perf readouts, fps, network type), capsule collision avoidance, and anti-burn-in stepping.
 */
internal object StatusBarRowManager {

    /** Every row this module has mounted a glyph into. */
    private val ROWS = ArrayList<Row>()
    private val REGEX_FIVE = Regex("(?:five|5bars|5)_(\\d)")
    private val REGEX_SIGNAL = Regex("signal.*_(\\d)")

    private val sharedSignalShift = SharedSignalShift(Prefs.BURN_IN_INTERVAL_MS)
    private val BURN_IN_CELLS = arrayOf(
        1 to 0, 1 to 1, 0 to 1, -1 to 1,
        -1 to 0, -1 to -1, 0 to -1, 1 to -1, 0 to 0,
    )

    private const val PERF_BREAK = '\n'
    private const val PERF_MIN_SIZE_RATIO = 0.6f

    /**
     * Base size of the watt / temperature readout, in dp before the size slider.
     *
     * Its own number, not the type label's: sharing that one meant the type's slider
     * moved this text, and left this strip with no size control of its own. Tuned down
     * from the type label's 12dp so the shipped strip reads at what used to be 65% of
     * its old size with the slider still at 100%.
     */
    private const val PERF_TEXT_BASE_DP = 7.8f
    private val PERF_PROBE = Paint()

    @Volatile private var sCapsuleRightField: Field? = null
    @Volatile private var sIsCapsuleShownField: Field? = null
    @Volatile private var sIsColoredCapsuleShownField: Field? = null

    fun initFields(rowClass: Class<*>) {
        sCapsuleRightField = Refl.field(rowClass, "mCapsuleRight")
        sIsCapsuleShownField = Refl.field(rowClass, "mIsCapsuleShown")
        sIsColoredCapsuleShownField = Refl.field(rowClass, "mIsColoredCapsuleShown")
    }

    fun rowsCount(): Int = synchronized(ROWS) { ROWS.size }

    fun snapshot(): List<Row> = synchronized(ROWS) { ArrayList(ROWS) }

    fun firstRowResources(): Resources? = snapshot().firstOrNull()?.row?.resources

    // Inflation can create unused landscape variants which never receive a detach
    // callback. Keep the registration on the view itself until it has a window.
    fun onInflated(row: ViewGroup) {
        if (row.isAttachedToWindow) return register(row)
        row.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                register(row)
            }
            override fun onViewDetachedFromWindow(v: View) = Unit
        })
    }

    /** Registers (or refreshes) the row for a `HwSystemIcons` instance. */
    fun register(row: ViewGroup) {
        if (find(row) != null) return
        val battery = idView(row, "battery") ?: return
        val parent = battery.parent as? ViewGroup ?: return
        val created = Row(row, parent, battery, StatusState(battery))
        synchronized(ROWS) { ROWS.add(created) }
        watchVisibility(row, created)
        created.scheduleSync()
    }

    fun drop(row: ViewGroup) {
        synchronized(ROWS) {
            for (i in ROWS.indices.reversed()) {
                if (ROWS[i].row === row) {
                    val r = ROWS.removeAt(i)
                    r.cancelSync()
                    r.cancelBurnIn()
                    NativeMobileCompat.release(r.row)
                    // Remove visibility listeners so they don't accumulate if the same
                    // row is re-registered later (e.g. detach → re-attach lifecycle).
                    r.attachListener?.let { r.row.removeOnAttachStateChangeListener(it) }
                    r.layoutListener?.let { r.row.removeOnLayoutChangeListener(it) }
                    r.windowVisibilityListener?.let {
                        val observer = r.observer?.get() ?: r.row.viewTreeObserver
                        if (observer.isAlive) observer.removeOnWindowVisibilityChangeListener(it)
                    }
                    resetBurnIn(r)
                    r.bar?.remove()
                    // A rotated bar may reuse the same container on reattachment.
                    // Its next Row must not inherit children owned by the old one.
                    unmountGlyph(r)
                    unmountOutViews(r)
                    removeBatteryIcon(r)
                    StatusBarIconScale.applyGroups(r.row, r.container, 1f)
                    StatusIconSpacing.applyLeft(r.row, 0)
                }
            }
        }
        refreshShown()
    }

    /**
     * Watches one row for the transitions that decide whether the bar is on screen.
     *
     * `isShown` is the answer - it walks the parents' visibility and the window's -
     * but it is a query, so something has to say when to ask it again: a relayout,
     * the window being hidden or shown, and attachment. All three are rare, and
     * every one of them means what the gate tracks actually moved.
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun watchVisibility(row: ViewGroup, r: Row) {
        val attach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = refreshShown()
            override fun onViewDetachedFromWindow(v: View) {
                if (find(row) === r) drop(row)
            }
        }
        val layout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refreshShown() }
        val windowVis = ViewTreeObserver.OnWindowVisibilityChangeListener { refreshShown() }
        r.attachListener = attach
        r.layoutListener = layout
        r.windowVisibilityListener = windowVis
        row.addOnAttachStateChangeListener(attach)
        row.addOnLayoutChangeListener(layout)
        val observer = row.viewTreeObserver
        r.observer = WeakReference(observer)
        observer.addOnWindowVisibilityChangeListener(windowVis)
        refreshShown()
    }

    /** True while any registered row is displayed. Main thread only. */
    private fun anyRowShown(): Boolean = snapshot().any { it.row.isShown }

    private fun refreshShown() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post { refreshShown() }
            return
        }
        val shown = anyRowShown()
        if (shown != BarVisibility.shown) {
            BarVisibility.update(shown)
            val a = ModuleConfig.appearance()
            for (row in snapshot()) row.updateBurnIn(a)
        }
    }

    /**
     * True while the module hands the bar back to the host (excluded panel or
     * lockscreen). Read by [StatusBarIconManager.isOwned].
     */
    @Volatile
    var suppressed = false
        private set

    /**
     * The flag is written after the looper hop, never before: writing it first made
     * the posted re-entry hit its own guard and return, leaving the flag inverted
     * against views that were never touched.
     */
    fun setSuppressed(on: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post { setSuppressed(on) }
            return
        }
        if (suppressed == on) return
        suppressed = on
        NotificationDecor.configure(on)
        // One synchronous pass in one order, so no frame shows both sets of icons.
        for (row in snapshot()) {
            syncRow(row)
            row.row.requestLayout()
            row.row.invalidate()
        }
        // `syncRow` already settled each row's container, so this pass is only for the
        // bar's contents (the clock copy that lives outside the rows) and the hand-back.
        StatusBarIconManager.applyIconVisibility(rowsSettled = !suppressed)
        // The native row can stay visible throughout a panel transition.
        FpsTicker.onDemandChanged()
        BatteryPresence.onVisibilityChanged()
        StatusState.onDataActivityDemandChanged()
    }

    private fun hideAll(row: Row) {
        row.glyph?.visibility = View.GONE
        row.verticalBattery?.visibility = View.GONE
        row.signal?.visibility = View.GONE
        row.perf?.visibility = View.GONE
        row.fps?.visibility = View.GONE
        row.leftReadouts?.visibility = View.GONE
        row.type?.visibility = View.GONE
    }

    fun find(row: ViewGroup): Row? {
        synchronized(ROWS) {
            for (r in ROWS) {
                if (r.row === row) return r
            }
        }
        return null
    }

    fun rowOfBattery(battery: View): Row? {
        synchronized(ROWS) {
            for (r in ROWS) {
                if (r.battery === battery) return r
            }
        }
        return null
    }

    fun syncAll(a: StatusAppearance = ModuleConfig.appearance()) {
        NotificationDecor.configure(suppressed)
        for (row in snapshot()) row.scheduleSync(relayout = true)
    }

    /**
     * Everything the glyph's measurement depends on.
     *
     * The fit is the one that bit: `glyphScale` below 100 shrinks the ink inside the
     * old box, but above it the box itself has to grow, and without a changed key the
     * view kept its cached measurement and the enlargement never showed.
     */
    private fun measureKey(a: StatusAppearance): Int {
        var key = a.style
        key = key * 31 + a.glyphScale
        key = key * 31 + a.statusBarHeightOffset
        key = key * 31 + a.ringSpacingX
        key = key * 31 + a.ringSpacingY
        key = key * 31 + (if (a.capsule) 1 else 0)
        key = key * 31 + (if (a.rect) 1 else 0)
        key = key * 31 + (if (a.dataSimOnly) 1 else 0)
        key = key * 31 + (if (a.dualSim) 1 else 0)
        key = key * 31 + (if (a.antiBurnIn) 1 else 0)
        if (a.capsule) {
            // The capsule's width is the width of the readings placed inside it, so a
            // placement or size change has to reach the measure pass. Without this the
            // view kept the box it was first measured with after a piece was added.
            val centre = a.ringZones[IconZones.Zone.CENTRE.ordinal]
            for (part in centre) key = key * 31 + part
            key = key * 31 + a.clockSize
            key = key * 31 + a.valueSize
            key = key * 31 + a.typeSize
            key = key * 31 + a.perfReadingSize()
            key = key * 31 + a.capGap
            key = key * 31 + a.capsuleLength
            key = key * 31 + a.ringStroke
            key = key * 31 + a.typeSuffixScale
            key = key * 31 + a.fontPath.hashCode()
        }
        return key
    }

    /**
     * Brings one row into the state the settings ask for.
     *
     * Idempotent, and called from the layout pass: it never measures or lays a child
     * out by hand (the `LinearLayout` does that), only mounts, removes, sizes and sets
     * visibility.
     */
    fun syncRow(row: Row) {
        val a = ModuleConfig.appearance()
        row.updateBurnIn(a)
        StatusBarIconManager.resolveIds(row.row.resources)
        if (a.enabled && !suppressed && (a.decor.on(Decor.Bar) || a.decor.on(Decor.ChargeColors))) {
            row.state.refreshBattery()
        }
        if (a.decor.on(Decor.Bar) && !suppressed) {
            if (row.bar == null) row.bar = BatteryBar.from(row.row)
        } else {
            row.bar?.remove()
            row.bar = null
        }
        if (!a.enabled) {
            NativeMobileCompat.release(row.row)
            applySharedIconShift(row, enabled = false)
            SystemBarHook.updateNativeBatteryTint(row, 0)
            unmountGlyph(row)
            unmountOutViews(row)
            removeBatteryIcon(row)
            StatusBarIconScale.applyGroups(row.row, row.container, 1f)
            StatusIconSpacing.restoreRight(row.container)
            StatusIconSpacing.applyLeft(row.row, 0)
            StatusBarIconManager.release(row.battery)
            return
        }
        // Handing over to the host (a panel, the lockscreen) only hides what the
        // module drew. Unmounting instead would reflow the row twice per pull-down,
        // which read as the bar blinking.
        if (suppressed) {
            NativeMobileCompat.release(row.row)
            applySharedIconShift(row, enabled = false)
            SystemBarHook.updateNativeBatteryTint(row, 0)
            hideAll(row)
            StatusBarIconScale.restore(row.battery)
            row.glyph?.let(StatusBarIconScale::restore)
            StatusBarIconScale.applyGroups(row.row, row.container, 1f)
            StatusIconSpacing.restoreRight(row.container)
            StatusIconSpacing.applyLeft(row.row, 0)
            StatusBarIconManager.release(row.battery)
            return
        }
        val hasMergedContent = a.showBatteryIndicator || a.ringZones.any { it.isNotEmpty() } ||
            (a.rect && a.signalDots())
        if (!a.glyph || !hasMergedContent) {
            unmountGlyph(row)
            if (a.showBatteryIndicator) StatusBarIconManager.release(row.battery)
        } else {
            mountGlyph(row)
            row.glyph?.visibility = View.VISIBLE
            StatusBarIconManager.hide(row.battery)
        }
        if (!a.showBatteryIndicator) StatusBarIconManager.hide(row.battery)
        syncBatteryIcon(row, a)
        StatusBarIconManager.settle(row.container, a)
        syncOutViews(row)
        // Only hide alternate native mobile identities after the custom view exists.
        val replacementMounted = a.stackedOut() && row.signal?.let {
            it.parent === row.container && it.visibility == View.VISIBLE
        } == true
        NativeMobileCompat.settle(row.row, !a.showMobileIndicator || replacementMounted,
            StatusBarIconManager.mobileId)
        StatusBarIconScale.applyGroups(row.row, row.container, a.statusIconScale)
        row.glyph?.let { StatusBarIconScale.apply(it, a.statusIconScale) }
        StatusIconSpacing.applyRight(row.container, a.statusRightIconSpacing)
        applySharedIconShift(row, enabled = usesSharedIconShift(row, a))
        StatusIconSpacing.applyLeft(row.row, a.statusLeftIconSpacing, row.leftReadouts)
        refreshTint(row)
        val key = measureKey(a)
        if (row.lastMeasureKey != key) {
            row.lastMeasureKey = key
            row.glyph?.requestLayout()
        }
    }

    /**
     * Queues one full [syncRow] for this row.
     *
     * Coalesced: the layout pass that asks may run several times before the looper
     * gets to the runnable, and mounting is not something to repeat.
     */
    fun requestSync(row: Row) {
        // A hidden row lays out for nobody: the work below mounts and measures
        // children. The replay on the way back runs a full sync, so nothing is lost.
        if (!BarVisibility.shown) {
            SystemUiHook.markRepaintPending()
            return
        }
        // Standing down: [setSuppressed] already hid everything once. Re-running the
        // sync here wrote the same five visibilities on every layout pass, and those
        // writes are what made the bar flicker on the lockscreen.
        if (suppressed) {
            row.row.invalidate()
            return
        }
        row.scheduleSync()
    }

    private fun mountGlyph(row: Row) {
        if (inRow(row, row.glyph) != null) return
        remove(row, row.glyph)
        row.glyph = null
        val glyph = GlyphView(row.row.context).also { it.state = row.state }
        val at = row.container.indexOfChild(row.battery)
        row.container.addView(
            glyph, if (at < 0) row.container.childCount else at,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        row.glyph = glyph
    }

    private fun unmountGlyph(row: Row) {
        val glyph = row.glyph ?: return
        StatusBarIconScale.restore(glyph)
        try {
            row.container.removeView(glyph)
        } catch (ignored: Throwable) {
            // a row torn down under us is not worth crashing over.
        }
        row.glyph = null
        row.lastMeasureKey = Int.MIN_VALUE
    }

    /**
     * Mounts, updates or removes the out-of-ring views for one row.
     *
     * They are children of the same `LinearLayout` as the glyph and stand immediately
     * before it, so the row's own measure and layout place them and reserve their
     * width: the gaps are their end margins, which is what keeps a reading from
     * painting over the icon beside it.
     *
     * The mounting order is the user's own arrangement, nearest the battery first.
     * Each view is inserted directly before the glyph, so inserting the nearest one
     * first and walking outwards leaves the outermost view at the far end - the same
     * order the setting lists.
     */
    private fun syncOutViews(row: Row) {
        val a = ModuleConfig.appearance()
        // All three consumers share one snapshot; invalidateAll refreshes its own
        // snapshot before calling syncPerfReadouts directly.
        if (a.stackedOut() || a.perfPairShown() || a.typeOutOfRing) row.state.refresh()
        for (slot in a.outOrder) {
            when (slot) {
                Prefs.OUT_SLOT_SIGNAL -> syncSignal(row, a)
                Prefs.OUT_SLOT_READOUTS -> syncPerfReadouts(row, a)
                Prefs.OUT_SLOT_TYPE -> syncType(row, a)
                else -> Unit
            }
        }
        reorderOutViews(row, a)
    }

    /**
     * Puts the out-of-ring views in the order the setting asks for.
     *
     * `sync*` only inserts a view the first time it is needed, so changing the order
     * used to do nothing at all: the views stayed where they were first placed. Each
     * one is re-inserted before the glyph in list order, which is what makes the last
     * entry in the list the one nearest the battery.
     */
    private fun reorderOutViews(row: Row, a: StatusAppearance) {
        val order = a.outOrder
        val applied = row.outOrderApplied
        if (applied != null && applied.contentEquals(order)) return
        row.outOrderApplied = order.copyOf()
        for (slot in order.reversed()) {
            val view = when (slot) {
                Prefs.OUT_SLOT_SIGNAL -> row.signal
                Prefs.OUT_SLOT_READOUTS -> row.perf
                Prefs.OUT_SLOT_TYPE -> row.type
                else -> null
            } ?: continue
            if (view.parent !== row.container) continue
            val fps = if (slot == Prefs.OUT_SLOT_READOUTS) row.fps else null
            if (fps?.parent === row.container) {
                row.container.removeView(fps)
            }
            row.container.removeView(view)
            insertBefore(row, view)
            if (fps != null) {
                insertBefore(row, fps)
            }
        }
    }

    /** The stacked SIM reading, or nothing when the signal is handed back. */
    private fun syncSignal(row: Row, a: StatusAppearance) {
        if (!a.drawsStackedSignal()) {
            remove(row, row.signal)
            row.signal = null
            return
        }
        val density = row.row.resources.displayMetrics.density
        val signal = inRow(row, row.signal) ?: run {
            remove(row, row.signal)
            OutSignalView(row.row.context).also {
                insertBefore(row, it)
                row.outOrderApplied = null
            }
        }
        row.signal = signal
        signal.host = row.state
        val rowHeight = row.row.height
        val reading = row.signalLevels
        OutSignalRenderer.outSignalLevels(
            a.dataSimOnly, row.state.mobileLevel,
            row.state.slotLevels, StatusState.sDataSlot, row.state.sims, reading,
        )
        // Each card's icon name states its level, even when telephony cannot answer.
        val native = nativeSlotLevels(row.container, row.nativeLevels)
        if (native != null && native.size >= 2) {
            // "Data SIM only" still means one row: reading the cards must not quietly
            // undo it by putting the second card back.
            if (a.dataSimOnly) {
                val slot = StatusState.sDataSlot
                if (slot in native.indices) {
                    reading[0] = native[slot]
                }
                reading[1] = -1
            } else if (!StatusState.slotEnabled(0) || !StatusState.slotEnabled(1)) {
                // Some ROMs keep both native child views after one SIM is disabled.
                val active = when {
                    StatusState.slotEnabled(0) -> 0
                    StatusState.slotEnabled(1) -> 1
                    else -> -1
                }
                reading[0] = native.getOrNull(active) ?: -1
                reading[1] = -1
            } else {
                reading[0] = native[0]
                reading[1] = native[1]
            }
        }
        reading[1] = a.secondaryReading(reading[1])
        val dataSlot = StatusState.sDataSlot
        val slots = row.state.slotLevels
        val dual = reading[1] >= 0
        val firstSlot = when {
            a.dataSimOnly -> dataSlot
            dual -> 0
            StatusState.slotHasRow(0, slots[0]) -> 0
            StatusState.slotHasRow(1, slots[1]) -> 1
            else -> dataSlot
        }
        val showType = !a.typeHideOnWifi || row.state.wifiLevel < 1
        val labelSlot = if (a.outsideDots() && dual) dataSlot else firstSlot
        // The last native type icon may belong to either card. Never copy it into both rows.
        signal.type = if (showType) row.state.slotTypes.getOrNull(labelSlot).orEmpty().ifEmpty {
            row.state.mobileType.takeIf { !dual && row.state.sims < 2 && it.isNotEmpty() }
        } else null
        signal.type2 = if (showType && dual && !a.outsideDots()) row.state.slotTypes[1].ifEmpty { null } else null
        signal.activityRow = SignalActivity.row(
            a.screenshotSignal && StatusState.sMobileDataEnabled,
            StatusState.sDataSlot, firstSlot, dual,
        )
        signal.bars = max(0, reading[0])
        signal.dots = reading[1]
        var height = (OutSignalRenderer.outSignalHeight(a, a.outSignalSize, density, dual) *
            a.statusIconScale).roundToInt().coerceAtLeast(1)
        // The reading is centred in the row, and its caption is drawn flush with its TOP,
        // so anything taller than the row overflows UPWARD first and the bar's top edge
        // eats the caption before it touches the bars. The row's own height is not the
        // bound: it reads 0 before the first layout, and a row can be taller than the part
        // of the bar that is actually visible. The status bar height is the hard bound, so
        // the clamp takes whichever of the two is present and smaller.
        val bar = barHeight(row.row)
        val ceiling = when {
            rowHeight > 0 && bar > 0 -> min(rowHeight, bar)
            rowHeight > 0 -> rowHeight
            else -> bar
        }
        if (ceiling > 0) {
            val maxSafe = (ceiling - 4f * density).toInt()
            if (maxSafe > 0) {
                height = min(height, maxSafe)
            }
        }
        val width = OutSignalRenderer.outSignalWidth(
            height, a, signal.type, signal.type2, dual, signal.activityRow,
        )
        val marginDp = if (a.outSignalMargin in 0..16) a.outSignalMargin else Prefs.DEF_OUT_SIGNAL_MARGIN
        size(signal, width, height, marginDp, 0, density)
        signal.visibility = View.VISIBLE
        StatusBarIconManager.release(signal)
    }

    /**
     * The level of each card in the native signal group, read off its icon.
     *
     * `setIconForView` names neither a SIM nor a slot, and telephony may refuse the
     * answer, but the group itself has one card per SIM and each card's icon is a
     * drawable whose resource name encodes the level (`stat_sys_signal_five_5_small`,
     * `signal_4`…). That is the mapping the status bar is drawing, so it cannot be
     * stale relative to what the user sees.
     *
     * Answered in the module's own 0..4 scale.
     */
    private fun nativeSlotLevels(root: View, levels: IntArray): IntArray? {
        if (!StatusBarIconManager.idsResolved || StatusBarIconManager.mobileGroupId == 0) return null
        val group = root.findViewById<ViewGroup>(StatusBarIconManager.mobileGroupId)
            ?: StatusBarIconManager.contentsViewGroup?.findViewById(StatusBarIconManager.mobileGroupId)
            ?: return null
        if (group.childCount < levels.size) return null
        for (i in levels.indices) {
            val card = group.getChildAt(i) as? ViewGroup ?: return null
            levels[i] = levelOfCard(card) ?: return null
        }
        return levels
    }

    /** One card's level, 0..4, or null when its icon cannot be read. */
    private fun levelOfCard(card: ViewGroup): Int? {
        var iconId = 0
        val signalId = StatusBarIconManager.mobileSignalId
        val icon = if (signalId != 0) card.findViewById<View>(signalId) else null
        if (icon is ImageView) {
            val drawable = icon.drawable
            if (drawable != null) {
                iconId = runCatching {
                    drawable.javaClass.getField("iconId").getInt(drawable)
                }.getOrDefault(0)
            }
        }
        if (iconId <= 0) {
            iconId = runCatching {
                card.javaClass.getField("mMobileStrengthId").getInt(card)
            }.getOrDefault(0)
        }
        if (iconId <= 0) return null
        val name = runCatching {
            card.resources.getResourceEntryName(iconId)
        }.getOrNull() ?: return null
        if (name.contains("signal_null")) return 0
        val five = REGEX_FIVE.find(name)
        val raw = if (five != null) {
            five.groupValues[1].toIntOrNull()
        } else {
            REGEX_SIGNAL.find(name)?.groupValues?.get(1)?.toIntOrNull()?.let { (it * 5 + 2) / 4 }
        } ?: return null
        return ((raw * 4 + 2) / 5).coerceIn(0, 4)
    }

    private class ActivePerfItem(
        val part: Int,
        val text: String,
        val isHighTemp: Boolean = false,
    )

    /**
     * Synchronises the out-of-ring performance readouts (Power, Temp, Current, FPS).
     *
     * Items are ordered by [StatusAppearance.perfOrder] (reflecting the sequence in which
     * they were enabled). At most two items stack in a single label:
     * - 1 item: single readout in group 1.
     * - 2 items: 2 stacked in group 1.
     * - 3 items: 2 stacked in group 1, 3rd alone in group 2.
     * - 4 items: 2 stacked in group 1, 2 stacked in group 2.
     */
    private fun syncPerfReadouts(row: Row, a: StatusAppearance) {
        if (!a.perfPairShown()) {
            removeLeftReadouts(row)
            remove(row, row.perf)
            remove(row, row.fps)
            row.perf = null
            row.fps = null
            return
        }
        val density = row.row.resources.displayMetrics.density

        val charging = StatusState.sChargingAttached
        val wattsWanted = (charging && (a.perfPower || (!a.glyph && a.hasRingPart(Prefs.PART_POWER)))) ||
            (!charging && (a.perfRunning || (!a.glyph && a.hasRingPart(Prefs.PART_RUNNING))))
        val wattsPart = if (charging) Prefs.PART_POWER else Prefs.PART_RUNNING
        val wattsInGlyph = a.glyph && a.placed(wattsPart)
        val showWatts = wattsWanted && !wattsInGlyph && !StatusState.sChargePowerW.isNaN()
        val powerItem = if (showWatts) {
            ActivePerfItem(wattsPart, String.format(Locale.US, "%.1fW", StatusState.sChargePowerW))
        } else null

        val tempWanted = !a.perfTempChargingOnly || charging
        val tempInGlyph = a.glyph && a.placed(Prefs.PART_TEMP)
        val showTemp = (a.perfTemp || (!a.glyph && a.hasRingPart(Prefs.PART_TEMP))) &&
            tempWanted && !tempInGlyph &&
            StatusState.sBatteryTempC != StatusState.TEMP_UNKNOWN
        val tempItem = if (showTemp) {
            ActivePerfItem(
                Prefs.PART_TEMP,
                "${StatusState.sBatteryTempC}\u00B0C",
                isHighTemp = a.roleColorsTemp && StatusState.sBatteryHot,
            )
        } else null

        val currentInGlyph = a.glyph && a.placed(Prefs.PART_CURRENT)
        val showCurrent = (a.perfCurrent || (!a.glyph && a.hasRingPart(Prefs.PART_CURRENT))) &&
            !currentInGlyph && StatusState.sCurrentUa != StatusState.CURRENT_UNKNOWN
        val currentText = if (showCurrent) StatusState.currentText(a.currentUnit, a.currentPositive) else null
        val currentItem = if (!currentText.isNullOrEmpty()) {
            ActivePerfItem(Prefs.PART_CURRENT, currentText)
        } else null

        val voltageInGlyph = a.glyph && a.placed(Prefs.PART_VOLTAGE)
        val voltageWanted = a.perfVoltage || (!a.glyph && a.hasRingPart(Prefs.PART_VOLTAGE))
        val showVoltage = voltageWanted && !voltageInGlyph && StatusState.sVoltageMv > 0
        val voltageText = if (showVoltage) StatusState.voltageText() else null
        val voltageItem = if (!voltageText.isNullOrEmpty()) {
            ActivePerfItem(Prefs.PART_VOLTAGE, voltageText)
        } else null

        val fpsWanted = a.perfFps || (!a.glyph && a.hasRingPart(Prefs.PART_FPS))
        val fpsInGlyph = a.glyph && a.drawsPart(Prefs.PART_FPS, row.state.level, row.state.charging, row.state.wifiLevel, row.state.mobileType, row.state.sims)
        val showFps = fpsWanted && !fpsInGlyph && StatusState.sFps > 0
        val fpsItem = if (showFps) {
            ActivePerfItem(Prefs.PART_FPS, StatusState.sFps.toString())
        } else null

        val signalInGlyph = a.glyph && a.placed(Prefs.PART_SIGNAL)
        val signalWanted = (a.perfSignal || (!a.glyph && a.hasRingPart(Prefs.PART_SIGNAL))) && !signalInGlyph
        val signalText = if (signalWanted) StatusState.signalText() else null
        val signalItem = if (!signalText.isNullOrEmpty()) {
            ActivePerfItem(Prefs.PART_SIGNAL, signalText)
        } else null

        // The headset battery is a reading like the rest: drawn inside the glyph when
        // there is one, in the strip otherwise, and stacked in the user's own order.
        val btLevel = StatusState.sBluetoothBatteryLevel
        val btWanted = a.perfBt || (!a.glyph && a.hasRingPart(Prefs.PART_BT))
        val btItem = if (btWanted && !(a.glyph && a.placed(Prefs.PART_BT)) && btLevel in 0..100) {
            ActivePerfItem(Prefs.PART_BT, "$btLevel%")
        } else null

        val activeList = ArrayList<ActivePerfItem>(7)
        for (id in a.perfOrder) {
            when (id) {
                Prefs.PERF_ITEM_POWER -> powerItem?.let { activeList.add(it) }
                Prefs.PERF_ITEM_TEMP -> tempItem?.let { activeList.add(it) }
                Prefs.PERF_ITEM_CURRENT -> currentItem?.let { activeList.add(it) }
                Prefs.PERF_ITEM_VOLTAGE -> voltageItem?.let { activeList.add(it) }
                Prefs.PERF_ITEM_FPS -> fpsItem?.let { activeList.add(it) }
                Prefs.PERF_ITEM_SIGNAL -> signalItem?.let { activeList.add(it) }
                Prefs.PERF_ITEM_BT -> btItem?.let { activeList.add(it) }
            }
        }

        val (left, right) = activeList.partition { a.readoutOnLeft(it.part) }
        row.perf = applyReadoutGroup(row, a, row.perf, right.take(2), density)
        row.fps = applyReadoutGroup(row, a, row.fps, right.drop(2).take(2), density)
        syncLeftReadouts(row, a, left, density)
    }

    private fun applyReadoutGroup(
        row: Row,
        a: StatusAppearance,
        existing: PerfLabel?,
        items: List<ActivePerfItem>,
        density: Float,
        leftStrip: LinearLayout? = null,
        leftSpacingDp: Int = 0,
    ): PerfLabel? {
        if (items.isEmpty()) {
            remove(row, existing)
            return null
        }
        val label = existing?.takeIf { it.parent === (leftStrip ?: row.container) } ?: run {
            remove(row, existing)
            PerfLabel(row.row.context).also {
                if (leftStrip != null) {
                    leftStrip.addView(it)
                } else {
                    insertBefore(row, it)
                    row.outOrderApplied = null
                }
            }
        }
        label.host = row.state
        val text = items.joinToString(PERF_BREAK.toString()) { it.text }
        applyTypeface(label, a.perfTypeWeight())
        val targetSize = perfTextSize(text, row, a, density)
        if (abs(label.textSize - targetSize) > 0.05f) {
            label.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetSize)
        }
        label.setLineSpacing(a.perfLineGap * density, 1f)

        val baseColor = StatusBarIconManager.foreground(label, row.state.foreground())
        val hot = if (items.any { it.isHighTemp }) {
            if (GlyphInk.isDarkBackground(baseColor)) a.highTempOnDark else a.highTempOnLight
        } else null
        val headset = if (items.any { it.part == Prefs.PART_BT })
            StatusIconPalette.headsetAlert(a, StatusState.sBluetoothBatteryLevel) else null
        if (label.text.toString() != text || label.headsetColor != headset || label.temperatureColor != hot) {
            label.headsetColor = headset
            label.temperatureColor = hot
            if (hot == null && headset == null) label.text = text
            else {
                val span = SpannableStringBuilder(text)
                var start = 0
                for (item in items) {
                    val end = start + item.text.length
                    val color = when {
                        item.isHighTemp -> hot
                        item.part == Prefs.PART_BT -> headset
                        else -> null
                    }
                    if (color != null) span.setSpan(ForegroundColorSpan(color), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    start = end + 1
                }
                label.text = span
            }
        }
        label.setTextColor(baseColor)
        val gap = if (leftStrip != null) {
            (maxOf(a.outSignalMargin, 2) + leftSpacingDp).coerceAtLeast(0)
        } else a.outSignalMargin
        size(label, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gap, 0, density)
        label.visibility = View.VISIBLE
        StatusBarIconManager.release(label)
        return label
    }
    /** The normal status bar lays its native clock out before the central icon area. */
    private fun syncLeftReadouts(row: Row, a: StatusAppearance, items: List<ActivePerfItem>, density: Float) {
        if (items.isEmpty()) {
            removeLeftReadouts(row)
            return
        }
        val clock = StatusBarIconManager.contentsOf(row.row)?.findViewById<View>(StatusBarIconManager.clockId)
        val parent = clock?.parent as? LinearLayout
        if (clock == null || parent == null || parent.orientation != LinearLayout.HORIZONTAL ||
            StatusBarIconManager.isKeyguardTree(clock)
        ) {
            removeLeftReadouts(row)
            return
        }
        val strip = row.leftReadouts?.takeIf { it.parent === parent } ?: run {
            removeLeftReadouts(row)
            LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val params = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                parent.addView(this, parent.indexOfChild(clock) + 1, params)
                row.leftReadouts = this
            }
        }
        val clockGap = if (clock.visibility == View.VISIBLE) 3 + a.statusLeftIconSpacing else 3
        size(strip, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, clockGap, density)
        strip.visibility = View.VISIBLE
        val groups = items.chunked(2)
        while (strip.childCount > groups.size) strip.removeViewAt(strip.childCount - 1)
        for ((index, group) in groups.withIndex()) {
            val spacing = if (index < groups.lastIndex) a.statusLeftIconSpacing else 0
            applyReadoutGroup(row, a, strip.getChildAt(index) as? PerfLabel, group, density, strip, spacing)
        }
    }

    private fun removeLeftReadouts(row: Row) {
        val strip = row.leftReadouts ?: return
        (strip.parent as? ViewGroup)?.removeView(strip)
        row.leftReadouts = null
    }

    /** The network type, when it is drawn outside the glyph. */
    private fun syncType(row: Row, a: StatusAppearance) {
        if (!a.standaloneType() || StatusState.airplaneMode()) {
            StatusBarIconManager.settleNativeTypes(row.container, false)
            remove(row, row.type)
            row.type = null
            return
        }
        val density = row.row.resources.displayMetrics.density
        val label = inRow(row, row.type) ?: run {
            remove(row, row.type)
            OutTypeLabel(row.row.context).also {
                insertBefore(row, it)
                row.outOrderApplied = null
            }
        }
        row.type = label
        label.host = row.state
        val text = row.state.mobileType
        val hiddenOnWifi = a.typeHideOnWifi && row.state.wifiLevel >= 1
        StatusBarIconManager.settleNativeTypes(row.container, hiddenOnWifi || text.isNotEmpty())
        if (text.isEmpty() || hiddenOnWifi) {
            StatusBarIconManager.hide(label)
            return
        }
        if (text != label.text.toString() || label.suffixScale != a.typeSuffixScale) {
            applyOutTypeText(label, text, a.typeSuffixScale)
        }
        applyTypeface(label, a.typeWeight)
        val textSize = (a.outTypeSize * density * a.statusIconScale).roundToInt().toFloat()
        if (label.textSize != textSize) label.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize)
        label.setTextColor(row.state.foreground())
        size(
            label, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            a.outSignalMargin, 0, density,
        )
        label.visibility = View.VISIBLE
        StatusBarIconManager.release(label)
    }

    private fun syncBatteryIcon(row: Row, a: StatusAppearance) {
        // Save the unscaled, native body size before settle() hides the native icon.
        rememberNativeBatteryBox(row)
        if (a.drawsCustomBattery() && row.state.level < 0) row.state.refresh()
        val customBattery = a.drawsCustomBattery() && row.state.level in 0..100
        val nativeTint = if (a.enabled && !a.glyph && a.showBatteryIndicator && !customBattery) {
            StatusIconPalette.chargeColor(a, row.state.chargeMode, row.state.level, row.state.low, row.state.powerSave)
                ?: StatusIconPalette.presetColor(a.batteryIconColor)
                ?: if (a.batteryGreenAbove20) Prefs.COLOR_BATTERY_CHARGING else 0
        } else {
            0
        }
        SystemBarHook.updateNativeBatteryTint(row, nativeTint)
        val factor = a.batteryIconScale / 100f * a.statusIconScale
        val density = row.row.resources.displayMetrics.density
        val barHeight = barHeight(row.row)
        if (!customBattery) {
            removeVerticalBattery(row)
            val nativeHeight = row.battery.measuredHeight
            val fit = if (nativeHeight > 0 && barHeight > 0) barHeight.toFloat() / nativeHeight else factor
            val scale = if (!a.glyph && a.showBatteryIndicator && factor != 1f) min(factor, fit) else 1f
            StatusBarIconScale.apply(row.battery, scale)
            return
        }
        StatusBarIconScale.restore(row.battery)
        val view = inRow(row, row.verticalBattery) ?: StandaloneBatteryView(row.row.context).also {
            remove(row, row.verticalBattery)
            row.verticalBattery = null
            insertBefore(row, it)
            row.verticalBattery = it
            row.outOrderApplied = null
        }
        view.iconShape = a.decor[Decor.BatteryShape]
        view.vertical = BatteryIconShape.vertical(view.iconShape, a.batteryIconVertical)
        view.followSystemColors = a.decor.on(Decor.BatteryFollowSystem)
        view.greenAbove20 = a.batteryGreenAbove20
        view.iconColor = a.batteryIconColor
        val heightScale = if (view.vertical) 0.8f else 1f
        val baseHeight = if (view.vertical) StandaloneBatteryView.VERTICAL_HEIGHT_DP * 0.9f
            else StandaloneBatteryView.HORIZONTAL_HEIGHT_DP.toFloat()
        val baseWidth = BatteryIconShape.width(view.vertical, view.iconShape)
        val desiredHeight = baseHeight * heightScale * density * factor
        val rowHeight = row.container.height.takeIf { it > 0 } ?: barHeight
        val ceiling = if (barHeight > 0 && rowHeight > 0) min(barHeight, rowHeight) else maxOf(barHeight, rowHeight)
        val h = if (view.iconShape == 0) {
            // Preserve the previous size for the legacy vertical mode.
            if (ceiling > 0) min(desiredHeight, ceiling.toFloat()) else desiredHeight
        } else BatteryIconSize.fitHeight(
            desiredHeight, baseWidth.toFloat(), baseHeight, density, factor,
            row.nativeBatteryWidth, row.nativeBatteryHeight, ceiling,
        )
        val w = h * baseWidth / baseHeight
        val params = view.layoutParams as? LinearLayout.LayoutParams
        val width = w.roundToInt()
        val height = h.roundToInt()
        if (params == null || params.width != width || params.height != height || params.gravity != Gravity.CENTER_VERTICAL) {
            view.layoutParams = (params ?: LinearLayout.LayoutParams(width, height)).apply {
                this.width = width
                this.height = height
                gravity = Gravity.CENTER_VERTICAL
            }
        }
        view.visibility = View.VISIBLE
    }

    private fun rememberNativeBatteryBox(row: Row) {
        val visual = row.nativeBatteryBody ?: StatusBarIconManager.nativeBatteryBody(row.battery)?.also {
            row.nativeBatteryBody = it
        } ?: return
        val params = visual.layoutParams
        // While the native icon is GONE, its fixed XML slot is valid even at first boot or after rotation.
        val measured = row.battery.visibility != View.GONE
        val w = if (measured && visual.measuredWidth > 0) visual.measuredWidth else params?.width ?: 0
        val h = if (measured && visual.measuredHeight > 0) visual.measuredHeight else params?.height ?: 0
        if (w > 0 && h > 0) {
            row.nativeBatteryWidth = (w - visual.paddingLeft - visual.paddingRight).coerceAtLeast(1)
            row.nativeBatteryHeight = (h - visual.paddingTop - visual.paddingBottom).coerceAtLeast(1)
        }
    }

    private fun removeVerticalBattery(row: Row) {
        val view = row.verticalBattery ?: return
        remove(row, view)
        row.verticalBattery = null
        row.outOrderApplied = null
    }

    private fun removeBatteryIcon(row: Row) {
        removeVerticalBattery(row)
        StatusBarIconScale.restore(row.battery)
    }

    /** Inserts [view] before the battery or merged glyph. */
    private fun insertBefore(row: Row, view: View) {
        val anchor: View = row.glyph ?: row.verticalBattery ?: row.battery
        val at = row.container.indexOfChild(anchor)
        val lp = view.layoutParams ?: LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        row.container.addView(view, if (at < 0) row.container.childCount else at, lp)
    }

    /**
     * Places one out-of-ring view in the row.
     *
     * The gaps are given in dp and converted here, so the three call sites cannot round
     * them differently. A row adds both sides of a neighbouring pair, which is why every
     * view here sets an end margin and leaves the start at zero except the type label.
     */
    private fun size(view: View, width: Int, height: Int, gapEndDp: Int, gapStartDp: Int, density: Float) {
        val lp = view.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(width, height)
        val endMargin = (gapEndDp * density).roundToInt()
        val startMargin = StatusIconSpacing.withRightSpacing(view, (gapStartDp * density).roundToInt())
        if (lp.width == width && lp.height == height &&
            lp.marginEnd == endMargin && lp.marginStart == startMargin &&
            lp.gravity == Gravity.CENTER_VERTICAL
        ) {
            return
        }
        lp.width = width
        lp.height = height
        lp.gravity = Gravity.CENTER_VERTICAL
        lp.marginEnd = endMargin
        lp.marginStart = startMargin
        view.layoutParams = lp
    }

    /**
     * [view] when it is still a child of the row, `null` when the host took it away.
     *
     * The host re-inflates and re-themes the container without telling us, and it removes
     * our children on the way. The field then still points at a parentless view, and every
     * `if (view == null)` mount check kept answering "already mounted" - the glyph, the
     * signal reading, the readouts and the type label stayed gone until the row object
     * itself was rebuilt.
     */
    private fun <T : View> inRow(row: Row, view: T?): T? = view?.takeIf { it.parent === row.container }

    private fun remove(row: Row, view: View?) {
        if (view == null) return
        try {
            row.container.removeView(view)
        } catch (ignored: Throwable) {
            // already gone
        }
    }

    private fun unmountOutViews(row: Row) {
        removeLeftReadouts(row)
        remove(row, row.signal)
        remove(row, row.perf)
        remove(row, row.type)
        remove(row, row.fps)
        row.signal = null
        row.perf = null
        row.type = null
        row.fps = null
        row.outOrderApplied = null
    }

    private fun applyTypeface(view: TextView, weight: Int) {
        val face = GlyphInk.typefaceFor(weight)
        if (view.typeface !== face) {
            view.typeface = face
        }
    }

    /**
     * Sets the label's text, shrinking a trailing "A" when the user asked for it.
     *
     * A `SpannableStringBuilder` with a [RelativeSizeSpan] rather than two draws: this
     * is a real `TextView`, so the platform lays the runs out and keeps them on one
     * baseline for free.
     */
    private fun applyOutTypeText(label: OutTypeLabel, text: String, scalePercent: Int) {
        if (!IconGeometry.hasShrunkSuffix(text, scalePercent)) {
            label.text = text
        } else {
            val span = SpannableStringBuilder(text)
            val at = text.length - 1
            span.setSpan(
                RelativeSizeSpan(scalePercent / 100f),
                at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            label.text = span
        }
        label.suffixScale = scalePercent
    }

    private fun perfLines(text: String): Int {
        var lines = 1
        for (ch in text) {
            if (ch == PERF_BREAK) lines++
        }
        return lines
    }

    private fun perfLineHeight(size: Float, weight: Int, gapDp: Float = 0f, density: Float = 0f): Float {
        PERF_PROBE.typeface = GlyphInk.typefaceFor(weight)
        PERF_PROBE.textSize = size
        val metrics = PERF_PROBE.fontMetrics
        return metrics.descent - metrics.ascent + gapDp * density
    }

    /**
     * The text size for the readout, fitted to what the row actually leaves.
     *
     * The user's size multiplier is the *request*, not the answer: past a point the
     * reading is taller than the icon it stands beside (one line) or than both lines
     * together, and drawing it anyway ran it out of the status bar. The requested size
     * is therefore scaled down proportionally until it fits, and never below
     * [PERF_MIN_SIZE_RATIO] of the base so an unmeasured row cannot make it illegible.
     */
    private fun perfTextSize(text: String, row: Row, a: StatusAppearance, density: Float): Float {
        val base = PERF_TEXT_BASE_DP * density
        val lines = perfLines(text).coerceAtLeast(1)
        val requested = base * a.perfFit()
        val gapDp = a.perfLineGap.toFloat()
        val lineHeight = perfLineHeight(requested, a.perfTypeWeight(), gapDp, density)
        if (lineHeight <= 0f) return requested
        val room = row.row.height.toFloat().takeIf { it > 0f } ?: Float.MAX_VALUE
        if (room == Float.MAX_VALUE) return requested
        val needed = lineHeight * lines
        val fitted = if (needed > room) requested * (room / needed) else requested
        return max(base * PERF_MIN_SIZE_RATIO, fitted)
    }

    fun checkCapsuleAvoidance(rowView: ViewGroup) {
        if (suppressed) return
        val isCapsule = (Refl.get(sIsCapsuleShownField, rowView) as? Boolean) ?: false
        val isColored = (Refl.get(sIsColoredCapsuleShownField, rowView) as? Boolean) ?: false
        val right = (Refl.get(sCapsuleRightField, rowView) as? Number)?.toInt() ?: 0
        val isShown = (isCapsule || isColored) && right > 0
        handleCapsuleAvoidance(rowView, isShown, right)
    }

    fun handleCapsuleAvoidance(rowView: ViewGroup, isShown: Boolean, capsuleRight: Int) {
        val row = find(rowView) ?: return
        applyCapsuleVisibility(row, if (isShown) capsuleRight else 0)
    }

    // Layout passes own visibility only. getLocationOnScreen already includes
    // the burn-in translation, which must survive the next layout.
    internal fun applyCapsuleVisibility(row: Row, capsuleRight: Int) {
        row.lastAvoidBound = capsuleRight
        val avoidBound = capsuleRight + (4f * row.row.resources.displayMetrics.density).toInt()
        fun update(view: View?) {
            if (view == null || view.parent !== row.container) return
            if (capsuleRight > 0) {
                view.getLocationOnScreen(row.capsuleLocation)
            }
            view.alpha = if (capsuleRight > 0 && row.capsuleLocation[0] < avoidBound) 0f else 1f
        }
        update(row.signal)
        update(row.type)
        update(row.perf)
        update(row.fps)
        update(row.glyph)
        update(row.verticalBattery)
    }

    private fun usesSharedIconShift(row: Row, a: StatusAppearance): Boolean =
        a.enabled && !suppressed && a.antiBurnIn && a.screenshotSignal && inRow(row, row.signal) != null

    private fun applySharedIconShift(row: Row, enabled: Boolean) {
        val container = row.container
        if (enabled && !row.rightGroupShiftActive) {
            // Clear old per-icon offsets when switching styles. One transform
            // now moves the whole right-hand strip without changing any layout.
            resetIndividualBurnIn(row)
        }
        row.rightGroupShiftActive = enabled
        val shift = if (enabled) sharedSignalShift.offset * container.resources.displayMetrics.density else 0f
        val current = container.translationX
        val target = row.rightGroupShift.update(current, shift)
        if (target != current) container.translationX = target
    }

    private fun applyBurnInStep(row: Row) {
        val cell = BURN_IN_CELLS[row.burnInIndex % BURN_IN_CELLS.size]
        row.burnInIndex++
        val density = row.row.resources.displayMetrics.density
        val step = 1f * density
        val views = listOfNotNull(row.glyph, row.signal, row.type, row.perf, row.fps)
        val p = row.container
        val appearance = ModuleConfig.appearance()
        if (usesSharedIconShift(row, appearance)) {
            if (sharedSignalShift.advance(android.os.SystemClock.uptimeMillis())) {
                for (host in snapshot()) {
                    applySharedIconShift(host, enabled = usesSharedIconShift(host, appearance))
                    if (host.lastAvoidBound > 0) applyCapsuleVisibility(host, host.lastAvoidBound)
                }
            }
            return
        }
        applySharedIconShift(row, enabled = false)
        for (v in views) {
            if (v.parent !== p) continue
            var dx = cell.first * step
            var dy = cell.second * step
            if (p.width > 0 && p.height > 0 && v.width > 0 && v.height > 0) {
                val minX = (p.paddingLeft - v.left).toFloat()
                val maxX = (p.width - p.paddingRight - v.right).toFloat()
                dx = if (minX > maxX) 0f else dx.coerceIn(minX, maxX)
                val minY = (p.paddingTop - v.top).toFloat()
                val maxY = (p.height - p.paddingBottom - v.bottom).toFloat()
                dy = if (minY > maxY) 0f else dy.coerceIn(minY, maxY)
            }
            v.translationX = dx
            v.translationY = dy
        }
        if (row.lastAvoidBound > 0) applyCapsuleVisibility(row, row.lastAvoidBound)
    }

    fun resetBurnIn(row: Row) {
        applySharedIconShift(row, enabled = false)
        resetIndividualBurnIn(row)
    }

    private fun resetIndividualBurnIn(row: Row) {
        val views = listOfNotNull(row.glyph, row.signal, row.type, row.perf, row.fps)
        for (v in views) {
            if (v.parent === row.container) {
                v.translationX = 0f
                v.translationY = 0f
            }
        }
    }

    fun onScreenStateChanged(screenOn: Boolean) {
        if (!screenOn) {
            for (row in snapshot()) {
                row.cancelBurnIn()
            }
        } else {
            val a = ModuleConfig.appearance()
            refreshShown()
            for (row in snapshot()) row.updateBurnIn(a)
            invalidateAll()
        }
    }

    /**
     * Repaints the hosts that show the headset level, once per frame at most.
     *
     * TWS earbuds and their case report separately, so one connection can move the
     * level several times within a frame. The full resync behind [invalidateAll] is
     * heavier than the reading: it polls telephony and rebuilds every readout row.
     * Only the glyph is invalidated unless the level is also drawn in the strip, and
     * the posted flag folds the burst into a single pass.
     */
    @Volatile
    private var btRedrawPosted = false

    fun invalidateBluetooth() {
        if (!BarVisibility.shown || suppressed) {
            SystemUiHook.markRepaintPending()
            return
        }
        synchronized(this) {
            if (btRedrawPosted) return
            btRedrawPosted = true
        }
        Handler(Looper.getMainLooper()).post {
            synchronized(this) { btRedrawPosted = false }
            val a = ModuleConfig.appearance()
            if (!a.enabled) return@post
            val inStrip = a.perfBt || (!a.glyph && a.hasRingPart(Prefs.PART_BT))
            for (row in snapshot()) {
                if (inStrip) syncPerfReadouts(row, a)
                row.glyph?.invalidate()
                row.row.invalidate()
            }
        }
    }

    /** Flow direction is paint-only; the data SIM and signal levels are synced separately. */
    fun invalidateSignalActivity() {
        for (row in snapshot()) row.signal?.invalidate()
    }

    /**
     * Repaints every reading from the live state.
     *
     * Skipped entirely while the bar is hidden: nothing painted into an undrawn row
     * reaches a display, and [StatusState.refresh] behind it polls telephony - a binder
     * round trip per call - which is exactly the work that must not run for a bar
     * nobody is looking at. [StatusHooks.invalidateHosts] records the miss and replays
     * one repaint when the bar comes back, so nothing stays stale.
     */
    fun invalidateAll() {
        if (!BarVisibility.shown || suppressed) {
            SystemUiHook.markRepaintPending()
            return
        }
        val a = ModuleConfig.appearance()
        for (row in snapshot()) {
            row.state.refresh()
            if (a.stackedOut() && row.signal != null) {
                syncSignal(row, a)
            }
            if (a.standaloneType() || row.type != null) {
                syncType(row, a)
            }
            if (a.perfPairShown()) {
                syncPerfReadouts(row, a)
            }
            refreshTint(row)
            // The capsule's width follows the placement, not the live readings; this only
            // requests a layout on the rare refresh that actually changed it.
            row.glyph?.refreshCapsuleWidth()
            row.row.invalidate()
        }
    }

    /** Tint belongs to each visible component's geometry in its own bar tree. */
    private fun refreshTint(row: Row) {
        val glyphHost = row.glyph ?: row.row
        row.state.ink = StatusBarIconManager.foreground(glyphHost, row.state.foreground())
        val appearance = ModuleConfig.appearance()
        row.bar?.update(appearance, row.state)
        row.glyph?.invalidate()
        row.verticalBattery?.let {
            it.chargeTint = StatusIconPalette.chargeColor(
                appearance, row.state.chargeMode, row.state.level, row.state.low, row.state.powerSave,
            )
            it.level = row.state.level
            it.charging = row.state.charging
            it.powerSave = row.state.powerSave
            it.low = row.state.low
            it.showNumber = StatusBarIconManager.batteryShowsNumber(row.battery, it.iconShape != 0)
            it.foreground = StatusBarIconManager.foreground(it, row.state.foreground())
            it.contentDescription = row.battery.contentDescription
            it.invalidate()
        }
        row.signal?.let {
            it.foreground = StatusBarIconManager.foreground(it, row.state.foreground())
            it.invalidate()
        }
        row.perf?.let { it.setTextColor(StatusBarIconManager.foreground(it, row.state.foreground())) }
        row.fps?.let { it.setTextColor(StatusBarIconManager.foreground(it, row.state.foreground())) }
        row.type?.let { it.setTextColor(StatusBarIconManager.foreground(it, row.state.foreground())) }
    }

    @SuppressLint("InternalInsetResource")
    private fun barHeight(view: View): Int {
        StatusBarHeightHook.currentHeight(view.context)?.let { return it }
        val res = view.resources
        val id = Refl.resId(res, "status_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else view.height
    }

    private fun idView(root: View, name: String): View? {
        val res = root.resources ?: return null
        val id = Refl.resId(res, name)
        return if (id != 0) root.findViewById(id) else null
    }

    private val burnInHandler by lazy { Handler(Looper.getMainLooper()) }

    /** One status-bar icon row and everything the module put in it. */
    internal class Row(
        /** `HwSystemIcons`, the row that owns the whole right-hand group. */
        val row: ViewGroup,
        /** The plain `LinearLayout` that actually holds the icons and the battery. */
        val container: ViewGroup,
        val battery: View,
        val state: StatusState,
    ) {
        var glyph: GlyphView? = null
        var verticalBattery: StandaloneBatteryView? = null
        var nativeBatteryBody: View? = null
        var nativeBatteryWidth = 0
        var nativeBatteryHeight = 0
        var nativeBatteryTint = 0
        var bar: BatteryBar? = null
        var signal: OutSignalView? = null
        // Main-thread scratch buffers. Both readers overwrite every slot before use.
        val signalLevels = IntArray(StatusState.SIM_SLOTS)
        val nativeLevels = IntArray(StatusState.SIM_SLOTS)
        var perf: PerfLabel? = null
        var leftReadouts: LinearLayout? = null

        /**
         * The frame rate, in a view of its own.
         *
         * It is a reading like the wattage, but it is never stacked into the readouts'
         * two lines: that strip is sized to hold a watt and a temperature, and a third
         * line would shrink all three. A reading that cannot stack gets its own view.
         */
        var fps: PerfLabel? = null
        var type: OutTypeLabel? = null

        /** Last measurement inputs the glyph was measured for; any change re-measures. */
        var lastMeasureKey: Int = Int.MIN_VALUE

        // Main-thread callbacks for inflation, layout and preference changes share
        // one task. Never let a queued task remount children after drop().
        private var syncPosted = false
        private var needsLayout = false
        private val syncTask = Runnable {
            syncPosted = false
            val relayout = needsLayout
            needsLayout = false
            if (find(row) !== this || battery.parent !== container) return@Runnable
            syncRow(this)
            if (relayout) {
                row.requestLayout()
                row.invalidate()
            }
        }

        fun scheduleSync(relayout: Boolean = false) {
            needsLayout = needsLayout || relayout
            if (!syncPosted) syncPosted = row.post(syncTask)
        }

        fun cancelSync() {
            row.removeCallbacks(syncTask)
            syncPosted = false
            needsLayout = false
        }

        /** The out-of-ring order the views were last arranged in. */
        var outOrderApplied: IntArray? = null

        var lastAvoidBound: Int = -1
        val capsuleLocation = IntArray(2)
        var burnInIndex = 0

        // Visibility-change listeners registered in watchVisibility(); retained so drop() can
        // remove them and prevent accumulation when the same row is re-registered.
        var attachListener: View.OnAttachStateChangeListener? = null
        var layoutListener: View.OnLayoutChangeListener? = null
        var windowVisibilityListener: ViewTreeObserver.OnWindowVisibilityChangeListener? = null
        var observer: WeakReference<ViewTreeObserver>? = null
        var rightGroupShiftActive = false
        val rightGroupShift = GroupHorizontalShift()
        private var burnInPosted = false
        private fun canShift(a: StatusAppearance) = a.enabled && a.antiBurnIn && !suppressed &&
            ScreenStateTracker.isScreenOn && BarVisibility.shown

        private val burnInTask = Runnable {
            burnInPosted = false
            val a = ModuleConfig.appearance()
            if (canShift(a) && row.isShown) applyBurnInStep(this)
            updateBurnIn(a)
        }

        // Layout changes may arrive every second. Keep the original deadline.
        fun updateBurnIn(a: StatusAppearance) {
            if (!canShift(a)) {
                cancelBurnIn()
                if (!a.antiBurnIn) sharedSignalShift.reset()
                if (!a.antiBurnIn && burnInIndex != 0) {
                    resetBurnIn(this)
                    burnInIndex = 0
                }
            } else if (!burnInPosted) {
                burnInPosted = burnInHandler.postDelayed(burnInTask, Prefs.BURN_IN_INTERVAL_MS)
            }
        }

        fun cancelBurnIn() {
            if (burnInPosted) burnInHandler.removeCallbacks(burnInTask)
            burnInPosted = false
        }
    }
}
