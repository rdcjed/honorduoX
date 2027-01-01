package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.provider.Settings
import io.github.odomu.honorduo.hook.core.PanelTiles
import io.github.odomu.honorduo.hook.launcher.Badges
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.manager.AnimationScale
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TileBadgeAnimationTest {
    @Test fun tileMonoColorPrefersPresetThenOpaqueLabelColor() {
        assertEquals(StatusIconPalette.presetColor(Prefs.ICON_COLOR_RED),
            PanelTiles.monoColor(Prefs.ICON_COLOR_RED, 0))
        assertEquals(0xffffffff.toInt(),
            PanelTiles.monoColor(Prefs.ICON_COLOR_SYSTEM, 0x80ffffff.toInt()))
        assertEquals(0, PanelTiles.monoColor(Prefs.ICON_COLOR_SYSTEM, 0))
    }

    @Test fun tileAndBadgeOptionsSurviveEncodingAndDefaults() {
        for (key in listOf(Decor.TileMonochrome, Decor.TileMonoColor, Decor.TileHideLabel, Decor.BadgeStyle)) {
            val changed = DecorSettings.Default.change(key, key.range.last)
            assertEquals(key.range.last, DecorSettings.read(changed.encode())[key])
        }
        assertEquals(0, DecorSettings.Default[Decor.BadgeStyle])
        assertEquals(100, DecorSettings.Default[Decor.AnimScale])
        assertEquals(75, DecorSettings.read("animScale=75")[Decor.AnimScale])
        assertEquals(100, DecorSettings.read("animScale=10")[Decor.AnimScale])
    }

    @Test fun badgeDotScalesWithIconSizeAndStaysHiddenAtZero() {
        assertTrue(Badges.dotRadius(48, 3f) >= 13.5f)
        assertTrue(Badges.dotRadius(144, 3f) > Badges.dotRadius(48, 3f))
        val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bounds = Rect(20, 20, 120, 120)
        Badges.drawDot(canvas, bounds, 0f, 3f)
        assertEquals(0, bitmap.getPixel(114, 24))
        Badges.drawDot(canvas, bounds, 1f, 3f)
        assertEquals(0xFFF44336.toInt(), bitmap.getPixel(114, 24))
    }

    @Test fun animationScaleLabelsCommandAndReadingAgree() {
        assertEquals(listOf("0.5x", "0.75x", "1.0x", "1.25x", "1.5x"),
            AnimationScale.presets.map(AnimationScale::label))
        assertEquals(0.5f, AnimationScale.value(10), 0f)
        assertEquals(1.5f, AnimationScale.value(200), 0f)
        val command = AnimationScale.command(75)
        assertTrue(command.contains("settings put global window_animation_scale 0.75"))
        assertTrue(command.contains("transition_animation_scale 0.75"))
        assertTrue(command.contains("animator_duration_scale 0.75"))
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        for (key in listOf(Settings.Global.WINDOW_ANIMATION_SCALE,
            Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.ANIMATOR_DURATION_SCALE)) {
            Settings.Global.putFloat(resolver, key, 0.75f)
        }
        assertEquals(75, AnimationScale.current(RuntimeEnvironment.getApplication()))
    }
}
