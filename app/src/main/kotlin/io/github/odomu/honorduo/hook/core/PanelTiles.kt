package io.github.odomu.honorduo.hook.core

import android.content.res.Configuration
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.core.view.doOnPreDraw
import androidx.core.view.isGone
import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.widget.ImageView
import android.widget.TextView
import java.lang.ref.WeakReference
import kotlin.math.roundToInt
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import java.util.WeakHashMap

/** MagicOS 11: keep the native grid model, editor, saved order and expansion animation intact. */
internal object PanelTiles {
    private const val PKG = "com.android.systemui.controllercenter"
    private val bindings = WeakHashMap<ViewGroup, Binding>()
    private val headers = WeakHashMap<View, PanelBackgrounds>()
    private val specialCards = WeakHashMap<View, PanelBackgrounds>()
    private val buttons = arrayOf("mEditButton", "mPowerButton", "mSettingsButton")
    private var style = DecorSettings.Default
    @Volatile private var fields: Fields? = null
    private val hiddenText = WeakHashMap<TextView, ColorStateList>()
    private val hiddenArrows = WeakHashMap<ImageView, Int>()
    private val tintedIcons = WeakHashMap<View, Int>()

    private fun inkActive() = style.on(Decor.TileMonochrome) || style.on(Decor.TileHideLabel)

    /** Preset color wins; otherwise the tile label color at full opacity. 0 leaves the icon alone. */
    internal fun monoColor(preset: Int, labelColor: Int): Int {
        if (preset != 0) StatusIconPalette.presetColor(preset)?.let { return it }
        return if (labelColor == 0) 0 else labelColor or 0xFF000000.toInt()
    }

