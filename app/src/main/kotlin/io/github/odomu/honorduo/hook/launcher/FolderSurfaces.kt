package io.github.odomu.honorduo.hook.launcher

import android.view.View
import android.widget.ImageView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.PanelBackgrounds
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.hook.core.SurfaceStyle
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** Desktop previews only. An open folder uses the launcher's full-screen wallpaper blur. */
internal object FolderSurfaces {
    private val previews = WeakHashMap<View, Unit>()
    private val cards = WeakHashMap<View, PanelBackgrounds>()
    private var blurRadius: Field? = null
    private var manager: Method? = null
    private var refresh: Method? = null
    @Volatile private var style = DecorSettings.Default

    fun configure(next: DecorSettings) {
        val previous = style
        style = next
        if (next.on(Decor.FolderSurface) == previous.on(Decor.FolderSurface) &&
            (!next.on(Decor.FolderSurface) || next[Decor.FolderRadius] == previous[Decor.FolderRadius] &&
                next[Decor.FolderTransparency] == previous[Decor.FolderTransparency])) return
        val blur = Refl.invoke(manager, null)
        for (view in previews.keys.toList() + cards.keys.toList()) {
            if (!view.isAttachedToWindow) continue
            runCatching {
                if (view in previews) applyPreview(view) else cards[view]?.let { applyCard(view, it, next) }
                if (blur != null) Refl.invoke(refresh, blur, view)
                view.invalidate()
            }
        }
    }

    private fun applyPreview(bg: View) {
        val d = style
        SurfaceStyle.update(bg, d.on(Decor.FolderSurface), d[Decor.FolderRadius],
            d[Decor.FolderTransparency], blurRadius)
    }

    // The large folder's workspace contains the live app icons. Only its drawable
    // may be faded, never the workspace itself.
    internal fun applyCard(bg: View, layers: PanelBackgrounds, d: DecorSettings) {
        if (!d.on(Decor.FolderSurface)) return layers.clear()
        layers.update(d[Decor.FolderTransparency], d[Decor.FolderRadius]) {
            fill(bg.background, bg.resources.displayMetrics.density)
        }
    }

    // MagicOS clips static wallpaper bitmaps inside Drawable.draw(), before
    // the workspace can clip them. A parent outline cannot undo that clip.
    internal class CardCorners {
        private val owners = WeakHashMap<Any, WeakReference<View>>()

        fun bind(calculator: Any, workspace: View) {
            owners[calculator] = WeakReference(workspace)
        }

        fun radius(calculator: Any, d: DecorSettings): Float? {
            if (!d.on(Decor.FolderSurface)) return null
            val owner = owners[calculator]?.get() ?: return null
            if (!owner.isAttachedToWindow) return null
            return d[Decor.FolderRadius] * owner.resources.displayMetrics.density
        }
    }

    private fun installCardCorners(module: XposedModule, loader: ClassLoader, workspace: Class<*>) {
        val getter = Refl.method(workspace, "getCalculator") ?: return
        val radius = Refl.method(getter.returnType, "getBgCornerRadius")
            ?.takeIf { it.returnType == Float::class.javaPrimitiveType } ?: return
        val corners = CardCorners()
        for (method in listOfNotNull(Refl.method(workspace, "onAttachedToWindow"),
            Refl.method(workspace, "setCalculator", getter.returnType))) {
            module.launcherHook(method).setId("honorduox-card-corners-${method.name}").intercept { chain ->
                val result = chain.proceed()
                val owner = chain.thisObject as? View ?: return@intercept result
                Refl.invoke(getter, owner)?.let { corners.bind(it, owner) }
                result
            }
        }
        // Both the static bitmap and the hover mask inline this trivial getter.
        for (suffix in listOf("\$1", "\$2")) {
            val drawable = Refl.cls(workspace.name + suffix, loader) ?: continue
            val draw = Refl.method(drawable, "draw", android.graphics.Canvas::class.java) ?: continue
            runCatching { module.deoptimize(draw) }
        }
        module.launcherHook(radius).setId("honorduox-card-static-radius").intercept { chain ->
            val calculator = chain.thisObject ?: return@intercept chain.proceed()
            corners.radius(calculator, style) ?: chain.proceed()
        }
    }

    // The launcher animates alpha on a separate image, then swaps in the real
    // folder. Set its multiplier before the ROM registers the blur material.
    internal class AnimationSurface(type: Class<*>) {
        private val small = Refl.field(type, "mResRadius")?.takeIf { it.type == Int::class.javaPrimitiveType }
        private val large = Refl.field(type, "mRadius")?.takeIf { it.type == Float::class.javaPrimitiveType }

