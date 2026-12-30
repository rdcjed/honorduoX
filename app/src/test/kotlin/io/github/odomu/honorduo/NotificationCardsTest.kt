package io.github.odomu.honorduo

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import io.github.odomu.honorduo.hook.core.NotificationCards
import io.github.odomu.honorduo.hook.core.PanelBackdrop
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class NotificationCardsTest {
    private class Row : FrameLayout(RuntimeEnvironment.getApplication()) {
        @JvmField val mBackgroundNormal = View(context)
        val grouped = mutableListOf<Row>()
        fun getAttachedChildren(): List<Row> = grouped
    }

    private class Media : FrameLayout(RuntimeEnvironment.getApplication()) {
        val backing = View(context)
        fun getMediaBackgroundView() = backing
    }

    @Test fun playerIsDiscoveredAlongsideGroupsWithoutStylingOtherStackChildren() {
        val stack = FrameLayout(RuntimeEnvironment.getApplication())
        val row = Row()
        val child = Row()
        row.grouped.add(child)
        val player = Media()
        stack.addView(player)
        stack.addView(FrameLayout(stack.context))
        stack.addView(row)
        val seen = mutableListOf<ViewGroup>()
        val targets = NotificationCards.Targets(Row::class.java, Media::class.java)
        targets.visit(stack) { seen.add(it) }
        assertEquals(listOf(player, row, child), seen)
        assertEquals(row.mBackgroundNormal, targets.background(row))
        assertEquals(player.backing, targets.background(player))
        seen.clear()
        NotificationCards.Targets(Row::class.java, null).visit(stack) { seen.add(it) }
        assertEquals(listOf(row, child), seen)
    }

    @Test fun nestedMusicBackgroundTracksCardSettingsAndRestoresOnCollapse() {
        val media = Media()
        val swipe = FrameLayout(media.context)
        val content = FrameLayout(media.context)
        media.addView(swipe)
        swipe.addView(content)
        content.addView(media.backing)
        val controls = listOf(TextView(media.context), android.widget.ImageView(media.context),
            android.widget.SeekBar(media.context), android.widget.ImageButton(media.context))
        controls.forEach { content.addView(it) }
        val targets = NotificationCards.Targets(Row::class.java, Media::class.java)
        media.backing.transitionAlpha = .8f
        val card = NotificationCards.Card()
        val radii = mutableListOf<Int?>()
        fun apply(style: NotificationCards.Style?) {
            card.update(media, style, View::class.java, targets.background(media)) { radii.add(card.radiusDp) }
        }
        repeat(3) { apply(NotificationCards.Style(35, 82)) }
        assertEquals(.144f, media.backing.transitionAlpha, .001f)
        apply(NotificationCards.Style(0, 100))
        assertEquals(0f, media.backing.transitionAlpha, 0f)
        (controls + listOf(media, swipe, content)).forEach { assertEquals(1f, it.transitionAlpha, 0f) }
        apply(null)
        assertEquals(.8f, media.backing.transitionAlpha, .001f)
        assertEquals(listOf(35, 0, null), radii)
    }

    @Test fun cardSettingsAreOptInAndIndependentOfTheShadeBackdrop() {
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            decor = DecorSettings.Default.change(Decor.ShadeTransparency, 72).change(Decor.ShadeTint, 1)
        }
        assertNull(NotificationCards.style(StatusAppearance.of(settings), true))
        settings.decor = settings.decor.change(Decor.ShadeCardStyle, 1)
            .change(Decor.ShadeCardRadius, 12).change(Decor.ShadeCardTransparency, 65)
        val restored = ModuleSettings.fromBundle(settings.toBundle())
        assertEquals(72, restored.decor[Decor.ShadeTransparency])
        assertEquals(NotificationCards.Style(12, 65), NotificationCards.style(StatusAppearance.of(restored), true))
        assertNull(NotificationCards.style(StatusAppearance.of(restored), false))
        restored.effectiveScope = Prefs.SCOPE_BIT_SHADE
        assertNull(NotificationCards.style(StatusAppearance.of(restored), true))
        restored.effectiveScope = Prefs.SCOPE_BIT_CC
        assertEquals(12, NotificationCards.style(StatusAppearance.of(restored), true)?.radiusDp)
        restored.enabled = false
        assertNull(NotificationCards.style(StatusAppearance.of(restored), true))
    }

    @Test fun cardsAreReadyBeforeTheSwipeAndStayStyledUntilCollapse() {
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            effectiveScope = Prefs.SCOPE_BIT_CC
            decor = DecorSettings.Default.change(Decor.ShadeCardStyle, 1)
                .change(Decor.ShadeCardRadius, 35).change(Decor.ShadeCardTransparency, 82)
        }
        val context = RuntimeEnvironment.getApplication()
        val row = FrameLayout(context)
        val bg = View(context)
        row.addView(bg)
        val card = NotificationCards.Card()
        var updates = 0
        fun change(type: Int) {
            ScopeTracker.onPanelType(type)
            val style = NotificationCards.style(StatusAppearance.of(settings))
            card.update(row, style, View::class.java) { updates++ }
        }
        try {
            // Controls, swipe, cancel, then complete a swipe in each direction.
            for (type in listOf(2, 5, 2, 5, 1, 5, 2)) {
                change(type)
                assertEquals("panel type $type", .18f, bg.transitionAlpha, .001f)
                assertEquals(35, card.radiusDp)
            }
            assertEquals(1, updates)
            change(0)
            assertEquals(1f, bg.transitionAlpha, 0f)
            assertNull(card.radiusDp)
            settings.effectiveScope = Prefs.SCOPE_BIT_SHADE
            for (type in listOf(2, 5, 1)) {
                change(type)
                assertEquals(1f, bg.transitionAlpha, 0f)
            }
            assertEquals(2, updates)
        } finally {
            ScopeTracker.onPanelType(0)
        }
    }

    @Test fun collapsedControllerKeepsStyleWhileNativeStackStillAnimating() {
        assertTrue(NotificationCards.keepDuringCollapse(true, false, false, false))
        assertTrue(NotificationCards.keepDuringCollapse(false, false, true, true))
        assertTrue(!NotificationCards.keepDuringCollapse(false, false, false, true))
        assertTrue(!NotificationCards.keepDuringCollapse(false, true, true, true))
        assertTrue(!NotificationCards.keepDuringCollapse(false, false, true, false))
    }

    @Test fun reusedRowKeepsNativeBannerAndCustomShadeAcrossRepeatedTransitions() {
        val a = StatusAppearance.of(ModuleSettings.defaults().apply {
            enabled = true
            effectiveScope = Prefs.SCOPE_ALL
            decor = DecorSettings.Default.change(Decor.ShadeCardStyle, 1)
                .change(Decor.ShadeCardRadius, 35).change(Decor.ShadeCardTransparency, 82)
        })
        val row = FrameLayout(RuntimeEnvironment.getApplication())
        val bg = View(row.context).apply { alpha = .7f; transitionAlpha = .9f }
        row.addView(bg)
        val card = NotificationCards.Card()
        val changes = mutableListOf<Int?>()
        fun check(type: Int, styled: Boolean) {
            ScopeTracker.onPanelType(type)
            val style = NotificationCards.style(a)
            card.update(row, style, View::class.java) { changes.add(card.radiusDp) }
            assertEquals(if (styled) 35 else null, card.radiusDp)
            assertEquals(if (styled) .9f * .18f else .9f, bg.transitionAlpha, .001f)
            assertEquals(.7f, bg.alpha, 0f)
        }
        try {
            check(0, false)
            check(3, false)
            assertTrue(changes.isEmpty())
            check(1, true)
            check(5, true)
            check(2, true)
            check(3, false)
            check(3, false)
            check(0, false)
            check(1, true)
            check(3, false)
            assertEquals(listOf(35, null, 35, null), changes)
        } finally {
            ScopeTracker.onPanelType(0)
        }
    }

    @Test fun excludedLockscreenKeepsBothPagesNativeIncludingCancelledSwipes() {
        val a = StatusAppearance.of(ModuleSettings.defaults().apply {
            enabled = true
            effectiveScope = Prefs.SCOPE_BIT_KEYGUARD
            decor = DecorSettings.Default.change(Decor.ShadeCardStyle, 1)
                .change(Decor.ShadeTint, 1).change(Decor.PanelBackdrop, 1)
        })
        try {
            for ((index, type) in listOf(4, 5, 4, 5, 4, 0, 1, 5, 2).withIndex()) {
                ScopeTracker.onPanelType(type)
                val blocked = index < 5
                val mask = ScopeTracker.panelExclusions(a.effectiveScope)
                assertEquals(!blocked && type != 0, NotificationCards.style(a) != null)
                for (controls in listOf(true, false)) {
                    assertEquals(!blocked, PanelBackdrop.background(
                        a.decor, mask, controls, !controls) != null)
                }
            }
        } finally {
            ScopeTracker.onPanelType(0)
        }
    }

    @Test fun failedRadiusDoesNotCacheSuccessOrBlockSameStyleRetry() {
        val row = FrameLayout(RuntimeEnvironment.getApplication())
        val bg = View(row.context)
        row.addView(bg)
        val card = NotificationCards.Card()
        val style = NotificationCards.Style(0, 80)
        var attempts = 0
        fun refresh() = card.update(row, style, View::class.java) {
            if (++attempts == 1) error("Native radius not ready")
        }
        assertTrue(runCatching { refresh() }.onFailure { card.clear() }.isFailure)
        assertNull(card.radiusDp)
        assertTrue(card.needsRetry)
        assertEquals(1f, bg.transitionAlpha, .001f)
        repeat(3) { refresh() }
        assertEquals(2, attempts)
        assertEquals(0, card.radiusDp)
        assertTrue(!card.needsRetry)
        assertEquals(.2f, bg.transitionAlpha, .001f)
        card.update(row, null, View::class.java) {}
        assertEquals(1f, bg.transitionAlpha, .001f)
    }

    @Test fun nativeRadiusResetReappliesOnceWithoutCompoundingTransparency() {
        val row = FrameLayout(RuntimeEnvironment.getApplication())
        val bg = View(row.context)
        row.addView(bg)
        val card = NotificationCards.Card()
        val style = NotificationCards.Style(35, 82)
        var applied = 0
        fun refresh() = card.update(row, style, View::class.java) { applied++ }
        refresh()
        card.invalidateRadius()
        repeat(3) { refresh() }
        assertEquals(2, applied)
        assertEquals(.18f, bg.transitionAlpha, .001f)
        card.update(row, null, View::class.java) {}
        assertNull(card.radiusDp)
        assertEquals(1f, bg.transitionAlpha, .001f)
    }

    @Test fun onlyTheBackgroundFadesAndTheOriginalAnimationIsRestored() {
        val context = RuntimeEnvironment.getApplication()
        class Background : View(context)
        val row = FrameLayout(context)
        val bg = Background().apply { alpha = .9f; transitionAlpha = .8f }
        val text = TextView(context)
        val group = FrameLayout(context)
        val nested = Background()
        group.addView(nested)
        row.addView(bg)
        row.addView(text)
        row.addView(group)
        val card = NotificationCards.Card()
        val changes = mutableListOf<Int?>()
        fun update(style: NotificationCards.Style?) {
            card.update(row, style, Background::class.java) { changes.add(card.radiusDp) }
        }
        repeat(3) { update(NotificationCards.Style(0, 50)) }
        assertEquals(.4f, bg.transitionAlpha, .001f)
        assertEquals(.9f, bg.alpha, .001f)
        update(NotificationCards.Style(0, 100))
        assertEquals(0f, bg.transitionAlpha, 0f)
        assertEquals(1f, text.transitionAlpha, 0f)
        assertEquals(1f, nested.transitionAlpha, 0f)
        assertEquals(1f, row.transitionAlpha, 0f)
        update(NotificationCards.Style(48, 0))
        assertEquals(.8f, bg.transitionAlpha, .001f)
        update(null)
        assertEquals(listOf(0, 48, null), changes)
    }

    @Test fun honorSwipeContainerKeepsContentAndGroupedRowsOpaque() {
        val context = RuntimeEnvironment.getApplication()
        class Background : View(context)
        val row = FrameLayout(context)
        val swipe = FrameLayout(context)
        val normal = Background()
        val content = TextView(context)
        val grouped = Background()
        row.addView(swipe)
        swipe.addView(normal)
        swipe.addView(content)
        swipe.addView(grouped)
        val card = NotificationCards.Card()
        card.update(row, NotificationCards.Style(7, 100), Background::class.java, normal) {}
        assertEquals(0f, normal.transitionAlpha, 0f)
        assertEquals(1f, grouped.transitionAlpha, 0f)
        assertEquals(1f, content.transitionAlpha, 0f)
        assertEquals(1f, swipe.transitionAlpha, 0f)
        card.update(row, null, Background::class.java, normal) {}
        assertEquals(1f, normal.transitionAlpha, 0f)
    }

    @Test fun reusingARowReleasesItsOldBackground() {
        val context = RuntimeEnvironment.getApplication()
        val row = FrameLayout(context)
        val card = NotificationCards.Card()
        val first = View(context)
        val second = View(context)
        row.addView(first)
        card.update(row, NotificationCards.Style(20, 75), View::class.java) {}
        row.removeView(first)
        row.addView(second)
        card.update(row, NotificationCards.Style(20, 75), View::class.java) {}
        assertEquals(1f, first.transitionAlpha, 0f)
        assertEquals(.25f, second.transitionAlpha, 0f)
        second.transitionAlpha = .6f
        card.update(row, null, View::class.java) {}
        assertEquals(.6f, second.transitionAlpha, 0f)
    }
}
