package io.github.odomu.honorduo.hook.statusbar

import android.content.res.Resources
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.hook.core.SystemUiHook
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Some MagicOS versions keep their native mobile drawing outside mobile_combo.
 * Discover only mobile-specific identities inside the actual right-hand row.
 * Mixed containers (signalIcons, signal_cluster, Wi-Fi) are never hidden wholesale.
 */
internal object NativeMobileCompat {
    private val mobileNames = setOf(
        "mobile_combo", "mobile_combo_card", "mobile_group", "mobile_signal", "mobile_signal_group",
        "mobile_signal_container", "mobile_signal_icon", "mobile_signal_strength",
        "mobile_signal_stack", "mobile_signal_stacked", "mobile_stacked_signal",
        "mobile_combo_stack", "mobile_combo_stacked", "mobile_signal_dual",
        "mobile_signal_view", "mobile_type", "mobile_signal_type",
        // Honor native dual-SIM stack is a sibling of mobile_combo, not its child.
        "hn_stacked_signal_icon", "iv_primary_signal", "iv_secondary_signal",
    )
    private val protectedNames = setOf(
        "wifi_combo", "wifi_group", "wifi_signal", "battery", "battery_container",
        "clock", "statusIcons", "signalIcons", "signal_cluster", "signal_cluster_container",
        "network_area_icons", "notification_icon_area", "bluetooth", "nfc", "airplane",
    )
    private val mobileClasses = setOf(
        "StatusBarMobileView", "ModernStatusBarMobileView", "HwStatusBarMobileView",
        "MobileSignalView", "HwMobileSignalView", "SignalUnitNormalView",
        "SignalUnitStackView", "SignalUnitStackedView", "SignalUnitCombinedView",
        "SignalUnitDualView", "SignalUnitDoubleView", "SignalUnitStackingView",
        "SignalUnitUCTView", "HnStackedMobileIconView",
    )
    private val mobileSlots = setOf("mobile", "mobile1", "mobile2", "mobile_1", "mobile_2",
        "mobile_signal", "mobile_signal1", "mobile_signal2", "mobile_signal_1", "mobile_signal_2")
    private val excludedTokens = setOf("wifi", "wlan", "battery", "clock", "bluetooth", "nfc", "airplane", "network")
    private val layoutTokens = setOf("stack", "stacked", "stacking", "dual", "double", "group",
        "container", "combo", "view", "icon", "strength", "bars", "dots")
    private class Ids(val mobile: Set<Int>, val protected: Set<Int>) {
        val classified = HashMap<Int, Boolean>()
    }
    private val resourceIds = WeakHashMap<Resources, Ids>()
    // Values cannot retain their weak keys (nor a detached status-bar tree).
    private val tracked = WeakHashMap<View, WeakReference<ViewGroup>>()
    private val roots = WeakHashMap<ViewGroup, List<WeakReference<View>>>()
    @Volatile private var anyTracked = false
    fun hasTargets(): Boolean = anyTracked
    fun isTracked(view: View): Boolean = anyTracked && synchronized(tracked) { tracked.containsKey(view) }

    private fun systemView(name: String): Boolean =
        name.startsWith("com.android.systemui.") || name.startsWith("com.hihonor.systemui.")

    internal fun isMobileClass(name: String): Boolean =
        systemView(name) && name.substringAfterLast('.') in mobileClasses

    internal fun isMobileSlot(slot: String?): Boolean = slot in mobileSlots

    /** Allow ROM-specific mobile-only names, not an arbitrary container named signal. */
    internal fun isMobileResourceName(name: String): Boolean {
        if (name in mobileNames) return true
        val tokens = name.lowercase(java.util.Locale.ROOT).split('_')
        return "mobile" in tokens && "signal" in tokens && tokens.none { it in excludedTokens } &&
            tokens.any { it in layoutTokens }
    }

    private fun resolve(res: Resources, names: Set<String>): Set<Int> =
        names.mapNotNull { name ->
            val id = runCatching { res.getIdentifier(name, "id", "com.android.systemui") }.getOrDefault(0)
            (if (id != 0) id else Refl.resId(res, name)).takeIf { it > 0 }
        }.toSet()

    private fun ids(res: Resources): Ids = resourceIds.getOrPut(res) {
        Ids(resolve(res, mobileNames), resolve(res, protectedNames))
    }

    private fun isMobileId(view: View, ids: Ids): Boolean {
        val id = view.id
        if (id <= 0) return false
        if (id in ids.mobile) return true
        // Generated view IDs are not resources; skip their lookups entirely.
        if (id ushr 24 == 0 || id in ids.protected) return false
        return ids.classified.getOrPut(id) {
            runCatching {
                val pkg = view.resources.getResourcePackageName(id)
                (pkg == "com.android.systemui" || pkg == "com.hihonor.systemui") &&
                    isMobileResourceName(view.resources.getResourceEntryName(id))
            }.getOrDefault(false)
        }
    }


