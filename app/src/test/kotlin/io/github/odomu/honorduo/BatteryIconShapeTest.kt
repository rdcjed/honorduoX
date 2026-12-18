package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import io.github.odomu.honorduo.hook.statusbar.BatteryIconSize
import io.github.odomu.honorduo.hook.statusbar.BatteryPercentVisibility
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.BatteryIconShape
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatteryIconShapeTest {
    @Test fun customSilhouettesAreDistinctInBothOrientations() {
        val preview = BatteryIconShape.Preview()
        for (vertical in listOf(false, true)) {
            val rendered = mutableSetOf<List<Int>>()
            for (style in 0 until BatteryIconShape.SYSTEM_DEFAULT) {
                val bitmap = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.translate(8f, 8f)
                preview.draw(canvas, 64f, 64f, vertical, style, Color.BLACK)
                val pixels = IntArray(80 * 80)
                bitmap.getPixels(pixels, 0, 80, 0, 0, 80, 80)
                assertTrue(pixels.count { it != 0 } > 200)
                for (i in pixels.indices) if (pixels[i] != 0)
                    assertTrue(i % 80 in 8..71 && i / 80 in 8..71)
                assertTrue("Duplicate silhouette: vertical=$vertical, style=$style", rendered.add(pixels.toList()))
            }
        }
    }

    @Test fun customBatteryFitsTheNativeInkWithoutDoubleScaling() {
        fun fit(scale: Float, width: Int = 89, height: Int = 51, ceiling: Int = 100) =
            BatteryIconSize.fitHeight(51f * scale, 30f, 17f, 3f, scale, width, height, ceiling)
        assertEquals(40.8f, fit(1f), 0.1f)
        assertEquals(fit(1f) * 0.5f, fit(0.5f), 0.1f)
        assertEquals(44f, fit(1.4f, ceiling = 55), 0.1f)
        assertEquals(fit(1f), fit(1f, width = 0, height = 0), 0.1f)
        assertTrue(fit(1f, width = 60) < fit(1f))
    }

    @Test fun honorBatteryNumberSettingTakesPrecedenceOverAospAndHiddenNativeViews() {
        assertEquals(true, BatteryPercentVisibility.resolve(honor = 1, inside = 1, aosp = 0))
        assertEquals(true, BatteryPercentVisibility.resolve(honor = 1, inside = 0, aosp = 0))
        assertEquals(false, BatteryPercentVisibility.resolve(honor = 0, inside = 1, aosp = 1))
        assertEquals(true, BatteryPercentVisibility.resolve(honor = -1, inside = -1, aosp = 1))
        assertNull(BatteryPercentVisibility.resolve(honor = -1, inside = -1, aosp = -1))
    }

    @Test fun newThemesUseTheirOwnDefaultColorButKeepCurrentWarningAndSystemColors() {
        val normal = Color.DKGRAY
        val themes = (BatteryIconShape.NEON..BatteryIconShape.DOUBLE_FRAME).map {
            assertEquals(normal, BatteryIconShape.fillColor(it, normal, true, false))
            assertEquals(Color.RED, BatteryIconShape.fillColor(it, Color.RED, false, true))
            BatteryIconShape.fillColor(it, normal, false, false)
        }
        assertEquals(8, themes.toSet().size)
        assertFalse(normal in themes)
    }

    @Test fun styleIsOptInAndStandaloneOnly() {
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            mergeIcons = false
            showBatteryIndicator = true
            batteryIconVertical = false
        }
        assertEquals(0, settings.decor[Decor.BatteryShape])
        assertFalse(StatusAppearance.of(settings).drawsCustomBattery())
        settings.batteryIconVertical = true
        assertTrue(StatusAppearance.of(settings).drawsCustomBattery())
        settings.decor = settings.decor.change(Decor.BatteryShape, BatteryIconShape.SYSTEM_DEFAULT)
        assertTrue(settings.batteryIconVertical)
        assertFalse(StatusAppearance.of(settings).drawsCustomBattery())
        settings.batteryIconVertical = false
        settings.decor = settings.decor.change(Decor.BatteryShape, 4)
        assertEquals(settings.decor, DecorSettings.read(settings.decor.encode()))
        assertTrue(StatusAppearance.of(settings).drawsCustomBattery())
        settings.mergeIcons = true
        assertFalse(StatusAppearance.of(settings).drawsCustomBattery())
        settings.mergeIcons = false
        settings.showBatteryIndicator = false
        assertFalse(StatusAppearance.of(settings).drawsCustomBattery())
    }
}
