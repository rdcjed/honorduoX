package io.github.odomu.honorduo.hook.statusbar

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.hook.core.SystemUiHook
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import io.github.odomu.honorduo.ui.view.BarClockView
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Only the normal status bar. No screenshots, foreground task queries or polling. */
internal object BarStyle {
    private val main = Handler(Looper.getMainLooper())
    private val bars = WeakHashMap<ViewGroup, Binding>()
    @Volatile private var atHome = false
    @Volatile private var wallpaper: WallpaperManager? = null
    private var lightWallpaper: Boolean? = null
    private var generation = 0
    private val listener = WallpaperManager.OnColorsChangedListener { colors, which ->
        if (which and WallpaperManager.FLAG_SYSTEM != 0 && wallpaper != null) {
            generation++
            onColors(colors)
        }
    }

    fun install(module: XposedModule, loader: ClassLoader): Int {
        val queue = Refl.cls("com.android.systemui.statusbar.CommandQueue", loader)
        val method = Refl.methodNamed(queue, "onSystemBarAttributesChanged", 8)
            ?.takeIf { it.parameterTypes[6] == String::class.java } ?: return 0
        return SystemUiHook.hook(module, method, "honorduox-home-contrast") { chain ->
            val home = chain.getArg(6) == LauncherGridSettings.PACKAGE
            val result = chain.proceed()
            if (chain.getArg(0) == 0 && atHome != home) {
                atHome = home
                if (wallpaper != null) main.post { refresh() }
            }
            result
        }
    }

    fun attach(contents: ViewGroup) {
        if (bars.containsKey(contents) || StatusBarIconManager.isKeyguardTree(contents)) return
        var host: View? = contents
        while (host != null && !host.javaClass.name.endsWith("PhoneStatusBarView")) host = host.parent as? View
        if (host == null || host.display?.displayId != 0) return
        val binding = Binding(host)
        bars[contents] = binding
        contents.addOnAttachStateChangeListener(binding)
        contents.post { if (contents.isAttachedToWindow) refresh() }
    }

    private fun onColors(colors: WallpaperColors?) {
        val next = colors?.let {
            if (Build.VERSION.SDK_INT >= 31) it.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
            else Color.luminance(it.primaryColor.toArgb()) > .45f
        }
        if (next != lightWallpaper) {
            lightWallpaper = next
            if (atHome) refresh()
        }
    }

