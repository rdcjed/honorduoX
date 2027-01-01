package io.github.odomu.honorduo.hook.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import io.github.odomu.honorduo.ui.render.DockSurface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.dockHeight
import io.github.odomu.honorduo.model.dockSearchOption
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.Prefs
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Phone Dock only. Leave the workspace grid, launcher database and drag targets native. */
internal object DockHook {
    private val main = Handler(Looper.getMainLooper())
    private class Host(val dock: WeakReference<ViewGroup>, val icons: WeakReference<View>)
    private val hosts = WeakHashMap<ViewGroup, Host>()
    private var receiverInstalled = false
    private val active = WeakHashMap<ViewGroup, Style>()
    private val hiddenButtons = WeakHashMap<View, Int>()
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
        publish(next)
    }

    private fun registerReceiver(context: Context) {
        if (receiverInstalled || Build.VERSION.SDK_INT < 34) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != Prefs.ACTION_RELOAD_DOCK || sentFromPackage != Prefs.PACKAGE_NAME ||
                    sentFromUid < 0) return
                val raw = intent.getStringExtra(DecorSettings.KEY) ?: return
                if (raw.length > 2048 || !intent.hasExtra(Prefs.KEY_ENABLED)) return
                val next = if (intent.getBooleanExtra(Prefs.KEY_ENABLED, false))
                    DecorSettings.read(raw) else DecorSettings.Default
                publish(next)
            }
        }
        runCatching {
            (context.applicationContext ?: context).registerReceiver(receiver,
                IntentFilter(Prefs.ACTION_RELOAD_DOCK), null, main, Context.RECEIVER_EXPORTED)
        }.onSuccess { receiverInstalled = true }
            .onFailure { android.util.Log.w("HonorDuoXLauncher", "Dock live refresh unavailable", it) }
    }

    private fun publish(next: DecorSettings) {
        if (next == options) return
        DesktopIcons.configure(next)
        FolderSurfaces.configure(next)
        WidgetCardSurfaces.configure(next)
        Badges.configure(next)
        val update = options.on(Decor.Dock) != next.on(Decor.Dock) ||
            next.on(Decor.Dock) && dockOptions.any { options[it] != next[it] }
        options = next
        if (update) hosts.toList().forEach { (owner, refs) ->
            val dock = refs.dock.get()
            val icons = refs.icons.get()
            if (dock != null && icons != null && dock.parent === owner && icons.parent === dock) {
                active[dock]?.let { style ->
                    if (next.on(Decor.Dock) && LauncherRotation.ready(dock) &&
                        dock.width > 0 && dock.height > 0) {
                        runCatching { style.apply(owner, dock, icons, next) }.onFailure {
                            active.remove(dock)?.restore(owner, dock, icons)
                        }
                    } else active.remove(dock)?.restore(owner, dock, icons)
                }
                icons.forceLayout()
                dock.forceLayout()
            }
            owner.requestLayout()
        }
    }

    private val dockOptions = listOf(Decor.DockWidth, Decor.DockHeight, Decor.DockRadius,
        Decor.DockTransparency, Decor.DockOffset, Decor.DockIcons, Decor.DockFill, Decor.DockGradient,
        Decor.DockEnd, Decor.DockOutline, Decor.DockEdge, Decor.DockEdgeAlpha,
        Decor.DockColumns, Decor.DockRows, Decor.DockSingleColumns, Decor.DockDoubleHeight, Decor.DockHideSearch,
        Decor.DockDoubleHideSearch, Decor.DockAutoHeight, Decor.DockGapX, Decor.DockGapY)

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
        // The launcher brings search back after a drag or unlock without necessarily
        // laying out the hotseat. Handle that event, not every desktop frame.
        runCatching {
            val entry = Refl.cls("$pkg.UserSearchEnter", loader) ?: return@runCatching
            val visibility = Refl.method(entry, "setVisibility", int) ?: return@runCatching
            module.launcherHook(visibility).setId("honorduox-dock-search").intercept { chain ->
                val button = chain.thisObject as? View ?: return@intercept chain.proceed()
                val requested = chain.getArg(0) as Int
                val actual = searchVisibility(button, requested)
                if (requested == actual) chain.proceed() else chain.proceed(arrayOf<Any>(actual))
            }
        }.onFailure { android.util.Log.w("HonorDuoXLauncher", "Dock search visibility unavailable", it) }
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
            registerReceiver(owner.context)
            val tracked = hosts[owner]
            if (tracked?.dock?.get() !== dock || tracked.icons.get() !== icons) {
                hosts[owner] = Host(WeakReference(dock), WeakReference(icons))
            }
            if (!options.on(Decor.Dock) || !LauncherRotation.ready(dock) ||
                dock.width <= 0 || dock.height <= 0 || icons.parent !== dock) {
                active.remove(dock)?.restore(owner, dock, icons)
                if (icons.parent === dock) DockSlots.observeNativeCount(icons)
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
            DockUnlock.shouldGroup(options, active.containsKey(dock), LauncherRotation.ready(dock))
        }
    }

    internal fun searchVisibility(button: View, requested: Int): Int {
        if (!hiddenButtons.containsKey(button)) return requested
        hiddenButtons[button] = requested
        return if (requested == View.VISIBLE) View.INVISIBLE else requested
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

        private fun restoreSearch() {
            val button = hiddenSearch?.get() ?: return
            hiddenSearch = null
            val requested = hiddenButtons.remove(button) ?: return
            if (button.visibility == View.INVISIBLE) button.visibility = requested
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
            if (hide && (hiddenSearch?.get() !== button || button.visibility == View.VISIBLE)) {
                val requested = button.visibility
                hiddenSearch = WeakReference(button)
                if (requested == View.VISIBLE) button.visibility = View.INVISIBLE
                hiddenButtons[button] = requested
            } else if (!hide) restoreSearch()
            // Dragging temporarily makes the search entry INVISIBLE. Its layout space
            // remains occupied, and the launcher can show it again without a layout.
            if ((!hide && button.visibility == View.GONE) || button.height == 0) return Float.POSITIVE_INFINITY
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
            val hide = d.on(d.dockSearchOption)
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
            if (double) {
                val scale = minOf(1f, w / dock.width, h / dock.height) * (d[Decor.DockIcons] / 100f)
                if (icons.scaleX != sx * scale) icons.scaleX = sx * scale
                if (icons.scaleY != sy * scale) icons.scaleY = sy * scale
                DockSlots.apply(icons, d, w / scale, h / scale)
            } else {
                // The plate still follows the user's size and background. The
                // native hotseat owns icon size, spacing, and drop targets.
                DockSlots.restore(icons)
                if (icons.scaleX != sx) icons.scaleX = sx
                if (icons.scaleY != sy) icons.scaleY = sy
                DockSlots.observeNativeCount(icons)
            }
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
