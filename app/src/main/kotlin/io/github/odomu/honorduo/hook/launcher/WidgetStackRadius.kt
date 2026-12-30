package io.github.odomu.honorduo.hook.launcher

import android.os.Looper
import android.util.Log
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.WidgetCardAppearance
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** Bind only desktop stack items. The YOYO split has its own loader and its own draw-time radius. */
internal object WidgetStackRadius {
    private const val HOME = LauncherGridSettings.PACKAGE
    private const val PLUGIN = "$HOME.cardstack.view"
    private const val ITEM = "$PLUGIN.CardStackItemView"
    private const val SHELL = "com.hihonor.uikit.hncomposestackview.widget.HnStackItemCornerContainerView"
    private val loaders = WeakHashMap<ClassLoader, Boolean>()
    private val tracked = WeakHashMap<View, WeakReference<Any>>()
    private val cards = WeakHashMap<View, CardRadius>()
    private var style = WidgetCardAppearance()

    // CardView caches its own fill radius separately from the item's clipping path.
    internal class CardRadius(type: Class<*>) {
        private val getter = Refl.methodNamed(type, "getRadius", 0)
        private val setter = generateSequence<Class<*>>(type) { it.superclass }
            .firstNotNullOfOrNull { Refl.method(it, "setRadius", Float::class.javaPrimitiveType!!) }
        private var original: Float? = null
        private var applied: Float? = null

        fun apply(view: View, px: Float?) {
            if (setter == null) return
            val current = Refl.invoke(getter, view) as? Float ?: return
            if (current != applied) original = current
            val next = px ?: original ?: return
            if (next != current) Refl.invoke(setter, view, next)
            applied = px
        }
    }

    private fun bind(view: View): Boolean {
        val parent = view.parent ?: return false
        if (tracked[view]?.get() === parent) return true
        if (!WidgetCardSurfaces.desktop(view)) return false
        tracked[view] = WeakReference(parent)
        return true
    }

    private fun updateCard(view: View) {
        val px = style.radiusPx(view.resources.displayMetrics.density, view.width, view.height)
        if (px == null) cards.remove(view)?.apply(view, null)
        else cards.getOrPut(view) { CardRadius(view.javaClass) }.apply(view, px)
    }

    private fun updateItem(view: View) {
        if (!bind(view)) return
        updateCard(view)
        val shell = view.parent as? View ?: return
        if (shell.javaClass.name != SHELL) return
        updateCard(shell)
        shell.invalidateOutline()
        shell.invalidate()
    }

    fun configure(value: WidgetCardAppearance) {
        if (value.radiusDp == style.radiusDp) return
        style = value
        if (Looper.myLooper() != Looper.getMainLooper()) return
        for (view in tracked.keys.toList()) {
            if (!view.isAttachedToWindow || !bind(view)) continue
            if (view.javaClass.name.startsWith("$PLUGIN.")) updateItem(view)
            view.invalidateOutline()
            view.invalidate()
        }
    }

    private fun radiusHook(module: XposedModule, type: Class<*>, name: String, scope: Class<*> = type) {
        val method = Refl.method(type, name)?.takeIf { it.declaringClass == type } ?: return
        val float = method.returnType == Float::class.javaPrimitiveType
        if (!float && method.returnType != Int::class.javaPrimitiveType) return
        runCatching {
            module.widgetNativeHook(method).setId("honorduox-widget-stack-${type.simpleName}-$name").intercept { chain ->
                if (style.radiusDp == null || Looper.myLooper() != Looper.getMainLooper()) return@intercept chain.proceed()
                val view = chain.thisObject as? View ?: return@intercept chain.proceed()
                if (!scope.isInstance(view) || !bind(view)) return@intercept chain.proceed()
                val px = style.radiusPx(view.resources.displayMetrics.density, view.width, view.height)
                    ?: return@intercept chain.proceed()
                if (float) px else px.roundToInt()
            }
        }.onFailure { LauncherGridLog.write(module, Log.WARN, "Widget stack: $name", it) }
    }

    private fun plugin(module: XposedModule, loader: ClassLoader) {
        if (loaders.containsKey(loader)) return
        val item = Refl.cls(ITEM, loader) ?: return
        val actual = item.classLoader ?: return
        if (loaders.put(actual, true) != null) return
        for (name in listOf("getCardStackItemRadius", "getCornerRadius", "getOutlineRadius", "getCustomRadius")) {
            radiusHook(module, item, name)
        }
        val layout = Refl.methodNamed(item, "onLayout", 5)?.takeIf { it.declaringClass == item } ?: return
        module.launcherHook(layout).setId("honorduox-widget-stack-layout").intercept { chain ->
            val result = chain.proceed()
            val view = chain.thisObject as? View
            if (view != null) runCatching { updateItem(view) }
            result
        }
    }

    fun install(module: XposedModule, loader: ClassLoader, initial: WidgetCardAppearance) {
        style = initial
        // The launcher may not see split classes until the recommendation widget is added.
        val grid = Refl.cls("$HOME.ShortcutAndWidgetContainer", loader)
        val added = Refl.method(grid, "onViewAdded", View::class.java)?.takeIf { it.declaringClass == grid }
        if (added != null) module.launcherHook(added).setId("honorduox-widget-stack-loader").intercept { chain ->
            val child = chain.getArg(0) as? View
            if (child != null && child.javaClass.name.startsWith("$PLUGIN.HnIndicator")) {
                runCatching { child.javaClass.classLoader?.let { plugin(module, it) } }
                    .onFailure { LauncherGridLog.write(module, Log.WARN, "Widget stack plugin", it) }
            }
            chain.proceed()
        }
        runCatching { plugin(module, loader) }
        for (name in listOf("$HOME.manualstack.view.ManualStackGroup", "$HOME.cardset.view.CardSetStackItemView")) {
            Refl.cls(name, loader)?.let { radiusHook(module, it, "getOutlineRadius") }
        }
        for (name in listOf("$HOME.manualstack.view.ManualStack", "$HOME.cardset.view.HnCardSetStackView",
            "$HOME.cardset.view.CardSetStackItemView", "com.hihonor.uikit.hnmultistackview.widget.HnStackItemCornerContainerView")) {
            val scope = Refl.cls(name, loader) ?: continue
            val owner = Refl.method(scope, "getCornerRadius")?.declaringClass ?: continue
            radiusHook(module, owner, "getCornerRadius", scope)
        }
    }
}
