package io.github.odomu.honorduo.hook.launcher

import android.os.Looper
import android.util.Log
import android.graphics.Outline
import android.graphics.Canvas
import android.graphics.RectF
import android.view.ViewOutlineProvider
import android.view.View
import android.view.ViewGroup
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.model.WidgetCardAppearance
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** Native widget-only lifecycle hooks. No global drawable hook or per-frame subtree scan. */
internal object WidgetCardSurfaces {
    private enum class Kind { Host, Root, Round }
    private var diagnostics: XposedModule? = null
    private var registrationCount = 0
    private fun report(message: String, error: Throwable? = null) {
        diagnostics?.let { LauncherGridLog.write(it, if (error == null) Log.INFO else Log.WARN, "WidgetCard: " + message, error) }
    }
    private var hostType: Class<*>? = null
    private var rootType: Class<*>? = null
    private var roundType: Class<*>? = null
    private var findView: Method? = null
    private var pluginRound: Method? = null
    private var manager: Method? = null
    private var refresh: Method? = null
    private var hostRadius: Field? = null
    private var roundRadius: Field? = null
    private var hostSetup: Method? = null
    private var hostRect: Field? = null
    private val tintTargets = WeakHashMap<View, Entry>()
    private var delegateTypes = emptyList<Class<*>>()
    private var roundSetup: Method? = null
    private val entries = WeakHashMap<View, Entry>()
    private val outlines = WeakHashMap<View, WidgetOutline>()
    @Volatile private var style = WidgetCardAppearance()
    private fun mainThread() = Looper.myLooper() == Looper.getMainLooper()

    private fun kind(view: View): Kind? = when {
        roundType?.isInstance(view) == true -> Kind.Round
        rootType?.isInstance(view) == true -> Kind.Root
        hostType?.isInstance(view) == true && !view.javaClass.simpleName.startsWith("Download") -> Kind.Host
        else -> null
    }

    internal fun desktop(view: View): Boolean {
        var parent = view.parent
        repeat(24) {
            val v = parent as? View ?: return false
            val name = v.javaClass.simpleName
            if (name == "ShortcutAndWidgetContainer" || name == "BaseIconAndWidgetContainer") return true
            parent = v.parent
        }
        return false
    }

    private fun register(view: View): Entry? {
        if (!mainThread()) return null
        val type = kind(view) ?: return null
        val tag = view.tag
        val optedOut = tag != null && (Refl.invoke(Refl.methodNamed(tag.javaClass, "isPluginCutRound", 0), tag) == true ||
            Refl.invoke(Refl.methodNamed(tag.javaClass, "isThemeStoreCard", 0), tag) == true)
        if (!desktop(view) || optedOut || (type == Kind.Round && Refl.invoke(pluginRound, view) == true)) {
            entries.remove(view)?.clear(view)
            return null
        }
        return entries.getOrPut(view) {
            if (registrationCount++ < 12) report("registered " + view.javaClass.simpleName + " " + type)
            Entry(type)
        }.also { it.updateTag(view.tag) }
    }

    private fun field(kind: Kind) = when (kind) {
        Kind.Host -> hostRadius
        Kind.Round -> roundRadius
        Kind.Root -> null
    }

    private fun nativeRadius(view: View, kind: Kind): Float {
        val own = Refl.getInt(field(kind), view, -1)
        if (own >= 0) return own.toFloat()
        return (if (kind == Kind.Host) 16 else 20) * view.resources.displayMetrics.density
    }

    private fun radius(view: View, value: WidgetCardAppearance = style): Int? =
        value.radiusPx(view.resources.displayMetrics.density, view.width, view.height)?.roundToInt()

    /** Keep the native provider/clip state for toggling off, including native zero-radius no-op. */
    private class WidgetOutline(view: View) : ViewOutlineProvider() {
        private var native = view.outlineProvider
        private var nativeClip = view.clipToOutline
        private var px = -1f

        fun ensure(view: View, value: Float) {
            if (view.outlineProvider !== this) {
                native = view.outlineProvider
                nativeClip = view.clipToOutline
                view.outlineProvider = this
            }
            if (!view.clipToOutline) view.clipToOutline = true
            if (px != value) {
                px = value
                view.invalidateOutline()
            }
        }

