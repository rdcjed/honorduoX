package io.github.odomu.honorduo.hook.launcher

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference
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
    private const val HOLDER = PREFIX + "widget.HonorBoardBaseCardViewHolder"
    private const val ROOT = PREFIX + "feature.card.presentation.ui.widget.HonorCardViewRoot"
    private const val MATERIAL = "com.hihonor.servicecore.utils.transparent.engineImpl.MaterialTransparentEngine"
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val attached = WeakHashMap<View, State>()
    @Volatile private var style = WidgetCardAppearance()
    private var preferences: SharedPreferences? = null
    private var receiverInstalled = false

    internal fun appearance(enabled: Boolean, d: DecorSettings) = if (!enabled) WidgetCardAppearance() else WidgetCardAppearance(
        radiusDp = d[Decor.BoardRadius].takeIf { d.on(Decor.BoardRadiusEnabled) },
        transparency = if (d.on(Decor.BoardTransparencyEnabled)) d[Decor.BoardTransparency] else 0,
        backgroundMode = d[Decor.BoardBackground],
        start = d[Decor.BoardStart], end = d[Decor.BoardEnd],
    )

    private fun registerReceiver(context: Context) {
        if (receiverInstalled || Build.VERSION.SDK_INT < 34) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != Prefs.ACTION_RELOAD_BOARD || sentFromPackage != Prefs.PACKAGE_NAME ||
                    sentFromUid < 0 || !intent.hasExtra(Prefs.KEY_ENABLED)) return
                val raw = intent.getStringExtra(DecorSettings.KEY) ?: return
                if (raw.length > 2048) return
                main.removeCallbacks(refresh)
                publish(appearance(intent.getBooleanExtra(Prefs.KEY_ENABLED, false), DecorSettings.read(raw)))
            }
        }
        runCatching {
            (context.applicationContext ?: context).registerReceiver(receiver,
                IntentFilter(Prefs.ACTION_RELOAD_BOARD), null, main, Context.RECEIVER_EXPORTED)
        }.onSuccess { receiverInstalled = true }
    }

    private fun read(instance: Any?, name: String) =
        instance?.let { Refl.invoke(Refl.methodNamed(it.javaClass, name, 0), it) }

    internal class State(private val stack: Boolean, private val root: Boolean = false) {
        val face = WidgetFaceRadius()
        var card: WidgetStackRadius.CardRadius? = null
        private var backing: WidgetCardBacking? = null
        private var innerTarget = WeakReference<View>(null)
        private val inner = WidgetCardBacking()
        private var reported = false
        var materialRemoved = false
            private set
        private var updating = false

        private fun nested(view: View): Boolean {
            var parent = view.parent as? View
            while (parent != null) {
                if (attached[parent]?.stack == true) return true
                parent = parent.parent as? View
            }
            return false
        }

        private fun nativeTint(view: View): Int {
            val params = read(view, "getDecorationParams")
            val overlay = read(params, "getOverlayColor") as? Int ?: 0
            if (overlay ushr 24 != 0) return overlay
            val mask = read(params, "getGaussMaskColor") as? Int ?: 0
            if (mask ushr 24 != 0) return mask
            val value = android.util.TypedValue()
            view.context.theme.resolveAttribute(android.R.attr.colorBackground, value, true)
            return value.data
        }

        // HonorBoard attaches its glass to the content host. Fading the host also
        // fades the text. Replace only the material with a drawable on that host.
        private fun background(view: View, next: WidgetCardAppearance, refresh: Boolean) {
            val engine = read(view, "getTransparentEngine")
            val material = engine?.javaClass?.name == MATERIAL
            val replace = !root && (next.transparency != 0 || next.backgroundMode != 0)
            if (!replace) {
                innerTarget.get()?.let(inner::clear)
                innerTarget.clear()
                backing?.clear(view)
                backing = null
                face.apply(view, next)
                if (refresh && engine != null) {
                    val method = if (materialRemoved) "applyTransparentEffect" else "updateTransparentEffect"
                    Refl.invoke(Refl.methodNamed(engine.javaClass, method, 1), engine, view)
                }
                materialRemoved = false
                return
            }
            face.clear()
            if (material && !materialRemoved) {
                val remove = Refl.methodNamed(engine.javaClass, "removeTransparentEffect", 1) ?: return
                remove.invoke(engine, view)
                materialRemoved = true
            }
            val radius = (read(view, "getCardRoundRadius") as? Number)?.toFloat() ?: 0f
            val layer = backing ?: WidgetCardBacking().also { backing = it }
            val fill = when {
                !stack && nested(view) -> next.copy(backgroundMode = 1, transparency = 100)
                next.backgroundMode != 0 -> next
                material || !layer.hasNativeFill(view) -> {
                    val tint = nativeTint(view)
                    val opacity = ((tint ushr 24) * next.opacity * 100 / 255).roundToInt()
                    next.copy(backgroundMode = 1, start = tint and 0xffffff, transparency = 100 - opacity)
                }
                else -> next
            }
            val host = read(view, "getInnerHostView") as? ViewGroup
            val child = host?.takeIf { it.childCount == 1 }?.getChildAt(0)
            val target = if (child != null && child.width > 0 && child.width == host.width &&
                child.height == host.height && child.background is android.graphics.drawable.GradientDrawable) child else host
            if (innerTarget.get() !== target) {
                innerTarget.get()?.let(inner::clear)
                innerTarget = WeakReference(target)
            }
            if (io.github.odomu.honorduo.BuildConfig.DEBUG && !reported) {
                reported = true
                android.util.Log.d("DuoSurface", "${view.javaClass.simpleName} engine=${engine?.javaClass?.simpleName} native=${view.background?.javaClass?.simpleName} host=${host?.javaClass?.simpleName}/${host?.background?.javaClass?.simpleName} face=${child?.javaClass?.simpleName}/${child?.background?.javaClass?.simpleName}")
            }
            if (target != null && (fill.backgroundMode != 0 || target.background != null)) {
                layer.apply(view, fill.copy(backgroundMode = 1, transparency = 100), radius, allowEmpty = true)
                inner.apply(target, fill, radius, allowEmpty = true)
            } else {
                innerTarget.get()?.let(inner::clear)
                innerTarget.clear()
                layer.apply(view, fill, radius, allowEmpty = true)
            }
        }

        fun apply(view: View, next: WidgetCardAppearance, refresh: Boolean) {
            if (updating) return
            updating = true
            try {
                background(view, next, refresh)
            } finally {
                updating = false
            }
            if (stack) {
                val px = next.radiusPx(view.resources.displayMetrics.density, view.width, view.height)
                if (px != null && card == null) card = WidgetStackRadius.CardRadius(view.javaClass)
                card?.apply(view, px)
                if (px == null) card = null
            }
            if (!refresh) return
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
        publish(next)
    }

    private fun publish(next: WidgetCardAppearance) {
        if (style == next) return
        style = next
        for ((view, state) in attached.toList()) {
            if (view.isAttachedToWindow) runCatching { state.apply(view, next, true) }
                .onFailure { if (io.github.odomu.honorduo.BuildConfig.DEBUG) android.util.Log.w("DuoSurface", "Card refresh failed", it) }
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
            PREFIX + "widget.HonorBoardWidgetViewHolder" to emptyList(),
            HOLDER to listOf("getRadius", "getCardItemRadius", "getCardRoundRadius"),
            ROOT to listOf("getCommonRadius", "getCardRoundRadius"),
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
            if (name.endsWith(".HonorBoardWidgetViewHolder")) {
                hook("onShow") { chain ->
                    val result = chain.proceed()
                    val view = chain.thisObject as? View ?: return@hook result
                    if (style.active) runCatching { attached[view]?.apply(view, style, true) }
                    result
                }
                continue
            }
            hook("onAttachedToWindow") { chain ->
                val result = chain.proceed()
                val view = chain.thisObject as? View ?: return@hook result
                registerReceiver(view.context)
                val state = attached.getOrPut(view) { State(name == SCENE, name == ROOT) }
                if (style.active) runCatching { state.apply(view, style, false) }
                result
            }
            if (name == HOLDER) hook("updateBackground") { chain ->
                val result = chain.proceed()
                val view = chain.thisObject as? View ?: return@hook result
                if (style.active) runCatching { attached[view]?.apply(view, style, false) }
                result
            }
            hook("onDetachedFromWindow") { chain ->
                val view = chain.thisObject as? View
                if (view != null) runCatching { attached.remove(view)?.apply(view, WidgetCardAppearance(), false) }
                chain.proceed()
            }
        }
        val material = Refl.cls(MATERIAL, loader) ?: return
        // drawHighlight calls updateTransparentEffect while drawing. Never rebuild
        // or invalidate a card from that path when our backing already owns it.
        for (name in listOf("applyTransparentEffect", "updateTransparentEffect", "drawHighlight")) {
            val arity = if (name == "drawHighlight") 2 else 1
            val method = Refl.methodNamed(material, name, arity)?.takeIf {
                it.declaringClass == material && it.returnType == Void.TYPE
            } ?: continue
            runCatching {
                module.hook(method).setPriority(XposedInterface.PRIORITY_LOWEST)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .setId("honorduox-board-$name").intercept { chain ->
                        val current = style
                        if ((current.backgroundMode != 0 || current.transparency != 0) &&
                            attached[chain.getArg(0) as? View]?.materialRemoved == true) null
                        else chain.proceed()
                    }
            }
        }
    }
}
