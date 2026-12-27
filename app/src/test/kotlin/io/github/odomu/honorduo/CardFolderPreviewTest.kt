package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.widget.FrameLayout
import io.github.odomu.honorduo.hook.launcher.CardFolderPreview
import io.github.odomu.honorduo.hook.launcher.LauncherGridLog
import io.github.odomu.honorduo.hook.launcher.PreviewFields
import io.github.odomu.honorduo.model.LauncherGrid
import io.github.odomu.honorduo.model.LauncherGridSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class CardFolderPreviewTest {
    private class Calculator(
        var mWorkSpaceWidth: Int = 346,
        var mWorkSpaceHeight: Int = 386,
        var mMaxColumns: Int = 3,
        var mMaxRows: Int = 3,
    ) {
        var mIsShortCard = false
        var mIconSize = 0
        var mIconSizeNotEdge = 0
        var mFolderIconSizeNotEdge = 144
        var mOriPaddingHor = 8
        var mOriPaddingVer = 10
        fun getCardFolderIconSizeNotEdge() = mIconSizeNotEdge
    }

    private val fields = PreviewFields(Calculator::class.java)

    @Test fun folderPreviewRespectsCellPitchAndLeavesShortCardsAlone() {
        fun native() = Calculator().apply { mIconSize = 100; mIconSizeNotEdge = 90 }
        val small = native()
        fields.scale(small, 60)
        assertEquals(60, small.mIconSize)
        assertEquals(54, small.mIconSizeNotEdge)
        val large = native()
        fields.scale(large, 130)
        assertTrue(large.mIconSize in 101..109)
        assertTrue(large.mIconSizeNotEdge < large.mIconSize)
        val shortcut = native().apply { mIsShortCard = true }
        fields.scale(shortcut, 60)
        assertEquals(100, shortcut.mIconSize)
    }

    @Test fun sixColumnWidthMatchesTheLiveIconAndRestoresCollapsedCards() {
        // AAP-AN00 at 6x8: 200px cells, 144px visible icon, native padding 200px per side.
        val padding = CardFolderPreview.cardPadding(200f, 6, 200f, 144f, 2.65f)
        assertEquals(28f, padding, 0f)
        for ((span, expected) in listOf(1 to 144, 2 to 344, 3 to 544, 5 to 944)) {
            val width = (span * 200 - 2 * padding).toInt()
            assertEquals(expected, width)
            for (height in listOf(144, 374, 604)) {
                val card = Calculator(width, height, minOf(7, span * 2 - 1), if (height == 144) 1 else 3)
                assertTrue(fields.fit(card, 160))
                assertTrue(card.mIconSizeNotEdge > 0)
            }
        }
    }

    @Test fun standardWidthRespectsNativeLayoutsAndSystemIconSize() {
        assertEquals(18f, CardFolderPreview.cardPadding(18f, 6, 200f, 144f, 3f), 0f)
        assertEquals(28f, CardFolderPreview.cardPadding(200f, 5, 200f, 144f, 3f), 0f)
        assertEquals(200f, CardFolderPreview.cardPadding(200f, 6, 200f, 0f, 3f), 0f)
        for (columns in listOf(3, 7)) {
            assertEquals(0f, CardFolderPreview.standardWidth(0f, columns, 200f, 144f), 0f)
        }
        assertEquals(330f, CardFolderPreview.standardWidth(330f, 6, 200f, 144f), 0f)
        assertEquals(0f, CardFolderPreview.standardWidth(0f, 6, 0f, 144f), 0f)
        assertEquals(0f, CardFolderPreview.standardWidth(0f, 6, 200f, Float.NaN), 0f)
        assertEquals(300f, CardFolderPreview.standardWidth(0f, 6, 200f, 100f), 0f)
        assertEquals(400f, CardFolderPreview.standardWidth(0f, 6, 200f, 210f), 0f)
    }

    @Test fun customColumnsScaleAcrossDisplaysDensitiesAndIconSizes() {
        for (columns in LauncherGridSettings.workspaceColumns) {
            for (pixels in listOf(720, 1080, 1200, 1272, 1440)) {
                for (dp in listOf(360, 369, 427, 460, 480)) {
                    val density = pixels.toFloat() / dp
                    val cell = (pixels - 24f * density) / columns
                    for (iconDp in listOf(38, 48, 54, 64)) {
                        val icon = iconDp * density
                        val padding = CardFolderPreview.cardPadding(cell, columns, cell, icon, density)
                        for (span in 1..columns) {
                            val actual = span * cell - 2f * padding
                            assertTrue(actual > 0f && actual <= span * cell)
                            assertEquals((span - 1) * cell + minOf(icon, cell - 10f * density), actual, 0.001f)
                        }
                    }
                }
            }
        }
    }

    @Test fun sixColumnCardsKeepPreviewInsideEachCell() {
        for (card in listOf(Calculator(), Calculator(156, 386, 1, 3), Calculator(760, 386, 7, 3))) {
            for (size in listOf(105, 180, 210)) {
                card.mFolderIconSizeNotEdge = size * 4 / 5
                assertTrue(fields.fit(card, size))
                assertTrue(card.mIconSizeNotEdge in 1..card.mIconSize)
                assertTrue(card.mIconSize * card.mMaxColumns + 16 < card.mWorkSpaceWidth)
                assertTrue(card.mIconSize * card.mMaxRows + 20 < card.mWorkSpaceHeight)
                assertFalse(fields.missing(card))
            }
        }
    }

    @Test fun validPreviewShortcutAndUnmeasuredCardAreLeftAlone() {
        val card = Calculator()
        card.mIconSize = 90
        card.mIconSizeNotEdge = 70
        assertFalse(fields.missing(card))
        card.mIconSize = 0
        card.mIsShortCard = true
        assertFalse(fields.missing(card))
        card.mIsShortCard = false
        assertTrue(fields.missing(card))
        card.mWorkSpaceWidth = 0
        assertFalse(fields.fit(card, 180))
        assertEquals(70, card.mIconSizeNotEdge)
        assertEquals(0, card.mIconSize)
    }

    @Test fun stripsRemainStripsOnAWiderScreen() {
        assertEquals(LauncherGrid(7, 3), CardFolderPreview.wideGrid(6, 5, 2))
        assertEquals(LauncherGrid(7, 1), CardFolderPreview.wideGrid(6, 4, 1))
        assertEquals(LauncherGrid(7, 3), CardFolderPreview.wideGrid(5, 4, 2))
        assertNull(CardFolderPreview.wideGrid(5, 5, 2))
        assertNull(CardFolderPreview.wideGrid(4, 5, 2))
        assertNull(CardFolderPreview.wideGrid(6, 2, 2))
        assertNull(CardFolderPreview.wideGrid(6, 5, 3))
    }

    private class CardFolder(context: Context) : FrameLayout(context) {
        val calculator = Calculator()
        fun getCardFolderWorkspace() = this
    }
    private class Page(context: Context) : FrameLayout(context) {
        fun getShortcutsAndWidgets() = this
    }
    private class Workspace(context: Context) : FrameLayout(context) {
        fun getCurrentPage() = 1
        fun getScreenIdByIndexAdaptRtl(index: Int) = index + 1
    }

    @Test fun diagnosticsDistinguishEmptyPageFromZeroSizeAndHiddenFrames() {
        val context = RuntimeEnvironment.getApplication()
        val workspace = Workspace(context)
        val page = Page(context)
        val card = CardFolder(context)
        workspace.addView(page)
        workspace.addView(Page(context))
        repeat(8) { page.addView(CardFolder(context)) }
        page.addView(card)
        val before = LauncherGridLog.describePages(workspace)
        assertTrue(before, before.contains("页1 屏2 可见=false 共0项"))
        assertTrue(before, before.contains("卡片9 框可见0 零尺寸9"))
        assertTrue(fields.fit(card.calculator, 180))
        val after = LauncherGridLog.describePages(workspace)
        assertTrue(after, after.contains("卡片9 框可见0 零尺寸8"))
    }
}
