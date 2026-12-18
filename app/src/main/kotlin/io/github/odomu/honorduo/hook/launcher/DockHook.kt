package io.github.odomu.honorduo.hook.launcher

import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import io.github.odomu.honorduo.ui.render.DockSurface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.dockHeight
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.Prefs
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Phone Dock only. Leave the workspace grid, launcher database and drag targets native. */
internal object DockHook {
    private val main = Handler(Looper.getMainLooper())
    private val hosts = WeakHashMap<ViewGroup, Unit>()
    private val active = WeakHashMap<ViewGroup, Style>()
    @Volatile private var options = DecorSettings.Default
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == null || key == DecorSettings.KEY || key == Prefs.KEY_ENABLED) {
            main.post { refresh(prefs) }
        }
    }

    private fun refresh(prefs: SharedPreferences) {
        val next = runCatching {
            if (prefs.getBoolean(Prefs.KEY_ENABLED, Prefs.DEF_ENABLED))
                DecorSettings.read(prefs.getString(DecorSettings.KEY, null))
            else DecorSettings.Default
        }.getOrDefault(DecorSettings.Default)
        if (next == options) return
        val update = options.on(Decor.Dock) != next.on(Decor.Dock) ||
            next.on(Decor.Dock) && dockOptions.any { options[it] != next[it] }
        options = next
        if (update) hosts.keys.toList().forEach { it.requestLayout() }
    }

    private val dockOptions = listOf(Decor.DockWidth, Decor.DockHeight, Decor.DockRadius,
        Decor.DockTransparency, Decor.DockOffset, Decor.DockIcons, Decor.DockFill, Decor.DockGradient,
        Decor.DockEnd, Decor.DockOutline, Decor.DockEdge, Decor.DockEdgeAlpha,
        Decor.DockColumns, Decor.DockRows, Decor.DockDoubleHeight, Decor.DockHideSearch, Decor.DockAutoHeight, Decor.DockGapX, Decor.DockGapY)

    fun install(module: XposedModule, loader: ClassLoader, prefs: SharedPreferences) {
        refresh(prefs)
        val pkg = LauncherGridSettings.PACKAGE
        val phone = Refl.cls("$pkg.hotseat.PhoneHotseatImpl", loader) ?: return
        val container = Refl.cls("$pkg.HotseatContentContainer", loader) ?: return
        val int = Int::class.javaPrimitiveType!!
        val layout = Refl.method(phone, "onLayoutImpl", Boolean::class.javaPrimitiveType!!, int, int, int, int) ?: return
        val draw = Refl.method(container, "onDraw", Canvas::class.java) ?: return
        if (layout.returnType != Void.TYPE || draw.returnType != Void.TYPE) return
        val field = Refl.field(phone, "mContentContainer") ?: return
        val cells = Refl.field(phone, "mContent") ?: return
        runCatching { DockSlots.install(module, loader) { options } }
            .onFailure { android.util.Log.w("HonorDuoXLauncher", "Dock layout unavailable", it) }
        val binding = runCatching { DockBinding.install(module, phone, main) }.getOrNull()
        prefs.registerOnSharedPreferenceChangeListener(listener)
        module.launcherHook(draw).setId("honorduox-dock-background").intercept { chain ->
            val dock = chain.thisObject as? ViewGroup ?: return@intercept chain.proceed()
            val style = active[dock]
            val canvas = chain.getArg(0) as? Canvas
            if (style != null && canvas != null && options.on(Decor.Dock) && LauncherRotation.ready(dock)) {
                style.draw(canvas)
                DockSlots.drawGuide(canvas, dock)
                null
            } else chain.proceed()
        }
        module.launcherHook(layout).setId("honorduox-dock-layout").intercept { chain ->
            val result = chain.proceed()
            val dock = Refl.get(field, chain.thisObject) as? ViewGroup ?: return@intercept result
            val owner = dock.parent as? ViewGroup ?: return@intercept result
            val icons = Refl.get(cells, chain.thisObject) as? View ?: return@intercept result
            hosts[owner] = Unit
            if (!options.on(Decor.Dock) || !LauncherRotation.ready(dock) ||
                dock.width <= 0 || dock.height <= 0 || icons.parent !== dock) {
                active.remove(dock)?.restore(owner, dock, icons)
            } else {
                val style = active.getOrPut(dock) {
                    Style(owner, icons, binding = binding?.forDock(chain.thisObject, dock))
                }
                runCatching { style.apply(owner, dock, icons, options) }.onFailure {
                    active.remove(dock)?.restore(owner, dock, icons)
                }
            }
            result
        }
        DockUnlock.install(module, loader) { dock ->
            options.on(Decor.Dock) && active.containsKey(dock) && LauncherRotation.ready(dock)
        }
    }

    internal class Style(owner: ViewGroup, icons: View, private val searchId: Int = Refl.resId(
        owner.resources, "desktop_search_enter", defPackage = LauncherGridSettings.PACKAGE,
    ), private val binding: DockBinding.State? = null) {
        private val y = owner.translationY
        private val dockTop = DockEdge()
        private val iconBottom = DockEdge()
        private val clip = owner.clipChildren
        private val sx = icons.scaleX
        private val sy = icons.scaleY
        private val surface = DockSurface()
        private var original: Drawable? = null
        private var alpha = 255
        private var left = 0f
        private var top = 0f
        private val hotseat = WeakReference(owner)
        private var search: WeakReference<View>? = null
        private var hiddenSearch: WeakReference<View>? = null
        private var hiddenVisibility = View.VISIBLE
        private val hideSearch = android.view.ViewTreeObserver.OnPreDrawListener {
            hiddenSearch?.get()?.let { if (it.visibility == View.VISIBLE) it.visibility = View.INVISIBLE }
            true
        }

        private fun restoreSearch() {
            val button = hiddenSearch?.get() ?: return
            hiddenSearch = null
            button.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(hideSearch)
            if (button.visibility == View.INVISIBLE) button.visibility = hiddenVisibility
        }

        private val searchLayout = View.OnLayoutChangeListener { _, _, t, _, b, _, oldTop, _, oldBottom ->
            if (t != oldTop || b != oldBottom) hotseat.get()?.let { host ->
                host.post { if (search != null && host.isAttachedToWindow) host.requestLayout() }
            }
        }

        private fun availableHeight(owner: ViewGroup, dock: ViewGroup, density: Float, hide: Boolean): Float {
            val parent = owner.parent as? ViewGroup ?: return Float.POSITIVE_INFINITY
            if (searchId == 0) return Float.POSITIVE_INFINITY
            var button = search?.get()
            if (button == null || button.parent !== parent) {
                restoreSearch()
                button?.removeOnLayoutChangeListener(searchLayout)
                search = null
                button = parent.findViewById<View>(searchId)?.takeIf { it.parent === parent }
                    ?: return Float.POSITIVE_INFINITY
                button.addOnLayoutChangeListener(searchLayout)
                search = WeakReference(button)
            }
            if (hide && hiddenSearch?.get() !== button) {
                hiddenVisibility = button.visibility
                hiddenSearch = WeakReference(button)
                button.viewTreeObserver.addOnPreDrawListener(hideSearch)
                if (button.visibility == View.VISIBLE) button.visibility = View.INVISIBLE
            } else if (!hide) restoreSearch()
            if ((!hide && button.visibility != View.VISIBLE) || button.height == 0) return Float.POSITIVE_INFINITY
            // Both views are siblings in drag_layer. Never use the translated hotseat Y here.
            val nativeBottom = owner.top + y + dock.bottom
            val limit = if (hide) button.top else button.bottom
            return (nativeBottom - limit - 4f * density).coerceAtLeast(dock.height.toFloat())
        }

        fun apply(owner: ViewGroup, dock: ViewGroup, icons: View, d: DecorSettings) {
            dockTop.restore(dock, true)
            iconBottom.restore(icons, false)
            val density = dock.resources.displayMetrics.density
            val bg = dock.background
            if (original !== bg) {
                original?.alpha = alpha
                original = bg
                alpha = bg?.alpha ?: 255
            }
            if (bg != null && bg.alpha != 0) bg.alpha = 0
            owner.clipChildren = false
            val w = owner.width * d[Decor.DockWidth] / 100f
            val double = d[Decor.DockRows] == 2
            val hide = d.on(Decor.DockHideSearch)
            val searchSpace = availableHeight(owner, dock, density, hide)
            // Keep the expanded container inside the hotseat hit area. A hidden search
            // button no longer reserves its former position.
            val space = if (double) minOf(dock.bottom.toFloat(),
                if (hide) Float.POSITIVE_INFINITY else searchSpace) else searchSpace
            val h = minOf(d.dockHeight() * density, space)
            left = (dock.width - w) / 2f
            // Expand the actual hit area. Scaling the parent distorts a dragged
            // child as soon as the launcher's drop animation resets its scale.
            if (double && h > dock.height) {
                val extra = h.toInt() - dock.height
                dockTop.set(dock, true, dock.top - extra)
                iconBottom.set(icons, false, icons.bottom + extra)
            }
            top = (dock.height - h) / 2f
            val dark = dock.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            surface.update(d, w, h, density, dark)
            // Move the hit area with the icons. Extra height grows upward from the native bottom.
            val lift = minOf(d[Decor.DockOffset] * density, space - h - maxOf(top, 0f))
            val targetY = y + minOf(top, 0f) - lift.coerceAtLeast(0f)
            if (owner.translationY != targetY) owner.translationY = targetY
            val scale = minOf(1f, w / dock.width, h / dock.height) * (d[Decor.DockIcons] / 100f)
            if (icons.scaleX != sx * scale) icons.scaleX = sx * scale
            if (icons.scaleY != sy * scale) icons.scaleY = sy * scale
            DockSlots.apply(icons, d, w / scale, h / scale)
            dock.invalidate()
        }

        fun draw(canvas: Canvas) {
            if (binding?.ready == false) return
            surface.draw(canvas, left, top)
        }

        fun restore(owner: ViewGroup, dock: ViewGroup, icons: View) {
            DockSlots.restore(icons)
            binding?.detach(dock)
            restoreSearch()
            search?.get()?.removeOnLayoutChangeListener(searchLayout)
            search = null
            dockTop.restore(dock, true)
            iconBottom.restore(icons, false)
            owner.translationY = y
            owner.clipChildren = clip
            icons.scaleX = sx
            icons.scaleY = sy
            original?.alpha = alpha
            dock.invalidate()
        }
    }
}

/** Restore only the geometry we changed. A new native layout may already have replaced it. */
internal class DockEdge {
    private var original = 0
    private var applied: Int? = null

    fun set(view: View, top: Boolean, value: Int) {
        val current = if (top) view.top else view.bottom
        if (current != applied) original = current
        applied = value
        if (top) view.top = value else view.bottom = value
    }

    fun restore(view: View, top: Boolean) {
        val current = if (top) view.top else view.bottom
        if (current == applied) {
            if (top) view.top = original else view.bottom = original
        }
        applied = null
    }
}
