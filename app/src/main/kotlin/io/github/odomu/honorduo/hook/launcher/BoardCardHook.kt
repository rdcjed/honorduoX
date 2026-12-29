package io.github.odomu.honorduo.hook.launcher

import android.app.Application
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.WidgetCardAppearance
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** HonorBoard owns the overlay. Hook only its card classes, never the search bar or framework views. */
internal object BoardCardHook {
    private const val PREFIX = "com.hihonor.intelligent."
    private const val SCENE = PREFIX + "feature.multi.scene.presentation.item.BaseCardItemView"
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val attached = WeakHashMap<View, State>()
    @Volatile private var style = WidgetCardAppearance()
    private var preferences: SharedPreferences? = null

    internal fun appearance(enabled: Boolean, d: DecorSettings) = WidgetCardAppearance(
        radiusDp = d[Decor.BoardRadius].takeIf { enabled && d.on(Decor.BoardRadiusEnabled) }
    )

    private class State(val stack: Boolean) {
        val face = WidgetFaceRadius()
        var card: WidgetStackRadius.CardRadius? = null

        fun apply(view: View, next: WidgetCardAppearance, refresh: Boolean) {
            face.apply(view, next)
            if (stack) {
                val px = next.radiusPx(view.resources.displayMetrics.density, view.width, view.height)
                if (px != null && card == null) card = WidgetStackRadius.CardRadius(view.javaClass)
                card?.apply(view, px)
                if (px == null) card = null
            }
            if (!refresh) return
            // Rebuild the cached material only on a settings change.
            val engine = Refl.invoke(Refl.method(view.javaClass, "getTransparentEngine"), view)
            if (engine != null) {
                Refl.invoke(Refl.methodNamed(engine.javaClass, "updateTransparentEffect", 1), engine, view)
            }
            view.invalidateOutline()
            view.invalidate()
            if (stack) (view.parent as? View)?.invalidateOutline()
        }
    }

    private fun reload() {
        val prefs = preferences ?: return
        val next = runCatching {
            appearance(prefs.launcherEnabled(), DecorSettings.read(prefs.getString(DecorSettings.KEY, null)))
        }.getOrDefault(WidgetCardAppearance())
        if (style == next) return
        style = next
        for ((view, state) in attached.toList()) {
            if (view.isAttachedToWindow) runCatching { state.apply(view, next, true) }
        }
    }

    private val refresh = Runnable { reload() }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == DecorSettings.KEY || key == Prefs.KEY_ENABLED) {
            main.removeCallbacks(refresh)
            main.post(refresh)
        }
    }

    fun install(module: XposedModule, loader: ClassLoader) {
        if (Application.getProcessName() != Prefs.BOARD_PACKAGE || preferences != null) return
        val prefs = module.getRemotePreferences(Prefs.NAME)
        preferences = prefs
        prefs.registerOnSharedPreferenceChangeListener(listener)
        reload()
        val classes = mapOf(
            PREFIX + "widget.HonorBoardBaseCardViewHolder" to listOf("getRadius", "getCardItemRadius", "getCardRoundRadius"),
            PREFIX + "feature.card.presentation.ui.widget.HonorCardViewRoot" to listOf("getCommonRadius", "getCardRoundRadius"),
            SCENE to listOf("getCardG2Radius", "getCardRoundRadius", "getCornerRadius"),
        )
        for ((name, getters) in classes) {
            val type = Refl.cls(name, loader)?.takeIf { View::class.java.isAssignableFrom(it) } ?: continue
            fun hook(methodName: String, action: XposedInterface.Hooker) {
                val method = Refl.method(type, methodName)?.takeIf { it.declaringClass == type } ?: return
                runCatching {
                    module.hook(method).setPriority(XposedInterface.PRIORITY_LOWEST)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .setId("honorduox-board-${type.simpleName}-$methodName").intercept(action)
                }
            }
            for (getter in getters) {
                val result = Refl.method(type, getter)?.returnType ?: continue
                val integer = result == Int::class.javaPrimitiveType
                if (!integer && result != Float::class.javaPrimitiveType) continue
                hook(getter) { chain ->
                    val current = style
                    val view = chain.thisObject as? View
                    if (current.radiusDp == null || view == null) return@hook chain.proceed()
                    val px = current.radiusPx(view.resources.displayMetrics.density, view.width, view.height)
                        ?: return@hook chain.proceed()
                    if (integer) px.roundToInt() else px
                }
            }
            hook("onAttachedToWindow") { chain ->
                val result = chain.proceed()
                val view = chain.thisObject as? View ?: return@hook result
                val state = attached.getOrPut(view) { State(name == SCENE) }
                if (style.active) runCatching { state.apply(view, style, false) }
                result
            }
            hook("onDetachedFromWindow") { chain ->
                val view = chain.thisObject as? View
                if (view != null) runCatching { attached.remove(view)?.apply(view, WidgetCardAppearance(), false) }
                chain.proceed()
            }
        }
    }
}
