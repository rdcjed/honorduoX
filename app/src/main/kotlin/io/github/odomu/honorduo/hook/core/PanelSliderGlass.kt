package io.github.odomu.honorduo.hook.core

import android.graphics.Rect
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
    private class Shadow(var native: Float, var applied: Float)
    private val shadows = WeakHashMap<View, Shadow>()
    private var mirrorFlag: Field? = null
    private var dialogFlag: Field? = null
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

    // Only the brightness mirror is hosted outside the grid. Dialog sliders
    // share the base class but must keep the system's own appearance.
    internal fun isMirror(view: View): Boolean {
        val flag = mirrorFlag ?: return false
        return flag.declaringClass.isInstance(view) && Refl.get(flag, view) == true &&
            Refl.get(dialogFlag, view) != true
    }

    internal fun isControlCard(view: View): Boolean {
        if (isMirror(view)) return true
        var parent = view.parent
        repeat(12) {
            val name = parent?.javaClass?.simpleName ?: return false
            if (name == "TileGridItemContainer" || name == "HnControlCenterContainer") return true
            parent = parent.parent
        }
        return false
    }

    internal fun lightRadius(view: View, dp: Int?): Float? {
        if (dp == null || view.width <= 0 || view.height <= 0 || !isControlCard(view)) return null
        return minOf(dp * view.resources.displayMetrics.density, minOf(view.width, view.height) / 2f)
    }

    internal fun updateShadow(view: View, px: Float?) {
        if (px == null && view !in shadows) return
        val background = view.background ?: return
        val current = Refl.get(Refl.field(background.javaClass, "mCornerRadius"), background) as? Float ?: return
        val setter = Refl.method(view.javaClass, "setCornerRadius", Float::class.javaPrimitiveType!!) ?: return
        if (px == null) {
            val state = shadows.remove(view) ?: return
            if (current == state.applied && current != state.native) Refl.invoke(setter, view, state.native)
            return
        }
        val state = shadows.getOrPut(view) { Shadow(current, current) }
        if (current != state.applied) state.native = current
        if (current != px) Refl.invoke(setter, view, px)
        state.applied = px
    }

    // MagicOS draws a separate light across nearby controls while pressing.
    // Its G2 outline provider does not consult the Android View outline.
    private fun installLight(module: XposedModule, loader: ClassLoader): Int {
        val provider = Refl.cls("com.android.systemui.ViewLightEffectHelper\$mMediumOutLineProvider\$1", loader)
        val outline = Refl.methodNamed(provider, "getOutline", 2) ?: return 0
        val set = Refl.method(outline.parameterTypes[1], "setRoundRect", Rect::class.java,
            Float::class.javaPrimitiveType!!) ?: return 0
        return SystemUiHook.hook(module, outline, "honorduox-cc-press-outline") { chain ->
            val view = chain.getArg(0) as? View ?: return@hook chain.proceed()
            val px = lightRadius(view, radius) ?: return@hook chain.proceed()
            runCatching { set.invoke(chain.getArg(1), Rect(0, 0, view.width, view.height), px) }
                .getOrElse { chain.proceed() }
        }
    }

    fun install(module: XposedModule, loader: ClassLoader): Int {
        val pkg = "com.android.systemui.settings.brightness."
        mirrorFlag = Refl.field(Refl.cls(pkg + "HnBrightnessSliderView", loader), "mIsMirror")
        dialogFlag = Refl.field(Refl.cls(pkg + "HnCentralSliderView", loader), "isSliderViewFromDialog")
        return installLight(module, loader) + installGlass(module, loader)
    }

    private fun installGlass(module: XposedModule, loader: ClassLoader): Int {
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
            if (!isControlCard(host)) return@hook chain.proceed()
            val state = sliders.getOrPut(host) { Entry(owner) }
            val dp = radius
            if (dp == null) {
                state.remove(host)
                return@hook chain.proceed()
            }
            val config = chain.getArg(1)
            val px = dp * host.resources.displayMetrics.density
            // Over the wallpaper keep native contrast. Only change the shape.
            if (isMirror(host)) return@hook withCorner(config, corner, px) { chain.proceed() }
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
            val result = withCorner(config, corner, px) {
                chain.proceed(arrayOf<Any>(target, config))
            }
            SurfaceStyle.updatePanel(target, dp, 0)
            result
        }
    }

    fun refresh(host: View) {
        if (host !is FrameLayout || !host.isAttachedToWindow) return
        val model = sliders[host]?.model?.get() ?: return
        Refl.invoke(Refl.methodNamed(model.javaClass, "register", 2), model, host, false)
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
            } else if (glass != null || radiusDp != null || (reshape && isMirror(host))) {
                // Rebuild the material once when its shape changes.
                refresh(host)
            }
        }
    }
}
