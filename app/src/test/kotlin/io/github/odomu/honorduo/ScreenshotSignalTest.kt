package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.OutSignalRenderer
import io.github.odomu.honorduo.ui.view.OutSignalView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotSignalTest {
    @Test fun missingSystemArrowsNeverReserveABlankColumn() {
        // This application has no vendor SystemUI package.
        val view = OutSignalView(org.robolectric.RuntimeEnvironment.getApplication())
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            screenshotSignal = true
            stackedSignal = true
            signalMode = Prefs.SIGNAL_OUT_RING
        }
        for (style in Prefs.STACK_STYLE_STARS..Prefs.STACK_STYLE_DIAMOND) {
            settings.stackStyle = style
            val a = StatusAppearance(settings)
            for (dual in listOf(false, true)) {
                val height = if (dual) 210 else 100
                val base = OutSignalRenderer.outSignalWidth(height, a, "5G", "4G", dual)
                assertTrue(OutSignalRenderer.outSignalWidth(height, a, "5G", "4G", dual, 0) > base)
                for (row in -1..1) {
                    view.activityRow = row
                    assertEquals(-1, view.activityRow)
                    assertEquals(base, OutSignalRenderer.outSignalWidth(height, a, "5G", "4G", dual, view.activityRow))
                }
            }
        }
    }

    @Test fun themedMarksUseOriginalBarWidthWithOrWithoutDataArrows() {
        val icon = Bitmap.createBitmap(10, 14, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        for (columns in 4..5) for (dual in listOf(false, true)) {
            val settings = ModuleSettings.defaults().apply {
                enabled = true
                signalMode = Prefs.SIGNAL_OUT_RING
                stackedSignal = true
                screenshotSignal = true
                hideNetType = true
                stackStyle = Prefs.STACK_STYLE_ROWS
                signalColumns = columns
            }
            val h = if (dual) 210 else 100
            val original = OutSignalRenderer.outSignalWidth(h, StatusAppearance(settings), null, null, dual)
            for (style in Prefs.STACK_STYLE_MINT..Prefs.STACK_STYLE_DIAMOND) {
                settings.stackStyle = style
                val a = StatusAppearance(settings)
                assertEquals(original, OutSignalRenderer.outSignalWidth(h, a, null, null, dual))
                for (row in -1..0) {
                    val w = OutSignalRenderer.outSignalWidth(h, a, null, null, dual, row)
                    val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    OutSignalRenderer.drawOutSignal(Canvas(image), w, h, 4, if (dual) 4 else -1,
                        Color.BLACK, a, activityRow = row, activityDirection = 3, nativeActivityIcon = icon)
                    val start = w - original
                    fun visible(x: Int) = (0 until h).any { Color.alpha(image.getPixel(x, it)) > 10 }
                    assertTrue("left edge, style=$style", (start..start + 1).any(::visible))
                    assertTrue("right edge, style=$style", (w - 2 until w).any(::visible))
                    fun visibleRow(y: Int) = (start until w).any { Color.alpha(image.getPixel(it, y)) > 10 }
                    assertTrue("top edge, style=$style", visibleRow(0) || visibleRow(1))
                    assertTrue("bottom edge, style=$style", visibleRow(h - 1) || visibleRow(h - 2))
                    if (row == 0 && style >= Prefs.STACK_STYLE_STARS) {
                        assertTrue(start > 0 && visible(start / 2))
                        assertFalse(visible(start - 3))
                    } else if (row == 0) {
                        assertEquals(0, start)
                        // Same first-column centre and vertical clearance as the original bars.
                        assertTrue(Color.alpha(image.getPixel(20, 30)) > 0)
                        assertEquals(0, Color.alpha(image.getPixel(20, 57)))
                        assertTrue((60 until 100).any { Color.alpha(image.getPixel(20, it)) > 0 })
                    }
                }
            }
        }
    }

    @Test fun themedStackMarksFitAndReactToEachSimIndependently() {
        for (columns in 4..5) for (dual in listOf(false, true)) for (ink in listOf(Color.BLACK, Color.WHITE)) {
            val marks = mutableListOf<Bitmap>()
            for (style in Prefs.STACK_STYLE_MINT..Prefs.STACK_STYLE_DIAMOND) {
                val a = StatusAppearance.of(ModuleSettings.defaults().apply {
                    enabled = true
                    signalMode = Prefs.SIGNAL_OUT_RING
                    stackedSignal = true
                    screenshotSignal = true
                    stackStyle = style
                    signalColumns = columns
                    dataSimOnly = !dual
                    hideNetType = true
                })
                val h = if (dual) 84 else 40
                val w = OutSignalRenderer.outSignalWidth(h, a, null, null, dual)
                fun render(first: Int, second: Int): Bitmap {
                    val image = Bitmap.createBitmap(w + 8, h + 8, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(image).apply { translate(4f, 4f) }
                    assertTrue(OutSignalRenderer.drawOutSignal(canvas, w, h, first, if (dual) second else -1, ink, a))
                    for (y in 0 until image.height) for (x in 0 until image.width) {
                        if (x !in 4 until w + 4 || y !in 4 until h + 4) assertEquals(0, image.getPixel(x, y))
                    }
                    return image
                }
                val mark = render(4, 2)
                assertFalse(marks.any { it.sameAs(mark) })
                marks.add(mark)
                assertFalse(mark.sameAs(render(0, 2)))
                if (dual) {
                    val changed = render(4, 4)
                    assertFalse(mark.sameAs(changed))
                    fun top(image: Bitmap) = Bitmap.createBitmap(image, 4, 4, w, h / 2)
                    assertTrue(top(mark).sameAs(top(changed)))
                }
            }
        }
    }

    @Test fun outsideDotsShowOneBottomAlignedLabelAndRespectHideSecondary() {
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            mergeIcons = false
            screenshotSignal = false
            signalMode = Prefs.SIGNAL_OUT_RING
            stackedSignal = true
            stackStyle = Prefs.STACK_STYLE_DOTS
            showSim2 = false
            hideSim2 = false
            dataSimOnly = false
            hideNetType = false
            mobileTypeMode = Prefs.MOBILE_TYPE_OFF // author preset relies on the native badge
            showMobileActivity = false
        }
        for (columns in 4..5) {
            settings.signalColumns = columns
            val a = StatusAppearance(settings)
            assertTrue(a.outsideDots())
            val compactHeight = OutSignalRenderer.outSignalHeight(a, 13, 2.65f, true)
            assertTrue(compactHeight in 24..28)
            assertTrue(OutSignalRenderer.outSignalHeight(a, 13, 2.65f, false) < compactHeight)
            assertEquals(3, a.secondaryReading(3))
            assertEquals(-1, a.secondaryReading(-1))
            assertTrue(a.labelInReading())
            assertFalse(a.standaloneType())
            val h = 120
            val w = OutSignalRenderer.outSignalWidth(h, a, "5G", "4G", true)
            val bars = OutSignalRenderer.outSignalWidth(h, a, null, null, true)
            assertTrue(w > bars)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            assertTrue(OutSignalRenderer.drawOutSignal(Canvas(bitmap), w, h, 4, a.secondaryReading(3),
                Color.BLACK, a, "5G", "4G"))
            fun ink(left: Int, right: Int, top: Int, bottom: Int) = (top until bottom).any { y ->
                (left until right).any { x -> Color.alpha(bitmap.getPixel(x, y)) > 0 }
            }
            assertEquals(w, OutSignalRenderer.outSignalWidth(h, a, "5G", "5G-A", true))
            assertFalse(ink(0, w - bars, 0, h / 3))
            assertTrue(ink(0, w - bars, h / 2, h))
            assertTrue(ink(0, w - bars, h - 5, h))
            assertTrue(ink(w - bars, w, h - 8, h))
            settings.hideSim2 = true
            assertEquals(-1, StatusAppearance(settings).secondaryReading(3))
            settings.hideSim2 = false
            assertEquals(3, StatusAppearance(settings).secondaryReading(3))
        }
        settings.hideNetType = true
        assertFalse(StatusAppearance(settings).labelInReading())
        settings.dataSimOnly = true
        assertEquals(-1, StatusAppearance(settings).secondaryReading(4))
    }

    @Test fun outsideDotsRespectExistingModuleLabelPlacement() {
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            mergeIcons = false
            signalMode = Prefs.SIGNAL_OUT_RING
            stackedSignal = true
            stackStyle = Prefs.STACK_STYLE_DOTS
            mobileTypeMode = Prefs.MOBILE_TYPE_OUT_RING
            stackLabel = Prefs.STACK_LABEL_BESIDE
        }
        assertTrue(StatusAppearance(settings).stackTypeShown())
        settings.stackLabel = Prefs.STACK_LABEL_ALONE
        assertFalse(StatusAppearance(settings).stackTypeShown())
        assertTrue(StatusAppearance(settings).labelInReading())
        settings.stackedSignal = false
        assertFalse(StatusAppearance(settings).outsideDots())
    }

    @Test
    fun themedDataArrowsKeepBothSignalRowsAlignedWhenDataSimChanges() {
        val arrows = Bitmap.createBitmap(10, 14, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val h = 210
        for (style in Prefs.STACK_STYLE_STARS..Prefs.STACK_STYLE_DIAMOND) {
            val a = StatusAppearance(ModuleSettings.defaults().apply {
                enabled = true
                screenshotSignal = true
                stackStyle = style
            })
            val marks = OutSignalRenderer.outSignalWidth(h, a, null, null, true)
            val w = OutSignalRenderer.outSignalWidth(h, a, null, null, true, activityRow = 0)
            assertEquals(w, OutSignalRenderer.outSignalWidth(h, a, null, null, true, activityRow = 1))
            fun render(row: Int, icon: Bitmap?) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                OutSignalRenderer.drawOutSignal(Canvas(it), w, h, 4, 2, Color.BLACK, a,
                    activityRow = row, activityDirection = 3, nativeActivityIcon = icon)
            }
            assertTrue(render(-1, null).sameAs(render(0, null)))
            val first = render(0, arrows)
            val second = render(1, arrows)
            assertFalse(first.sameAs(second))
            fun signals(image: Bitmap) = Bitmap.createBitmap(image, w - marks, 0, marks, h)
            assertTrue(signals(first).sameAs(signals(second)))
        }
    }

    @Test
    fun systemDataIconIsDrawnOnlyOnSelectedRow() {
        val a = StatusAppearance(ModuleSettings.defaults().apply { screenshotSignal = true })
        val h = 420
        val w = OutSignalRenderer.outSignalWidth(h, a, null, null, true)
        val arrows = Bitmap.createBitmap(10, 14, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        fun render(row: Int, icon: Bitmap? = arrows): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            OutSignalRenderer.drawOutSignal(Canvas(it), w, h, 4, 4, Color.BLACK, a,
                activityRow = row, activityDirection = 3, nativeActivityIcon = icon)
        }
        val none = render(-1)
        assertTrue(none.sameAs(render(0, null)))
        val first = render(0)
        val second = render(1)
        fun differences(a: Bitmap, b: Bitmap, start: Int, end: Int): Int {
            var count = 0
            for (y in start until end) for (x in 0 until w) {
                if (a.getPixel(x, y) != b.getPixel(x, y)) count++
            }
            return count
        }
        assertTrue(differences(none, first, 0, h / 2) > 0)
        assertEquals(0, differences(none, first, h / 2, h))
        assertEquals(0, differences(none, second, 0, h / 2))
        assertTrue(differences(none, second, h / 2, h) > 0)
    }
    @Test
    fun settingSurvivesCopyBundleAndIncrementalUpdate() {
        val original = ModuleSettings.defaults().apply { screenshotSignal = true }
        assertTrue(original.copy().screenshotSignal)
        assertTrue(ModuleSettings.fromBundle(original.toBundle()).screenshotSignal)
        val updated = ModuleSettings.defaults()
        assertTrue(updated.applyKeyFrom(original, Prefs.KEY_SCREENSHOT_SIGNAL))
        assertTrue(updated.screenshotSignal)
        assertNotEquals(original, ModuleSettings.defaults())
    }

    @Test
    fun worksWithoutMergedIconsAndReleasesSignalWhenDisabled() {
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            mergeIcons = false
            screenshotSignal = true
        }
        val on = StatusAppearance(settings)
        assertTrue(on.stackedOut())
        assertTrue(on.signalOutOfRing)
        assertTrue(on.labelInReading())
        settings.screenshotSignal = false
        val oldRules = StatusAppearance(settings)
        assertFalse(oldRules.screenshotSignal)
        assertEquals(settings.signalMode == Prefs.SIGNAL_OUT_RING, oldRules.signalOutOfRing)
    }

    @Test
    fun drawsBothCardsWithinMeasuredBounds() {
        val settings = ModuleSettings.defaults().apply { enabled = true; screenshotSignal = true }
        val a = StatusAppearance(settings)
        val h = OutSignalRenderer.outSignalHeight(a, 16, 3f, true)
        val w = OutSignalRenderer.outSignalWidth(h, a, "5G", "4G", true)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        assertTrue(OutSignalRenderer.drawOutSignal(Canvas(bitmap), w, h, 4, 2, Color.BLACK, a, "5G", "4G"))
        fun hasInk(from: Int, end: Int): Boolean = (from until end).any { y ->
            (0 until w).any { x -> Color.alpha(bitmap.getPixel(x, y)) > 0 }
        }
        assertTrue(hasInk(0, h / 2))
        assertTrue(hasInk(h / 2, h))
    }

    @Test
    fun screenshotSizeRespondsToExistingSlider() {
        val a = StatusAppearance(ModuleSettings.defaults().apply { screenshotSignal = true })
        val smaller = OutSignalRenderer.outSignalHeight(a, 12, 3f, true)
        val larger = OutSignalRenderer.outSignalHeight(a, 16, 3f, true)
        assertTrue(smaller > 0)
        assertTrue(larger > smaller)
        assertEquals(42, larger)
    }

    @Test
    fun screenshotWidthRespondsToFourOrFiveBars() {
        val settings = ModuleSettings.defaults().apply { screenshotSignal = true; signalColumns = 4 }
        val four = OutSignalRenderer.outSignalWidth(42, StatusAppearance(settings), "5G", "5G", true)
        settings.signalColumns = 5
        val five = OutSignalRenderer.outSignalWidth(42, StatusAppearance(settings), "5G", "5G", true)
        assertTrue(five > four)
    }

    @Test
    fun screenshotWidthRespondsToExistingBarControls() {
        val settings = ModuleSettings.defaults().apply { screenshotSignal = true }
        val original = OutSignalRenderer.outSignalWidth(42, StatusAppearance(settings), "5G", "5G", true)
        settings.outBarWidth = 140
        settings.outBarPitch = 140
        val wider = OutSignalRenderer.outSignalWidth(42, StatusAppearance(settings), "5G", "5G", true)
        assertTrue(wider > original)
    }

    @Test
    fun networkLabelsAlignWithTheirSignalRows() {
        val settings = ModuleSettings.defaults().apply { screenshotSignal = true; signalColumns = 4 }
        val appearance = StatusAppearance(settings)
        val h = 420
        val w = OutSignalRenderer.outSignalWidth(h, appearance, "5G", "5G", true)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        OutSignalRenderer.drawOutSignal(Canvas(bitmap), w, h, 4, 4, Color.BLACK, appearance, "5G", "5G")
        fun bottom(x0: Int, x1: Int, y0: Int, y1: Int): Int {
            for (y in y1 - 1 downTo y0) {
                if ((x0 until x1).any { x -> Color.alpha(bitmap.getPixel(x, y)) > 128 }) return y
            }
            return -1
        }
        for ((top, end) in listOf(0 to h / 2, h / 2 to h)) {
            val labelBottom = bottom(0, w * 2 / 5, top, end)
            val barsBottom = bottom(w * 3 / 5, w, top, end)
            assertTrue(labelBottom >= 0 && barsBottom >= 0)
            assertTrue("label and bars should share a baseline", kotlin.math.abs(labelBottom - barsBottom) <= 4)
        }
    }

    @Test
    fun firstSignalStepIsRoundAfterHorizontalStretch() {
        val settings = ModuleSettings.defaults().apply { screenshotSignal = true; signalColumns = 4 }
        val appearance = StatusAppearance(settings)
        val h = 420
        val w = OutSignalRenderer.outSignalWidth(h, appearance, null, null, true)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        OutSignalRenderer.drawOutSignal(Canvas(bitmap), w, h, 4, 4, Color.BLACK, appearance)
        var left = w
        var right = -1
        var top = h
        var bottom = -1
        for (y in 0 until h / 2) for (x in 0 until w / 5) {
            if (Color.alpha(bitmap.getPixel(x, y)) > 128) {
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
            }
        }
        assertTrue(right > left && bottom > top)
        assertTrue("first bar should be round", kotlin.math.abs((right - left) - (bottom - top)) <= 3)
    }
}
