package io.github.odomu.honorduo.hook.core

import android.util.Log
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.BuildConfig
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.StatusAppearance
import java.lang.reflect.Method
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Notification rows also appear on the lock screen and in heads-up banners. */
internal object NotificationCards {
    private const val ROW_PACKAGE = "com.android.systemui.statusbar.notification.row."
    private val rows = WeakHashMap<ViewGroup, Card>()
    private var backgroundClass: Class<*>? = null
    private var targets: Targets? = null
    private var updateRadius: Method? = null
    private var setRadius: Method? = null
    private var current: Style? = null
    private var retryPending = false
    private var activeStack: WeakReference<ViewGroup>? = null
    private var stackExpanded = false

    // The controller can report collapsed before the scrolling stack reaches zero height.
    // Keep the already-styled rows until the native expansion state actually ends.
    internal fun keepDuringCollapse(panelExpanded: Boolean, headsUp: Boolean, stackExpanded: Boolean, wasStyled: Boolean): Boolean =
        !headsUp && (panelExpanded || (stackExpanded && wasStyled))

    internal data class Style(val radiusDp: Int, val transparency: Int)

    // The media player is a sibling of notification rows. Only its backing view
    // belongs to the notification shade, not the album art or playback controls.
    internal class Targets(private val row: Class<*>, private val media: Class<*>?) {
        private val nestedRows = Refl.methodNamed(row, "getAttachedChildren", 0)
        private val normal = Refl.field(row, "mBackgroundNormal")
        private val mediaNormal = Refl.field(media, "mBackgroundNormal")
        private val mediaBackground = Refl.methodNamed(media, "getMediaBackgroundView", 0)

        fun background(view: ViewGroup): View? = if (media?.isInstance(view) == true) {
            (Refl.invoke(mediaBackground, view) ?: Refl.get(mediaNormal, view)) as? View
        } else Refl.get(normal, view) as? View

        fun visit(stack: ViewGroup, accept: (ViewGroup) -> Unit) {
            for (index in 0 until stack.childCount) {
                val view = stack.getChildAt(index) as? ViewGroup ?: continue
                if (media?.isInstance(view) == true) {
                    accept(view)
                    continue
                }
                if (!row.isInstance(view)) continue
                accept(view)
                val grouped = Refl.invoke(nestedRows, view) as? List<*> ?: continue
                for (child in grouped) if (child is ViewGroup && row.isInstance(child)) accept(child)
            }
        }
    }

    internal fun style(a: StatusAppearance, panelExpanded: Boolean = ScopeTracker.panelExpanded): Style? {
        // MagicOS reports type 5 between pages. Neither page is active then, but the
        // cards are already visible. Keep them styled until the whole panel collapses.
        if (!panelExpanded) return null
        val d = a.decor
        if (!d.on(Decor.ShadeCardStyle) || ScopeTracker.panelExclusions(a.effectiveScope) and Prefs.SCOPE_BIT_SHADE != 0) return null
        return Style(d[Decor.ShadeCardRadius], d[Decor.ShadeCardTransparency])
    }

    fun install(module: XposedModule, cl: ClassLoader): Int {
        val row = Refl.cls(ROW_PACKAGE + "ExpandableNotificationRow", cl) ?: return 0
        val concrete = Refl.cls(ROW_PACKAGE + "HnExpandableNotificationRow", cl) ?: row
        val outline = Refl.cls(ROW_PACKAGE + "ExpandableOutlineView", cl) ?: return 0
        val media = Refl.cls("com.android.systemui.statusbar.notification.stack.HnMediaContainerView", cl)
            ?.takeIf { outline.isAssignableFrom(it) }
        targets = Targets(row, media)
        backgroundClass = Refl.cls(ROW_PACKAGE + "NotificationBackgroundView", cl) ?: return 0
        updateRadius = Refl.methodNamed(outline, "updateMaxRadius", 0) ?: return 0
        setRadius = Refl.methodNamed(outline, "setMaxRadius", 1) ?: return 0
        var n = hookLifecycle(module, concrete, "notification")
        val stack = Refl.cls("com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout", cl)
        val expanded = Refl.method(stack, "setIsExpanded", Boolean::class.javaPrimitiveType!!)
        n += SystemUiHook.hook(module, expanded, "honorduox-shade-expansion-end") { chain ->
            val result = chain.proceed()
            val view = chain.thisObject as? ViewGroup ?: return@hook result
            val now = chain.getArg(0) == true
            // Native calls this from its height update. No traversal or refresh when unchanged.
            if (activeStack?.get() !== view || stackExpanded != now) {
                activeStack = WeakReference(view)
                stackExpanded = now
                if (current != null && !now) refresh(ModuleConfig.appearance())
            }
            result
        }
        n += SystemUiHook.hook(module, setRadius, "honorduox-notification-native-radius") { chain ->
            val view = chain.thisObject as? ViewGroup
            val selected = current
            if (view != null && selected != null && rows.containsKey(view)) {
                val px = selected.radiusDp * view.resources.displayMetrics.density
                chain.proceed(arrayOf<Any>(px))
            } else chain.proceed()
        }
        if (media != null) n += hookLifecycle(module, media, "shade-media")
        // MagicOS recalculates the native radius on density, font and system corner
        // changes without necessarily reattaching the row. Restore only a tracked row.
        n += SystemUiHook.hook(module, updateRadius, "honorduox-notification-radius") { chain ->
            val result = chain.proceed()
            val view = chain.thisObject as? ViewGroup ?: return@hook result
            val style = current ?: return@hook result
            val card = rows[view] ?: return@hook result
            card.invalidateRadius()
            apply(view, card, style)
            result
        }
        return n
    }

