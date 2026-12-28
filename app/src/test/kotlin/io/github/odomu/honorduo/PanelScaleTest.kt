package io.github.odomu.honorduo

import android.content.Context
import android.app.Application
import android.view.View
import android.widget.FrameLayout
import android.graphics.RectF
import org.junit.Assert.assertFalse
import io.github.odomu.honorduo.hook.core.ControlCenterHook
import io.github.odomu.honorduo.hook.core.PanelBackdrop
import io.github.odomu.honorduo.hook.tracker.ShadePanelScale
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class PanelScaleTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun scaledViewportStillReachesThePhysicalScreenBottom() {
        val panel = FrameLayout(context)
        ShadePanelScale.register(panel)
        for (scale in listOf(0.5f, 0.67f, 0.85f, 1f)) {
            ShadePanelScale.applyAll(scale)
            for (mode in listOf(View.MeasureSpec.EXACTLY, View.MeasureSpec.AT_MOST)) {
                val requested = View.MeasureSpec.makeMeasureSpec(2800, mode)
                val actual = ShadePanelScale.heightMeasureSpec(panel, requested)
                assertEquals(mode, View.MeasureSpec.getMode(actual))
                val physicalBottom = View.MeasureSpec.getSize(actual) * scale
                assertTrue(physicalBottom >= 2800f)
                assertTrue(physicalBottom < 2801f)
            }
        }
        val natural = View.MeasureSpec.makeMeasureSpec(2800, View.MeasureSpec.UNSPECIFIED)
        ShadePanelScale.applyAll(0.85f)
        assertEquals(natural, ShadePanelScale.heightMeasureSpec(panel, natural))
    }

    @Test fun enlargementFitsTheActualGridAndLeavesFullWidthPagesAlone() {
        val column = FrameLayout(context)
        val host = FrameLayout(context)
        val grid = View(context)
        column.addView(host)
        host.addView(grid)
        column.layout(0, 0, 1272, 2800)
        host.layout(0, 0, 1272, 2800)
        grid.layout(251, 0, 1020, 2800)
        assertEquals(1.5f, ShadePanelScale.fit(column, grid, 1.5f), 0f)
        grid.layout(100, 0, 1172, 2800)
        assertEquals(1272f / 1072, ShadePanelScale.fit(column, grid, 1.5f), .001f)
        host.layout(100, 0, 1372, 2800)
        assertEquals(1f, ShadePanelScale.fit(column, grid, 1.5f), 0f)
        assertEquals(1f, ShadePanelScale.fit(column, null, 1.5f), 0f)
        assertEquals(.7f, ShadePanelScale.fit(column, null, .7f), 0f)
    }

    @Test fun maximumPanelSizeSurvivesImportAndOnlyEnlargesTheControlPage() {
        val prefs = context.getSharedPreferences("large-panel", Context.MODE_PRIVATE)
        prefs.edit().putInt(Prefs.KEY_SHADE_ICON_SCALE, 180).commit()
        val settings = ModuleSettings.fromBundle(ModuleSettings.from(prefs).toBundle()).apply { enabled = true }
        assertEquals(150, settings.shadeIconScale)
        val column = FrameLayout(context)
        ShadePanelScale.register(column)
        ShadePanelScale.applyAll(StatusAppearance.of(settings).shadeIconScale)
        assertEquals(1f, column.scaleX, 0f)
        assertEquals(1f, column.scaleY, 0f)
    }

    @Test
    fun wholePanelScalesHeadersCardsAndSpacingTogetherWithoutReflow() {
        val panel = FrameLayout(context).apply { layout(0, 0, 1272, 2800) }
        val header = View(context)
        val body = FrameLayout(context)
        panel.addView(header)
        panel.addView(body)
        header.layout(128, 215, 1143, 495)
        body.layout(128, 495, 1143, 2800)
        val card = View(context)
        body.addView(card)
        card.layout(0, 805, 217, 1134)
        ShadePanelScale.register(panel)
        ShadePanelScale.applyAll(0.67f)
        assertEquals(1272, panel.width)
        assertEquals(805, card.top)
        assertEquals(217, card.width)
        assertEquals(1f, card.scaleX, 0f)
        val headerBounds = RectF(128f, 215f, 1143f, 495f)
        val cardBounds = RectF(128f, 1300f, 345f, 1629f)
        panel.matrix.mapRect(headerBounds)
        panel.matrix.mapRect(cardBounds)
        assertEquals(1015 * 0.67f, headerBounds.width(), 0.01f)
        assertEquals(217 * 0.67f, cardBounds.width(), 0.01f)
        assertEquals((1300 - 215) * 0.67f, cardBounds.top - headerBounds.top, 0.01f)
        assertEquals(headerBounds.left, cardBounds.left, 0.01f)
        ShadePanelScale.applyAll(1f)
        assertEquals(1f, panel.scaleX, 0f)
        assertFalse(panel.isPivotSet)
    }

    @Test
    fun unifiedSettingSurvivesPreferencesCopyLiveUpdateAndBackup() {
        val prefs = context.getSharedPreferences("panel-scale-test", Context.MODE_PRIVATE)
        prefs.edit().clear().putInt(Prefs.KEY_SHADE_ICON_SCALE, 65).commit()
        val settings = ModuleSettings.from(prefs).copy()
        val backup = ModuleSettings.fromBundle(settings.toBundle())
        assertEquals(65, backup.shadeIconScale)
        val live = ModuleSettings.defaults()
        assertTrue(live.applyKeyFrom(backup, Prefs.KEY_SHADE_ICON_SCALE))
        assertEquals(65, live.shadeIconScale)
        assertEquals(100, live.statusIconScale)
    }

    @Test
    fun importedValuesAreClampedAndMasterSwitchRestoresBothPanels() {
        val bundle = ModuleSettings.defaults().toBundle().apply {
            putInt(Prefs.KEY_SHADE_ICON_SCALE, -5)
        }
        val settings = ModuleSettings.fromBundle(bundle).apply { enabled = true }
        assertEquals(Prefs.MIN_SHADE_ICON_SCALE, settings.shadeIconScale)
        assertEquals(0.5f, StatusAppearance.of(settings).shadeIconScale, 0f)
        settings.enabled = false
        assertEquals(1f, StatusAppearance.of(settings).shadeIconScale, 0f)
    }

    @Test
    fun changingScaleRepeatedlyDoesNotCompoundAndRestoresTheOriginalTransform() {
        val icon = View(context).apply { scaleX = 0.9f; scaleY = 0.95f }
        ShadePanelScale.register(icon)
        ShadePanelScale.applyAll(0.7f)
        ShadePanelScale.applyAll(0.8f)
        ShadePanelScale.applyAll(0.8f)
        assertEquals(0.72f, icon.scaleX, 0.0001f)
        assertEquals(0.76f, icon.scaleY, 0.0001f)
        ShadePanelScale.applyAll(1f)
        assertEquals(0.9f, icon.scaleX, 0.0001f)
        assertEquals(0.95f, icon.scaleY, 0.0001f)
    }

    @Test
    fun reboundNativeResetIsComposedWithUserScaleWithoutChangingParents() {
        val parent = FrameLayout(context)
        val column = FrameLayout(context)
        parent.addView(column)
        ShadePanelScale.register(column)
        ShadePanelScale.applyAll(0.85f)
        for (nativeScale in listOf(0.97f, 1.01f, 1f)) {
            column.scaleX = ShadePanelScale.nativeScale(column, nativeScale)
            column.scaleY = ShadePanelScale.nativeScale(column, nativeScale)
            ShadePanelScale.applyAll(0.85f)
            assertEquals(0.85f * nativeScale, column.scaleX, 0.0001f)
            assertEquals(parent, column.parent)
        }
        ShadePanelScale.applyAll(1f)
        assertEquals(1f, column.scaleX, 0.0001f)
    }

    @Test
    fun nativeChildAnimationAndPanelSwitchDoNotChangeOuterScaleOrRequestLayout() {
        class Panel : FrameLayout(context) {
            var layoutRequests = 0
            override fun requestLayout() { layoutRequests++; super.requestLayout() }
        }
        val panel = Panel().apply { layout(0, 0, 1272, 2800) }
        val notifications = View(context)
        val controls = View(context)
        panel.addView(notifications)
        panel.addView(controls)
        ShadePanelScale.register(panel)
        ShadePanelScale.applyAll(0.85f)
        val requests = panel.layoutRequests
        repeat(120) { frame ->
            notifications.scaleX = 0.8f + frame / 600f
            notifications.scaleY = notifications.scaleX
            controls.alpha = frame / 120f
            ShadePanelScale.applyAll(0.85f)
            assertEquals(0.85f, panel.scaleX, 0f)
        }
        notifications.visibility = View.GONE
        controls.visibility = View.VISIBLE
        ShadePanelScale.applyAll(0.85f)
        assertEquals(requests, panel.layoutRequests)
        assertEquals(0.85f, panel.scaleX, 0f)
    }

    @Test fun enlargedControlsDoNotResizeTheSharedPanelDuringPageChanges() {
        val column = FrameLayout(context).apply { layout(0, 0, 1272, 2800) }
        val controls = FrameLayout(context)
        val header = View(context)
        val notifications = View(context)
        column.addView(controls)
        column.addView(header)
        column.addView(notifications)
        controls.layout(251, 0, 1020, 2800)
        header.layout(251, 0, 1020, 407)
        ShadePanelScale.register(column)
        ShadePanelScale.bindControls(column, controls, header)
        val spec = View.MeasureSpec.makeMeasureSpec(2800, View.MeasureSpec.EXACTLY)
        repeat(8) {
            controls.visibility = if (it % 2 == 0) View.VISIBLE else View.INVISIBLE
            ShadePanelScale.applyAll(1.5f)
            assertEquals(1f, column.scaleX, 0f)
            assertEquals(1f, notifications.scaleY, 0f)
            assertEquals(1.5f, header.scaleX, 0f)
            assertEquals(1.5f, controls.scaleY, 0f)
            assertEquals(spec, ShadePanelScale.heightMeasureSpec(column, spec))
            assertEquals(1867, View.MeasureSpec.getSize(ShadePanelScale.heightMeasureSpec(controls, spec)))
            assertEquals(1.5f, ShadePanelScale.nativeScale(controls, 1f), 0f)
        }
        controls.layout(100, 0, 1172, 2800)
        assertEquals(1272f / 1072, controls.scaleX, .001f)
        ShadePanelScale.applyAll(.85f)
        assertEquals(.85f, column.scaleY, 0f)
        assertEquals(1f, controls.scaleX, .0001f)
        assertEquals(1f, header.scaleX, .0001f)
        ShadePanelScale.applyAll(1f)
        assertFalse(column.isPivotSet)
    }

    @Test fun excludedPanelsKeepNativeSizeAcrossLiveScopeChanges() {
        val column = FrameLayout(context).apply { layout(0, 0, 1272, 2800) }
        val controls = FrameLayout(context)
        val header = View(context)
        column.addView(controls)
        column.addView(header)
        controls.layout(251, 0, 1020, 2800)
        header.layout(251, 0, 1020, 407)
        ShadePanelScale.register(column)
        ShadePanelScale.bindControls(column, controls, header)
        for (size in listOf(80, 120, 50, 100)) {
            for (scope in listOf(0, Prefs.SCOPE_BIT_CC, Prefs.SCOPE_BIT_SHADE, 3)) {
                val settings = ModuleSettings.defaults().apply {
                    enabled = true
                    effectiveScope = scope
                    shadeIconScale = size
                }
                ControlCenterHook.onConfigChanged(StatusAppearance.of(settings))
                val cc = if (scope and Prefs.SCOPE_BIT_CC != 0) 1f else size / 100f
                val shade = if (scope and Prefs.SCOPE_BIT_SHADE != 0) 1f else minOf(1f, size / 100f)
                assertEquals(shade, column.scaleX, .0001f)
                assertEquals(cc, controls.scaleY * column.scaleY, .0001f)
                assertEquals(cc, header.scaleX * column.scaleX, .0001f)
            }
        }
    }

    @Test fun shadeTintSurvivesBackupAndRespectsScopeAndMasterSwitch() {
        val d = DecorSettings.Default.change(Decor.ShadeTint, 1)
            .change(Decor.ShadeColor, 0x203040).change(Decor.ShadeOpacity, 50)
            .change(Decor.ShadeTransparency, 25)
        val settings = ModuleSettings.defaults().apply { enabled = true; decor = d }
        val restored = ModuleSettings.fromBundle(settings.toBundle())
        assertEquals(d, restored.decor)
        val shade = requireNotNull(PanelBackdrop.background(d, Prefs.SCOPE_BIT_CC, false, true))
        assertEquals(.75f, shade.alpha, 0f)
        assertEquals(0x7f203040, shade.colors!!.first())
        assertEquals(null, PanelBackdrop.background(d, Prefs.SCOPE_BIT_SHADE, false, true))
        assertEquals(null, PanelBackdrop.background(d, 0, true, false))
        assertEquals(null, PanelBackdrop.background(d, 0, false, false))
        restored.enabled = false
        assertEquals(null, PanelBackdrop.background(StatusAppearance.of(restored).decor, 0, false, true))
    }

    @Test fun swipeBlendsBothGradientStopsWithoutDarkeningTransparentEndpoints() {
        val native = PanelBackdrop.Background(null, 1f)
        val fade = PanelBackdrop.Background(intArrayOf(0xff0080ff.toInt(), 0x000080ff), 1f)
        val shade = PanelBackdrop.Background(IntArray(2) { 0xffff8000.toInt() }, .4f)
        val middle = PanelBackdrop.blend(shade, fade, .5f)
        assertEquals(.7f, middle.alpha, .001f)
        assertEquals(0xff808080.toInt(), middle.colors!![0])
        assertEquals(0x80ff8000.toInt(), middle.colors[1])
        assertEquals(0x800080ff.toInt(), PanelBackdrop.blend(native, fade, .5f).colors!![0])
        assertEquals(0x80ff8000.toInt(), PanelBackdrop.blend(shade, native, .5f).colors!![1])
        assertEquals(shade, PanelBackdrop.blend(shade, fade, 0f))
        assertEquals(fade, PanelBackdrop.blend(shade, fade, 1f))
    }

    @Test fun swipeTracksBothDirectionsAndCancellationThenStopsOnDetach() {
        val blur = View(context).apply { alpha = .65f; transitionAlpha = .8f }
        val frame = View(context)
        val layer = PanelBackdrop.Layer()
        val shade = PanelBackdrop.Background(null, .5f)
        val controls = PanelBackdrop.Background(null, 1f)
        layer.show(blur, controls)
        layer.follow(blur, frame, shade, controls)
        for (f in listOf(1f, .5f, 1f, .75f, 0f, .25f, 0f, .5f, 1f, .5f)) {
            frame.alpha = f
            blur.viewTreeObserver.dispatchOnPreDraw()
            assertEquals(.4f + .4f * f, blur.transitionAlpha, .001f)
            assertEquals(.65f, blur.alpha, .001f)
        }
        layer.onViewDetachedFromWindow(blur)
        frame.alpha = 0f
        blur.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(.8f, blur.transitionAlpha, .001f)
    }

    @Test fun shadeTransparencyDoesNotOverwriteTheNativeAnimationOrLeakToControls() {
        val blur = View(context).apply { alpha = .6f; transitionAlpha = .8f }
        val layer = PanelBackdrop.Layer()
        val d = DecorSettings.Default.change(Decor.ShadeTransparency, 50)
            .change(Decor.PanelBackdrop, 1)
        val shade = requireNotNull(PanelBackdrop.background(d, 0, false, true))
        repeat(4) { layer.show(blur, shade) }
        assertEquals(.4f, blur.transitionAlpha, .001f)
        assertEquals(.6f, blur.alpha, .001f)
        layer.show(blur, requireNotNull(PanelBackdrop.background(d, 0, true, false)))
        assertEquals(.8f, blur.transitionAlpha, .001f)
        layer.show(blur, PanelBackdrop.Background(null, 0f))
        assertEquals(0f, blur.transitionAlpha, 0f)
        layer.clear()
        assertEquals(.8f, blur.transitionAlpha, .001f)
        assertEquals(.6f, blur.alpha, .001f)
    }
}
