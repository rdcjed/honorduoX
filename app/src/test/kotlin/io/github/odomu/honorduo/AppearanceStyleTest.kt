package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ScaleDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.widget.FrameLayout
import android.widget.SeekBar
import android.view.View
import android.view.Gravity
import android.widget.ImageView
import io.github.odomu.honorduo.hook.core.PanelGrid
import io.github.odomu.honorduo.hook.core.PanelEditor
import io.github.odomu.honorduo.hook.core.PanelBackgrounds
import io.github.odomu.honorduo.hook.core.PanelBackdrop
import io.github.odomu.honorduo.hook.core.PanelTiles
import io.github.odomu.honorduo.hook.core.PanelSliderGlass
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.hook.launcher.FolderSurfaces
import io.github.odomu.honorduo.hook.launcher.WidgetCardBacking
import io.github.odomu.honorduo.hook.core.SurfaceStyle
import io.github.odomu.honorduo.hook.statusbar.BarStyle
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.CardGroup
import io.github.odomu.honorduo.model.FolderGridSizing
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class AppearanceStyleTest {
    private class TileGridItemContainer : FrameLayout(RuntimeEnvironment.getApplication())

    @Test fun pressLightUsesPanelCornersOnlyWithinTheGrid() {
        val slider = View(RuntimeEnvironment.getApplication())
        slider.layout(0, 0, 40, 120)
        assertNull(PanelSliderGlass.lightRadius(slider, 0))
        val grid = TileGridItemContainer()
        grid.addView(slider)
        assertNull(PanelSliderGlass.lightRadius(slider, null))
        assertEquals(0f, PanelSliderGlass.lightRadius(slider, 0))
        assertEquals(2f * slider.resources.displayMetrics.density, PanelSliderGlass.lightRadius(slider, 2))
        assertEquals(20f, PanelSliderGlass.lightRadius(slider, 100))
        grid.removeView(slider)
        assertNull(PanelSliderGlass.lightRadius(slider, 10))
    }

    private class Shadow : ColorDrawable() {
        @JvmField var mCornerRadius = 32f
    }

    private class ShadowView : View(RuntimeEnvironment.getApplication()) {
        init { background = Shadow() }
        fun setCornerRadius(px: Float) { (background as Shadow).mCornerRadius = px }
    }

    @Test fun dragShadowRestoresTheLatestThemeAndLeavesNativeChangesAlone() {
        val view = ShadowView()
        PanelSliderGlass.updateShadow(view, 0f)
        view.background = Shadow().apply { mCornerRadius = 48f }
        PanelSliderGlass.updateShadow(view, 0f)
        PanelSliderGlass.updateShadow(view, null)
        assertEquals(48f, (view.background as Shadow).mCornerRadius)
        PanelSliderGlass.updateShadow(view, 0f)
        view.setCornerRadius(36f)
        PanelSliderGlass.updateShadow(view, null)
        assertEquals(36f, (view.background as Shadow).mCornerRadius)
    }

    @Test fun layeredPanelKeepsIndividualOpacitiesAndRestoresEachChild() {
        fun layer(opacity: Int) = GradientDrawable().apply {
            setColor(Color.BLACK)
            alpha = opacity
            cornerRadius = 18f
        }
        val bg = LayerDrawable(arrayOf(layer(230), layer(120)))
        val state = PanelBackgrounds()
        fun alphas() = (0..1).map { bg.getDrawable(it).alpha }
        repeat(3) { state.update(50, 0) { fill(bg) } }
        assertEquals(listOf(115, 60), alphas())
        state.clear()
        assertEquals(listOf(230, 120), alphas())
        assertEquals(18f, (bg.getDrawable(0) as GradientDrawable).cornerRadius, 0f)
    }

    @Test fun translucentColorRestoresAcrossRepeatedCycles() {
        val bg = ColorDrawable(0x80ffffff.toInt())
        val layers = PanelBackgrounds()
        repeat(4) {
            layers.update(50, 0) { fill(bg) }
            assertEquals(64, bg.alpha)
            layers.update(100, 0) { fill(bg) }
            assertEquals(0, bg.alpha)
            layers.clear()
            assertEquals(128, bg.alpha)
        }
    }

    @Test fun fillRestoresLowAlphaForSolidAndGradientColors() {
        val layers = PanelBackgrounds()
        val color = ColorDrawable(Color.BLACK).apply { alpha = 77 }
        val original = color.alpha
        val gradient = GradientDrawable().apply { alpha = 77 }
        repeat(3) {
            layers.update(50, 0) { fill(color); fill(gradient) }
            layers.clear()
            assertEquals(original, color.alpha)
            assertEquals(77, gradient.alpha)
        }
    }

    @Test fun reusedPanelFollowsDensityChangesWithoutLosingItsNativeCorners() {
        val view = View(RuntimeEnvironment.getApplication())
        val bg = GradientDrawable().apply { cornerRadius = 17f }
        view.background = bg
        val metrics = view.resources.displayMetrics
        val old = metrics.density
        try {
            SurfaceStyle.updatePanel(view, 20, 0)
            metrics.density = old + 1f
            SurfaceStyle.refreshPanel(view)
            assertEquals(20f * (old + 1f), bg.cornerRadius)
        } finally {
            metrics.density = old
            SurfaceStyle.update(view, false, 0, 0)
        }
        assertEquals(17f, bg.cornerRadius)
    }

    @Test fun brightnessDragShadowRestoresNativeRadiusAfterDisablingStyle() {
        val shadow = ShadowView()
        val background = shadow.background as Shadow
        PanelSliderGlass.updateShadow(shadow, 0f)
        assertEquals(0f, background.mCornerRadius)
        PanelSliderGlass.updateShadow(shadow, 18f)
        assertEquals(18f, background.mCornerRadius)
        PanelSliderGlass.updateShadow(shadow, null)
        assertEquals(32f, background.mCornerRadius)
    }

    private class AnimationImage : ImageView(RuntimeEnvironment.getApplication()) {
        @JvmField var mResRadius = 12
        @JvmField var mRadius = 42f
    }

    @Test fun folderAnimationMatchesPreviewBeforeFirstFrameAndPreservesNativeFade() {
        val view = AnimationImage().apply { alpha = .6f; transitionAlpha = .8f }
        val surface = FolderSurfaces.AnimationSurface(view.javaClass)
        assertNull(surface.prepare(view, DecorSettings.Default))
        val style = DecorSettings.Default.change(Decor.FolderSurface, 1)
            .change(Decor.FolderTransparency, 76).change(Decor.FolderRadius, 34)
        repeat(3) {
            val listener = checkNotNull(surface.prepare(view, style))
            assertEquals(.192f, view.transitionAlpha, .001f)
            assertEquals(.6f, view.alpha, 0f)
            val radius = 34 * view.resources.displayMetrics.density
            assertEquals(radius, view.mRadius, .001f)
            assertEquals(radius, view.mResRadius.toFloat(), .51f)
            listener.onViewDetachedFromWindow(view)
            assertEquals(.8f, view.transitionAlpha, .001f)
            assertEquals(12, view.mResRadius)
            assertEquals(42f, view.mRadius, 0f)
        }
        val listener = checkNotNull(surface.prepare(view, style.change(Decor.FolderTransparency, 100)))
        assertEquals(0f, view.transitionAlpha, 0f)
        view.transitionAlpha = .5f
        listener.onViewDetachedFromWindow(view)
        assertEquals(.5f, view.transitionAlpha, 0f)
    }

    @Test fun folderPaletteAndIndependentSwitchesRespectOldProfiles() {
        val original = DecorSettings.read("folderSurface=1;folderRadius=0;folderTransparency=73;widgetBackground=1;boardBackground=3")
        val group = CardGroup.Folder
        assertEquals(0, group.appearance(original).radiusDp)
        assertEquals(73, group.transparency(original))
        val off = original.change(group.radiusEnabled, 0).change(group.transparencyEnabled, 0)
        assertFalse(group.appearance(off).active)
        val colored = off.change(group.background, 4).cardColor(group.start, 0x125678, 52)
            .cardColor(group.end, 0x689abc, null)
        val restored = DecorSettings.read(colored.encode())
        assertEquals(52, group.transparency(restored))
        assertNull(group.appearance(restored).radiusDp)
        assertEquals(0x125678, group.appearance(restored).start)
        assertEquals(0x689abc, group.appearance(restored).end)
        assertEquals(CardGroup.Widget.appearance(original), CardGroup.Widget.appearance(restored))
        assertEquals(original.boardSnapshot(), restored.boardSnapshot())
        assertFalse(group.appearance(restored.change(group.enabled, 0)).active)
    }

    @Test fun folderPreviewGradientSwitchesBackToNativeImageAndBacking() {
        val view = ImageView(RuntimeEnvironment.getApplication())
        val bg = ColorDrawable(Color.MAGENTA)
        val image = ColorDrawable(Color.RED)
        view.background = bg
        view.setImageDrawable(image)
        view.layout(0, 0, 100, 100)
        val d = DecorSettings.read("folderSurface=1;folderBg=2;folderRadius=0;folderTransparency=50")
        FolderSurfaces.applyPreview(view, d)
        val gradient = view.background as GradientDrawable
        assertEquals(GradientDrawable.Orientation.LEFT_RIGHT, gradient.orientation)
        assertEquals(128, gradient.alpha)
        assertEquals(0, image.alpha)
        assertEquals(1f, view.transitionAlpha, 0f)
        FolderSurfaces.applyPreview(view, d.change(Decor.FolderBackground, 1))
        assertNotNull((view.background as GradientDrawable).color)
        FolderSurfaces.applyPreview(view, d.change(Decor.FolderBackground, 0))
        assertSame(bg, view.background)
        assertEquals(255, image.alpha)
        assertEquals(.5f, view.transitionAlpha, .001f)
        FolderSurfaces.applyPreview(view, DecorSettings.Default)
        assertEquals(1f, view.transitionAlpha, 0f)
    }

    @Test fun folderColorUsesLauncherInsetWithoutChangingIconPadding() {
        val bg = ImageView(RuntimeEnvironment.getApplication())
        bg.setPadding(3, 4, 5, 6)
        val backing = WidgetCardBacking(keepBoardOpacity = true, insetPx = 9)
        val d = DecorSettings.read("folderSurface=1;folderBg=2;folderRadius=0;folderTransparency=50")
        backing.apply(bg, CardGroup.Folder.appearance(d), 0f, true)
        val wrapper = bg.background as android.graphics.drawable.InsetDrawable
        wrapper.setBounds(0, 0, 160, 160)
        assertEquals(android.graphics.Rect(9, 9, 151, 151), wrapper.drawable!!.bounds)
        assertEquals(3, bg.paddingLeft)
        assertEquals(6, bg.paddingBottom)
        backing.apply(bg, CardGroup.Folder.appearance(d.change(Decor.FolderBackground, 1)), 0f, true)
        assertSame(wrapper, bg.background)
        backing.clear(bg)
        assertNull(bg.background)
        assertEquals(5, bg.paddingRight)
    }

    @Test fun folderColorRebuildsInsetWhenLauncherPaddingChanges() {
        val bg = ImageView(RuntimeEnvironment.getApplication())
        bg.setPadding(3, 4, 5, 6)
        val backing = WidgetCardBacking(keepBoardOpacity = true, insetPx = 9)
        val d = DecorSettings.read("folderSurface=1;folderBg=2;folderRadius=0;folderTransparency=50")
        val appearance = CardGroup.Folder.appearance(d)
        backing.apply(bg, appearance, 0f, true)
        val first = bg.background as android.graphics.drawable.InsetDrawable
        // An unchanged inset keeps reusing the wrapper and its fill.
        backing.apply(bg, CardGroup.Folder.appearance(d.change(Decor.FolderBackground, 1)), 0f, true)
        assertSame(first, bg.background)
        backing.insetPx = 0
        backing.apply(bg, appearance, 0f, true)
        assertTrue(bg.background is GradientDrawable)
        assertEquals(3, bg.paddingLeft)
        assertEquals(6, bg.paddingBottom)
        backing.insetPx = 12
        backing.apply(bg, appearance, 0f, true)
        val second = bg.background as android.graphics.drawable.InsetDrawable
        assertNotSame(first, second)
        second.setBounds(0, 0, 160, 160)
        assertEquals(android.graphics.Rect(12, 12, 148, 148), second.drawable!!.bounds)
        assertEquals(3, bg.paddingLeft)
        assertEquals(6, bg.paddingBottom)
        backing.clear(bg)
        assertEquals(5, bg.paddingRight)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun largeFolderGradientPreservesIconsAndAnimationRestoresImage() {
        val workspace = FrameLayout(RuntimeEnvironment.getApplication())
        workspace.addView(ImageView(workspace.context))
        workspace.layout(0, 0, 300, 300)
        val layers = PanelBackgrounds()
        val d = DecorSettings.read("folderSurface=1;folderBg=4;folderTransparency=20")
        val bitmap = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
        val native = android.graphics.drawable.BitmapDrawable(workspace.resources, bitmap)
        workspace.background = native
        FolderSurfaces.applyCard(workspace, layers, d, tintSupported = false)
        assertSame(native, workspace.background)
        assertEquals(204, native.alpha)
        FolderSurfaces.applyCard(workspace, layers, d)
        assertSame(native, workspace.background)
        assertTrue(workspace.background.constantState!!.newDrawable() is android.graphics.drawable.BitmapDrawable)
        assertEquals(0, native.alpha)
        val output = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
        FolderSurfaces.drawCardTint(workspace, android.graphics.Canvas(output), CardGroup.Folder.appearance(d))
        assertNotEquals(output.getPixel(80, 80), output.getPixel(220, 220))
        assertEquals(204, Color.alpha(output.getPixel(150, 150)))
        assertEquals(1f, workspace.getChildAt(0).alpha, 0f)
        FolderSurfaces.applyCard(workspace, layers, DecorSettings.Default)
        assertSame(native, workspace.background)
        assertEquals(255, native.alpha)
        val image = AnimationImage().apply { setImageDrawable(ColorDrawable(Color.WHITE)) }
        val animation = FolderSurfaces.AnimationSurface(image.javaClass)
        val restore = checkNotNull(animation.prepare(image, d))
        assertEquals(204, image.background.alpha)
        assertEquals(0, image.drawable.alpha)
        restore.onViewDetachedFromWindow(image)
        assertNull(image.background)
        assertEquals(255, image.drawable.alpha)
    }

    @Test fun cardFolderFadesOnlyItsBackgroundAndRestoresOnDisable() {
        val view = FrameLayout(RuntimeEnvironment.getApplication())
        val icon = ImageView(view.context)
        view.addView(icon)
        val layers = PanelBackgrounds()
        val first = ColorDrawable(Color.BLACK).apply { alpha = 200 }
        view.background = first
        val enabled = DecorSettings.Default.change(Decor.FolderSurface, 1)
        repeat(3) { FolderSurfaces.applyCard(view, layers, enabled.change(Decor.FolderTransparency, 50)) }
        // ColorDrawable rounds the requested 100/255 to 99 on this Android API.
        assertEquals(ColorDrawable(Color.BLACK).apply { alpha = 100 }.alpha, first.alpha)
        val second = ColorDrawable(Color.WHITE)
        view.background = second
        FolderSurfaces.applyCard(view, layers, enabled.change(Decor.FolderTransparency, 100))
        assertEquals(200, first.alpha)
        assertEquals(0, second.alpha)
        assertEquals(1f, view.transitionAlpha, 0f)
        assertEquals(1f, icon.transitionAlpha, 0f)
        FolderSurfaces.applyCard(view, layers, DecorSettings.Default)
        assertEquals(255, second.alpha)
    }

    @Test fun staticCardUsesFolderRadiusEvenAtZeroTransparencyAndRestoresIt() {
        val workspace = object : FrameLayout(RuntimeEnvironment.getApplication()) {
            var attached = true
            override fun isAttachedToWindow() = attached
        }
        val shape = GradientDrawable().apply { cornerRadius = 26f }
        workspace.background = shape
        val layers = PanelBackgrounds()
        val corners = FolderSurfaces.CardCorners()
        val calc = Any()
        corners.bind(calc, workspace)
        val enabled = DecorSettings.Default.change(Decor.FolderSurface, 1)
            .change(Decor.FolderTransparency, 0)
        for (dp in listOf(0, 18, 48, 0)) {
            val d = enabled.change(Decor.FolderRadius, dp)
            FolderSurfaces.applyCard(workspace, layers, d)
            val px = dp * workspace.resources.displayMetrics.density
            assertEquals(px, shape.cornerRadius, .001f)
            assertEquals(px, corners.radius(calc, d)!!, .001f)
            assertNull(corners.radius(Any(), d))
            assertEquals(255, shape.alpha)
            assertFalse(workspace.clipToOutline)
        }
        FolderSurfaces.applyCard(workspace, layers, DecorSettings.Default)
        assertNull(corners.radius(calc, DecorSettings.Default))
        assertEquals(26f, shape.cornerRadius, .001f)
        workspace.attached = false
        assertNull(corners.radius(calc, enabled))
    }

    @Test fun dividerHitBoxFollowsGridAndDoesNotShiftTwiceDuringDrag() {
        val divider = FrameLayout(RuntimeEnvironment.getApplication())
        val handle = View(divider.context)
        divider.addView(handle)
        val tiles = List(20) { i ->
            PanelGrid.Tile(i, 3 + i / 4, i % 4, 1, 1, i % 4 * 201,
                772 + i / 4 * 260, 164, 249)
        }
        for (columns in 4..6) {
            val plan = PanelGrid.editor(tiles, 769, columns, 37, 8, false)
            val dy = PanelGrid.trim(plan).before
            val editor = PanelEditor(plan, 37)
            val nativeBottom = tiles.last().top + tiles.last().height
            val visibleBottom = plan.lastOrNull()?.let { Math.round(it.top + it.tile.height * it.scale) }
                ?: nativeBottom
            repeat(2) {
                divider.layout(0, nativeBottom, 769, nativeBottom + 140)
                handle.layout(330, 20, 439, 56)
                editor.alignDivider(divider, dy, dragging = false)
                assertEquals(visibleBottom + 20, divider.top + handle.top)
                assertNull(divider.animationMatrix)
            }
            val finger = visibleBottom - 180
            divider.layout(0, finger, 769, finger + 140)
            editor.alignDivider(divider, dy, dragging = true)
            assertEquals(finger, divider.top)
        }
    }

    @Test fun editorMapsVisibleSlotsBackToOriginalRowsAcrossFold() {
        for (rtl in listOf(false, true)) {
            val tiles = List(28) { i ->
                val top = if (i < 20) 772 + i / 4 * 260 else 2247 + (i - 20) / 4 * 260
                PanelGrid.Tile(i, 3 + i / 4, i % 4, 1, 1, (if (rtl) 3 - i % 4 else i % 4) * 201,
                    top, 164, if (i < 22) 249 else 164)
            }
            assertTrue(PanelGrid.editor(tiles, 769, 4, 37, 8, rtl).isEmpty())
            for (columns in 5..6) {
                val raw = PanelGrid.editor(tiles.reversed(), 769, columns, 37, 8, rtl)
                val trim = PanelGrid.trim(raw)
                val plan = raw.map(trim::place)
                assertEquals(tiles, plan.map { it.tile })
                assertEquals(4, plan.take(20).map { it.top }.distinct().size)
                assertEquals(20, plan.count { !it.afterFold })
                assertEquals(2247f - trim.before, plan[20].top, .01f)
                assertNull(PanelGrid.target(plan, 60f, plan[20].top - 80, 37))
                for (p in plan) {
                    val radius = p.scale * 82f
                    assertEquals(p.tile, PanelGrid.target(plan, p.left + radius, p.top + radius, 37))
                    for (x in listOf(p.left + 1, p.left + radius, p.left + p.tile.width * p.scale - 1)) {
                        for (y in listOf(p.top + 1, p.top + p.tile.height * p.scale - 5)) {
                            assertEquals(p.tile, PanelGrid.target(plan, x, y, 37))
                            assertEquals(p.tile, PanelGrid.target(plan.asReversed(), x, y, 37))
                        }
                    }
                }
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun editorMovesHandleAndCardTogetherAndRestoresBoth() {
        val cell = FrameLayout(RuntimeEnvironment.getApplication())
        val card = View(cell.context)
        val handle = View(cell.context)
        cell.addView(card)
        cell.addView(handle)
        cell.layout(0, 260, 164, 509)
        card.layout(0, 0, 164, 249)
        handle.layout(120, 120, 164, 164)
        val pos = PanelGrid.Position(PanelGrid.Tile(4, 1, 0, 1, 1, 0, 260, 164, 249), 638f, 0f, .8f)
        val move = PanelTiles.Move(cell, pos, true)
        repeat(2) { move.apply(cell) }
        assertEquals(638, cell.left)
        assertEquals(131, cell.width)
        val pt = floatArrayOf(44f, 44f)
        handle.animationMatrix!!.mapPoints(pt)
        assertEquals(131.2f, handle.left + pt[0], .01f)
        move.restore(cell)
        assertNull(card.animationMatrix)
        assertNull(handle.animationMatrix)
        assertEquals(260, cell.top)
    }

    @Test fun oldSettingsLeaveAllThreeSurfacesNative() {
        val d = DecorSettings.read("btSize=85;panelColumns=7;folderIcons=140;barInk=-1")
        assertEquals("btSize=85", d.encode())
        assertEquals(100, d[Decor.DesktopIconSize])
        assertFalse(d.on(Decor.FolderSurface))
        assertEquals(0, d[Decor.PanelColumns])
        assertFalse(d.on(Decor.PanelSurface))
        assertEquals(0, d[Decor.BarInk])
        assertEquals(0, d[Decor.BarBackdrop])
        assertEquals(0, d[Decor.BarShadow])
    }

    @Test fun fullAppearanceBackupRoundTrips() {
        val full = Decor.entries.fold(DecorSettings.Default) { d, item ->
            d.change(item, if (item.default == item.range.last) item.range.first else item.range.last)
        }
        val saved = full.encode()
        assertTrue(saved.length <= 2048)
        val restored = DecorSettings.read(saved)
        for (item in Decor.entries) assertEquals(item.key, full[item], restored[item])
    }

    @Test fun oldPanelSettingsMigrateToOneBackgroundWithoutLosingZero() {
        val lower = DecorSettings.read("panelTopTransparency=47;panelSurface=1;panelRadius=0;panelTransparency=0")
        assertTrue(lower.on(Decor.PanelSurface))
        assertEquals(0, lower[Decor.PanelRadius])
        assertEquals(0, lower[Decor.PanelTransparency])
        assertFalse(lower.encode().contains("panelTop"))
        assertEquals(20, DecorSettings.read("panelSurface=1;panelTopTransparency=100")[Decor.PanelTransparency])
        val top = DecorSettings.read("panelTransparency=30;panelTopTransparency=100")
        assertTrue(top.on(Decor.PanelSurface))
        assertEquals(100, top[Decor.PanelTransparency])
        assertFalse(DecorSettings.read(top.change(Decor.PanelSurface, 0).encode()).on(Decor.PanelSurface))
        assertFalse(DecorSettings.read("panelTopTransparency=0").on(Decor.PanelSurface))
    }

    private class HnBlurView : ImageView(RuntimeEnvironment.getApplication()) {
        @JvmField var mRadius = 33f
        var repaints = 0
        override fun isAttachedToWindow() = true
        fun turnOnViewBlurWithParams(register: Boolean) { if (!register) repaints++ }
    }

    @Test fun squarePanelCornersUpdateGlassAndDrawableEvenAtZeroTransparency() {
        val blur = HnBlurView()
        val image = ImageView(blur.context)
        val fill = GradientDrawable().apply { cornerRadius = 25f }
        image.setImageDrawable(fill)
        val backgrounds = PanelBackgrounds()
        repeat(8) { backgrounds.update(0, 0) { layer(blur); layer(image) } }
        assertEquals(0f, blur.mRadius, 0f)
        assertEquals(0f, fill.cornerRadius, 0f)
        assertEquals(1, blur.repaints)
        backgrounds.update(50, 0) { layer(blur); layer(image) }
        assertEquals(.5f, blur.transitionAlpha, 0f)
        assertEquals(.5f, image.transitionAlpha, 0f)
        assertEquals(1, blur.repaints)
        backgrounds.update(100, 16) { layer(blur); layer(image) }
        assertEquals(16 * blur.resources.displayMetrics.density, blur.mRadius, .001f)
        assertEquals(0f, blur.transitionAlpha, 0f)
        backgrounds.clear()
        assertEquals(33f, blur.mRadius, 0f)
        assertEquals(25f, fill.cornerRadius, 0f)
        assertEquals(1f, blur.transitionAlpha, 0f)
    }

    private open class PanelSlider : SeekBar(RuntimeEnvironment.getApplication()) {
        @JvmField var mOriRadius = 28
        fun setProgressRadius(px: Int) { mOriRadius = px }
    }

    private class CentralToggleSlider : PanelSlider()

    @Test fun sliderTrackAndParentFollowZeroRadiusWithoutFadingProgress() {
        val slider = CentralToggleSlider().apply { progress = 37; clipToOutline = true }
        val outline = slider.outlineProvider
        val backgrounds = PanelBackgrounds()
        repeat(3) { backgrounds.update(100, 0) { slider(slider) } }
        assertEquals(0, slider.mOriRadius)
        assertEquals(37, slider.progress)
        assertEquals(1f, slider.transitionAlpha, 0f)
        assertNotSame(outline, slider.outlineProvider)
        backgrounds.clear()
        assertEquals(28, slider.mOriRadius)
        assertSame(outline, slider.outlineProvider)
    }

    @Test fun latePanelOutlineAndReplacedActiveFillRestoreLatestSystemStyle() {
        val image = ImageView(RuntimeEnvironment.getApplication())
        val original = GradientDrawable().apply { cornerRadius = 28f }
        image.setImageDrawable(original)
        val layers = PanelBackgrounds()
        layers.update(80, 0) { layer(image) }
        val replacement = GradientDrawable().apply { cornerRadius = 36f }
        image.setImageDrawable(replacement)
        image.outlineProvider = android.view.ViewOutlineProvider.BOUNDS
        image.clipToOutline = true
        repeat(4) { SurfaceStyle.refreshPanel(image) }
        assertEquals(28f, original.cornerRadius, 0f)
        assertEquals(0f, replacement.cornerRadius, 0f)
        assertEquals(.2f, image.transitionAlpha, .001f)
        layers.clear()
        SurfaceStyle.refreshPanel(image)
        assertSame(android.view.ViewOutlineProvider.BOUNDS, image.outlineProvider)
        assertEquals(36f, replacement.cornerRadius, 0f)
        assertEquals(1f, image.transitionAlpha, 0f)
    }

    @Test fun sliderFillFollowsTrackClipAtLowAndFullLevelsAndRestores() {
        val slider = object : PanelSlider() {}.apply { layout(0, 0, 60, 160); clipToOutline = false }
        val native = slider.outlineProvider
        val base = GradientDrawable().apply { cornerRadius = 21f }
        val color = GradientDrawable().apply { cornerRadius = 17f }
        val fill = ScaleDrawable(color, Gravity.BOTTOM, -1f, 1f)
        val secondary = GradientDrawable().apply { cornerRadius = 14f }
        slider.progressDrawable = LayerDrawable(arrayOf(base,
            ClipDrawable(secondary, Gravity.BOTTOM, ClipDrawable.VERTICAL), fill)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.secondaryProgress)
            setId(2, android.R.id.progress)
        }
        val layers = PanelBackgrounds()
        for (dp in listOf(0, 48, 8, 0)) {
            for (level in listOf(0, 4, 60, 100)) {
                slider.progress = level
                val before = fill.level
                layers.update(100, dp) { slider(slider) }
                assertEquals(before, fill.level)
                assertEquals(level, slider.progress)
                assertEquals(0, base.alpha)
                assertEquals(255, color.alpha)
                assertEquals(0f, color.cornerRadius, 0f)
                assertEquals(0f, secondary.cornerRadius, 0f)
                assertTrue(slider.clipToOutline)
                assertEquals(minOf(30, Math.round(dp * slider.resources.displayMetrics.density)), slider.mOriRadius)
            }
        }
        layers.clear()
        assertFalse(slider.clipToOutline)
        assertSame(native, slider.outlineProvider)
        assertEquals(21f, base.cornerRadius, 0f)
        assertEquals(255, base.alpha)
        assertEquals(17f, color.cornerRadius, 0f)
        assertEquals(14f, secondary.cornerRadius, 0f)
    }

    @Test fun headerFallbackUsesZeroCornerAndRestoresNativeShape() {
        val header = FrameLayout(RuntimeEnvironment.getApplication())
        val bg = GradientDrawable().apply { cornerRadius = 28f }
        header.background = bg
        val layers = PanelBackgrounds()
        layers.update(0, 0) { button(header, null) }
        assertEquals(0f, bg.cornerRadius, 0f)
        layers.update(50, 12) { button(header, null) }
        assertEquals(12 * header.resources.displayMetrics.density, bg.cornerRadius, .001f)
        assertEquals(1f, header.transitionAlpha, 0f)
        layers.clear()
        assertEquals(28f, bg.cornerRadius, 0f)
    }

    @Test fun sliderCornerRestoresSharedConfigEvenWhenDrawingFails() {
        val config = HnBlurView()
        val field = checkNotNull(Refl.field(config.javaClass, "mRadius"))
        val result = runCatching {
            PanelSliderGlass.withCorner(config, field, 0f) {
                assertEquals(0f, config.mRadius, 0f)
                error("paint")
            }
        }
        assertEquals("paint", result.exceptionOrNull()?.message)
        assertEquals(33f, config.mRadius, 0f)
    }

    @Test fun wholePanelColorDoesNotDependOnCardTransparency() {
        val d = DecorSettings.read("panelTopTransparency=100;panelTransparency=100;panelOpacity=50;panelStart=0;panelEnd=16777215")
        assertNull(PanelBackdrop.colors(d))
        assertArrayEquals(intArrayOf(0x7f000000, 0x7f000000), PanelBackdrop.colors(d.change(Decor.PanelBackdrop, 1)))
        assertArrayEquals(intArrayOf(0x7f000000, 0), PanelBackdrop.colors(d.change(Decor.PanelBackdrop, 2)))
        val gradient = d.change(Decor.PanelBackdrop, 3)
        assertArrayEquals(intArrayOf(0x7f000000, 0x7fffffff), PanelBackdrop.colors(gradient))
        assertNull(PanelBackdrop.colors(gradient.change(Decor.PanelOpacity, 0)))
        assertEquals(gradient, DecorSettings.read(gradient.encode()))
    }

    @Test fun headerLeavesIconsClickableAndRestoresReplacedBackgrounds() {
        val ctx = RuntimeEnvironment.getApplication()
        val frame = FrameLayout(ctx).apply { isClickable = true }
        val icon = ImageView(ctx)
        val blur = View(ctx).apply { transitionAlpha = .8f }
        frame.addView(blur)
        frame.addView(icon)
        val group = PanelBackgrounds()
        repeat(8) { group.update(50) { button(frame, blur) } }
        assertEquals(.4f, blur.transitionAlpha, .001f)
        assertEquals(1f, icon.transitionAlpha, 0f)
        assertTrue(frame.isClickable)
        val fallback = ColorDrawable(Color.BLACK).apply { alpha = 180 }
        frame.background = fallback
        group.update(100) { button(frame, null) }
        assertEquals(.8f, blur.transitionAlpha, .001f)
        assertEquals(0, fallback.alpha)
        assertEquals(1f, frame.alpha, 0f)
        group.clear()
        assertEquals(180, fallback.alpha)
    }

    @Test fun fullyTransparentTrackPreservesSliderProgressAndNativeChanges() {
        val slider = SeekBar(RuntimeEnvironment.getApplication())
        val empty = ColorDrawable(Color.GRAY)
        val full = ColorDrawable(Color.WHITE)
        slider.progressDrawable = LayerDrawable(arrayOf(empty, full)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        slider.progress = 42
        val group = PanelBackgrounds()
        group.update(100) { slider(slider) }
        assertEquals(0, empty.alpha)
        assertEquals(255, full.alpha)
        assertEquals(42, slider.progress)
        empty.alpha = 144
        val expected = ColorDrawable(Color.GRAY).apply { alpha = 72 }.alpha
        repeat(10) {
            group.update(50) { slider(slider) }
            assertEquals(expected, empty.alpha)
        }
        group.update(0) { slider(slider) }
        assertEquals(144, empty.alpha)
    }

    @Test fun scalingFolderIconsLeavesRoomForLabels() {
        val icon = FolderGridSizing.BoundIcon()
        assertEquals(112, icon.resolve(160, 70, 163))
        repeat(20) { assertEquals(112, icon.resolve(112, 70, 163)) }
        assertEquals(98, icon.resolve(140, 70, 163))
        assertEquals(163, icon.resolve(98, 130, 163))
        assertEquals(140, icon.resolve(163, 100, 163))
        assertEquals(60, FolderGridSizing.scaled(100, 50))
        val requested = FolderGridSizing.scaled(100, 150)
        assertEquals(130, requested)
        assertEquals(98, FolderGridSizing.iconSize(requested, 132, 144, 10, 8, 30, 8))
    }

    @Test fun wallpaperOnlyControlsHomeWhileManualInkAlsoAppliesToApps() {
        assertNull(BarStyle.color(0, true, false))
        assertNull(BarStyle.color(1, false, true))
        assertNull(BarStyle.color(1, true, null))
        assertEquals(Color.BLACK, BarStyle.color(1, true, true))
        assertEquals(Color.WHITE, BarStyle.color(1, true, false))
        assertEquals(Color.WHITE, BarStyle.color(2, false, true))
        assertEquals(Color.BLACK, BarStyle.color(3, false, false))
    }

    @Test fun surfacePreservesNativeAlphaAndRestoresShape() {
        val view = ImageView(RuntimeEnvironment.getApplication())
        val shape = GradientDrawable().apply { cornerRadius = 4f }
        view.setImageDrawable(shape)
        view.alpha = .7f
        view.transitionAlpha = .8f
        val outline = view.outlineProvider
        repeat(5) { SurfaceStyle.update(view, true, 16, 75) }
        assertEquals(.7f, view.alpha, .001f)
        assertEquals(.2f, view.transitionAlpha, .001f)
        assertEquals(16 * view.resources.displayMetrics.density, shape.cornerRadius, .001f)
        assertTrue(view.clipToOutline)
        SurfaceStyle.update(view, false, 0, 0)
        assertEquals(4f, shape.cornerRadius, .001f)
        assertSame(outline, view.outlineProvider)
        assertFalse(view.clipToOutline)
        assertEquals(.8f, view.transitionAlpha, .001f)
    }

    class FolderImage : ImageView(RuntimeEnvironment.getApplication()) {
        @JvmField var mResRadius = 7f
    }

    @Test fun folderBlurTracksRadiusAndRestoresLatestNativeValue() {
        val view = FolderImage()
        val radius = FolderImage::class.java.getField("mResRadius")
        SurfaceStyle.update(view, true, 14, 50, radius)
        assertEquals(14 * view.resources.displayMetrics.density, view.mResRadius, .001f)
        view.mResRadius = 9f
        SurfaceStyle.update(view, true, 18, 50, radius)
        SurfaceStyle.update(view, false, 0, 0)
        assertEquals(9f, view.mResRadius, .001f)
    }

    @Test fun nativeBlurOutlineReplacementDoesNotCompoundTransparency() {
        val view = ImageView(RuntimeEnvironment.getApplication())
        view.transitionAlpha = .8f
        repeat(10) {
            view.outlineProvider = null
            view.clipToOutline = false
            assertFalse(SurfaceStyle.current(view))
            SurfaceStyle.update(view, true, 10, 50)
            assertTrue(SurfaceStyle.current(view))
            assertEquals(.4f, view.transitionAlpha, .001f)
        }
        SurfaceStyle.update(view, false, 0, 0)
        assertNull(view.outlineProvider)
        assertFalse(view.clipToOutline)
        assertEquals(.8f, view.transitionAlpha, .001f)
    }

    @Test fun mobileDataRefreshReplacesActiveFillAndClipWithoutLosingSquareCorners() {
        val icon = ImageView(RuntimeEnvironment.getApplication()).apply {
            transitionAlpha = .8f
            alpha = .55f
        }
        val layers = PanelBackgrounds()
        val old = GradientDrawable().apply { cornerRadius = 18f }
        icon.setImageDrawable(old)
        layers.update(80, 0) { layer(icon) }
        repeat(5) {
            val fill = GradientDrawable().apply { cornerRadius = 26f; setColor(Color.GREEN) }
            icon.setImageDrawable(fill)
            icon.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            icon.clipToOutline = true
            SurfaceStyle.refreshPanel(icon)
            assertEquals(0f, fill.cornerRadius, 0f)
            assertEquals(Color.GREEN, fill.color?.defaultColor)
            assertEquals(.16f, icon.transitionAlpha, .001f)
            assertEquals(.55f, icon.alpha, .001f)
            assertTrue(SurfaceStyle.current(icon))
        }
        assertEquals(18f, old.cornerRadius, 0f)
        val last = icon.drawable as GradientDrawable
        layers.update(80, 12) { layer(icon) }
        last.cornerRadius = 33f
        SurfaceStyle.refreshPanel(icon)
        assertEquals(12 * icon.resources.displayMetrics.density, last.cornerRadius, .001f)
        layers.clear()
        SurfaceStyle.refreshPanel(icon)
        assertEquals(33f, last.cornerRadius, 0f)
        assertEquals(.8f, icon.transitionAlpha, .001f)
        assertSame(android.view.ViewOutlineProvider.BACKGROUND, icon.outlineProvider)
    }

    @Test fun releaseDoesNotOverwriteARepaintedSystemFill() {
        val icon = ImageView(RuntimeEnvironment.getApplication())
        val fill = GradientDrawable().apply { cornerRadius = 26f }
        icon.setImageDrawable(fill)
        SurfaceStyle.updatePanel(icon, 0, 80)
        fill.cornerRadius = 42f
        SurfaceStyle.update(icon, false, 0, 0)
        assertEquals(42f, fill.cornerRadius, 0f)
    }

    private fun tiles(size: Int, rtl: Boolean = false) = List(size) { i ->
        PanelGrid.Tile(i, 2 + i / 4, i % 4, 1, 1, 10 + (if (rtl) 3 - i % 4 else i % 4) * 120,
            280 + i / 4 * 150, 100, 130)
    }

    @Test fun mixedCardsAndFoldRemainSeparate() {
        val large = PanelGrid.Tile(50, 0, 0, 2, 2, 10, 0, 220, 250)
        val other = PanelGrid.Tile(51, 1, 3, 1, 1, 370, 120, 100, 130)
        val cells = tiles(21)
        val result = PanelGrid.arrange(listOf(large, other) + cells.reversed(), 4, 5, 20, 4, false)
        assertEquals(cells, result.map { it.tile })
        assertEquals(390f, result[4].left, .001f)
        assertEquals(400f, result[5].top, .001f)
        assertEquals(580f, result[8].top, .001f)
        assertEquals(10f, result[8].left, .001f)
    }

    @Test fun noReflowForNativeOrUnrecognizedGeometry() {
        val cells = tiles(8)
        assertTrue(PanelGrid.arrange(cells, 4, 4, 20, 5, false).isEmpty())
        assertTrue(PanelGrid.arrange(cells, 4, 6, 0, 5, false).isEmpty())
        assertTrue(PanelGrid.arrange(cells, 4, 9, 20, 5, false).isEmpty())
    }

    @Test fun honorPanelUsesActualBoundsAndSkipsUnmeasuredPlaceholders() {
        val cards = listOf(PanelGrid.Tile(30, 0, 0, 1, 2, 0, 5, 365, 164),
            PanelGrid.Tile(31, 1, 0, 2, 2, 0, 206, 365, 365))
        val visible = List(20) { i -> PanelGrid.Tile(i, i / 4 + 3, i % 4, 1, 1,
            (i % 4) * 201, 608 + i / 4 * 260, 164, 249) }
        val unloaded = PanelGrid.Tile(99, 8, 0, 1, 1, 0, 0, 0, 0)
        for (columns in 5..6) {
            val plan = PanelGrid.measured((cards + visible + unloaded).reversed(), 769, columns, 37, 8, false)
            assertEquals(20, plan.size)
            assertEquals(columns, plan.count { it.top == 608f })
            assertEquals(767f, plan[columns - 1].left + 164f * plan.first().scale, .01f)
        }
    }

    @Test fun fiveColumnsRemoveTheEmptyScrollAboveTheFoldButKeepRealOverflow() {
        val cells = List(20) { i -> PanelGrid.Tile(i, i / 4 + 3, i % 4, 1, 1,
            (i % 4) * 201, 608 + i / 4 * 260, 164, 249) }
        val trim = PanelGrid.trim(PanelGrid.measured(cells, 769, 5, 37, 8, false))
        assertEquals(466, trim.at(0f))
        assertEquals(1431, 1897 - trim.at(0f))
        // Measured on the 480 dp device, with the header consuming 407 px.
        assertEquals(0, (2098 - (2334 - 407) - trim.at(0f)).coerceAtLeast(0))
        assertEquals(172, 2098 - (1867 - 407) - trim.at(0f))
        assertEquals(0, PanelGrid.trim(PanelGrid.measured(cells, 769, 4, 37, 8, false)).at(1f))
    }

    @Test fun expandedRowsAndArrowFollowTheSameHeightChange() {
        for (columns in 5..6) for (rtl in listOf(true, false)) {
            val plan = PanelGrid.arrange(tiles(30, rtl), 4, columns, 20, 5, rtl)
            val trim = PanelGrid.trim(plan)
            val first = plan.first { it.afterFold }
            val last = plan.last()
            assertEquals(20f, trim.place(first).top - (710 - trim.before), 0.01f)
            assertEquals(last.tile.top + last.tile.height - trim.at(1f).toFloat(),
                trim.place(last).top + last.tile.height * last.scale, 0.51f)
            assertTrue(trim.at(.5f) in trim.before..trim.at(1f))
            assertEquals(trim.at(1f), trim.at(1.1f))
        }
    }

    @Test fun clippedRowsAndRtlKeepEveryTileInsideItsSectionWithoutOverlap() {
        for (rtl in listOf(true, false)) for (size in 1..36) for (columns in 5..6) {
            val cells = tiles(size, rtl)
            val result = PanelGrid.arrange(cells, 4, columns, 20, 5, rtl)
            assertEquals(size, result.size)
            val w = 100f * result.first().scale
            val h = 130f * result.first().scale
            for ((index, p) in result.withIndex()) {
                assertTrue(p.left >= 9.99f && p.left + w <= 470.01f)
                if (index < 12) assertTrue(p.top + h <= 710.01f) else assertTrue(p.top >= 730f)
                for (other in result.take(index)) {
                    assertTrue(kotlin.math.abs(other.left - p.left) >= w || kotlin.math.abs(other.top - p.top) >= h)
                }
            }
        }
    }

    @Test fun tileFrameSurvivesNativeRollUpAndRestoresWithContent() {
        val p = PanelGrid.arrange(tiles(8), 4, 5, 20, 5, false)[4]
        val context = RuntimeEnvironment.getApplication()
        val view = android.widget.FrameLayout(context)
        val child = View(context)
        view.addView(child)
        view.layout(10, 430, 110, 560)
        child.layout(0, 0, 100, 130)
        val move = PanelTiles.Move(child, p)
        view.translationY = 12f
        move.apply(view)
        assertEquals(12f, view.translationY, 0f)
        view.translationY = 0f
        view.scaleX = 1f
        assertEquals(390, view.left)
        assertEquals(280, view.top)
        assertEquals(470, view.right)
        assertEquals(384, view.bottom)
        assertEquals(80, view.width)
        move.restore(view)
        assertEquals(10, view.left)
        assertEquals(430, view.top)
        assertEquals(100, view.width)
        assertNull(child.animationMatrix)
        move.apply(view)
        view.layout(50, 100, 140, 220)
        move.restore(view)
        assertEquals(50, view.left)
        assertEquals(120, view.height)
    }
}