        override fun getOutline(view: View, outline: Outline) {
            val radius = px.coerceIn(0f, minOf(view.width, view.height) / 2f)
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }

        fun restore(view: View) {
            if (view.outlineProvider === this) {
                view.outlineProvider = native
                view.clipToOutline = nativeClip
            }
        }
    }

    private fun releaseOutline(view: View) {
        outlines.remove(view)?.restore(view)
    }

    // Honor text widgets paint their own gradient or photo on the RemoteViews root.
    // Only match a full-size root, never buttons, list rows or nested text backgrounds.
    internal fun face(host: View): View? {
        if (host !is ViewGroup || host.childCount != 1 || host.width <= 0 || host.height <= 0) return null
        val root = host.getChildAt(0)
        if (root.left != 0 || root.top != 0 || root.width != host.width || root.height != host.height) return null
        val bg = root.background
        return root.takeIf { bg is BitmapDrawable || bg is GradientDrawable && bg.shape == GradientDrawable.RECTANGLE }
    }

    private class Entry(val kind: Kind) {
        private var target: WeakReference<View>? = null
        private var backing = WidgetCardBacking()
        private val inner = WidgetFaceRadius()
        private var clip: WeakReference<View>? = null
        private var applying = false
        private var tintTarget: WeakReference<View>? = null
        private var drawOnHost = false
        private var savedWillNotDraw: Boolean? = null
        private val tint = WidgetCardTint()
        private val rect = RectF()

        private fun resetTint(view: View) {
            tintTarget?.get()?.let { if (tintTargets[it] === this) tintTargets.remove(it) }
            tintTarget = null
            drawOnHost = false
            savedWillNotDraw?.let { view.setWillNotDraw(it) }
            savedWillNotDraw = null
        }

        fun drawTint(view: View, canvas: Canvas, onDelegate: Boolean) {
            val d = style
            if (d.backgroundMode == 0) return
            if (onDelegate) {
                if (tintTarget?.get() !== view) return
                rect.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
            } else {
                if (!drawOnHost) return
                if (kind == Kind.Host) {
                    val nativeRect = Refl.get(hostRect, view) as? RectF ?: return
                    rect.set(nativeRect)
                } else rect.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
            }
            val px = d.radiusPx(view.resources.displayMetrics.density, view.width, view.height)
                ?: if (onDelegate) 20 * view.resources.displayMetrics.density else nativeRadius(view, kind)
            tint.draw(canvas, rect, d, px)
        }
        private var tag = WeakReference<Any>(null)
        fun updateTag(value: Any?) { tag = WeakReference(value) }
        fun tagChanged(view: View) = tag.get() !== view.tag

        fun clear(view: View? = null) {
            inner.clear()
            if (view != null) resetTint(view) else {
                tintTarget?.get()?.let { if (tintTargets[it] === this) tintTargets.remove(it) }
                tintTarget = null
                drawOnHost = false
            }
            target?.get()?.let { backing.clear(it) }
            clip?.get()?.let { releaseOutline(it) }
            target = null
            clip = null
        }

        fun beforeNativeBackground(view: View) {
            if (target?.get() === view) {
                backing.clear(view)
                target = null
            }
        }

