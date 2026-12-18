package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import io.github.odomu.honorduo.hook.core.StatusWifiDrawable
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.component.wifiPickerRows
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import io.github.odomu.honorduo.ui.render.WifiIconRenderer
import io.github.odomu.honorduo.ui.render.WifiOpticalBox
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WifiIconStyleTest {
    private fun render(
        style: Int, fourBands: Boolean, level: Int, themed: Boolean = false,
        stroke: Int = Prefs.DEF_ARC_STROKE,
    ): List<Int> {
        val bitmap = Bitmap.createBitmap(64, 56, Bitmap.Config.ARGB_8888)
        WifiIconRenderer.draw(Canvas(bitmap), RectF(8f, 10f, 56f, 46f), style,
            fourBands, level, Color.BLACK, 65, stroke, Paint(Paint.ANTI_ALIAS_FLAG), themed)
        val px = IntArray(64 * 56)
        bitmap.getPixels(px, 0, 64, 0, 0, 64, 56)
        assertTrue("empty style $style", px.count { it != 0 } > 15)
        for (i in px.indices) if (px[i] != 0) {
            assertTrue("style $style paints outside the box", i % 64 in 8..55 && i / 64 in 10..45)
        }
        return px.toList()
    }

    @Test fun newShapesAreDistinctAndShowSignalStrength() {
        for (four in listOf(false, true)) {
            val styles = listOf(0, 2, Prefs.WIFI_STYLE_CHEVRON, Prefs.WIFI_STYLE_BARS,
                Prefs.WIFI_STYLE_SPLIT, Prefs.WIFI_STYLE_DOTS)
            val connected = styles.map { render(it, four, 4) }
            assertEquals(connected.size, connected.toSet().size)
            for (style in styles.drop(2)) assertNotEquals(render(style, four, 1), render(style, four, 4))
        }
    }

    @Test fun personalizedFitAndColorsWorkAtBothSignalExtremes() {
        val ids = (Prefs.WIFI_STYLE_THEME_FIRST..14).toList()
        val full = ids.map { render(it, false, 4, true) }
        assertEquals(7, full.toSet().size)
        for (id in ids) assertNotEquals(render(id, false, 1, true), render(id, false, 4, true))
        assertNotEquals(render(8, false, 4, false), render(8, false, 4, true))
        assertEquals(render(5, false, 4, true), render(9, false, 4, true))
    }

    @Test fun systemDefaultWithAutomaticColorStillUsesTheNativeResource() {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
        val drawable = StatusWifiDrawable(ColorDrawable(Color.RED), 4, ColorDrawable(Color.GREEN))
        drawable.setBounds(0, 0, 32, 24)
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            wifiIconStyle = Prefs.WIFI_STYLE_SYSTEM
            wifiStyleSwitch = true
            wifiIconColor = Prefs.ICON_COLOR_SYSTEM
        }
        drawable.drawWith(Canvas(bitmap), StatusAppearance.of(settings))
        assertEquals(Color.GREEN, bitmap.getPixel(16, 12))
        assertTrue(DecorSettings.Default.on(Decor.WifiThemeColors))
    }

    @Test fun pickerHasOneThreeRowGridWithStableIds() {
        assertEquals(listOf(listOf(16, 3, 8, 10), listOf(11, 12, 13, 7), listOf(0, 2, 4, 6)),
            wifiPickerRows)
        assertEquals(12, wifiPickerRows.flatten().toSet().size)
        for ((retired, replacement) in mapOf(1 to 0, 5 to 8, 9 to 8, 14 to 7, 15 to 16)) {
            val settings = ModuleSettings.defaults().apply { wifiIconStyle = retired }
            assertEquals(replacement, StatusAppearance.of(settings).wifiIconStyle)
            assertEquals(retired, settings.wifiIconStyle)
        }
    }

    @Test fun explicitColorOverridesAllWifiShapesIncludingTheNativeIcon() {
        for (style in wifiPickerRows.flatten()) {
            val bitmap = Bitmap.createBitmap(64, 56, Bitmap.Config.ARGB_8888)
            val drawable = StatusWifiDrawable(ColorDrawable(Color.RED), 4, ColorDrawable(Color.GREEN))
            drawable.setBounds(0, 0, bitmap.width, bitmap.height)
            val settings = ModuleSettings.defaults().apply {
                enabled = true
                wifiIconStyle = style
                wifiIconColor = Prefs.ICON_COLOR_SKY_BLUE
            }
            val appearance = StatusAppearance.of(settings)
            val expected = StatusIconPalette.color(settings.wifiIconColor, appearance, Color.WHITE)!!
            drawable.drawWith(Canvas(bitmap), appearance)
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val opaque = pixels.filter { Color.alpha(it) == 255 }
            assertTrue("missing opaque ink for style $style", opaque.isNotEmpty())
            // Alpha compositing overlapping, antialiased strokes can round a channel by one.
            val wrong = opaque.firstOrNull {
                kotlin.math.abs(Color.red(it) - Color.red(expected)) > 2 ||
                    kotlin.math.abs(Color.green(it) - Color.green(expected)) > 2 ||
                    kotlin.math.abs(Color.blue(it) - Color.blue(expected)) > 2
            }
            assertNull("wrong color for style $style (actual=$wrong, expected=$expected)", wrong)
        }
    }

    @Test fun customWifiFitsTheVisibleOriginalNotItsTransparentSlot() {
        val original = InsetDrawable(ColorDrawable(Color.BLACK), 15, 8, 15, 16)
        val drawable = StatusWifiDrawable(original, 4)
        drawable.setBounds(4, 5, 68, 61)
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            wifiIconStyle = 8
        }
        val bmp = Bitmap.createBitmap(72, 66, Bitmap.Config.ARGB_8888)
        drawable.drawWith(Canvas(bmp), StatusAppearance.of(settings))
        val pixels = (0 until bmp.height).flatMap { y ->
            (0 until bmp.width).filter { x -> Color.alpha(bmp.getPixel(x, y)) > 32 }.map { x -> x to y }
        }
        assertTrue(pixels.size > 20)
        assertTrue(pixels.all { (x, y) -> x in 19..52 && y in 13..44 })
    }

    @Test fun themedWifiThicknessChangesInBothColorModesWithoutLeavingItsSlot() {
        for (style in listOf(8, 10, 11, 12, 13)) for (themed in listOf(true, false)) {
            val thin = render(style, false, 4, themed, Prefs.MIN_ARC_STROKE)
            val normal = render(style, false, 4, themed, Prefs.DEF_ARC_STROKE)
            val thick = render(style, false, 4, themed, Prefs.MAX_ARC_STROKE)
            val minInk = thin.sumOf { Color.alpha(it) }
            val normalInk = normal.sumOf { Color.alpha(it) }
            val maxInk = thick.sumOf { Color.alpha(it) }
            assertTrue("stroke not responsive for style $style, theme colors $themed",
                minInk < normalInk && normalInk < maxInk)
        }
    }

    @Test fun sizeSliderScalesOriginalNativeAndCustomWifi() {
        for (style in listOf(Prefs.WIFI_STYLE_ORIGINAL, Prefs.WIFI_STYLE_SYSTEM, 8, Prefs.WIFI_STYLE_DOTS)) {
            val original = InsetDrawable(ColorDrawable(Color.BLACK), 14, 9, 14, 9)
            val drawable = StatusWifiDrawable(original, 4, InsetDrawable(ColorDrawable(Color.BLACK), 14, 9, 14, 9))
            drawable.setBounds(0, 0, 64, 56)
            val settings = ModuleSettings.defaults().apply {
                enabled = true
                wifiIconStyle = style
            }
            fun inkWidth(size: Int): Int {
                settings.wifiScale = size
                val bmp = Bitmap.createBitmap(64, 56, Bitmap.Config.ARGB_8888)
                drawable.drawWith(Canvas(bmp), StatusAppearance.of(settings))
                val columns = (0 until bmp.width).filter { x ->
                    (0 until bmp.height).any { y -> Color.alpha(bmp.getPixel(x, y)) > 48 }
                }
                return columns.last() - columns.first() + 1
            }
            assertTrue("icon did not shrink for $style", inkWidth(60) < inkWidth(100))
            assertTrue("icon did not enlarge for $style", inkWidth(125) > inkWidth(100))
        }
    }

    @Test fun themeScaleConservesTheNativeSlotAndCenter() {
        val native = RectF(0f, 0f, 73f, 60f)
        val box = RectF(native)
        WifiOpticalBox.fit(box, 1f)
        assertEquals(36.5f, box.centerX(), 0.01f)
        assertEquals(30f, box.centerY(), 0.01f)
        assertEquals(42f, box.height(), 0.01f)
        val large = RectF(native)
        WifiOpticalBox.fit(large, 1.6f)
        assertTrue(native.contains(large))
        val small = RectF(native)
        WifiOpticalBox.fit(small, 0.7f)
        assertEquals(box.width() * 0.7f, small.width(), 0.01f)
    }

    @Test fun newIdsRoundTripWithoutChangingTheOriginalStyleId() {
        assertEquals(3, Prefs.WIFI_STYLE_ORIGINAL)
        for (style in 0..Prefs.WIFI_STYLE_MAX) {
            val settings = ModuleSettings.defaults().apply { wifiIconStyle = style }
            val result = ModuleSettings.fromBundle(settings.toBundle(), ModuleSettings.defaults())
            assertEquals(style, result.wifiIconStyle)
        }
    }
}