    // MagicOS replaces animated drawables and recolors individual layers. Tint the
    // composed QSIconView only, leaving the native drawable and its animation intact.
    internal fun tintIcon(icon: View, color: Int) {
        val previous = tintedIcons[icon]
        if (color == 0) {
            if (previous != null) {
                tintedIcons.remove(icon)
                if (icon.layerType == View.LAYER_TYPE_HARDWARE) icon.setLayerType(View.LAYER_TYPE_NONE, null)
            }
            return
        }
        if (previous == color && icon.layerType == View.LAYER_TYPE_HARDWARE) return
        if (icon.layerType != View.LAYER_TYPE_NONE && previous == null) return
        val paint = Paint().apply { colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) }
        icon.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
        tintedIcons[icon] = color
    }

    internal fun hideLabel(label: TextView, hide: Boolean) {
        if (hide) {
            if (label.currentTextColor != 0) {
                hiddenText[label] = label.textColors
                label.setTextColor(0)
            }
        } else {
            val saved = hiddenText.remove(label) ?: return
            if (label.currentTextColor == 0) label.setTextColor(saved)
        }
    }

    internal fun hideArrow(arrow: ImageView, hide: Boolean) {
        if (hide) {
            if (arrow.imageAlpha != 0) {
                hiddenArrows[arrow] = arrow.imageAlpha
                arrow.imageAlpha = 0
            }
        } else {
            val saved = hiddenArrows.remove(arrow) ?: return
            if (arrow.imageAlpha == 0) arrow.imageAlpha = saved
        }
    }

    internal fun shortcut(cols: Int, rows: Int) = cols == 1 && rows == 1

    private fun applyInk(tile: View, api: Fields) {
        val cell = tile.parent
        val span = if (api.container.type.isInstance(cell)) api.span.get(cell) else null
        val small = span != null && shortcut(api.cols.getInt(span), api.rows.getInt(span))
        val icon = Refl.get(api.icon, tile) as? View
        if (icon != null) {
            val color = if (small && style.on(Decor.TileMonochrome)) {
                val label = Refl.get(api.mainLabel, tile) as? TextView
                val base = label?.currentTextColor?.takeIf { it != 0 }
                    ?: label?.let { hiddenText[it]?.defaultColor } ?: 0
                monoColor(style[Decor.TileMonoColor], base)
            } else 0
            tintIcon(icon, color)
        }
        val hide = small && style.on(Decor.TileHideLabel)
        for (field in api.labels) hideLabel(Refl.get(field, tile) as? TextView ?: continue, hide)
        for (field in api.indicators) hideArrow(Refl.get(field, tile) as? ImageView ?: continue, hide)
    }

    private fun applyInkAll(panel: ViewGroup, api: Fields) {
        for (i in 0 until panel.childCount) {
            val cell = panel.getChildAt(i)
            if (!api.container.type.isInstance(cell)) continue
            val tile = api.tile.get(cell) as? View ?: continue
            runCatching { applyInk(tile, api) }
        }
    }

    private fun restoreDetachedInk() {
        hiddenText.keys.toList().forEach { hideLabel(it, false) }
        hiddenArrows.keys.toList().forEach { hideArrow(it, false) }
        tintedIcons.keys.toList().forEach { tintIcon(it, 0) }
    }

    private fun updateHeader(header: View) {
        val layers = headers[header] ?: return
        runCatching {
            if (!style.on(Decor.PanelSurface)) return layers.clear()
            layers.update(style[Decor.PanelTransparency], style[Decor.PanelRadius]) {
                for (name in buttons) {
                    val frame = Refl.get(Refl.field(header.javaClass, name), header) as? View ?: continue
                    button(frame, Refl.get(Refl.field(frame.javaClass, "hnBlurView"), frame) as? View)
                }
            }
        }.onFailure { layers.clear() }
    }

    fun registerHeader(header: View) {
        if (headers.containsKey(header)) return
        headers[header] = PanelBackgrounds()
        header.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = updateHeader(v)
            override fun onViewDetachedFromWindow(v: View) { headers[v]?.clear() }
        })
        header.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (style.on(Decor.PanelSurface)) updateHeader(v)
        }
        if (header.isAttachedToWindow) updateHeader(header)
    }

    private fun updateSpecial(card: View) {
        val layers = specialCards[card] ?: return
        runCatching {
            if (!style.on(Decor.PanelSurface)) return layers.clear()
            val fade = if (PanelSliderGlass.isMirror(card)) 0 else style[Decor.PanelTransparency]
            layers.update(fade, style[Decor.PanelRadius]) { card(card) }
        }.onFailure { layers.clear() }
    }

    private fun registerSpecial(card: View, refresh: Boolean = false): Boolean {
        if (!PanelSliderGlass.isControlCard(card)) return false
        val fresh = !specialCards.containsKey(card)
        if (fresh) {
            specialCards[card] = PanelBackgrounds()
            card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = updateSpecial(v)
                override fun onViewDetachedFromWindow(v: View) { specialCards[v]?.clear() }
            })
            card.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) updateSpecial(v)
            }
        }
        if (card.isAttachedToWindow && (fresh || refresh)) updateSpecial(card)
        return true
    }

    private fun installSpecial(module: XposedModule, loader: ClassLoader): Int {
        var n = 0
        val media = Refl.cls("com.android.systemui.media.HnControlCenterMediaView", loader)
        val slider = Refl.cls("com.android.systemui.settings.brightness.HnCentralSliderView", loader)
        for (type in listOfNotNull(media, slider)) {
            val methods = if (type == slider) listOf("onAttachedToWindow", "refreshOutline", "updateSliderDrawable")
                else listOf("onAttachedToWindow")
            for (name in methods) {
                val method = Refl.methodNamed(type, name, 0)?.takeIf { it.declaringClass == type }
                n += SystemUiHook.hook(module, method, "honorduox-special-card-$name-${type.simpleName}") { chain ->
                    val result = chain.proceed()
                    (chain.thisObject as? View)?.takeIf { it.isAttachedToWindow }?.let { registerSpecial(it, refresh = true) }
                    result
                }
            }
        }
        // Reconcile after MagicOS has positioned the standalone brightness
        // mirror and before the first visible frame of each drag.
        val controller = Refl.cls("com.android.systemui.statusbar.policy.BrightnessMirrorController", loader)
        val mirror = Refl.field(controller, "mBrightnessMirrorView")
        val shadow = Refl.method(controller, "getBrightnessShadowView")
        val locate = Refl.method(controller, "setLocation", View::class.java)
        return n + SystemUiHook.hook(module, locate, "honorduox-cc-brightness-mirror") { chain ->
            val result = chain.proceed()
            val source = chain.getArg(0) as? View ?: return@hook result
            val card = Refl.get(mirror, chain.thisObject) as? View ?: return@hook result
            if (!PanelSliderGlass.isControlCard(source) || !PanelSliderGlass.isMirror(card)) return@hook result
            registerSpecial(card, refresh = true)
            val view = Refl.invoke(shadow, chain.thisObject) as? View ?: return@hook result
            val dp = style[Decor.PanelRadius].takeIf { style.on(Decor.PanelSurface) }
            PanelSliderGlass.updateShadow(view, PanelSliderGlass.lightRadius(source, dp))
            result
        }
    }

    private fun installTileRefresh(module: XposedModule, api: Fields): Int {
        // MagicOS rebuilds the active fill even for label-only updates (mobile
        // data usage). The numeric suffix of updateResources varies by build.
        val refresh = Refl.methodNamed(api.tile.type, "updateResources\$7", 0)
            ?: api.tile.type.declaredMethods.firstOrNull {
                it.name.substringBefore('$') == "updateResources" && it.parameterCount == 0 &&
                    it.returnType == Void.TYPE
            }
        return SystemUiHook.hook(module, refresh, "honorduox-tile-fill-refresh") { chain ->
            val result = chain.proceed()
            val tile = chain.thisObject as? View ?: return@hook result
            if ((!style.on(Decor.PanelSurface) && !inkActive()) || !tile.isAttachedToWindow ||
                !api.container.type.isInstance(tile.parent)) return@hook result
            // Native G2 clipping is installed during global layout. Reconcile
            // only this tile afterwards, before the next frame reaches screen.
            tile.doOnPreDraw {
                if (style.on(Decor.PanelSurface)) {
                    SurfaceStyle.refreshPanel(tile)
                    SurfaceStyle.refreshPanel(Refl.get(api.iconFrame, tile) as? View)
                    for (field in api.backgrounds) SurfaceStyle.refreshPanel(Refl.get(field, tile) as? View)
                }
                if (inkActive()) runCatching { applyInk(tile, api) }
            }
            result
        }
    }

    private fun installTileInk(module: XposedModule, loader: ClassLoader, api: Fields): Int {
        var hooks = 0
        val colors = Refl.cls("com.android.systemui.qs.HwQsColorUtils", loader)
        val update = Refl.methodNamed(colors, "updateTileTint", 5)
            ?.takeIf { it.declaringClass == colors && java.lang.reflect.Modifier.isStatic(it.modifiers) }
        hooks += SystemUiHook.hook(module, update, "honorduox-tile-ink-tint") { chain ->
            val result = chain.proceed()
            if (inkActive()) {
                val tile = chain.getArg(0) as? View
                if (tile != null) runCatching { applyInk(tile, api) }
            }
            result
        }
        val tileClass = Refl.cls("com.android.systemui.qs.tileimpl.QSTileCardView", loader)
        for (name in listOf("turnOn", "turnOff")) {
            val method = Refl.methodNamed(tileClass, name, 0)?.takeIf { it.declaringClass == tileClass }
            hooks += SystemUiHook.hook(module, method, "honorduox-tile-ink-$name") { chain ->
                val result = chain.proceed()
                if (inkActive()) {
                    val tile = chain.thisObject as? View
                    if (tile != null) runCatching { applyInk(tile, api) }
                }
                result
            }
        }
        return hooks
    }

    fun install(module: XposedModule, loader: ClassLoader): Int {
        val cls = Refl.cls("$PKG.HnControlCenterContainer", loader) ?: return 0
        val layout = Refl.methodNamed(cls, "onLayout", 5)?.takeIf { it.declaringClass == cls } ?: return 0
        val api = runCatching { Fields(cls, loader) }.getOrNull() ?: return 0
        fields = api
        val visibleHook = SystemUiHook.hook(module, Refl.methodNamed(cls, "onWindowVisibilityChanged", 1),
            "honorduox-cc-open-style") { chain ->
            val result = chain.proceed()
            val panel = chain.thisObject as? ViewGroup ?: return@hook result
            if (chain.getArg(0) == View.VISIBLE && style.on(Decor.PanelSurface)) {
                // Let the ROM finish its one-shot G2 layout and active drawable updates first.
                panel.doOnPreDraw {
                    val state = bindings[panel] ?: return@doOnPreDraw
                    if (!style.on(Decor.PanelSurface) || !panel.isShown) return@doOnPreDraw
                    runCatching {
                        state.invalidateBackgrounds()
                        state.updateBackgrounds(panel, api, style)
                        state.report(panel)
                    }.onFailure { if (SystemUiHook.debugLog()) Log.w("HonorDuoXTiles", "Open style", it) }
                }
            }
            result
        }
        val scroll = Refl.cls("$PKG.HnControlCenterScrollView", loader)
        val range = Refl.methodNamed(scroll, "getScrollRange\$1", 0)
        val content = Refl.field(scroll, "mControlCenterView")
        val scrollHook = if (range == null || content == null) 0 else
            SystemUiHook.hook(module, range, "honorduox-tile-scroll-range") { chain ->
                val native = chain.proceed() as Int
                if (native <= 0 || style[Decor.PanelColumns] == 0) return@hook native
                val panel = Refl.get(content, chain.thisObject) as? ViewGroup ?: return@hook native
                (native - (bindings[panel]?.trimmed ?: 0)).coerceAtLeast(0)
            }
        val editorHooks = PanelEditor.install(module, cls) { panel, source ->
            bindings[panel]?.let { if (source in it.moves) it.editor else null }
        }
        val config = Refl.method(cls, "onConfigurationChanged", Configuration::class.java)
        val configHook = SystemUiHook.hook(module, config, "honorduox-cc-configuration") { chain ->
            val result = chain.proceed()
            val panel = chain.thisObject as? ViewGroup ?: return@hook result
            if (style.on(Decor.PanelSurface) || inkActive()) {
                bindings[panel]?.invalidateBackgrounds()
                panel.doOnPreDraw {
                    if (style.on(Decor.PanelSurface)) {
                        headers.keys.toList().filter { it.isAttachedToWindow }.forEach(::updateHeader)
                        specialCards.keys.toList().filter { it.isAttachedToWindow }.forEach {
                            PanelSliderGlass.refresh(it)
                            updateSpecial(it)
                        }
                    }
                    if (inkActive()) runCatching { applyInkAll(panel, api) }
                }
                if (style.on(Decor.PanelSurface)) panel.requestLayout()
            }
            result
        }
        return visibleHook + configHook + installTileRefresh(module, api) +
            installTileInk(module, loader, api) + installSpecial(module, loader) + scrollHook + editorHooks +
            SystemUiHook.hook(module, layout, "honorduox-tiles-layout") { chain ->
            val result = chain.proceed()
            val panel = chain.thisObject as? ViewGroup ?: return@hook result
            val state = bindings.getOrPut(panel) { Binding().also { panel.addOnAttachStateChangeListener(it) } }
            state.awaitFirstShow(panel, api)
            if (style.on(Decor.PanelSurface) || state.backgrounds != null) {
                runCatching { state.updateBackgrounds(panel, api, style) }
                    .onFailure { state.clearBackgrounds() }
            }
            if (style[Decor.PanelColumns] != 0 || state.active) {
                runCatching {
                    val previous = state.trimmed
                    state.layout(panel, api, style, scrollHook > 0, editorHooks == 3)
                    state.alignBottom(panel, api, previous)
                }.onFailure {
                    if (SystemUiHook.debugLog()) Log.w("HonorDuoXTiles", "Native layout retained", it)
                    state.reset()
                }
            }
            if (inkActive()) runCatching { applyInkAll(panel, api) }
            result
        }
    }

    fun configure(a: StatusAppearance, exclusions: Int) {
        val next = if (exclusions and Prefs.SCOPE_BIT_CC == 0) a.decor else DecorSettings.Default
        PanelBackdrop.configure(a.decor, exclusions)
        val changed = next.on(Decor.PanelSurface) != style.on(Decor.PanelSurface) ||
            next[Decor.PanelRadius] != style[Decor.PanelRadius] || next[Decor.PanelTransparency] != style[Decor.PanelTransparency]
        val columnsChanged = next[Decor.PanelColumns] != style[Decor.PanelColumns]
        val inkChanged = next.on(Decor.TileMonochrome) != style.on(Decor.TileMonochrome) ||
            next[Decor.TileMonoColor] != style[Decor.TileMonoColor] ||
            next.on(Decor.TileHideLabel) != style.on(Decor.TileHideLabel)
        if (!changed && !columnsChanged && !inkChanged) return
        style = next
        if (changed) {
            PanelSliderGlass.configure(next[Decor.PanelTransparency], next[Decor.PanelRadius].takeIf { next.on(Decor.PanelSurface) })
            headers.keys.toList().filter { it.isAttachedToWindow }.forEach(::updateHeader)
            specialCards.keys.toList().filter { it.isAttachedToWindow }.forEach(::updateSpecial)
        }
        if (inkChanged) {
            // Reset every saved color/filter first so the new style starts from
            // the native values, then paint the tiles that are still attached.
            restoreDetachedInk()
            val api = fields
            if (api != null) {
                bindings.keys.toList().forEach { panel -> runCatching { applyInkAll(panel, api) } }
            }
        }
        if (changed || columnsChanged || inkChanged) bindings.forEach { (panel, binding) -> binding.invalidateBackgrounds(); panel.requestLayout() }
    }

    private class Fields(cls: Class<*>, loader: ClassLoader) {
        val result = checkNotNull(Refl.field(cls, "gridTilesResult"))
        val editing = checkNotNull(Refl.field(cls, "isEditMode"))
        val gap = checkNotNull(Refl.field(cls, "mMarginBetweenCol"))
        val split = checkNotNull(Refl.field(cls, "dragLineIndicatorPosition"))
        val arrow = Refl.field(cls, "expandCollapseImageView")
        val divider = Refl.field(cls, "expandIndicator")
        val dividerDragging = Refl.field(divider?.type, "isDragging")
        val gradient = Refl.field(cls, "customGradientView")
        val cancelFold = Refl.field(cls, "foldStartButton")
        val dropFold = Refl.field(cls, "foldDropTargetButton")
        val footer = Refl.field(cls, "mFooter")
        val footerRoot = Refl.field(footer?.type, "mRootView")
        val expansion = Refl.field(cls, "mQsExpansion")
        val items = checkNotNull(Refl.field(result.type, "tiles"))
        val item = checkNotNull(Refl.cls("$PKG.views.HnTileGridItem", loader))
        val empty = checkNotNull(Refl.method(Refl.cls("$PKG.utils.MixSortHelper", loader), "isEmptyItem", item))
        val row = checkNotNull(Refl.field(item, "row"))
        val col = checkNotNull(Refl.field(item, "col"))
        val container = checkNotNull(Refl.field(item, "gridItemContainer"))
        val tile = checkNotNull(Refl.field(container.type, "tileView"))
        val special = Refl.field(container.type, "hnCardView")
        val span = checkNotNull(Refl.field(container.type, "span"))
        val rows = checkNotNull(Refl.field(span.type, "rowSpan"))
        val cols = checkNotNull(Refl.field(span.type, "colSpan"))
        val iconFrame = Refl.field(tile.type, "mIconFrame")
        val icon = Refl.field(tile.type, "mIcon")
        val mainLabel = Refl.field(tile.type, "mLabel")
        val indicators = listOf("mExpandIndicator", "mNormalIndicator", "mLargeIndicator")
            .mapNotNull { Refl.field(tile.type, it) }
        val labels = listOf("mLabel", "mNormalTextView", "mLargeTextView", "mSubLabel",
            "mNormalSubLabel", "mLargeSubLabel", "mResidentSubLabel").mapNotNull { Refl.field(tile.type, it) }
        val backgrounds = listOf("mTileBlurBg", "mTileBlurBgMock", "mBlurBg", "mActiveBg",
            "mNegativeBg", "mCustomizeNegativeBg", "mBigActiveBg").mapNotNull { Refl.field(tile.type, it) }
        val wideBackgrounds = backgrounds.filter { it.name in setOf("mTileBlurBg", "mTileBlurBgMock", "mBigActiveBg") }
    }

    // The ROM animates scale and translation on TileGridItemContainer. Place the
    // hit frame in the new grid and scale only its content. Native findChildAt
    // and Android dispatch now see identical bounds throughout the animation.
    internal class Move(content: View, p: PanelGrid.Position, editor: Boolean = false) {
        private val original = Rect(p.tile.left, p.tile.top, p.tile.left + p.tile.width, p.tile.top + p.tile.height)
        private val target = Rect(p.left.roundToInt(), p.top.roundToInt(),
            (p.left + p.tile.width * p.scale).roundToInt(), (p.top + p.tile.height * p.scale).roundToInt())
        // Edit buttons are siblings of the card. Scale their offsets as well as
        // the glyph so Android's inverse touch transform hits the visible button.
        private val layers = if (editor && content is ViewGroup) {
            List(content.childCount) { i ->
                val child = content.getChildAt(i)
                WeakReference(child) to Matrix().apply {
                    setScale(p.scale, p.scale)
                    postTranslate(child.left * (p.scale - 1), child.top * (p.scale - 1))
                }
            }
        } else listOf(WeakReference(content) to Matrix().apply {
            setScale(p.scale, p.scale)
            postTranslate(-content.left.toFloat(), -content.top.toFloat())
        })

        fun available() = layers.all { (ref, _) -> ref.get()?.animationMatrix == null }

        fun apply(view: View) {
            view.setLeftTopRightBottom(target.left, target.top, target.right, target.bottom)
            for ((ref, matrix) in layers) {
                val child = ref.get() ?: continue
                if (child.parent === view && child.animationMatrix != matrix) child.animationMatrix = matrix
            }
        }

        fun restore(view: View) {
            for ((ref, matrix) in layers) {
                ref.get()?.let { if (it.animationMatrix == matrix) it.animationMatrix = null }
            }
            // A subsequent native layout may already have supplied new bounds.
            if (view.left == target.left && view.top == target.top &&
                view.right == target.right && view.bottom == target.bottom) {
                view.setLeftTopRightBottom(original.left, original.top, original.right, original.bottom)
            }
        }
    }

    private class Binding : View.OnAttachStateChangeListener {
        private var firstShow: ViewTreeObserver.OnGlobalLayoutListener? = null
        private var initialized = false

        // On a cold SystemUI start the hidden grid is laid out before MagicOS
        // finishes binding active tile backgrounds and the three special cards.
        // Reconcile once when visible, before drawing, never on animation frames.
        fun awaitFirstShow(panel: ViewGroup, api: Fields) {
            if (initialized || firstShow != null || !panel.isAttachedToWindow) return
            val listener = object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    if (!panel.isShown || panel.windowVisibility != View.VISIBLE || panel.childCount == 0) return
                    panel.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    firstShow = null
                    initialized = true
                    if (!style.on(Decor.PanelSurface)) return
                    runCatching {
                        invalidateBackgrounds()
                        updateBackgrounds(panel, api, style)
                        specialCards.keys.toList().filter { it.isShown && it.rootView === panel.rootView }.forEach {
                            PanelSliderGlass.refresh(it)
                            updateSpecial(it)
                        }
                    }.onFailure { if (SystemUiHook.debugLog()) Log.w("HonorDuoXTiles", "Initial card refresh", it) }
                }
            }
            firstShow = listener
            panel.viewTreeObserver.addOnGlobalLayoutListener(listener)
        }

        var backgrounds: PanelBackgrounds? = null
            private set
        private var backgroundSignature: Long? = null
        private var reported = false

        fun report(panel: ViewGroup) {
            if (!io.github.odomu.honorduo.BuildConfig.DEBUG || reported) return
            reported = true
            fun inspect(v: View) {
                if (v.width < 90 || v.visibility != View.VISIBLE || v.alpha == 0f) return
                val image = (v as? android.widget.ImageView)?.drawable
                val radius = (image as? android.graphics.drawable.GradientDrawable)?.cornerRadius
                val field = when (v.javaClass.simpleName) {
                    "HnBlurView" -> "mRadius"
                    "HnCentralToggleSlider" -> "mOriRadius"
                    else -> null
                }
                val native = field?.let { Refl.get(Refl.field(v.javaClass, it), v) }
                Log.d("DuoSurface", "${v.javaClass.simpleName} ${v.width}x${v.height} clip=${v.clipToOutline}/${v.outlineProvider?.javaClass?.simpleName} bg=${v.background?.javaClass?.simpleName} image=${image?.javaClass?.simpleName}/$radius r=$native")
                if (v is ViewGroup) for (i in 0 until v.childCount) inspect(v.getChildAt(i))
            }
            for (i in 0 until panel.childCount) {
                val cell = panel.getChildAt(i)
                if (cell.top < 800 && cell.left < 630) inspect(cell)
            }
        }

        fun invalidateBackgrounds() { backgroundSignature = null }

        fun clearBackgrounds() {
            backgrounds?.clear()
            backgrounds = null
            backgroundSignature = null
        }

        fun updateBackgrounds(panel: ViewGroup, api: Fields, d: DecorSettings) {
            if (!d.on(Decor.PanelSurface) || api.editing.getBoolean(panel)) return clearBackgrounds()
            // The system calls onLayout repeatedly while opening, scrolling and rebounding.
            // Rebind surfaces only when the actual cells, dimensions or settings change.
            var key = (d[Decor.PanelRadius] * 101L + d[Decor.PanelTransparency]) * 31 + panel.childCount
            key = key * 31 + panel.resources.displayMetrics.densityDpi
            for (i in 0 until panel.childCount) {
                val child = panel.getChildAt(i)
                key = key * 31 + System.identityHashCode(child)
                if (!api.container.type.isInstance(child)) continue
                key = key * 31 + System.identityHashCode(api.tile.get(child))
                key = key * 31 + System.identityHashCode(api.special?.get(child))
                val span = api.span.get(child)
                if (span != null) {
                    key = key * 31 + api.cols.getInt(span)
                    key = key * 31 + api.rows.getInt(span)
                }
            }
            if (backgroundSignature == key) return
            backgroundSignature = key
            val layers = backgrounds ?: PanelBackgrounds().also { backgrounds = it }
            layers.update(d[Decor.PanelTransparency], d[Decor.PanelRadius]) {
                for (i in 0 until panel.childCount) {
                    val cell = panel.getChildAt(i)
                    if (!api.container.type.isInstance(cell)) continue
                    val span = api.span.get(cell) ?: continue
                    val small = api.cols.getInt(span) == 1 && api.rows.getInt(span) == 1
                    val special = api.special?.get(cell) as? View
                    if (special != null && registerSpecial(special, refresh = true)) {
                        matchClip(cell)
                        continue
                    }
                    val tile = api.tile.get(cell)
                    if (tile != null) {
                        matchClip(tile as? View)
                        matchClip(api.iconFrame?.get(tile) as? View, force = small)
                        for (field in if (small) api.backgrounds else api.wideBackgrounds) {
                            val bg = field.get(tile) as? View ?: continue
                            if (bg !== tile) layer(bg)
                        }
                    }
                }
            }
        }

        val moves = WeakHashMap<View, Move>()
        var editor: PanelEditor? = null
            private set
        private var signature: Long? = null
        private var trim: PanelGrid.Trim? = null
        var trimmed = 0
            private set
        val active get() = signature != null || moves.isNotEmpty()

        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            firstShow?.let { v.viewTreeObserver.removeOnGlobalLayoutListener(it) }
            firstShow = null
            bindings.remove(v)
            v.removeOnAttachStateChangeListener(this)
            clearBackgrounds()
            reset()
        }

        fun reset() {
            editor?.clear()
            editor = null
            signature = null
            trim = null
            trimmed = 0
            moves.forEach { (v, move) -> move.restore(v) }
            moves.clear()
        }

        // Called immediately after native onLayout, which lays the arrow and footer out afresh.
        fun alignBottom(panel: ViewGroup, api: Fields, previous: Int) {
            val saved = trim ?: return
            trimmed = if (editor != null) saved.at(1f) else saved.at(api.expansion?.getFloat(panel) ?: 0f)
            if (trimmed <= 0) return
            fun shift(v: View?) {
                if (v?.parent === panel && !v.isGone) v.offsetTopAndBottom(-trimmed)
            }
            editor?.let {
                val divider = Refl.get(api.divider, panel) as? View
                it.alignDivider(divider, saved.before, Refl.getBool(api.dividerDragging, divider, false))
                it.offset(Refl.get(api.gradient, panel) as? View, saved.before)
                it.offset(Refl.get(api.dropFold, panel) as? View, saved.before)
                it.offset(Refl.get(api.cancelFold, panel) as? View, trimmed)
            } ?: shift(Refl.get(api.arrow, panel) as? View)
            shift(Refl.get(api.footerRoot, Refl.get(api.footer, panel)) as? View)
            // A setting change can leave the previous scroll offset outside the new range.
            // Let the ROM update both its scroller and its internal scroll position.
            val parent = panel.parent as? View ?: return
            if (previous == trimmed || parent.scrollY <= 0) return
            val limit = Refl.invoke(Refl.methodNamed(parent.javaClass, "getScrollRange\$1", 0), parent) as? Int ?: return
            if (parent.scrollY > limit) {
                Refl.invoke(Refl.methodNamed(parent.javaClass, "scrollNoAnim", 1), parent, limit)
            }
        }

        fun layout(panel: ViewGroup, api: Fields, d: DecorSettings, adjustRange: Boolean, editReady: Boolean) {
            val columns = if (d[Decor.PanelColumns] > 0) d[Decor.PanelColumns] + 3 else 0
            val editing = api.editing.getBoolean(panel)
            if (columns == 0 || (editing && (!editReady || !adjustRange || api.divider == null)) ||
                panel.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT) return reset()
            val grid = api.result.get(panel) ?: return reset()
            val items = api.items.get(grid) as? List<*> ?: return reset()
            val gap = api.gap.getInt(panel)
            val split = api.split.getInt(panel)
            val rtl = panel.layoutDirection == View.LAYOUT_DIRECTION_RTL
            // Reuse the plan during panel motion. Never request another layout from onLayout.
            var key = panel.width * 31L + gap
            if (editing) key = key.inv()
            key = ((key * 31 + split) * 31 + columns) * 31 + if (rtl) 1 else 0
            for (i in items.indices) {
                val item = items[i] ?: return reset()
                val v = api.container.get(item) as? View ?: return reset()
                key = (key * 31 + System.identityHashCode(v)) * 31 + System.identityHashCode(api.tile.get(v))
                key = ((key * 31 + v.left) * 31 + v.top) * 31 + v.visibility
                key = (key * 31 + v.width) * 31 + v.height
                if (editing && v is ViewGroup) {
                    key = (key * 31 + api.row.getInt(item)) * 31 + api.col.getInt(item)
                    for (j in 0 until v.childCount) key = key * 31 + System.identityHashCode(v.getChildAt(j))
                }
            }
            if (signature == key) {
                moves.forEach { (v, move) -> move.apply(v) }
                return
            }
            reset()
            val tiles = ArrayList<PanelGrid.Tile>()
            val views = ArrayList<View>()
            for (item in items) {
                if (!editing && api.empty.invoke(null, item) == true) continue
                val v = api.container.get(item) as? View ?: continue
                if (v.parent !== panel || v.isGone || v.width == 0 || v.height == 0) continue
                val span = api.span.get(v) ?: return reset()
                val cell = PanelGrid.Tile(views.size, api.row.getInt(item), api.col.getInt(item),
                    api.rows.getInt(span), api.cols.getInt(span), v.left, v.top, v.width, v.height)
                views.add(v)
                tiles.add(cell)
            }
            if (columns != 0) {
                val plan = if (editing) PanelGrid.editor(tiles, panel.width, columns, gap, split, rtl)
                    else PanelGrid.measured(tiles, panel.width, columns, gap, split, rtl)
                if (adjustRange && api.arrow != null && api.expansion != null && plan.isNotEmpty()) {
                    trim = PanelGrid.trim(plan)
                }
                val placed = trim?.let { saved -> plan.map(saved::place) } ?: plan
                if (editing && placed.isNotEmpty()) editor = PanelEditor(placed, gap)
                for (position in placed) {
                    val v = views[position.tile.index]
                    val content = if (editing) v else api.tile.get(v) as? View ?: return reset()
                    if (!editing && content.parent !== v) return reset()
                    val move = Move(content, position, editing)
                    if (!move.available()) return reset()
                    moves[v] = move
                }
                moves.forEach { (v, move) -> move.apply(v) }
            }
            signature = key
        }
    }
}