    private fun watchWallpaper(owner: View?) {
        if (owner == null) {
            val old = wallpaper ?: return
            wallpaper = null
            generation++
            lightWallpaper = null
            runCatching { old.removeOnColorsChangedListener(listener) }
        } else if (wallpaper == null) {
            val app = owner.context.applicationContext ?: owner.context
            val manager = app.getSystemService(WallpaperManager::class.java) ?: return
            manager.addOnColorsChangedListener(listener, main)
            wallpaper = manager
            val token = ++generation
            java.util.concurrent.CompletableFuture.runAsync {
                val colors = runCatching { manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
                main.post { if (token == generation && wallpaper === manager) onColors(colors) }
            }
        }
    }

    internal fun color(mode: Int, home: Boolean, light: Boolean?): Int? = when (mode) {
        1 -> if (!home || light == null) null else if (light) Color.BLACK else Color.WHITE
        2 -> Color.WHITE
        3 -> Color.BLACK
        else -> null
    }

    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { refresh() }; return }
        val d = ModuleConfig.appearance().decor
        runCatching { watchWallpaper(if (d[Decor.BarInk] == 1) bars.keys.firstOrNull() else null) }
        val hidden = ScopeTracker.panelExpanded || ScopeTracker.lockscreenActive
        val ink = if (hidden) null else color(d[Decor.BarInk], atHome, lightWallpaper)
        for ((contents, binding) in bars.entries.toList()) {
            runCatching { binding.update(contents, d, ink, hidden) }
        }
    }

    fun ink(contents: ViewGroup): Int? = bars[contents]?.ink

    // Only override the arguments used by the ROM's own refresh. Preserve its next
    // tint and split area even when an app changes the system bars during a transition.
    fun <T> tint(contents: ViewGroup?, draw: () -> T): T {
        val value = contents?.let { ink(it) } ?: return draw()
        val field = Refl.field(contents.javaClass, "mIconTint") ?: return draw()
        val original = Refl.get(field, contents) as? Int ?: return draw()
        val area = Refl.get(Refl.field(contents.javaClass, "mTintArea"), contents) as? Rect
        val saved = area?.let { Rect(it) }
        return try {
            Refl.set(field, contents, value)
            area?.setEmpty()
            draw()
        } finally {
            Refl.set(field, contents, original)
            if (saved != null) area.set(saved)
        }
    }

    private class Shadow(text: TextView) {
        val radius = text.shadowRadius
        val dx = text.shadowDx
        val dy = text.shadowDy
        val color = text.shadowColor
    }

    private class Binding(host: View) : View.OnAttachStateChangeListener {
        val phone = WeakReference(host)
        var ink: Int? = null
        var last = DecorSettings.Default
        var layer: WeakReference<View>? = null
        val shadows = WeakHashMap<TextView, Shadow>()
        private val resize = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val bg = layer?.get() ?: return@OnLayoutChangeListener
            if (v.height > 0 && bg.layoutParams.height != v.height) {
                bg.layoutParams = bg.layoutParams.apply { height = v.height }
            }
        }
        private val textLayout = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> styleTexts(v) }

        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            bars.remove(v)
            // The window can still be iterating over its children at detach.
            clearLayer(deferRemoval = true)
            if (last[Decor.BarShadow] > 0) clearTexts(v)
            if (bars.isEmpty()) watchWallpaper(null)
            v.removeOnAttachStateChangeListener(this)
        }

        fun update(contents: ViewGroup, d: DecorSettings, next: Int?, hidden: Boolean) {
            if (ink != next) {
                ink = next
                Refl.invoke(Refl.method(contents.javaClass, "refreshTint"), contents)
            }
            layer?.get()?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
            if (last == d) return
            val old = last
            last = d
            if (old[Decor.BarShadow] != d[Decor.BarShadow]) {
                clearTexts(contents)
                if (d[Decor.BarShadow] > 0) {
                    contents.addOnLayoutChangeListener(textLayout)
                    styleTexts(contents)
                }
            }
            if (old[Decor.BarBackdrop] != d[Decor.BarBackdrop] || old[Decor.BarFill] != d[Decor.BarFill] ||
                old[Decor.BarOpacity] != d[Decor.BarOpacity]) {
                updateLayer(d)
                if (hidden) layer?.get()?.visibility = View.INVISIBLE
            }
        }

        private fun styleTexts(view: View) {
            val radius = last[Decor.BarShadow] * view.resources.displayMetrics.density
            when (view) {
                is BarClockView -> view.styleShadow(radius)
                is TextView -> {
                    shadows.getOrPut(view) { Shadow(view) }
                    if (view.shadowRadius != radius || view.shadowColor != SHADOW) {
                        view.setShadowLayer(radius, 0f, radius * .25f, SHADOW)
                    }
                }
                is ViewGroup -> if (!view.javaClass.name.contains("Capsule")) {
                    for (i in 0 until view.childCount) styleTexts(view.getChildAt(i))
                }
            }
        }

        private fun clearTexts(root: View) {
            root.removeOnLayoutChangeListener(textLayout)
            shadows.forEach { (v, old) -> v.setShadowLayer(old.radius, old.dx, old.dy, old.color) }
            shadows.clear()
            fun clear(v: View) {
                if (v is BarClockView) v.styleShadow(0f)
                if (v is ViewGroup) for (i in 0 until v.childCount) clear(v.getChildAt(i))
            }
            clear(root)
        }

        private fun clearLayer(deferRemoval: Boolean = false) {
            phone.get()?.removeOnLayoutChangeListener(resize)
            layer?.get()?.let { child ->
                if (deferRemoval) main.post { (child.parent as? ViewGroup)?.removeView(child) }
                else (child.parent as? ViewGroup)?.removeView(child)
            }
            layer = null
        }

        private fun updateLayer(d: DecorSettings) {
            val mode = d[Decor.BarBackdrop]
            if (mode == 0 || d[Decor.BarOpacity] == 0) return clearLayer()
            val host = phone.get() ?: return
            var parent = host.parent as? ViewGroup
            while (parent != null && !parent.javaClass.name.endsWith("StatusBarWindowView")) parent = parent.parent as? ViewGroup
            val window = parent as? FrameLayout ?: return
            val bg = layer?.get() ?: View(host.context).also {
                it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                window.addView(it, 0, FrameLayout.LayoutParams(-1, host.height))
                layer = WeakReference(it)
                host.addOnLayoutChangeListener(resize)
            }
            val rgb = (StatusIconPalette.presetColor(d[Decor.BarFill]) ?: Color.BLACK) and 0xffffff
            val start = rgb or ((255 * d[Decor.BarOpacity] / 100) shl 24)
            bg.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(start, if (mode == 2) rgb else start))
        }
    }

    const val SHADOW = 0xB0000000.toInt()
}
