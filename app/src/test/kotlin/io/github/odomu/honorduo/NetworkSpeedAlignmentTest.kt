package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import io.github.odomu.honorduo.hook.statusbar.SpeedAnchor
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.render.IconRenderer
import io.github.odomu.honorduo.ui.view.BarClockView
import io.github.odomu.honorduo.ui.view.StandaloneBatteryView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkSpeedAlignmentTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun exact(px: Int) = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY)
    private fun Bitmap.hasInk(x: Int) = (0 until height).any { Color.alpha(getPixel(x, it)) > 30 }

    @Test fun leftTracksTheOutermostVisibleRowIncludingLunarBeforeTime() {
        val clock = BarClockView(context)
        clock.setPadding(12, 0, 8, 0)
        for (style in listOf(Prefs.CLOCK_STYLE_BALANCED, Prefs.CLOCK_STYLE_CLASSIC)) {
            for (offset in listOf(-35f, 0f, 35f)) {
                clock.apply(
                    "08:50:15", "2026/12/14", "星期一", "冬月初六 ⚡", "阴", "1°C",
                    Prefs.WEATHER_STYLE_TEXT, style, 400, Color.BLACK, 0, 0, 0, 0,
                    40f, 110, offset, -offset, 3f, 2f, 520,
                )
                clock.measure(exact(520), exact(110))
                clock.layout(0, 0, 520, 110)
                val bitmap = Bitmap.createBitmap(520, 110, Bitmap.Config.ARGB_8888)
                clock.draw(Canvas(bitmap))
                val firstPixel = (0 until bitmap.width).first { bitmap.hasInk(it) }
                assertEquals("style=$style offset=$offset", firstPixel.toFloat(), clock.blockInkLeft, 1.5f)
            }
        }
    }

    @Test fun nativeClockUsesTheWiderLineAndRespectsParentScale() {
        val host = FrameLayout(context)
        val group = FrameLayout(context)
        val clock = TextView(context).apply {
            gravity = Gravity.CENTER
            text = "12:00\n2026/12/14  Monday"
            setTextColor(Color.BLACK)
            textSize = 20f
        }
        host.addView(group)
        group.addView(clock)
        host.layout(12, 0, 1212, 140)
        group.layout(70, 36, 570, 136)
        group.pivotX = 0f
        group.scaleX = 0.8f
        clock.measure(exact(400), exact(100))
        clock.layout(20, 0, 420, 100)
        val bitmap = Bitmap.createBitmap(400, 100, Bitmap.Config.ARGB_8888)
        clock.draw(Canvas(bitmap))
        val firstPixel = (0 until bitmap.width).first { bitmap.hasInk(it) }
        assertEquals(70f + (20f + firstPixel) * 0.8f,
            SpeedAnchor().edgeX(host, clock, Prefs.NETWORK_SPEED_LEFT_TOP), 1.5f)
    }

    @Test fun rightTracksBatteryAfterScaleAndExcludesEndPadding() {
        val anchor = SpeedAnchor()
        for (width in listOf(1200, 1272, 2640)) {
            val host = FrameLayout(context)
            host.layout(0, 0, width, 140)
            val battery = View(context)
            host.addView(battery)
            battery.layout(width - 160, 40, width - 60, 100)
            battery.setPadding(0, 0, 8, 0)
            battery.pivotX = 0f
            battery.scaleX = 0.75f
            assertEquals(width - 160f + 92f * 0.75f,
                anchor.edgeX(host, battery, Prefs.NETWORK_SPEED_RIGHT_TOP), 0.01f)
            val vertical = StandaloneBatteryView(context).apply { level = 75 }
            host.addView(vertical)
            vertical.layout(width - 120, 40, width - 60, 140)
            val bitmap = Bitmap.createBitmap(60, 100, Bitmap.Config.ARGB_8888)
            vertical.draw(Canvas(bitmap))
            val lastPixel = (0 until bitmap.width).last { bitmap.hasInk(it) }
            assertEquals(width - 120f + lastPixel + 1,
                anchor.edgeX(host, vertical, Prefs.NETWORK_SPEED_RIGHT_TOP), 1f)
        }
    }

    @Test fun mergedBatteryUsesOutlineInsteadOfReservedWidth() {
        for (style in listOf(Prefs.STYLE_RING, Prefs.STYLE_CAPSULE)) {
            val config = ModuleSettings().apply {
                enabled = true
                mergeIcons = true
                trioStyle = style
                ringZones[Prefs.ZONE_RIGHT] = intArrayOf()
            }
            val bitmap = Bitmap.createBitmap(320, 100, Bitmap.Config.ARGB_8888)
            val edge = IconRenderer.drawInto(
                Canvas(bitmap), 320, 100, 100, false, false, false, false,
                -1, 4, null, null, Color.BLACK, config, false, fitOverride = 0.75f,
            )
            val lastPixel = (0 until bitmap.width).last { bitmap.hasInk(it) }
            assertEquals("style=$style", lastPixel + 1f, edge, 1.5f)
        }
    }
}
