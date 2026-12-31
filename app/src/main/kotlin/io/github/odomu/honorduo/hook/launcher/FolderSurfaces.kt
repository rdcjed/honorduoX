package io.github.odomu.honorduo.hook.launcher

import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import android.widget.ImageView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.PanelBackgrounds
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.hook.core.SurfaceStyle
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.CardGroup
import io.github.odomu.honorduo.model.WidgetCardAppearance
import io.github.odomu.honorduo.model.LauncherGridSettings
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** Desktop previews only. An open folder uses the launcher's full-screen wallpaper blur. */
internal object FolderSurfaces {
    private val previews = WeakHashMap<View, PanelBackgrounds>()
    private val cards = WeakHashMap<View, PanelBackgrounds>()
    private val cardTints = WeakHashMap<View, CardTint>()
    private var cardDrawInstalled = false
    private val fills = WeakHashMap<View, WeakReference<FolderFill>>()
    private var previewPadding: Field? = null
    private var calculator: Method? = null
    private var nativeCorner: Method? = null
    private var blurRadius: Field? = null
    private var manager: Method? = null
    private var refresh: Method? = null
    @Volatile private var style = DecorSettings.Default
    private var current = CardGroup.Folder.appearance(style)

    private fun appearance(d: DecorSettings) = if (d === style) current else CardGroup.Folder.appearance(d)

    fun configure(next: DecorSettings) {
        val previous = current
        current = CardGroup.Folder.appearance(next)
        style = next
        if (previous == current) return
        val blur = Refl.invoke(manager, null)
        for (view in previews.keys.toList() + cards.keys.toList()) {
            if (!view.isAttachedToWindow) continue
            runCatching {
                if (view in previews) applyPreview(view) else cards[view]?.let { applyCard(view, it, next, cardDrawInstalled) }
                if (blur != null) Refl.invoke(refresh, blur, view)
                view.invalidate()
            }
        }
    }