    // The system signal utility itself is the strongest identity: it can tell
    // us an otherwise unknown or id-less view is painting a mobile strength icon.
    // Cache resource decisions and use weak keys; no extra polling or animation.
    private val drawableKinds = WeakHashMap<Resources, MutableMap<Int, Boolean>>()
    private val confirmedSignals = WeakHashMap<View, Boolean>()

    internal fun isMobileSignalDrawableName(name: String): Boolean {
        val lower = name.lowercase(java.util.Locale.ROOT)
        if (!lower.startsWith("stat_sys_signal_")) return false
        val parts = lower.removePrefix("stat_sys_signal_").split('_')
        if (parts.any { it in excludedTokens || it in setOf("in", "out", "inout", "flightmode", "type") }) return false
        return parts.any { it.toIntOrNull() != null || it in setOf("stack", "stacked", "dual", "double", "null") }
    }

    fun noteSignalDrawable(view: View, id: Int) {
        if (view !is ImageView) return
        if (id <= 0) {
            synchronized(confirmedSignals) { confirmedSignals.remove(view) }
            return
        }
        val res = view.resources
        val isMobile = synchronized(drawableKinds) {
            drawableKinds.getOrPut(res) { HashMap() }.getOrPut(id) {
                runCatching {
                    val pkg = res.getResourcePackageName(id)
                    (pkg == "com.android.systemui" || pkg == "com.hihonor.systemui") &&
                        isMobileSignalDrawableName(res.getResourceEntryName(id))
                }.getOrDefault(false)
            }
        }
        synchronized(confirmedSignals) {
            if (isMobile) confirmedSignals[view] = true else confirmedSignals.remove(view)
        }
    }

    private fun isCandidate(view: View, ids: Ids): Boolean {
        if (view.id > 0 && view.id in ids.protected) return false
        if (isMobileId(view, ids)) return true
        if (view is ImageView && synchronized(confirmedSignals) { confirmedSignals[view] == true }) return true
        if (view !is ViewGroup && view !is ImageView) return false
        val name = view.javaClass.name
        if (isMobileClass(name)) return true
        return name.endsWith("StatusBarIconView") && systemView(name) &&
            isMobileSlot(StatusBarIconManager.nativeMobileSlot(view))
    }

    /** If an unexpected ROM nests Wi-Fi/battery in a named mobile wrapper, leave the wrapper intact. */
    private fun containsProtected(view: ViewGroup, ids: Ids): Boolean {
        for (i in 0 until view.childCount) {
            val child = view.getChildAt(i)
            if (child.id > 0 && child.id in ids.protected) return true
            if (child is ViewGroup && containsProtected(child, ids)) return true
        }
        return false
    }

    /** Walk only this mounted bar row; never touch the known primary group's children. */
    fun settle(root: ViewGroup, hideNative: Boolean, primaryId: Int) {
        if (!hideNative) {
            release(root)
            return
        }
        val old = roots[root].orEmpty()
        val current = ArrayList<WeakReference<View>>(old.size + 1)
        val aliases = ids(root.resources)
        fun visit(view: View) {
            if (primaryId > 0 && view.id == primaryId) return
            if (view !== root && isCandidate(view, aliases) &&
                (view !is ViewGroup || !containsProtected(view, aliases))) {
                current.add(old.firstOrNull { it.get() === view } ?: WeakReference(view))
                val fresh = synchronized(tracked) {
                    if (tracked[view]?.get() === root) false else {
                        tracked[view] = WeakReference(root)
                        anyTracked = true
                        true
                    }
                }
                if (fresh && SystemUiHook.debugLog()) {
                    val name = runCatching { view.resources.getResourceEntryName(view.id) }.getOrDefault("-")
                    SystemUiHook.log(SystemUiHook.LOG_INFO, "native mobile compat: ${view.javaClass.name} id=$name")
                }
                StatusBarIconManager.hide(view)
                return // a mobile-only wrapper already owns its children
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
        }
        visit(root)
        if (current.isEmpty()) roots.remove(root) else roots[root] = current
        for (entry in old) {
            val view = entry.get() ?: continue
            if (current.none { it.get() === view }) releaseOne(root, view)
        }
    }

    /** Host visibility writes cannot bring back a view this live row has taken over. */
    fun enforce(view: View): Boolean {
        if (!anyTracked) return false
        val root = synchronized(tracked) {
            tracked[view]?.get().also { if (tracked.isEmpty()) anyTracked = false }
        } ?: return false
        var parent = view.parent as? View
        while (parent != null) {
            if (parent === root) {
                StatusBarIconManager.hide(view)
                return true
            }
            parent = parent.parent as? View
        }
        releaseOne(root, view)
        return false
    }

    fun release(root: ViewGroup) {
        roots.remove(root).orEmpty().forEach { entry -> entry.get()?.let { releaseOne(root, it) } }
    }

    private fun releaseOne(root: ViewGroup, view: View) {
        val owned = synchronized(tracked) {
            if (tracked[view]?.get() !== root) false else {
                tracked.remove(view)
                anyTracked = tracked.isNotEmpty()
                true
            }
        }
        if (owned) StatusBarIconManager.release(view)
    }
}
