package io.github.odomu.honorduo.hook.launcher

import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.Decor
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
    private var options = DecorSettings.Default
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
        Decor.DockTransparency, Decor.DockOffset)

    fun install(module: XposedModule, loader: ClassLoader, prefs: SharedPreferences) {
        refresh(prefs)
        if (!options.on(Decor.Dock)) return
        val pkg = LauncherGridSettings.PACKAGE
        val phone = Refl.cls("$pkg.hotseat.PhoneHotseatImpl", loader) ?: return
        val container = Refl.cls("$pkg.HotseatContentContainer", loader) ?: return
        val int = Int::class.javaPrimitiveType!!
        val layout = Refl.method(phone, "onLayoutImpl", Boolean::class.javaPrimitiveType!!, int, int, int, int) ?: return
        val draw = Refl.method(container, "onDraw", Canvas::class.java) ?: return
        if (layout.returnType != Void.TYPE || draw.returnType != Void.TYPE) return
        val field = Refl.field(phone, "mContentContainer") ?: return
        val cells = Refl.field(phone, "mContent") ?: return
        val binding = runCatching { DockBinding.install(module, phone, main) }.getOrNull()
        prefs.registerOnSharedPreferenceChangeListener(listener)
        module.launcherHook(draw).setId("honorduox-dock-background").intercept { chain ->
            val dock = chain.thisObject as? ViewGroup ?: return@intercept chain.proceed()
            val style = active[dock]
            val canvas = chain.getArg(0) as? Canvas
            if (style != null && canvas != null && options.on(Decor.Dock) && LauncherRotation.ready(dock)) {
                style.draw(canvas)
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
        private val clip = owner.clipChildren
        private val sx = icons.scaleX
        private val sy = icons.scaleY
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var original: Drawable? = null
        private var alpha = 255
        private var left = 0f
        private var top = 0f
        private var w = 0f
        private var h = 0f
        private var radius = 0f
        private val hotseat = WeakReference(owner)
        private var search: WeakReference<View>? = null
        private val searchLayout = View.OnLayoutChangeListener { _, _, t, _, b, _, oldTop, _, oldBottom ->
            // The launcher can lay out the search button after the hotseat on the first pass.
            if (t != oldTop || b != oldBottom) hotseat.get()?.let { host ->
                host.post { if (search != null && host.isAttachedToWindow) host.requestLayout() }
            }
        }

        private fun availableHeight(owner: ViewGroup, dock: ViewGroup, density: Float): Float {
            val parent = owner.parent as? ViewGroup ?: return Float.POSITIVE_INFINITY
            if (searchId == 0) return Float.POSITIVE_INFINITY
            var button = search?.get()
            if (button == null || button.parent !== parent) {
                button?.removeOnLayoutChangeListener(searchLayout)
                search = null
                button = parent.findViewById<View>(searchId)?.takeIf { it.parent === parent }
                    ?: return Float.POSITIVE_INFINITY
                button.addOnLayoutChangeListener(searchLayout)
                search = WeakReference(button)
            }
            if (button.visibility != View.VISIBLE || button.height == 0) return Float.POSITIVE_INFINITY
            // Both views are siblings in drag_layer. Never use the translated hotseat Y here.
            val nativeBottom = owner.top + y + dock.bottom
            return (nativeBottom - button.bottom - 4f * density).coerceAtLeast(dock.height.toFloat())
        }

        fun apply(owner: ViewGroup, dock: ViewGroup, icons: View, d: DecorSettings) {
            val density = dock.resources.displayMetrics.density
            val bg = dock.background
            if (original !== bg) {
                original?.alpha = alpha
                original = bg
                alpha = bg?.alpha ?: 255
            }
            if (bg != null && bg.alpha != 0) bg.alpha = 0
            owner.clipChildren = false
            w = owner.width * d[Decor.DockWidth] / 100f
            val space = availableHeight(owner, dock, density)
            h = minOf(d[Decor.DockHeight] * density, space)
            left = (dock.width - w) / 2f
            top = (dock.height - h) / 2f
            radius = minOf(w / 2, h / 2, d[Decor.DockRadius] * density)
            val dark = dock.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            paint.color = if (dark) 0xff26272b.toInt() else 0xfffafafa.toInt()
            paint.alpha = (100 - d[Decor.DockTransparency]) * 255 / 100
            // Move the hit area with the icons. Extra height grows upward from the native bottom.
            val lift = minOf(d[Decor.DockOffset] * density, space - h - maxOf(top, 0f))
            val targetY = y + minOf(top, 0f) - lift.coerceAtLeast(0f)
            if (owner.translationY != targetY) owner.translationY = targetY
            val scale = minOf(1f, w / dock.width, h / dock.height)
            if (icons.scaleX != sx * scale) icons.scaleX = sx * scale
            if (icons.scaleY != sy * scale) icons.scaleY = sy * scale
            dock.invalidate()
        }

        fun draw(canvas: Canvas) {
            if (binding?.ready == false) return
            if (paint.alpha > 0) canvas.drawRoundRect(left, top, left + w, top + h, radius, radius, paint)
        }

        fun restore(owner: ViewGroup, dock: ViewGroup, icons: View) {
            binding?.detach(dock)
            search?.get()?.removeOnLayoutChangeListener(searchLayout)
            search = null
            owner.translationY = y
            owner.clipChildren = clip
            icons.scaleX = sx
            icons.scaleY = sy
            original?.alpha = alpha
            dock.invalidate()
        }
    }
}
