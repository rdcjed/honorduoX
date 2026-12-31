package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.widget.TextView
import io.github.odomu.honorduo.hook.launcher.AppIconAnimation
import io.github.odomu.honorduo.hook.launcher.DesktopIcons
import io.github.odomu.honorduo.hook.launcher.FolderIconPreview
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE, qualifiers = "mdpi")
class DesktopIconsTest {
    private var resizes = 0
    private val state = DesktopIcons.State { view, size ->
        resizes++
        val icon = view.compoundDrawables[1]
        icon.setBounds(0, 0, size, size)
        view.setCompoundDrawables(null, icon, null, null)
    }
    private fun shortcut() = TextView(RuntimeEnvironment.getApplication()).apply {
        setPadding(0, 0, 0, 0)
        text = "Desktop"
        contentDescription = "Original"
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f)
        compoundDrawablePadding = 8
        setCompoundDrawables(null, ColorDrawable(Color.BLUE).apply { setBounds(0, 0, 80, 80) }, null, null)
        layout(0, 0, 160, 200)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun cornersClipOnlyTheIconAndSurviveResize() {
        val view = shortcut()
        val settings = DecorSettings.Default.change(Decor.GlobalIconCorners, 1).change(Decor.GlobalIconRadius, 100)
        state.apply(view, settings)
        val path = checkNotNull(state.corners)
        val bitmap = Bitmap.createBitmap(160, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        state.draw(canvas) { canvas.drawColor(Color.BLUE) }
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(42, 2))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(117, 77))
        assertEquals(Color.BLUE, bitmap.getPixel(80, 40))
        assertEquals(Color.BLUE, bitmap.getPixel(42, 96))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(125, 5))
        state.apply(view, settings.change(Decor.DesktopIconSize, 75))
        assertSame(path, state.corners)
        state.draw(canvas) { canvas.drawColor(Color.RED) }
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(42, 2))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(52, 2))
        assertEquals(Color.RED, bitmap.getPixel(80, 30))
        state.apply(view, DecorSettings.Default)
        assertNull(state.corners)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun paddedIconUsesVisiblePixelsAndRestoresTranslatedCanvas() {
        val view = shortcut()
        val source = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint().apply { color = Color.BLUE }
        Canvas(source).drawRect(10f, 10f, 70f, 70f, paint)
        val icon = BitmapDrawable(view.resources, source).apply { setBounds(0, 0, 80, 80) }
        state.updateCorners(view, icon, 100, local = true)
        assertTrue(state.owns(icon))
        assertFalse(state.owns(view.compoundDrawables[1]))
        val bitmap = Bitmap.createBitmap(160, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(31f, 18f)
        state.draw(canvas) { icon.draw(canvas) }
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(45, 32))
        assertEquals(Color.BLUE, bitmap.getPixel(71, 58))
        canvas.drawRect(0f, 90f, 80f, 100f, paint)
        assertEquals(Color.BLUE, bitmap.getPixel(34, 110))
        state.updateCorners(view, icon, -1, local = true)
        assertFalse(state.owns(icon))
        state.draw(canvas) { icon.draw(canvas) }
        assertEquals(Color.BLUE, bitmap.getPixel(45, 32))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun zeroSquaresThemedBitmapAndOffRestoresItsTransparency() {
        val key = Decor.GlobalIconCorners
        val square = DecorSettings.Default.change(key, 1)
        assertEquals(-1, DecorSettings.Default.iconRadiusPercent)
        assertEquals(0, DecorSettings.read(square.encode()).iconRadiusPercent)
        assertEquals("", square.change(key, key.default).encode())
        val view = shortcut()
        val source = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val ink = android.graphics.Paint().apply { color = Color.BLUE }
        Canvas(source).drawRoundRect(8f, 8f, 72f, 72f, 20f, 20f, ink)
        val icon = BitmapDrawable(view.resources, source).apply { setBounds(0, 0, 80, 80) }
        val result = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        for (radius in listOf(0, 100, 0, -1)) {
            result.eraseColor(Color.TRANSPARENT)
            state.updateCorners(view, icon, radius, local = true)
            state.draw(canvas) { icon.draw(canvas) }
            for (x in listOf(9, 70)) for (y in listOf(9, 70)) {
                assertEquals(if (radius == 0) Color.BLUE else Color.TRANSPARENT, result.getPixel(x, y))
                assertEquals(Color.TRANSPARENT, source.getPixel(x, y))
            }
            assertEquals(Color.BLUE, result.getPixel(40, 40))
            assertEquals(Color.TRANSPARENT, result.getPixel(5, 5))
        }
    }

    @Test fun migrationPrefersDesktopAndDisabledOverridesDoNotResurrect() {
        assertEquals(0, DecorSettings.read("folderIconRound=40;deskRound=0").iconRadiusPercent)
        assertEquals(100, DecorSettings.read("deskRound=40;folderIconRound=0").iconRadiusPercent)
        assertEquals(50, DecorSettings.read("folderIconRound=20").iconRadiusPercent)
        assertEquals(-1, DecorSettings.read("deskRound=-1;folderIconRound=41").iconRadiusPercent)
        assertEquals(72, DecorSettings.read("iconCorners=1;iconRadiusPct=72;deskRound=1").iconRadiusPercent)
        val old = "deskRound=0;folderIconRound=40;futureOption=2"
        val off = DecorSettings.read(old).change(Decor.GlobalIconCorners, 0).encodeForStorage(old)
        assertEquals("futureOption=2", off)
        assertEquals(-1, DecorSettings.read(off).iconRadiusPercent)
    }

    @Test fun switchingOffPreservesRadiusAndIndependentContainerSettings() {
        val initial = DecorSettings.Default.change(Decor.DockRadius, 19)
            .change(Decor.DesktopIconSize, 115).change(Decor.FolderRadius, 31)
        val on = initial.change(Decor.GlobalIconRadius, 61).change(Decor.GlobalIconCorners, 1)
        val off = DecorSettings.read(on.change(Decor.GlobalIconCorners, 0).encode())
        assertEquals(-1, off.iconRadiusPercent)
        assertEquals(61, off.change(Decor.GlobalIconCorners, 1).iconRadiusPercent)
        assertEquals(initial, off.change(Decor.GlobalIconRadius, 0))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun samePercentUsesHalfTheVisibleEdgeAtEverySize() {
        val icon = ColorDrawable(Color.BLUE)
        val mask = DesktopIcons.IconCorners()
        for (edge in listOf(40, 80, 160)) {
            icon.setBounds(0, 0, edge, edge)
            for (percent in listOf(0, 50, 100)) {
                val result = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(result)
                mask.updateCorners(null, icon, percent, local = true)
                mask.draw(canvas) { icon.draw(canvas) }
                assertEquals(if (percent == 0) Color.BLUE else Color.TRANSPARENT, result.getPixel(1, 1))
                assertEquals(if (percent == 100) Color.TRANSPARENT else Color.BLUE, result.getPixel(edge / 10, edge / 10))
                assertEquals(Color.BLUE, result.getPixel(edge / 2, edge / 2))
            }
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun folderPreviewUsesItsOwnSizeAndRestoresIconBounds() {
        val pixels = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val ink = android.graphics.Paint().apply { color = Color.RED }
        Canvas(pixels).drawRoundRect(0f, 0f, 80f, 80f, 25f, 25f, ink)
        val view = shortcut()
        val icon = BitmapDrawable(view.resources, pixels).apply { setBounds(2, 3, 72, 73) }
        val original = icon.copyBounds()
        val preview = FolderIconPreview.PreviewDrawable()
        val target = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        canvas.translate(8f, 8f)
        canvas.scale(0.5f, 0.5f)
        for (edge in listOf(80, 60)) for (radius in listOf(0, 100, 0)) {
            target.eraseColor(Color.TRANSPARENT)
            preview.withIcon(icon, radius) {
                preview.setBounds(0, 0, edge, edge)
                preview.draw(canvas)
            }
            assertEquals(if (radius == 0) Color.RED else Color.TRANSPARENT, target.getPixel(9, 9))
            assertEquals(Color.RED, target.getPixel(22, 22))
            assertEquals(Color.TRANSPARENT, target.getPixel(9 + edge / 2, 15))
            assertEquals(original, icon.bounds)
            assertNull(FolderIconPreview.drawing)
        }
        runCatching { preview.withIcon(icon, 0) { error("aborted animation") } }
        assertNull(FolderIconPreview.drawing)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun folderPreviewHonorsAlphaAndColorFilterWithoutPersistingToTheIcon() {
        val pixels = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        pixels.eraseColor(Color.RED)
        val view = shortcut()
        val icon = BitmapDrawable(view.resources, pixels).apply { setBounds(0, 0, 80, 80) }
        val preview = FolderIconPreview.PreviewDrawable().apply { setBounds(0, 0, 80, 80) }
        val target = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        fun draw() {
            target.eraseColor(Color.TRANSPARENT)
            preview.withIcon(icon, -1) { preview.draw(canvas) }
        }
        draw()
        assertEquals(255, Color.alpha(target.getPixel(40, 40)))
        preview.setAlpha(96)
        draw()
        val faded = target.getPixel(40, 40)
        assertEquals(Color.RED, faded or Color.BLACK)
        assertEquals(96, Color.alpha(faded))
        assertEquals(255, icon.alpha)
        preview.setAlpha(255)
        val filter = android.graphics.PorterDuffColorFilter(Color.GREEN, android.graphics.PorterDuff.Mode.SRC_IN)
        preview.setColorFilter(filter)
        draw()
        assertEquals(Color.GREEN, target.getPixel(40, 40))
        assertNull(icon.colorFilter)
        // Clearing the wrapper filter must not clear the icon's own filter.
        icon.colorFilter = filter
        preview.setColorFilter(null)
        draw()
        assertEquals(Color.GREEN, target.getPixel(40, 40))
        assertSame(filter, icon.colorFilter)
        // Mask alpha multiplies the icon's own alpha and restores it.
        icon.colorFilter = null
        icon.alpha = 200
        preview.setAlpha(128)
        draw()
        assertEquals(Color.RED, target.getPixel(40, 40) or Color.BLACK)
        assertEquals(100, Color.alpha(target.getPixel(40, 40)))
        assertEquals(200, icon.alpha)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun folderAnimationShapesTheFirstAndLastFramesWithoutChangingTheSource() {
        val pixels = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val ink = android.graphics.Paint().apply { color = Color.RED }
        Canvas(pixels).drawRoundRect(0f, 0f, 80f, 80f, 25f, 25f, ink)
        val icon = BitmapDrawable(shortcut().resources, pixels).apply { setBounds(3, 7, 63, 67) }
        val original = icon.copyBounds()
        val bounds = RectF(310f, 450f, 410f, 550f)
        val local = RectF(0f, 0f, 100f, 100f)
        val target = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        for (percent in listOf(0, 50, 100)) {
            val mask = DesktopIcons.animationMask(icon, bounds, percent)!!
            for (scale in listOf(0.4f, 1f, 0.4f)) {
                target.eraseColor(Color.TRANSPARENT)
                val canvas = Canvas(target)
                canvas.translate(8f, 8f)
                canvas.scale(scale, scale)
                val depth = canvas.saveCount
                mask.draw(canvas) { canvas.drawBitmap(pixels, null, local, null) }
                assertEquals(depth, canvas.saveCount)
                assertEquals(if (percent == 0) Color.RED else Color.TRANSPARENT, target.getPixel(9, 9))
                val inset = 8 + (10 * scale).toInt()
                assertEquals(if (percent == 100) Color.TRANSPARENT else Color.RED, target.getPixel(inset, inset))
                assertEquals(Color.RED, target.getPixel(28, 28))
                assertEquals(Color.TRANSPARENT, target.getPixel(9 + (100 * scale).toInt(), 15))
                assertEquals(original, icon.bounds)
            }
        }
        assertNull(DesktopIcons.animationMask(icon, bounds, -1))
        assertNull(DesktopIcons.animationMask(icon, RectF(), 0))
        assertNull(DesktopIcons.animationMask(icon, RectF(0f, 0f, 100f, 50f), 0))
    }

    @Test fun globalSizeMigratesFolderOnlyAndPrefersTheDesktopWhenBothExist() {
        val size = Decor.DesktopIconSize
        assertEquals(85, DecorSettings.read("folderIcons=85")[size])
        assertEquals(75, DecorSettings.read("folderIcons=85;deskIcon=75")[size])
        assertEquals(100, DecorSettings.read("deskIcon=100;folderIcons=85")[size])
        val old = "folderIcons=75;folderRadius=25"
        assertEquals("folderRadius=25", DecorSettings.read(old).change(size, 100).encodeForStorage(old))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sizeOnlyKeepsPreviewAnimationAndDockCenteredWithoutCompounding() {
        val icon = ColorDrawable(Color.BLUE).apply { setBounds(0, 0, 80, 80) }
        val preview = FolderIconPreview.PreviewDrawable().apply { setBounds(0, 0, 80, 80) }
        val view = shortcut()
        val cell = DesktopIcons.IconCorners()
        val pixels = Bitmap.createBitmap(140, 140, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(pixels)
        canvas.translate(30f, 30f)
        fun check(factor: Float, draw: () -> Unit) {
            pixels.eraseColor(Color.TRANSPARENT)
            val depth = canvas.saveCount
            draw()
            val edge = (40 * factor).toInt()
            assertEquals(depth, canvas.saveCount)
            assertEquals(Color.TRANSPARENT, pixels.getPixel(69 - edge, 70))
            // The circle's outermost pixels are antialiased by Skia.
            for (x in listOf(70 - edge, 69 + edge)) {
                val pixel = pixels.getPixel(x, 70)
                assertTrue(Color.alpha(pixel) > 220)
                assertEquals(Color.BLUE, pixel or Color.BLACK)
            }
            assertEquals(Color.TRANSPARENT, pixels.getPixel(70 + edge, 70))
            assertEquals(80, icon.bounds.width())
        }
        for (factor in listOf(.6f, .6f, 1.3f, 1f)) for (radius in listOf(-1, 0, 100)) {
            cell.updateCorners(view, icon, radius, local = true, scale = factor)
            assertEquals(factor != 1f || radius >= 0, cell.owns(icon))
            check(factor) { cell.draw(canvas) { icon.draw(canvas) } }
            check(factor) { preview.withIcon(icon, radius, factor) { preview.draw(canvas) } }
            val animation = DesktopIcons.animationMask(icon, RectF(50f, 40f, 130f, 120f), radius, factor)
            check(factor) { if (animation == null) icon.draw(canvas) else animation.draw(canvas) { icon.draw(canvas) } }
        }
        cell.restore(view)
        assertFalse(cell.owns(icon))
        assertEquals(1f, cell.factor, 0f)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun appTransitionShapesOnlyItsCopyAndRespectsExistingDesktopSize() {
        val source = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint().apply { color = Color.RED }
        Canvas(source).drawRoundRect(0f, 0f, 80f, 80f, 25f, 25f, paint)
        val square = AppIconAnimation.shaped(source, 0)
        assertEquals(Color.RED, square.getPixel(1, 1))
        assertEquals(Color.TRANSPARENT, source.getPixel(1, 1))
        assertEquals(Color.TRANSPARENT, AppIconAnimation.shaped(square, 100).getPixel(1, 1))
        assertEquals(Color.RED, square.getPixel(1, 1))
        assertSame(source, AppIconAnimation.shaped(source, -1))
        val target = RectF(20f, 30f, 120f, 130f)
        AppIconAnimation.scaleBounds(target, .6f)
        assertEquals(60f, target.width(), .01f)
        assertEquals(70f, target.centerX(), .01f)
        assertEquals(80f, target.centerY(), .01f)
        val view = shortcut()
        state.apply(view, DecorSettings.Default.change(Decor.DesktopIconSize, 60))
        assertEquals(.6f, state.sizeRatio, .001f)
        assertEquals(1f, state.factor, 0f)
        val desktop = RectF(20f, 30f, 120f, 130f)
        AppIconAnimation.scaleBounds(desktop, state.sizeRatio, anchorTop = true)
        assertEquals(30f, desktop.top, .01f)
        assertEquals(90f, desktop.bottom, .01f)
        assertEquals(70f, desktop.centerX(), .01f)
    }

    @Test fun returningAppDoesNotReplaceTheLaunchersTransparentPlaceholder() {
        val view = shortcut()
        val settings = DecorSettings.Default.change(Decor.DesktopIconSize, 60)
        val field = DesktopIcons::class.java.getDeclaredField("getIcon").apply { isAccessible = true }
        val previous = field.get(DesktopIcons)
        try {
            // Use a second drawable slot as the launcher's independent getIcon().
            view.background = ColorDrawable(Color.BLUE)
            field.set(DesktopIcons, android.view.View::class.java.getMethod("getBackground"))
            val original = view.compoundDrawables[1]
            state.apply(view, settings)
            val placeholder = BitmapDrawable(view.resources, Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888))
            placeholder.setBounds(0, 0, 80, 80)
            view.setCompoundDrawables(null, placeholder, null, null)
            state.alignPlaceholder(view)
            repeat(5) { state.apply(view, settings) }
            assertEquals(1, resizes)
            assertSame(placeholder, view.compoundDrawables[1])
            assertEquals(48, placeholder.bounds.width())
            assertEquals(48, placeholder.bounds.height())
            view.setCompoundDrawables(null, original, null, null)
            state.apply(view, settings)
            assertEquals(48, original.bounds.width())
            assertEquals(1, resizes)
        } finally {
            field.set(DesktopIcons, previous)
        }
    }

    private class Stack : android.view.View(RuntimeEnvironment.getApplication()) {
        @JvmField var preview: BitmapDrawable? = null
    }

    @Test fun detachedFolderStacksDropTheirOldImageWithoutRecyclingTheLaunchersBitmap() {
        val stack = Stack()
        val field = Stack::class.java.getDeclaredField("preview").also { it.isAccessible = true }
        val image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        stack.preview = BitmapDrawable(stack.resources, image)
        FolderIconPreview.refreshPreview(shortcut(), field)
        assertNotNull(stack.preview)
        FolderIconPreview.refreshPreview(stack, field)
        assertNull(stack.preview)
        assertFalse(image.isRecycled)
    }

    @Test fun repeatedLayoutsDoNotAccumulateOrWriteAgain() {
        val view = shortcut()
        val original = view.typeface
        val settings = DecorSettings.Default.change(Decor.DesktopIconSize, 125)
            .change(Decor.DesktopLabelSize, 80).change(Decor.DesktopLabelWeight, 700)
            .change(Decor.DesktopLabelGap, -3).change(Decor.GlobalIconCorners, 1).change(Decor.GlobalIconRadius, 80)
        repeat(50) { state.apply(view, settings) }
        assertEquals(1, resizes)
        assertEquals(100, view.compoundDrawables[1].bounds.width())
        assertEquals(16f, view.textSize, 0.01f)
        assertEquals(5, view.compoundDrawablePadding)
        assertNotNull(state.corners)
        state.restore(view)
        assertSame(original, view.typeface)
        assertEquals(80, view.compoundDrawables[1].bounds.width())
        assertEquals(20f, view.textSize, 0.01f)
        assertEquals(8, view.compoundDrawablePadding)
        assertNull(state.corners)
    }

    @Test fun hidePreservesNameAccessibilityAndRebinding() {
        val view = shortcut()
        val hidden = DecorSettings.Default.change(Decor.DesktopHideLabel, 1)
        state.apply(view, hidden)
        assertEquals(0f, view.textSize, 0.01f)
        assertEquals(0, view.compoundDrawablePadding)
        assertEquals("Original", view.contentDescription)
        view.text = "New"
        state.apply(view, DecorSettings.Default.change(Decor.DesktopLabelSize, 120))
        assertEquals("New", view.text.toString())
        assertEquals(24f, view.textSize, 0.01f)
        assertEquals(8, view.compoundDrawablePadding)
    }

    @Test fun respectsCellAndRestoresNewHostValues() {
        val view = shortcut()
        view.layout(0, 0, 90, 200)
        val settings = DecorSettings.Default.change(Decor.DesktopIconSize, 130)
            .change(Decor.DesktopLabelSize, 80)
        state.apply(view, settings)
        assertEquals(90, view.compoundDrawables[1].bounds.width())
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, 25f)
        view.compoundDrawables[1].setBounds(0, 0, 60, 60)
        state.apply(view, settings)
        assertEquals(78, view.compoundDrawables[1].bounds.width())
        state.restore(view)
        assertEquals(60, view.compoundDrawables[1].bounds.width())
        assertEquals(25f, view.textSize, 0.01f)
    }
}