        fun apply(view: View) {
            if (kind == Kind.Root || applying) return
            applying = true
            try {
                val d = style
                if (!d.active) {
                    clear(view)
                    return
                }
                val recognized = if (kind == Kind.Host) Refl.invoke(findView, view) as? View else null
                val explicit = if (kind == Kind.Host) view.findViewById<View>(android.R.id.background) else null
                // Prefer the native backing layer; do not guess from arbitrary children.
                val next = if (kind == Kind.Round) view
                    else recognized?.takeIf { it.background != null } ?: view.takeIf { it.background != null }
                        ?: recognized ?: explicit
                val face = if (kind == Kind.Host && d.radiusDp != null) face(view) else null
                inner.apply(face?.takeUnless { it === next }, d)
                if (target?.get() !== next) {
                    target?.get()?.let { backing.clear(it) }
                    backing = WidgetCardBacking()
                    target = next?.let { WeakReference(it) }
                }
                var nativeTint = false
                runCatching {
                val delegate = (recognized ?: explicit)?.takeIf { candidate ->
                    d.backgroundMode != 0 && delegateTypes.any { it.isInstance(candidate) }
                }
                val ownDraw = d.backgroundMode != 0 && delegate == null &&
                    (kind == Kind.Round || kind == Kind.Host && recognized != null && hostRect != null)
                if (tintTarget?.get() !== delegate || drawOnHost != ownDraw) {
                    resetTint(view)
                    if (delegate != null) {
                        tintTargets[delegate] = this
                        tintTarget = WeakReference(delegate)
                        delegate.invalidate()
                    } else if (ownDraw) {
                        savedWillNotDraw = view.willNotDraw()
                        if (view.willNotDraw()) view.setWillNotDraw(false)
                        drawOnHost = true
                    }
                }
                nativeTint = delegate != null || ownDraw
                delegate?.invalidate()
                }.onFailure { report("tint setup " + view.javaClass.simpleName, it) }
                // Hardware blur can hide View.background. Color that surface at the
                // native draw boundary rather than repeatedly replacing its drawable.
                val backingStyle = if (nativeTint) d.copy(backgroundMode = 0) else d
                next?.let { backing.apply(it, backingStyle, nativeRadius(view, kind),
                    kind == Kind.Round || it === recognized) }
                // Standard RemoteViews with an explicit background may not use the Honor draw path.
                val clipTarget = (if (kind == Kind.Round) view else face ?: recognized ?: explicit ?: next)
                    ?.takeIf { d.radiusDp != null }
                if (clip?.get() !== clipTarget) {
                    clip?.get()?.let { releaseOutline(it) }
                    clip = clipTarget?.let { WeakReference(it) }
                }
                if (clipTarget != null && d.radiusDp != null) {
                    val px = d.radiusPx(clipTarget.resources.displayMetrics.density, clipTarget.width, clipTarget.height) ?: 0f
                    outlines.getOrPut(clipTarget) { WidgetOutline(clipTarget) }.ensure(clipTarget, px)
                }
            } finally {
                applying = false
            }
        }
    }

    fun configure(settings: DecorSettings) {
        val next = WidgetCardAppearance.of(settings)
        if (next == style) return
        style = next
        report("configure radius=" + next.radiusDp + " background=" + next.backgroundMode + " entries=" + entries.size)
        runCatching { WidgetStackRadius.configure(next) }.onFailure { report("stack configure", it) }
        if (!mainThread()) return
        val blur = Refl.invoke(manager, null)
        for ((view, entry) in entries.toList()) {
            if (!view.isAttachedToWindow) continue
            runCatching {
                when (entry.kind) {
                    Kind.Round -> Refl.invoke(roundSetup, view)
                    Kind.Host -> Refl.invoke(hostSetup, view)
                    Kind.Root -> Unit
                }
                entry.apply(view)
                if (entry.kind != Kind.Root && blur != null) {
                    Refl.invoke(refresh, blur, view)
                    entry.apply(view)
                }
                view.invalidateOutline()
                view.invalidate()
            }
        }
    }

