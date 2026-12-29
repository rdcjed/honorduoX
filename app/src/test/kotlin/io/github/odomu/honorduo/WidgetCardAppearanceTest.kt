package io.github.odomu.honorduo

import android.app.Application
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import io.github.odomu.honorduo.hook.launcher.WidgetCardBacking
import io.github.odomu.honorduo.hook.launcher.BoardCardHook
import io.github.odomu.honorduo.hook.launcher.WidgetCardSurfaces
import io.github.odomu.honorduo.hook.launcher.WidgetFaceRadius
import io.github.odomu.honorduo.hook.launcher.WidgetStackRadius
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.WidgetCardAppearance
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class WidgetCardAppearanceTest {
    @Test fun boardPaletteSnapshotAndBackupNeverChangeDesktopColors() {
        val original = DecorSettings.read("widgetTransparencyEnabled=1;widgetTransparency=59;widgetStart=21414;widgetBackground=1")
        val updated = original.change(Decor.BoardBackground, 4)
            .cardColor(Decor.BoardStart, 0x234567, 80)
            .cardColor(Decor.BoardEnd, 0x654321, null)
        val expected = WidgetCardAppearance(null, 80, 4, 0x234567, 0x654321)
        assertEquals(expected, BoardCardHook.appearance(true, DecorSettings.read(updated.boardSnapshot())))
        assertEquals(expected, BoardCardHook.appearance(true, DecorSettings.read(updated.encode())))
        assertEquals(WidgetCardAppearance.of(original), WidgetCardAppearance.of(updated))
        assertFalse(BoardCardHook.appearance(false, updated).active)
        assertEquals("", original.boardSnapshot())
        val reset = updated.change(Decor.BoardTransparencyEnabled, 0).change(Decor.BoardBackground, 0)
        assertFalse(BoardCardHook.appearance(true, reset).active)
    }

    private class BoardEngine {
        var updates = 0
        fun updateTransparentEffect(view: View) { if (view is BoardItem) updates++ }
    }
    private open class BoardBase : FrameLayout(RuntimeEnvironment.getApplication()) {
        val transparentEngine = BoardEngine()
        fun getCardRoundRadius() = 31f
    }
    private class BoardItem : BoardBase()
    private class BoardWidget : BoardBase() {
        val innerHostView = FrameLayout(context)
        init { addView(innerHostView) }
    }

    @Test fun boardWidgetFollowInnerBackgroundAndRestoreRecycledContent() {
        val view = BoardWidget()
        val holder = ColorDrawable(0xff334455.toInt())
        view.background = holder
        val host = view.innerHostView
        val original = GradientDrawable().apply { cornerRadius = 28f }
        val content = FrameLayout(view.context).apply { background = original }
        host.addView(content)
        host.layout(0, 0, 600, 320)
        content.layout(0, 0, 600, 320)
        val next = WidgetCardAppearance(0, 40, 2)
        val state = BoardCardHook.State(false)
        state.apply(view, next, true)
        assertEquals(0, view.background.alpha)
        assertEquals(153, content.background.alpha)
        assertEquals(0f, (content.background as GradientDrawable).cornerRadius, 0f)
        assertEquals(1f, content.alpha, 0f)
        host.removeView(content)
        val fresh = View(host.context)
        host.addView(fresh)
        state.apply(view, next, true)
        assertSame(original, content.background)
        assertEquals(153, host.background.alpha)
        assertNull(fresh.background)
        state.apply(view, WidgetCardAppearance(), true)
        assertNull(host.background)
        assertSame(holder, view.background)
        assertEquals(255, holder.alpha)
    }

    @Test fun attachedBoardCardRepaintsInheritedMaterialAndRestoresOnDisable() {
        val view = BoardItem()
        val content = View(view.context).apply { alpha = .85f }
        view.addView(content)
        val original = ColorDrawable(0xff202020.toInt())
        view.background = original
        val state = BoardCardHook.State(false)
        state.apply(view, WidgetCardAppearance(radiusDp = 0), true)
        assertEquals(1, view.transparentEngine.updates)
        val custom = WidgetCardAppearance(backgroundMode = 3, transparency = 60)
        state.apply(view, custom, true)
        val fill = view.background as GradientDrawable
        assertEquals(31f, fill.cornerRadius, 0f)
        assertEquals(102, fill.alpha)
        assertEquals(GradientDrawable.Orientation.TOP_BOTTOM, fill.orientation)
        repeat(100) { state.apply(view, custom.copy(radiusDp = 0, transparency = it + 1), true) }
        assertSame(fill, view.background)
        assertEquals(0f, fill.cornerRadius, 0f)
        assertEquals(0, fill.alpha)
        assertEquals(.85f, content.alpha, 0f)
        assertEquals(1f, view.alpha, 0f)
        state.apply(view, WidgetCardAppearance(), true)
        assertSame(original, view.background)
        assertEquals(255, original.alpha)
        assertEquals(2, view.transparentEngine.updates)
    }

    @Test fun boardTransparencyWithoutCustomColorSurvivesZeroAndReturn() {
        val view = BoardItem()
        val state = BoardCardHook.State(false)
        for (color in listOf(0xff334455.toInt(), 0x78000000)) {
            val original = ColorDrawable(color)
            view.background = original
            for (percent in listOf(50, 100, 80, 0)) {
                state.apply(view, WidgetCardAppearance(transparency = percent), true)
                assertSame(original, view.background)
                assertEquals((color ushr 24) * (100 - percent) / 100.0, original.alpha.toDouble(), .5)
            }
            assertEquals(color, original.color)
        }
    }

    @Test fun boardRadiusIsIndependentAndRestoresNativeWithEitherSwitchOff() {
        val desktop = DecorSettings.read("widgetRadiusEnabled=1;widgetRadius=0;widgetTransparencyEnabled=1;widgetTransparency=59")
        assertFalse(BoardCardHook.appearance(true, desktop).active)
        val on = desktop.change(Decor.BoardRadiusEnabled, 1).change(Decor.BoardRadius, 40)
        val restored = DecorSettings.read(on.encode())
        assertEquals(WidgetCardAppearance.of(desktop), WidgetCardAppearance.of(restored))
        assertEquals(WidgetCardAppearance(radiusDp = 40), BoardCardHook.appearance(true, restored))
        assertEquals(0, BoardCardHook.appearance(true, on.change(Decor.BoardRadius, 0)).radiusDp)
        assertFalse(BoardCardHook.appearance(false, on).active)
        assertFalse(BoardCardHook.appearance(true, on.change(Decor.BoardRadiusEnabled, 0)).active)
    }

    @Test fun innerTextGradientFollowsZeroAndReplacementWithoutChangingAlpha() {
        val host = FrameLayout(RuntimeEnvironment.getApplication())
        val face = FrameLayout(host.context)
        val text = View(host.context).apply { alpha = .8f }
        face.addView(text)
        host.addView(face)
        host.layout(0, 0, 300, 400)
        face.layout(0, 0, 300, 400)
        val state = WidgetFaceRadius()
        val bg = GradientDrawable().apply { cornerRadius = 26f; alpha = 141 }
        face.background = bg
        assertSame(face, WidgetCardSurfaces.face(host))
        repeat(3) { state.apply(face, WidgetCardAppearance(radiusDp = 0)) }
        assertEquals(0f, bg.cornerRadius, 0f)
        assertEquals(141, bg.alpha)
        assertEquals(.8f, text.alpha, 0f)
        val next = GradientDrawable().apply { cornerRadius = 31f }
        face.background = next
        state.apply(face, WidgetCardAppearance(radiusDp = 40))
        assertEquals(26f, bg.cornerRadius, 0f)
        assertEquals(minOf(150f, 40 * face.resources.displayMetrics.density), next.cornerRadius, .01f)
        state.apply(face, WidgetCardAppearance())
        assertEquals(31f, next.cornerRadius, 0f)
        face.layout(0, 0, 150, 240)
        assertNull(WidgetCardSurfaces.face(host))
    }

    private class StackCard : View(RuntimeEnvironment.getApplication()) {
        var radius = 42f
    }

    @Test fun stackFillRestoresLatestNativeRadiusAndNeverChangesLayout() {
        val card = StackCard().apply { layout(10, 20, 320, 180) }
        val state = WidgetStackRadius.CardRadius(card.javaClass)
        repeat(5) { state.apply(card, 0f) }
        assertEquals(0f, card.radius, 0f)
        card.radius = 33f
        state.apply(card, 80f)
        assertEquals(80f, card.radius, 0f)
        state.apply(card, null)
        assertEquals(33f, card.radius, 0f)
        assertEquals(10, card.left)
        assertEquals(20, card.top)
    }

    @Test fun settingsDefaultToNativeAndRoundTrip() {
        val original = DecorSettings.Default
        assertFalse(WidgetCardAppearance.of(original).active)
        val stored = original.change(Decor.WidgetRadius, 0)
            .change(Decor.WidgetTransparency, 50).change(Decor.WidgetStart, 0x123456)
        assertFalse(WidgetCardAppearance.of(stored).active)
        val enabled = stored.change(Decor.WidgetRadiusEnabled, 1)
            .change(Decor.WidgetTransparencyEnabled, 1).change(Decor.WidgetBackground, 4)
        val style = WidgetCardAppearance.of(DecorSettings.read(enabled.encode()))
        assertEquals(0, style.radiusDp)
        assertEquals(0.5f, style.opacity, 0f)
        assertEquals(4, style.backgroundMode)
        assertEquals(0x123456, style.start)
        assertEquals(40, enabled.change(Decor.WidgetRadius, 100)[Decor.WidgetRadius])
        assertEquals(15f, WidgetCardAppearance(radiusDp = 40).radiusPx(2f, 30, 100)!!, 0f)
        assertEquals(0f, style.radiusPx(2f, 30, 100)!!, 0f)
    }

    @Test fun nativeTransparencyAndZeroRadiusDoNotFadeContentAndRestore() {
        val view = FrameLayout(RuntimeEnvironment.getApplication())
        val child = View(view.context).apply { alpha = 0.8f }
        view.addView(child)
        view.setPadding(7, 8, 9, 10)
        val original = GradientDrawable().apply { setColor(0xff224466.toInt()); cornerRadius = 20f; alpha = 200 }
        view.background = original
        view.layout(0, 0, 200, 100)
        val layer = WidgetCardBacking()
        val style = WidgetCardAppearance(radiusDp = 0, transparency = 50)
        repeat(3) { layer.apply(view, style, 20f, false) }
        assertSame(original, view.background)
        assertEquals(100, original.alpha)
        assertEquals(0f, original.cornerRadius, 0f)
        assertEquals(1f, view.alpha, 0f)
        assertEquals(0.8f, child.alpha, 0f)
        assertEquals(7, view.paddingLeft)
        layer.clear(view)
        assertSame(original, view.background)
        assertEquals(200, original.alpha)
        assertEquals(20f, original.cornerRadius, 0f)
    }

    @Test fun gradientUsesChosenDirectionAndRestoresExactNativeDrawable() {
        val view = View(RuntimeEnvironment.getApplication())
        val original = ColorDrawable(0xff444444.toInt()).apply { alpha = 220 }
        view.background = original
        view.setPadding(3, 4, 5, 6)
        view.layout(0, 0, 200, 100)
        val layer = WidgetCardBacking()
        val style = WidgetCardAppearance(radiusDp = 0, transparency = 25,
            backgroundMode = 3, start = 0x112233, end = 0xabcdef)
        layer.apply(view, style, 20f, false)
        val fill = view.background as GradientDrawable
        assertEquals(GradientDrawable.Orientation.TOP_BOTTOM, fill.orientation)
        assertArrayEquals(intArrayOf(0xff112233.toInt(), 0xffabcdef.toInt()), fill.colors)
        assertEquals(191, fill.alpha)
        assertEquals(0f, fill.cornerRadius, 0f)
        layer.apply(view, style, 20f, false)
        assertSame(fill, view.background)
        assertEquals(3, view.paddingLeft)
        assertEquals(6, view.paddingBottom)
        layer.apply(view, WidgetCardAppearance(), 20f, false)
        assertSame(original, view.background)
        assertEquals(220, original.alpha)
    }

    @Test fun stockBackgroundRemovedOrReplacedIsNotResurrected() {
        val view = View(RuntimeEnvironment.getApplication())
        val old = ColorDrawable(0xff123456.toInt())
        view.background = old
        val layer = WidgetCardBacking()
        val style = WidgetCardAppearance(transparency = 50)
        layer.apply(view, style, 20f, false)
        view.background = null
        layer.apply(view, style, 20f, false)
        layer.clear(view)
        assertNull(view.background)
        assertEquals(255, old.alpha)
        val new = ColorDrawable(0xffabc000.toInt())
        view.background = new
        layer.apply(view, style, 20f, false)
        assertEquals(128, new.alpha)
        layer.clear(view)
        assertSame(new, view.background)
        assertEquals(255, new.alpha)
    }
}
