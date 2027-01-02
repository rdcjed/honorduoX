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
import io.github.odomu.honorduo.hook.launcher.NativeBadgeArt
import io.github.odomu.honorduo.model.BADGE_CUSTOM
import io.github.odomu.honorduo.model.BadgePattern
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.manager.AnimationScale
import io.github.odomu.honorduo.ui.component.badgePatternTitles
import io.github.odomu.honorduo.ui.render.BadgeMark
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

    @Test fun badgeChoiceSurvivesSwitchingModesAndRestoringBackup() {
        assertEquals(6, badgePatternTitles.distinct().size)
        assertEquals(BadgePattern.entries.indices, badgePatternTitles.indices)
        for (id in badgePatternTitles.indices) {
            val settings = DecorSettings.Default.change(Decor.BadgeStyle, BADGE_CUSTOM).change(Decor.BadgeDesign, id)
            for (mode in 0..2) {
                val restored = DecorSettings.read(settings.change(Decor.BadgeStyle, mode).encode())
                assertEquals(mode, restored[Decor.BadgeStyle])
                assertEquals(id, restored.change(Decor.BadgeStyle, BADGE_CUSTOM)[Decor.BadgeDesign])
            }
        }
        assertEquals(0, DecorSettings.read("badgeStyle=3;badgeDesign=6")[Decor.BadgeDesign])
    }

    private class BadgeHolder(@JvmField var mBitmap: Bitmap)

    @Test fun customArtworkMatchesNativeDimensionsAndRestoresOriginalBitmap() {
        val art = NativeBadgeArt()
        val field = BadgeHolder::class.java.getDeclaredField("mBitmap").apply { isAccessible = true }
        for ((count, width) in listOf(9 to 52, 12 to 70, 100 to 92)) {
            val original = Bitmap.createBitmap(width, 52, Bitmap.Config.ARGB_8888).apply { density = 424 }
            val holder = BadgeHolder(original)
            for (design in BadgePattern.entries) {
                val image = art.withArtwork(holder, field, count, design, false) { holder.mBitmap }
                assertTrue(image !== original)
                assertTrue(holder.mBitmap === original)
                assertEquals(original.width, image.width)
                assertEquals(original.height, image.height)
                assertEquals(original.density, image.density)
                val xs = (0 until width).filter { x -> (0 until 52).any { y -> image.getPixel(x, y) ushr 24 > 15 } }
                val ys = (0 until 52).filter { y -> (0 until width).any { x -> image.getPixel(x, y) ushr 24 > 15 } }
                assertEquals(width, xs.size)
                assertEquals(52, ys.size)
                assertTrue(art.withArtwork(holder, field, count, design, false) { holder.mBitmap } === image)
                runCatching { art.withArtwork(holder, field, count, design, false) { error("interrupted") } }
                assertTrue(holder.mBitmap === original)
            }
        }
    }

    @Test fun differentPatternsShareTheNativeBoxAndScaleOnlyOnce() {
        val art = NativeBadgeArt()
        val field = BadgeHolder::class.java.getDeclaredField("mBitmap").apply { isAccessible = true }
        val holder = BadgeHolder(Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888))
        val output = Bitmap.createBitmap(128, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        try {
            for (percent in listOf(50, 70, 100, 120)) {
                val settings = DecorSettings.read("badgeStyle=3;badgeSize=$percent")
                for (design in BadgePattern.entries) {
                    Badges.configure(settings.change(Decor.BadgeDesign, design.ordinal))
                    output.eraseColor(0)
                    Badges.drawNative(canvas, 100f, 20f) {
                        art.withArtwork(holder, field, 12, design, false) {
                            canvas.drawBitmap(holder.mBitmap, 40f, 20f, null)
                        }
                    }
                    val left = 100 - 60 * percent / 100
                    val bottom = 20 + 40 * percent / 100
                    assertEquals(0, output.getPixel(left - 1, 20 + percent / 5))
                    assertTrue(output.getPixel(left, 20 + percent / 5) != 0)
                    assertTrue(output.getPixel(100 - 30 * percent / 100, bottom - 1) != 0)
                    assertEquals(0, output.getPixel(100 - 30 * percent / 100, bottom))
                }
            }
        } finally {
            Badges.configure(DecorSettings.Default)
        }
    }

    @Test fun sizeAdjustmentsRefreshExistingBadgesAndSurviveModeChanges() {
        val view = object : View(RuntimeEnvironment.getApplication()) {
            var redraws = 0
            override fun invalidate() { redraws++ }
        }
        val custom = DecorSettings.read("badgeStyle=3;badgeDesign=3")
        assertEquals(100, custom[Decor.BadgeSize])
        Badges.configure(custom)
        Badges.track(view)
        val initial = view.redraws
        try {
            for ((i, size) in listOf(50, 120, 70).withIndex()) {
                val off = custom.change(Decor.BadgeSize, size).change(Decor.BadgeStyle, Badges.SYSTEM)
                val restored = DecorSettings.read(off.encode()).change(Decor.BadgeStyle, BADGE_CUSTOM)
                assertEquals(size, restored[Decor.BadgeSize])
                repeat(2) { Badges.configure(restored) }
                assertEquals(initial + i + 1, view.redraws)
            }
            assertEquals(100, DecorSettings.read("badgeSize=121")[Decor.BadgeSize])
        } finally {
            Badges.configure(DecorSettings.Default)
        }
    }

    @Test fun explicitSizeIsSharedByAllModesIncludingNativeAndReset() {
        assertEquals(100, DecorSettings.Default[Decor.BadgeSize])
        assertEquals(100, DecorSettings.read("badgeStyle=1")[Decor.BadgeSize])
        assertEquals(100, DecorSettings.read("badgeStyle=3")[Decor.BadgeSize])
        for (size in listOf(50, 70, 100, 120)) {
            var settings = DecorSettings.Default.edit(Decor.BadgeSize, size)
            for (style in listOf(Badges.DOT, Badges.HIDDEN, BADGE_CUSTOM, Badges.SYSTEM)) {
                settings = DecorSettings.read(settings.edit(Decor.BadgeStyle, style).encode())
                assertEquals(size, settings[Decor.BadgeSize])
            }
        }
    }

    @Test fun nativeDrawingScalesAroundTheCornerAndRestoresTheCanvas() {
        val image = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.RED }
        val view = object : View(RuntimeEnvironment.getApplication()) {
            var redraws = 0
            override fun invalidate() { redraws++ }
        }
        Badges.configure(DecorSettings.Default)
        Badges.track(view)
        val initial = view.redraws
        try {
            for ((i, size) in listOf(50, 100, 120).withIndex()) {
                Badges.configure(DecorSettings.Default.change(Decor.BadgeSize, size))
                assertEquals(initial + i + 1, view.redraws)
                image.eraseColor(0)
                Badges.drawNative(canvas, 60f, 30f) {
                    canvas.drawRect(40f, 30f, 60f, 50f, paint)
                }
                assertEquals(1, canvas.saveCount)
                assertEquals(paint.color, image.getPixel(59, 30))
                assertEquals(0, image.getPixel(60, 30))
                assertEquals(paint.color, image.getPixel(60 - size / 5, 30))
                assertEquals(0, image.getPixel(59 - size / 5, 30))
                assertEquals(0, image.getPixel(59, 30 + size / 5))
            }
            runCatching { Badges.drawNative(canvas, 60f, 30f) { error("draw failed") } }
            assertEquals(1, canvas.saveCount)
        } finally {
            Badges.configure(DecorSettings.Default)
        }
    }

    @Test fun dotSizeDoesNotInterfereWithItsAnimation() {
        val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val bounds = Rect(20, 20, 120, 120)
        val canvas = Canvas(bitmap)
        val dot = DecorSettings.Default.change(Decor.BadgeStyle, Badges.DOT)
        try {
            Badges.configure(dot.change(Decor.BadgeSize, 50))
            Badges.drawDot(canvas, bounds, 1f, 2f)
            val small = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            assertEquals(0, bitmap.getPixel(109, 24))
            bitmap.eraseColor(0)
            Badges.configure(dot.change(Decor.BadgeSize, 100))
            Badges.drawDot(canvas, bounds, .5f, 2f)
            assertTrue(bitmap.sameAs(small))
            Badges.configure(dot.change(Decor.BadgeSize, 120))
            Badges.drawDot(canvas, bounds, 1f, 2f)
            assertEquals(0xfff44336.toInt(), bitmap.getPixel(109, 24))
        } finally {
            Badges.configure(DecorSettings.Default)
        }
    }

    @Test fun customBadgesRenderAllDesignsAndCapOnlyAbove99() {
        val mark = BadgeMark()
        fun render(pattern: BadgePattern, count: Int, dark: Boolean): Bitmap {
            val image = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            mark.draw(canvas, 64f, 32f, 88f, 48f, pattern, count, dark)
            assertEquals(1, canvas.saveCount)
            return image
        }
        for (dark in listOf(false, true)) {
            val empty = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
            val seen = mutableListOf<Bitmap>()
            for (pattern in BadgePattern.entries) {
                assertTrue(empty.sameAs(render(pattern, 0, dark)))
                val one = render(pattern, 1, dark)
                val two = render(pattern, 12, dark)
                val capped = render(pattern, 100, dark)
                assertTrue(!one.sameAs(empty) && !two.sameAs(one) && !two.sameAs(capped))
                assertTrue(!render(pattern, 99, dark).sameAs(capped))
                assertTrue(render(pattern, Int.MAX_VALUE, dark).sameAs(capped))
                assertTrue(seen.none { it.sameAs(capped) })
                seen.add(capped)
            }
        }
    }

    private open class FolderView : View(RuntimeEnvironment.getApplication()) {
        @JvmField var mUnreadScale = 1f
        @JvmField var mBadgeScale = 1f
        var unread = 9
        fun getUnreadNumberOfBadge() = unread
        fun getIconBounds(rect: Rect) = rect.set(25, 20, 165, 160)
    }

    private class CardFolderView : FolderView()

    @Test fun folderAggregateUsesSelectedDesignAndRightmostCellWithoutChangingCount() {
        val marks = Badges.FolderMarks(FolderView::class.java, CardFolderView::class.java)
        val folder = FolderView().apply { layout(0, 0, 190, 200) }
        val card = CardFolderView().apply { layout(0, 0, 490, 200) }
        val image = Bitmap.createBitmap(490, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val custom = DecorSettings.Default.change(Decor.BadgeStyle, BADGE_CUSTOM)
        try {
            Badges.configure(DecorSettings.Default)
            assertTrue(!marks.draw(folder, canvas))
            Badges.configure(custom)
            // The launcher must continue to its native number drawing for custom artwork.
            assertTrue(!marks.draw(folder, canvas))
            assertTrue(!marks.draw(card, canvas))
            Badges.configure(DecorSettings.Default.change(Decor.BadgeStyle, Badges.DOT))
            assertTrue(marks.draw(folder, canvas))
            assertEquals(0xfff44336.toInt(), image.getPixel(159, 25))
            image.eraseColor(0)
            assertTrue(marks.draw(card, canvas))
            assertEquals(0, image.getPixel(159, 25))
            assertEquals(0xfff44336.toInt(), image.getPixel(459, 25))
            assertEquals(9, card.unread)
            image.eraseColor(0)
            folder.unread = 0
            assertTrue(marks.draw(folder, canvas))
            assertEquals(0, image.getPixel(146, 25))
            Badges.configure(DecorSettings.Default.change(Decor.BadgeStyle, Badges.HIDDEN))
            assertTrue(marks.draw(card, canvas))
            assertEquals(0, image.getPixel(446, 25))
            Badges.configure(DecorSettings.Default.change(Decor.BadgeStyle, Badges.DOT))
            val original = Rect(25, 20, 165, 160)
            assertTrue(marks.draw(card, canvas, original))
            assertEquals(Rect(25, 20, 165, 160), original)
            assertEquals(0xfff44336.toInt(), image.getPixel(459, 25))
        } finally {
            Badges.configure(DecorSettings.Default)
        }
    }

    @Test fun changingOnlyDesignRedrawsIconsOnlyInCustomMode() {
        val view = object : View(RuntimeEnvironment.getApplication()) {
            var redraws = 0
            override fun invalidate() { redraws++ }
        }
        Badges.configure(DecorSettings.Default)
        Badges.track(view)
        val initial = view.redraws
        val custom = DecorSettings.Default.change(Decor.BadgeStyle, BADGE_CUSTOM)
        Badges.configure(DecorSettings.Default.change(Decor.BadgeDesign, 1))
        assertEquals(initial, view.redraws)
        for (id in badgePatternTitles.indices) {
            repeat(2) { Badges.configure(custom.change(Decor.BadgeDesign, id)) }
            assertEquals(initial + id + 1, view.redraws)
        }
        Badges.configure(DecorSettings.Default)
        assertEquals(initial + 7, view.redraws)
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
