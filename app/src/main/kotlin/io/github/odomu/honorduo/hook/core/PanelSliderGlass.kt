package io.github.odomu.honorduo.hook.core

import android.view.View
import android.widget.FrameLayout
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.lang.reflect.Field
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
    private var radius: Int? = null

    // MagicOS shares this configuration with other brightness/volume surfaces.
    internal fun <T> withCorner(config: Any?, field: Field?, px: Float, draw: () -> T): T {
        if (config == null || field == null) return draw()
        val previous = runCatching { field.getFloat(config) }.getOrNull() ?: return draw()
        if (previous == px || runCatching { field.setFloat(config, px) }.isFailure) return draw()
        try {
            return draw()
        } finally {
            runCatching { field.setFloat(config, previous) }
        }
    }

    internal fun isControlCard(view: View): Boolean {
        var parent = view.parent
        repeat(12) {
            val name = parent?.javaClass?.simpleName ?: return false
            if (name == "TileGridItemContainer" || name == "HnControlCenterContainer") return true
            parent = parent?.parent
        }
        return false
    }

    fun install(module: XposedModule, loader: ClassLoader): Int {
        val model = Refl.cls("com.android.magic.blur.CentralSliderViewModel", loader) ?: return 0
        val paint = Refl.methodNamed(model, "turnOnViewBlur", 2) ?: return 0
        val corner = Refl.field(paint.parameterTypes[1], "sliderCornerRadius")?.takeIf { it.type == Float::class.javaPrimitiveType }
        val pkg = "com.hihonor.android.graphics.material."
        val manager = Refl.cls(pkg + "HnMaterialManager", loader) ?: return 0
        val clear = Refl.method(manager, "setHnMaterial", View::class.java,
            Refl.cls(pkg + "HnMaterial", loader) ?: return 0,
            Refl.cls(pkg + "HnMaterialOpt", loader) ?: return 0) ?: return 0
        return SystemUiHook.hook(module, paint, "honorduox-cc-slider-glass") { chain ->
            val host = chain.getArg(0) as? FrameLayout ?: return@hook chain.proceed()
            val owner = chain.thisObject ?: return@hook chain.proceed()
            // In particular, never touch the fullscreen brightness mirror or the volume popup.
            if (!isControlCard(host)) return@hook chain.proceed()
            val state = sliders.getOrPut(host) { Entry(owner) }
            val dp = radius
            if (dp == null) {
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
            val config = chain.getArg(1)
            val px = dp * host.resources.displayMetrics.density
            val result = withCorner(config, corner, px) {
                chain.proceed(arrayOf<Any>(target, config))
            }
            SurfaceStyle.updatePanel(target, dp, 0)
            result
        }
    }

    fun configure(percent: Int, radiusDp: Int?) {
        val reshape = radius != radiusDp
        if (!reshape && transparency == percent) return
        transparency = percent
        radius = radiusDp
        sliders.keys.toList().forEach { host ->
            val entry = sliders[host] ?: return@forEach
            val glass = entry.glass?.get()
            if (!reshape && radiusDp != null && glass != null) {
                glass.alpha = (100 - percent) / 100f
            } else if (host.isAttachedToWindow && (glass != null || radiusDp != null)) {
                val model = entry.model.get() ?: return@forEach
                // Rebuild the material once when its shape changes.
                Refl.invoke(Refl.methodNamed(model.javaClass, "register", 2), model, host, false)
            }
        }
    }
}