    fun install(module: XposedModule, loader: ClassLoader, initial: DecorSettings) {
        diagnostics = module
        style = WidgetCardAppearance.of(initial)
        report("install radius=" + style.radiusDp + " background=" + style.backgroundMode)
        val pkg = LauncherGridSettings.PACKAGE
        val host = Refl.cls("$pkg.LauncherAppWidgetHostView", loader)
        val root = Refl.cls("$pkg.cardstyle.view.AppCardRootView", loader)
        val round = Refl.cls("$pkg.cardstyle.view.AppCardRoundView", loader)
        hostType = host
        rootType = root
        roundType = round
        findView = Refl.methodNamed(host, "getFindView", 0)
        pluginRound = Refl.methodNamed(round, "isPluginCutRound", 0)
        hostRadius = Refl.field(host, "mRadius")?.takeIf { it.type == Int::class.javaPrimitiveType }
        roundRadius = Refl.field(round, "mRadius")?.takeIf { it.type == Int::class.javaPrimitiveType }
        hostRect = Refl.field(host, "mRectF")
        hostSetup = Refl.methodNamed(host, "setupRadius", 0)
        roundSetup = Refl.methodNamed(round, "setupRadius", 0)

        for ((type, setup, field) in listOf(Triple(host, hostSetup, hostRadius), Triple(round, roundSetup, roundRadius))) {
            if (type == null || setup == null || field == null || setup.declaringClass != type) continue
            module.launcherHook(setup).setId("honorduox-widget-radius-${type.simpleName}").intercept { chain ->
                val result = chain.proceed()
                // setupRadius is a native draw-time method: only one cached lookup and field write.
                if (style.radiusDp != null && mainThread()) runCatching {
                    val view = chain.thisObject as? View ?: return@runCatching
                    val entry = entries[view] ?: return@runCatching
                    if (entry.kind == Kind.Root) return@runCatching
                    val px = radius(view) ?: return@runCatching
                    if (field.getInt(view) != px) field.setInt(view, px)
                }
                result
            }
        }

        for ((type, name) in listOf(root to "getCardCornerRadius", root to "getOutlineRadius", host to "getCornerRadius",
            round to "getCornerRadius", round to "getRadius", host to "getEnforcedCornerRadius")) {
            val method = Refl.methodNamed(type, name, 0)?.takeIf { it.declaringClass == type } ?: continue
            module.launcherHook(method).setId("honorduox-widget-${type?.simpleName}-$name").intercept { chain ->
                if (style.radiusDp != null && mainThread()) {
                    val view = chain.thisObject as? View
                    val entry = view?.let { entries[it] }
                    if (view != null && entry != null && (entry.kind != Kind.Root || type == root)) {
                        val px = radius(view)
                        if (px != null) return@intercept if (method.returnType == Float::class.javaPrimitiveType) px.toFloat() else px
                    }
                }
                chain.proceed()
            }
        }

        for (type in listOfNotNull(host, root, round)) {
            for ((name, args) in listOf("onAttachedToWindow" to 0, "onDetachedFromWindow" to 0,
                "onLayout" to 5, "onSizeChanged" to 4, "onBackgroundRecognized" to 3, "setStaticBackground" to 1,
                "updateAppWidget" to 1)) {
                val method = Refl.methodNamed(type, name, args)?.takeIf { it.declaringClass == type } ?: continue
                module.launcherHook(method).setId("honorduox-widget-${type.simpleName}-$name").intercept { chain ->
                    val view = chain.thisObject as? View ?: return@intercept chain.proceed()
                    if (!mainThread()) return@intercept chain.proceed()
                    if (name == "onAttachedToWindow") runCatching { register(view) }
                    if (name == "onDetachedFromWindow") runCatching { entries.remove(view)?.clear(view) }
                    if (name == "setStaticBackground") runCatching { entries[view]?.beforeNativeBackground(view) }
                    val result = chain.proceed()
                    if (name != "onDetachedFromWindow") runCatching {
                        val known = entries[view]
                        val entry = if (known == null || known.tagChanged(view) || name == "updateAppWidget" ||
                            name == "onBackgroundRecognized") register(view) else known
                        if (style.active) entry?.apply(view)
                    }.onFailure { report("lifecycle " + name, it) }
                    result
                }
            }
        }

        // A preset or photo can replace the inner background without another layout.
        val text = Refl.cls("$pkg.widget.textwidget.CustomCardTextView", loader)
        val background = Refl.method(text, "applyBackgroundToParent", ViewGroup::class.java)
        if (background != null && background.declaringClass == text) runCatching {
            module.launcherHook(background).setId("honorduox-widget-text-background").intercept { chain ->
                val result = chain.proceed()
                if (style.radiusDp != null && mainThread()) runCatching {
                    val owner = (chain.getArg(0) as? View)?.parent as? View ?: return@runCatching
                    entries[owner]?.apply(owner)
                }
                result
            }
        }.onFailure { report("text background", it) }
        // MagicOS skips its outline setter for radius 0 and may replace the
        // provider during a material update; retain only registered widget outlines.
        val utils = Refl.cls("$pkg.cardstyle.utils.CardDynamicBlurUtils", loader)
        val nativeOutline = Refl.methodNamed(utils, "setCardOutlineProvider", 3)
        if (nativeOutline != null) module.launcherHook(nativeOutline)
            .setId("honorduox-widget-native-outline").intercept { chain ->
                val result = chain.proceed()
                if (style.radiusDp != null && mainThread()) runCatching {
                    val view = chain.getArg(0) as? View ?: return@runCatching
                    val outline = outlines[view] ?: return@runCatching
                    val px = style.radiusPx(view.resources.displayMetrics.density, view.width, view.height) ?: return@runCatching
                    outline.ensure(view, px)
                }
                result
            }
        val blur = Refl.cls("$pkg.cardstyle.blur.BlurBackgroundMgr", loader)
        manager = Refl.methodNamed(blur, "getInstance", 0)
        refresh = Refl.methodNamed(blur, "updateDynamicBlurParams", 1)
        report("core lifecycle and radius installed")
        runCatching { WidgetStackRadius.install(module, loader, style) }.onFailure { report("stack install", it) }
        delegateTypes = listOf("HnTransFrameLayout", "HnTransLinearLayout", "HnTransRelativeLayout", "HnTransViewGroup")
            .mapNotNull { Refl.cls("com.hihonor.uikit.transparency.widget.$it", loader) }
        val delegate = Refl.cls("com.hihonor.uikit.transparency.widget.HnTransEffectDelegate", loader)
        val delegateHost = Refl.field(delegate, "mHostView")
        val dispatch = Refl.methodNamed(delegate, "dispatchDraw", 1)
        if (delegateHost != null && dispatch != null) runCatching { module.widgetNativeHook(dispatch)
            .setId("honorduox-widget-native-tint").intercept { chain ->
                val result = chain.proceed()
                if (style.backgroundMode != 0 && mainThread()) runCatching {
                    val target = Refl.get(delegateHost, chain.thisObject) as? View ?: return@runCatching
                    val entry = tintTargets[target] ?: return@runCatching
                    val canvas = chain.getArg(0) as? Canvas ?: return@runCatching
                    entry.drawTint(target, canvas, true)
                }
                result
            } }.onFailure { report("delegate draw hook", it) }
        for (type in listOfNotNull(host, round)) {
            val draw = Refl.methodNamed(type, "onDraw", 1)?.takeIf { it.declaringClass == type } ?: continue
            runCatching { module.launcherHook(draw).setId("honorduox-widget-tint-" + type.simpleName).intercept { chain ->
                val result = chain.proceed()
                if (style.backgroundMode != 0 && mainThread()) runCatching {
                    val view = chain.thisObject as? View ?: return@runCatching
                    val canvas = chain.getArg(0) as? Canvas ?: return@runCatching
                    entries[view]?.drawTint(view, canvas, false)
                }
                result
            } }.onFailure { report("host draw hook " + type.simpleName, it) }
        }

        val decoration = Refl.cls("$pkg.transparentmode.DecorationMgr", loader) ?: return
        val build = Refl.methodNamed(decoration, "buildDecorationConfig", 3)
            ?.takeIf { it.parameterTypes.first().simpleName == "IDecorationView" } ?: return
        val shape = Refl.methodNamed(build.returnType, "getShapeConfig", 0) ?: return
        val alpha = Refl.field(shape.returnType, "alpha")
        val rad = Refl.field(shape.returnType, "radius")
        module.launcherHook(build).setId("honorduox-widget-material").intercept { chain ->
            val result = chain.proceed()
            val d = style
            if (!d.active || !mainThread()) return@intercept result
            val view = chain.getArg(0) as? View ?: return@intercept result
            val entry = entries[view] ?: return@intercept result
            if (entry.kind == Kind.Root) return@intercept result
            runCatching {
                val params = shape.invoke(result) ?: return@runCatching
                radius(view, d)?.let { rad?.setFloat(params, it.toFloat()) }
                if (d.transparency != 0 && alpha != null) alpha.setFloat(params, alpha.getFloat(params) * d.opacity)
            }
            result
        }
    }
}