    private fun hookLifecycle(module: XposedModule, type: Class<*>, id: String): Int {
        val attach = Refl.methodNamed(type, "onAttachedToWindow", 0) ?: return 0
        val detach = Refl.methodNamed(type, "onDetachedFromWindow", 0) ?: return 0
        // Never install a media hook on a shared framework superclass.
        if (attach.declaringClass.classLoader == null || detach.declaringClass.classLoader == null) return 0
        val n = SystemUiHook.hook(module, attach, "honorduox-$id-attach") { chain ->
            val result = chain.proceed()
            val view = chain.thisObject as? ViewGroup ?: return@hook result
            if (type.isInstance(view)) current?.let { apply(view, rows.getOrPut(view) { Card() }, it) }
            result
        }
        return n + SystemUiHook.hook(module, detach, "honorduox-$id-detach") { chain ->
            val view = chain.thisObject as? ViewGroup
            if (view != null && type.isInstance(view)) rows.remove(view)?.let { apply(view, it, null) }
            chain.proceed()
        }
    }

    fun refresh(a: StatusAppearance) {
        val retaining = keepDuringCollapse(ScopeTracker.panelExpanded, ScopeTracker.headsUpActive,
            stackExpanded && activeStack?.get()?.isAttachedToWindow == true, current != null)
        val next = style(a, retaining)
        val retryOnly = current == next
        if (retryOnly && !retryPending) return
        retryPending = false
        if (retryOnly) {
            if (next != null) rows.forEach { (row, card) ->
                if (card.needsRetry) apply(row, card, next)
            }
            return
        }
        val opening = current == null && next != null
        current = next
        if (opening) {
            // Existing rows can predate the attach listener. Only walk the notification
            // list and grouped children once per pull-down, never on a page switch.
            PanelBackdrop.forEachColumn { column ->
                val id = Refl.resId(column.resources, "notification_stack_scroller", cl = column.javaClass.classLoader)
                val stack = if (id > 0) column.rootView.findViewById<View>(id) as? ViewGroup else null
                if (stack != null) {
                    activeStack = WeakReference(stack)
                    stackExpanded = Refl.get(Refl.field(stack.javaClass, "mIsExpanded"), stack) == true
                    targets?.visit(stack) { row -> rows.getOrPut(row) { Card() } }
                }
            }
        }
        rows.forEach { (row, card) -> apply(row, card, next) }
        if (next == null) rows.clear()
    }

    private fun apply(row: ViewGroup, card: Card, style: Style?, retry: Boolean = true) {
        val background = backgroundClass ?: return
        runCatching {
            card.update(row, style, background, targets?.background(row)) {
                if (style == null) checkNotNull(updateRadius).invoke(row)
                else checkNotNull(setRadius).invoke(row, style.radiusDp * row.resources.displayMetrics.density)
            }
        }.onFailure {
            card.clear()
            if (style != null && card.needsRetry) retryPending = true
            if (retry && style != null && card.needsRetry) {
                row.postOnAnimation {
                    // The row may have been detached, reused as a banner, or restyled.
                    if (row.isAttachedToWindow && rows[row] === card && current == style && card.needsRetry) {
                        apply(row, card, style, retry = false)
                    }
                }
            }
            if (BuildConfig.DEBUG) Log.w("HonorDuoXCards", "Could not apply notification style", it)
        }
    }

    internal class Card {
        private val backgrounds = PanelBackgrounds()
        var radiusDp: Int? = null
            private set
        var needsRetry = false
            private set

        fun update(row: ViewGroup, style: Style?, background: Class<*>, normal: View? = null, refreshRadius: () -> Unit) {
            if (needsRetry || radiusDp != style?.radiusDp) {
                // Synchronous callbacks read the requested radius. Roll it back
                // on failure so it never counts as a successful application.
                val previous = radiusDp
                radiusDp = style?.radiusDp
                needsRetry = false
                try {
                    refreshRadius()
                    row.invalidateOutline()
                } catch (failure: Throwable) {
                    radiusDp = previous
                    needsRetry = true
                    throw failure
                }
            }
            // Honor can put the normal background inside a swipe container.
            backgrounds.update(style?.transparency ?: 0) {
                if (normal != null && background.isInstance(normal)) layer(normal)
                for (index in 0 until row.childCount) {
                    val child = row.getChildAt(index)
                    if (child !== normal && background.isInstance(child)) layer(child)
                }
            }
        }

        fun invalidateRadius() { radiusDp = null }

        fun clear() = backgrounds.clear()
    }
}