    // The launcher drawable may reference its host. The view owns its saved
    // backing, so a detached workspace cannot be retained by the registry.
    private class FolderFill : View.OnAttachStateChangeListener {
        val backing = WidgetCardBacking(keepBoardOpacity = true)
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            clearFill(v)
            previews[v]?.clear()
        }
    }

    private fun clearFill(view: View) {
        val fill = fills.remove(view)?.get() ?: return
        view.removeOnAttachStateChangeListener(fill)
        fill.backing.clear(view)
    }

    private fun paintFill(view: View, appearance: WidgetCardAppearance, nativeRadius: Float, inset: Int = 0) {
        val fill = fills[view]?.get() ?: FolderFill().also {
            fills[view] = WeakReference(it)
            view.addOnAttachStateChangeListener(it)
        }
        fill.backing.insetPx = inset
        fill.backing.apply(view, appearance, nativeRadius, allowEmpty = true)
    }

    internal fun applyPreview(bg: View, d: DecorSettings = style) {
        val layers = previews.getOrPut(bg) { PanelBackgrounds() }
        val appearance = appearance(d)
        val radius = appearance.radiusDp
        if (appearance.backgroundMode != 0) {
            SurfaceStyle.update(bg, false, 0, 0)
            // Keep the ROM's image for restoration. Only the backing supplies color and opacity.
            layers.update(100) { fill((bg as? ImageView)?.drawable) }
            // BubbleImageView includes an outer highlight margin in its measured bounds.
            val inset = previewPadding?.getInt(bg)?.coerceAtLeast(0) ?: 0
            paintFill(bg, appearance, blurRadius?.getFloat(bg) ?: 0f, inset)
            return
        }
        clearFill(bg)
        if (radius != null) {
            layers.clear()
            SurfaceStyle.update(bg, true, radius, appearance.transparency, blurRadius)
        } else {
            SurfaceStyle.update(bg, false, 0, 0)
            if (appearance.transparency == 0) layers.clear()
            else layers.update(appearance.transparency) { layer(bg) }
        }
    }

    private class CardTint {
        val fill = WidgetCardTint()
        val rect = RectF()
        var nativeRadius = 0f
    }

    internal fun drawCardTint(bg: View, canvas: Canvas, appearance: WidgetCardAppearance) {
        val tint = cardTints[bg] ?: return
        tint.rect.set(0f, 0f, bg.width.toFloat(), bg.height.toFloat())
        val radius = appearance.radiusPx(bg.resources.displayMetrics.density, bg.width, bg.height)
        tint.fill.draw(canvas, tint.rect, appearance, radius ?: tint.nativeRadius)
    }

    // MagicOS clones the original BitmapDrawable to open a large folder.
    // Replacing it with a gradient aborts the animation after blurring the desktop.
    // Draw underneath the workspace instead, without ever replacing its bitmap.
    internal fun applyCard(bg: View, layers: PanelBackgrounds, d: DecorSettings, tintSupported: Boolean = true) {
        val appearance = appearance(d)
        if (tintSupported && appearance.backgroundMode != 0) {
            layers.update(100) { fill(bg.background) }
            val radius = if (appearance.radiusDp == null)
                Refl.invoke(nativeCorner, Refl.invoke(calculator, bg)) as? Float else null
            cardTints.getOrPut(bg) { CardTint() }.nativeRadius = radius ?: 0f
            return
        }
        cardTints.remove(bg)
        if (!appearance.active) return layers.clear()
        layers.update(appearance.transparency, appearance.radiusDp) {
            fill(bg.background, bg.resources.displayMetrics.density)
        }
    }

    private fun installCardTint(module: XposedModule, workspace: Class<*>) {
        val draw = Refl.method(workspace, "draw", Canvas::class.java)
            ?.takeIf { it.declaringClass == workspace } ?: return
        module.launcherHook(draw).setId("honorduox-folder-card-tint").intercept { chain ->
            val appearance = current
            if (appearance.backgroundMode != 0) runCatching {
                val bg = chain.thisObject as? View ?: return@runCatching
                val canvas = chain.getArg(0) as? Canvas ?: return@runCatching
                drawCardTint(bg, canvas, appearance)
            }
            chain.proceed()
        }
        cardDrawInstalled = true
    }

    // MagicOS clips static wallpaper bitmaps inside Drawable.draw(), before
    // the workspace can clip them. A parent outline cannot undo that clip.
    internal class CardCorners {
        private val owners = WeakHashMap<Any, WeakReference<View>>()

        fun bind(calculator: Any, workspace: View) {
            owners[calculator] = WeakReference(workspace)
        }

        fun radius(calculator: Any, d: DecorSettings): Float? {
            if (!d.on(Decor.FolderSurface) || !d.on(Decor.FolderRadiusEnabled)) return null
            val owner = owners[calculator]?.get() ?: return null
            if (!owner.isAttachedToWindow) return null
            return d[Decor.FolderRadius] * owner.resources.displayMetrics.density
        }
    }

    private fun installCardCorners(module: XposedModule, loader: ClassLoader, workspace: Class<*>) {
        val getter = Refl.method(workspace, "getCalculator") ?: return
        val radius = Refl.method(getter.returnType, "getBgCornerRadius")
            ?.takeIf { it.returnType == Float::class.javaPrimitiveType } ?: return
        calculator = getter
        nativeCorner = radius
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
        private val padding = Refl.field(type, "mResPadding")?.takeIf { it.type == Int::class.javaPrimitiveType }
        private val highlight = Refl.field(type, "mIsSmallFolderSupportHighlight")
            ?.takeIf { it.type == Boolean::class.javaPrimitiveType }

        fun prepare(view: ImageView, d: DecorSettings): View.OnAttachStateChangeListener? {
            if (!d.on(Decor.FolderSurface)) return null
            val appearance = CardGroup.Folder.appearance(d)
            if (!appearance.active) return null
            val px = appearance.radiusDp?.times(view.resources.displayMetrics.density)
            val originalSmall = small?.getInt(view)
            val originalLarge = large?.getFloat(view)
            val originalAlpha = view.transitionAlpha
            val custom = appearance.backgroundMode != 0
            val applied = if (custom) originalAlpha else originalAlpha * appearance.opacity
            val layers = if (custom) PanelBackgrounds() else null
            val restore = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit

                override fun onViewDetachedFromWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    if (v.transitionAlpha == applied) v.transitionAlpha = originalAlpha
                    if (custom) {
                        layers?.clear()
                        clearFill(v)
                    }
                    runCatching {
                        if (px != null && originalSmall != null && small.getInt(v) == px.roundToInt()) small.setInt(v, originalSmall)
                        if (px != null && originalLarge != null && large.getFloat(v) == px) large.setFloat(v, originalLarge)
                    }
                }
            }
            view.addOnAttachStateChangeListener(restore)
            view.transitionAlpha = applied
            if (px != null) {
                small?.setInt(view, px.roundToInt())
                large?.setFloat(view, px)
            }
            if (custom) {
                layers?.update(100) { fill(view.drawable) }
                val inset = if (highlight?.getBoolean(view) == true) padding?.getInt(view) ?: 0 else 0
                paintFill(view, appearance, originalLarge ?: originalSmall?.toFloat() ?: 0f, inset.coerceAtLeast(0))
            }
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
        current = CardGroup.Folder.appearance(initial)
        style = initial
        val pkg = LauncherGridSettings.PACKAGE
        runCatching { installAnimation(module, loader) }
        val folder = Refl.cls("$pkg.FolderIcon", loader) ?: return
        val preview = Refl.method(folder, "getPreviewBackground") ?: return
        blurRadius = Refl.field(preview.returnType, "mResRadius")?.takeIf { it.type == Float::class.javaPrimitiveType }
        previewPadding = Refl.field(preview.returnType, "mResPadding")?.takeIf { it.type == Int::class.javaPrimitiveType }
        for (name in listOf("onLayout", "updatePreviewBackground", "onAttachedToWindow")) {
            val method = Refl.methodNamed(folder, name, if (name == "onLayout") 5 else 0)
                ?.takeIf { it.declaringClass == folder } ?: continue
            module.launcherHook(method).setId("honorduox-folder-surface-$name").intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val owner = chain.thisObject as? View ?: return@runCatching
                    if (owner.javaClass != folder && owner.javaClass.name != "$pkg.cardstyle.cardfolder.CardFolderIcon") return@runCatching
                    val bg = preview.invoke(owner) as? ImageView ?: return@runCatching
                    applyPreview(bg)
                }
                result
            }
        }
        val workspace = Refl.cls("$pkg.cardstyle.cardfolder.CardFolderWorkspace", loader)
        if (workspace != null) runCatching { installCardTint(module, workspace) }
        if (workspace != null) runCatching { installCardCorners(module, loader, workspace) }
        if (workspace != null) for (name in listOf("onAttachedToWindow", "replaceBackground", "setStaticBackground")) {
            val method = Refl.methodNamed(workspace, name, if (name == "onAttachedToWindow") 0 else 1)
                ?.takeIf { it.declaringClass == workspace } ?: continue
            module.launcherHook(method).setId("honorduox-folder-card-$name").intercept { chain ->
                val result = chain.proceed()
                val view = chain.thisObject as? View ?: return@intercept result
                runCatching { applyCard(view, cards.getOrPut(view) { PanelBackgrounds() }, style, cardDrawInstalled) }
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
            val tinted = d[Decor.FolderBackground] != 0 && (!large || cardDrawInstalled)
            if (!large && !(preview.returnType.isInstance(view) && folder.isInstance(view.parent)) &&
                !(tinted && view in fills)) return@intercept config
            runCatching {
                val params = shape.invoke(config) ?: return@runCatching
                if (d.on(Decor.FolderRadiusEnabled)) {
                    radius.setFloat(params, d[Decor.FolderRadius] * view.resources.displayMetrics.density)
                }
                if (tinted) alpha.setFloat(params, 0f)
                else if (large) alpha.setFloat(params, alpha.getFloat(params) *
                    (100 - CardGroup.Folder.transparency(d)) / 100f)
            }
            config
        }
    }
}
