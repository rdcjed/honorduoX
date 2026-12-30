package io.github.odomu.honorduo.hook.core

import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

/** Only installed on a dedicated background view. Never fade its parent or siblings. */
internal class SurfaceStyle private constructor(view: View, private val blurRadius: Field?, private val repaint: Method?) :
    ViewOutlineProvider(), View.OnAttachStateChangeListener {
    private var nativeRadius = blurRadius?.getFloat(view)
    private var nativeOutline = view.outlineProvider
    private var nativeClip = view.clipToOutline
    private var nativeAlpha = view.transitionAlpha
    private var appliedAlpha = nativeAlpha
    private var radius = -1f
    private var panelRadiusDp: Int? = null
    private var panelTransparency = 0
    private var shape: WeakReference<GradientDrawable>? = null
    private var originalRadius = 0f
    private var originalCorners: FloatArray? = null

    override fun getOutline(view: View, outline: Outline) {
        outline.setRoundRect(0, 0, view.width, view.height, radius.coerceIn(0f, minOf(view.width, view.height) / 2f))
    }

    private fun resetShape() {
        shape?.get()?.let {
            // The ROM may have already restyled this drawable before replacing it.
            if (it.cornerRadius != radius || it.cornerRadii != null) return@let
            if (originalCorners != null) it.cornerRadii = originalCorners else it.cornerRadius = originalRadius
        }
        shape = null
    }

    private fun apply(view: View, dp: Int, transparency: Int) {
        if (view.outlineProvider !== this) {
            nativeOutline = view.outlineProvider
            nativeClip = view.clipToOutline
        }
        if (view.transitionAlpha != appliedAlpha) nativeAlpha = view.transitionAlpha
        val px = dp * view.resources.displayMetrics.density
        // Clipping cannot fill the corners of an already rounded MagicOS material.
        if (blurRadius != null) {
            val currentRadius = blurRadius.getFloat(view)
            if (currentRadius != radius) nativeRadius = currentRadius
            if (currentRadius != px) {
                blurRadius.setFloat(view, px)
                if (view.isAttachedToWindow && repaint != null) Refl.invoke(repaint, view, false)
            }
        }
        // Repainting a glass layer may clear its outline provider.
        if (view.outlineProvider !== this) view.outlineProvider = this
        val current = ((view as? ImageView)?.drawable as? GradientDrawable)
            ?: view.background as? GradientDrawable
        if (shape?.get() !== current) {
            resetShape()
            if (current != null && current.shape == GradientDrawable.RECTANGLE) {
                current.mutate()
                originalCorners = current.cornerRadii?.clone()
                originalRadius = current.cornerRadius
                shape = WeakReference(current)
            }
        }
        shape?.get()?.let {
            if (it.cornerRadius != px || it.cornerRadii != null) {
                if (radius >= 0f && (it.cornerRadius != radius || it.cornerRadii != null)) {
                    originalCorners = it.cornerRadii?.clone()
                    originalRadius = it.cornerRadius
                }
                it.cornerRadius = px
            }
        }
        if (radius != px) {
            radius = px
            view.invalidateOutline()
        }
        if (!view.clipToOutline) view.clipToOutline = true
        appliedAlpha = nativeAlpha * (100 - transparency) / 100f
        if (view.transitionAlpha != appliedAlpha) view.transitionAlpha = appliedAlpha
    }

    private fun restore(view: View) {
        styles.remove(view)
        val ownedOutline = view.outlineProvider === this
        val field = blurRadius
        val original = nativeRadius
        if (field != null && original != null) runCatching {
            if (field.getFloat(view) == radius && original != radius) {
                field.setFloat(view, original)
                if (view.isAttachedToWindow && repaint != null) Refl.invoke(repaint, view, false)
            }
        }
        resetShape()
        if (ownedOutline && view.outlineProvider === this) {
            view.outlineProvider = nativeOutline
            view.clipToOutline = nativeClip
        }
        if (view.transitionAlpha == appliedAlpha) view.transitionAlpha = nativeAlpha
        view.removeOnAttachStateChangeListener(this)
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) = restore(v)

    companion object {
        // MagicOS can replace an outline during blur/theme transitions. The view owns
        // our attach listener, and this lookup must never keep a detached view alive.
        private val styles = WeakHashMap<View, WeakReference<SurfaceStyle>>()

        fun current(view: View): Boolean {
            val style = view.outlineProvider as? SurfaceStyle ?: return false
            val dp = style.panelRadiusDp
            if (dp != null && style.radius != dp * view.resources.displayMetrics.density) return false
            val drawable = style.shape?.get()
            if (drawable != null && (drawable.cornerRadius != style.radius || drawable.cornerRadii != null)) return false
            return view.clipToOutline && view.transitionAlpha == style.appliedAlpha &&
                drawable === (((view as? ImageView)?.drawable as? GradientDrawable)
                    ?: view.background as? GradientDrawable)
        }

        // MagicOS schedules G2 outlines after layout. Keep its latest provider for
        // restoration, then reapply only to views owned by the control panel.
        internal fun refreshPanel(view: View?) {
            if (view == null) return
            val style = styles[view]?.get() ?: return
            val dp = style.panelRadiusDp ?: return
            if (!current(view)) updatePanel(view, dp, style.panelTransparency)
        }

        fun installPanelOutlines(module: XposedModule, loader: ClassLoader): Int {
            val utils = Refl.cls("com.android.systemui.qs.HwQsUtils", loader) ?: return 0
            var count = 0
            for ((name, arity) in listOf("setCurvatureRoundOutline" to 5, "setRoundOutline" to 2)) {
                val method = Refl.methodNamed(utils, name, arity) ?: continue
                if (method.parameterTypes[1] != View::class.java) continue
                count += SystemUiHook.hook(module, method, "honorduox-cc-$name") { chain ->
                    val result = chain.proceed()
                    refreshPanel(chain.getArg(1) as? View)
                    result
                }
            }
            return count
        }

        // Native tile state changes can reset a glass radius without another layout.
        // Restrict interception to glass views already registered by PanelBackgrounds.
        fun installPanelBlur(module: XposedModule, loader: ClassLoader): Int {
            val type = Refl.cls("com.hihonor.systemui.magic.blur.HnBlurView", loader) ?: return 0
            val setter = Refl.method(type, "updateHighLightInfo", Float::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!)
            return SystemUiHook.hook(module, setter, "honorduox-panel-native-glass-radius") { chain ->
                val view = chain.thisObject as? View ?: return@hook chain.proceed()
                val style = styles[view]?.get() ?: return@hook chain.proceed()
                val dp = style.panelRadiusDp ?: return@hook chain.proceed()
                val requested = (chain.getArg(0) as? Number)?.toFloat() ?: return@hook chain.proceed()
                if (requested != style.radius) style.nativeRadius = requested
                val result = chain.proceed(arrayOf<Any>(dp * view.resources.displayMetrics.density, chain.getArg(1)))
                // Native has already drawn with the chosen radius. Do not rebuild glass again.
                if (view.outlineProvider !== style || !view.clipToOutline) {
                    runCatching { style.apply(view, dp, style.panelTransparency) }
                }
                result
            }
        }

        fun updatePanel(view: View, radius: Int, transparency: Int) {
            val old = styles[view]?.get()
            if (old != null) {
                old.panelRadiusDp = radius
                old.panelTransparency = transparency
                return update(view, true, radius, transparency)
            }
            val type = view.javaClass.takeIf { it.simpleName == "HnBlurView" }
            val field = Refl.field(type, "mRadius")?.takeIf { it.type == Float::class.javaPrimitiveType }
            val refresh = Refl.method(type, "turnOnViewBlurWithParams", Boolean::class.javaPrimitiveType!!)
            update(view, true, radius, transparency, field, refresh)
            styles[view]?.get()?.let { it.panelRadiusDp = radius; it.panelTransparency = transparency }
        }

        fun update(view: View, enabled: Boolean, radius: Int, transparency: Int, blurRadius: Field? = null, repaint: Method? = null) {
            val old = styles[view]?.get()
            if (!enabled) {
                old?.restore(view)
                return
            }
            val style = old ?: SurfaceStyle(view, blurRadius, repaint).also {
                styles[view] = WeakReference(it)
                view.addOnAttachStateChangeListener(it)
            }
            try {
                style.apply(view, radius, transparency.coerceIn(0, 100))
            } catch (_: Exception) {
                style.restore(view)
            }
        }
    }
}
