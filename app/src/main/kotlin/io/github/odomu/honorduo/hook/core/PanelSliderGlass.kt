package io.github.odomu.honorduo.hook.core

import android.view.View
import android.widget.FrameLayout
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** MagicOS draws the glass on the parent of the progress bar. Give only that material a fadeable view. */
internal object PanelSliderGlass {
    private class Entry(model: Any) {
        val model = WeakReference(model)
        var glass: WeakReference<View>? = null

        fun remove(host: FrameLayout) {
            glass?.get()?.takeIf { it.parent === host }?.let(host::removeView)
            glass = null
        }
    }

    private val sliders = WeakHashMap<FrameLayout, Entry>()
    private var transparency = 0

    fun install(module: XposedModule, loader: ClassLoader): Int {
        val model = Refl.cls("com.android.magic.blur.CentralSliderViewModel", loader) ?: return 0
        val paint = Refl.methodNamed(model, "turnOnViewBlur", 2) ?: return 0
        val pkg = "com.hihonor.android.graphics.material."
        val manager = Refl.cls(pkg + "HnMaterialManager", loader) ?: return 0
        val clear = Refl.method(manager, "setHnMaterial", View::class.java,
            Refl.cls(pkg + "HnMaterial", loader) ?: return 0,
            Refl.cls(pkg + "HnMaterialOpt", loader) ?: return 0) ?: return 0
        return SystemUiHook.hook(module, paint, "honorduox-cc-slider-glass") { chain ->
            val host = chain.getArg(0) as? FrameLayout ?: return@hook chain.proceed()
            val owner = chain.thisObject ?: return@hook chain.proceed()
            // In particular, never touch the fullscreen brightness mirror or the volume popup.
            if (host.parent?.javaClass?.simpleName != "TileGridItemContainer") return@hook chain.proceed()
            val state = sliders.getOrPut(host) { Entry(owner) }
            if (transparency == 0) {
                state.remove(host)
                return@hook chain.proceed()
            }
            val target = runCatching {
                state.glass?.get()?.takeIf { it.parent === host } ?: View(host.context).also {
                    it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    host.addView(it, 0, FrameLayout.LayoutParams(-1, -1))
                    state.glass = WeakReference(it)
                    clear.invoke(null, host, null, null)
                }
            }.getOrElse {
                state.remove(host)
                return@hook chain.proceed()
            }
            target.alpha = (100 - transparency) / 100f
            chain.proceed(arrayOf<Any>(target, chain.getArg(1)))
        }
    }

    fun configure(percent: Int) {
        if (transparency == percent) return
        transparency = percent
        sliders.keys.toList().forEach { host ->
            val entry = sliders[host] ?: return@forEach
            val glass = entry.glass?.get()
            if (percent != 0 && glass != null) {
                glass.alpha = (100 - percent) / 100f
            } else if (host.isAttachedToWindow && (glass != null || percent != 0)) {
                val model = entry.model.get() ?: return@forEach
                // Ask MagicOS to repaint once on switching between native and separate glass.
                Refl.invoke(Refl.methodNamed(model.javaClass, "register", 2), model, host, false)
            }
        }
    }
}
