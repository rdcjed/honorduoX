package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.TextView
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

    @Test fun onlySingleCellShortcutsUseCustomInk() {
        assertTrue(PanelTiles.shortcut(1, 1))
        assertTrue(!PanelTiles.shortcut(2, 1))
        assertTrue(!PanelTiles.shortcut(1, 2))
        assertTrue(!PanelTiles.shortcut(0, 0))
    }

    @Test fun shortcutRestoresNativeLayerTextStateAndArrow() {
        val app = RuntimeEnvironment.getApplication()
        val icon = View(app)
        val text = TextView(app)
        val arrow = ImageView(app)
        arrow.imageAlpha = 173
        val native = text.textColors
        repeat(2) {
            PanelTiles.tintIcon(icon, 0xffff0000.toInt())
            PanelTiles.hideLabel(text, true)
            PanelTiles.hideArrow(arrow, true)
        }
        assertEquals(View.LAYER_TYPE_HARDWARE, icon.layerType)
        assertEquals(0, text.currentTextColor)
        assertEquals(0, arrow.imageAlpha)
        PanelTiles.tintIcon(icon, 0)
        PanelTiles.hideLabel(text, false)
        PanelTiles.hideArrow(arrow, false)
        assertEquals(View.LAYER_TYPE_NONE, icon.layerType)
        assertTrue(native === text.textColors)
        assertEquals(173, arrow.imageAlpha)
        icon.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        PanelTiles.tintIcon(icon, 0xffff0000.toInt())
        PanelTiles.tintIcon(icon, 0)
        assertEquals(View.LAYER_TYPE_SOFTWARE, icon.layerType)
    }

    private object LauncherPolicy {
        @JvmStatic fun getCheckStatus(item: Any): Boolean = item == "unread"
    }

    @Test fun launcherPolicyCanTakeObjectInsteadOfShortcut() {
        val method = checkNotNull(Badges.badgePolicy(LauncherPolicy::class.java, String::class.java))
        assertEquals(true, method.invoke(null, "unread"))
        assertEquals(false, method.invoke(null, "disabled"))
    }

    @Test fun switchingFromNativeBadgesRedrawsAlreadyAttachedIcons() {
        val view = object : View(RuntimeEnvironment.getApplication()) {
            var redraws = 0
            override fun invalidate() { redraws++ }
        }
        Badges.configure(DecorSettings.Default)
        Badges.track(view)
        val initial = view.redraws
        for (mode in listOf(Badges.DOT, Badges.HIDDEN, Badges.SYSTEM, Badges.SYSTEM)) {
            Badges.configure(DecorSettings.Default.change(Decor.BadgeStyle, mode))
        }
        assertEquals(initial + 3, view.redraws)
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
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        assertEquals(null, AnimationScale.current(RuntimeEnvironment.getApplication()))
        for (percent in listOf(80, 50, 75, 100, 125, 150)) {
            AnimationScale.apply(RuntimeEnvironment.getApplication(), percent)
            assertEquals(percent, AnimationScale.current(RuntimeEnvironment.getApplication()))
        }
    }
}