        fun prepare(view: ImageView, d: DecorSettings): View.OnAttachStateChangeListener? {
            if (!d.on(Decor.FolderSurface)) return null
            val px = d[Decor.FolderRadius] * view.resources.displayMetrics.density
            val originalSmall = small?.getInt(view)
            val originalLarge = large?.getFloat(view)
            val originalAlpha = view.transitionAlpha
            val applied = originalAlpha * (100 - d[Decor.FolderTransparency]) / 100f
            val restore = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit

                override fun onViewDetachedFromWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    if (v.transitionAlpha == applied) v.transitionAlpha = originalAlpha
                    runCatching {
                        if (originalSmall != null && small?.getInt(v) == px.roundToInt()) small.setInt(v, originalSmall)
                        if (originalLarge != null && large?.getFloat(v) == px) large.setFloat(v, originalLarge)
                    }
                }
            }
            view.addOnAttachStateChangeListener(restore)
            view.transitionAlpha = applied
            small?.setInt(view, px.roundToInt())
            large?.setFloat(view, px)
            return restore
        }
    }

    private fun installAnimation(module: XposedModule, loader: ClassLoader) {
        val pkg = LauncherGridSettings.PACKAGE
        val type = Refl.cls("$pkg.cardstyle.cardfolder.anim.CardFolderOpenAndCloseAnim\$BackgroundImageViewForAnimation", loader)
            ?.takeIf { ImageView::class.java.isAssignableFrom(it) } ?: return
        val attach = Refl.methodNamed(type, "onAttachedToWindow", 0)?.takeIf { it.declaringClass == type } ?: return
        val surface = AnimationSurface(type)
        module.launcherHook(attach).setId("honorduox-folder-animation-background").intercept { chain ->
            val view = chain.thisObject as? ImageView
            if (view != null) runCatching { surface.prepare(view, style) }
            chain.proceed()
        }
    }

    fun install(module: XposedModule, loader: ClassLoader, initial: DecorSettings) {
        style = initial
        val pkg = LauncherGridSettings.PACKAGE
        runCatching { installAnimation(module, loader) }
        val folder = Refl.cls("$pkg.FolderIcon", loader) ?: return
        val preview = Refl.method(folder, "getPreviewBackground") ?: return
        blurRadius = Refl.field(preview.returnType, "mResRadius")?.takeIf { it.type == Float::class.javaPrimitiveType }
        for (name in listOf("onLayout", "updatePreviewBackground", "onAttachedToWindow")) {
            val method = Refl.methodNamed(folder, name, if (name == "onLayout") 5 else 0)
                ?.takeIf { it.declaringClass == folder } ?: continue
            module.launcherHook(method).setId("honorduox-folder-surface-$name").intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val owner = chain.thisObject as? View ?: return@runCatching
                    if (owner.javaClass != folder && owner.javaClass.name != "$pkg.cardstyle.cardfolder.CardFolderIcon") return@runCatching
                    val bg = preview.invoke(owner) as? ImageView ?: return@runCatching
                    previews[bg] = Unit
                    if (style.on(Decor.FolderSurface)) applyPreview(bg)
                }
                result
            }
        }
        val workspace = Refl.cls("$pkg.cardstyle.cardfolder.CardFolderWorkspace", loader)
        if (workspace != null) runCatching { installCardCorners(module, loader, workspace) }
        if (workspace != null) for (name in listOf("onAttachedToWindow", "replaceBackground", "setStaticBackground")) {
            val method = Refl.methodNamed(workspace, name, if (name == "onAttachedToWindow") 0 else 1)
                ?.takeIf { it.declaringClass == workspace } ?: continue
            module.launcherHook(method).setId("honorduox-folder-card-$name").intercept { chain ->
                val result = chain.proceed()
                val view = chain.thisObject as? View ?: return@intercept result
                runCatching { applyCard(view, cards.getOrPut(view) { PanelBackgrounds() }, style) }
                result
            }
        }

        // MagicOS hides the static drawable while the wallpaper material is active.
        // Change only the newly built per-folder shape before it reaches the compositor.
        val blur = Refl.cls("$pkg.cardstyle.blur.BlurBackgroundMgr", loader)
        manager = Refl.methodNamed(blur, "getInstance", 0)
        refresh = Refl.methodNamed(blur, "updateDynamicBlurParams", 1)
        val decoration = Refl.cls("$pkg.transparentmode.DecorationMgr", loader) ?: return
        val build = Refl.methodNamed(decoration, "buildDecorationConfig", 3)
            ?.takeIf { it.parameterTypes.first().simpleName == "IDecorationView" } ?: return
        val shape = Refl.methodNamed(build.returnType, "getShapeConfig", 0) ?: return
        val alpha = Refl.field(shape.returnType, "alpha") ?: return
        val radius = Refl.field(shape.returnType, "radius") ?: return
        module.launcherHook(build).setId("honorduox-folder-material").intercept { chain ->
            val config = chain.proceed()
            val d = style
            if (!d.on(Decor.FolderSurface)) return@intercept config
            val view = chain.getArg(0) as? View ?: return@intercept config
            val large = workspace?.isInstance(view) == true
            if (!large && !(preview.returnType.isInstance(view) && folder.isInstance(view.parent))) return@intercept config
            runCatching {
                val params = shape.invoke(config) ?: return@runCatching
                val px = d[Decor.FolderRadius] * view.resources.displayMetrics.density
                radius.setFloat(params, px)
                if (large) alpha.setFloat(params, alpha.getFloat(params) * (100 - d[Decor.FolderTransparency]) / 100f)
            }
            config
        }
    }
}
