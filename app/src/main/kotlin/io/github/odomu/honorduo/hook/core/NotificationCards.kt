package io.github.odomu.honorduo.hook.core

import android.util.Log
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.BuildConfig
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

/** Notification rows also appear on the lock screen and in heads-up banners. */
internal object NotificationCards {
    private const val ROW_PACKAGE = "com.android.systemui.statusbar.notification.row."
    private val rows = WeakHashMap<ViewGroup, Card>()
    private var backgroundClass: Class<*>? = null
    private var rowClass: Class<*>? = null
    private var nestedRows: Method? = null
    private var normal: Field? = null
    private var updateRadius: Method? = null
    private var setRadius: Method? = null
    private var current: Style? = null

    internal data class Style(val radiusDp: Int, val transparency: Int)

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
        rowClass = row
        nestedRows = Refl.methodNamed(row, "getAttachedChildren", 0)
        normal = Refl.field(row, "mBackgroundNormal")
        val concrete = Refl.cls(ROW_PACKAGE + "HnExpandableNotificationRow", cl) ?: row
        val outline = Refl.cls(ROW_PACKAGE + "ExpandableOutlineView", cl) ?: return 0
        backgroundClass = Refl.cls(ROW_PACKAGE + "NotificationBackgroundView", cl) ?: return 0
        updateRadius = Refl.methodNamed(outline, "updateMaxRadius", 0) ?: return 0
        setRadius = Refl.methodNamed(outline, "setMaxRadius", 1) ?: return 0
        val attach = Refl.methodNamed(concrete, "onAttachedToWindow", 0) ?: return 0
        val detach = Refl.methodNamed(concrete, "onDetachedFromWindow", 0) ?: return 0
        var n = SystemUiHook.hook(module, attach, "honorduox-notification-attach") { chain ->
            val result = chain.proceed()
            val view = chain.thisObject as? ViewGroup ?: return@hook result
            current?.let { apply(view, rows.getOrPut(view) { Card() }, it) }
            result
        }
        n += SystemUiHook.hook(module, detach, "honorduox-notification-detach") { chain ->
            val view = chain.thisObject as? ViewGroup
            if (view != null) rows.remove(view)?.let { apply(view, it, null) }
            chain.proceed()
        }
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

    fun refresh(a: StatusAppearance) {
        val next = style(a)
        if (current == next) return
        val opening = current == null && next != null
        current = next
        if (opening) {
            // Existing rows can predate the attach listener. Only walk the notification
            // list and grouped children once per pull-down, never on a page switch.
            PanelBackdrop.forEachColumn { column ->
                val id = Refl.resId(column.resources, "notification_stack_scroller", cl = column.javaClass.classLoader)
                val stack = if (id > 0) column.rootView.findViewById<View>(id) as? ViewGroup else null
                if (stack != null) for (index in 0 until stack.childCount) {
                    val row = stack.getChildAt(index) as? ViewGroup ?: continue
                    if (rowClass?.isInstance(row) != true) continue
                    rows.getOrPut(row) { Card() }
                    val grouped = Refl.invoke(nestedRows, row) as? List<*> ?: continue
                    for (child in grouped) {
                        if (child is ViewGroup && rowClass?.isInstance(child) == true) rows.getOrPut(child) { Card() }
                    }
                }
            }
        }
        rows.forEach { (row, card) -> apply(row, card, next) }
        if (next == null) rows.clear()
    }

    private fun apply(row: ViewGroup, card: Card, style: Style?) {
        val background = backgroundClass ?: return
        runCatching {
            card.update(row, style, background, Refl.get(normal, row) as? View) {
                if (style == null) updateRadius?.invoke(row)
                else setRadius?.invoke(row, style.radiusDp * row.resources.displayMetrics.density)
            }
        }.onFailure {
            card.clear()
            if (BuildConfig.DEBUG) Log.w("HonorDuoXCards", "Could not apply notification style", it)
        }
    }

    internal class Card {
        private val backgrounds = PanelBackgrounds()
        var radiusDp: Int? = null
            private set

        fun update(row: ViewGroup, style: Style?, background: Class<*>, normal: View? = null, refreshRadius: () -> Unit) {
            if (radiusDp != style?.radiusDp) {
                radiusDp = style?.radiusDp
                refreshRadius()
                row.invalidateOutline()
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
