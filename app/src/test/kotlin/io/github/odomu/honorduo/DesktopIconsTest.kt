package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.widget.TextView
import io.github.odomu.honorduo.hook.launcher.DesktopIcons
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
        val settings = DecorSettings.Default.change(Decor.DesktopIconRadius, 40)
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
        state.updateCorners(view, icon, 40f, local = true)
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
        state.updateCorners(view, icon, -1f, local = true)
        assertFalse(state.owns(icon))
        state.draw(canvas) { icon.draw(canvas) }
        assertEquals(Color.BLUE, bitmap.getPixel(45, 32))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun zeroSquaresThemedBitmapAndOffRestoresItsTransparency() {
        val key = Decor.DesktopIconRadius
        val square = DecorSettings.Default.change(key, 0)
        assertEquals(-1, DecorSettings.Default[key])
        assertEquals(0, DecorSettings.read(square.encode())[key])
        assertEquals("", square.change(key, key.default).encode())
        val view = shortcut()
        val source = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val ink = android.graphics.Paint().apply { color = Color.BLUE }
        Canvas(source).drawRoundRect(8f, 8f, 72f, 72f, 20f, 20f, ink)
        val icon = BitmapDrawable(view.resources, source).apply { setBounds(0, 0, 80, 80) }
        val result = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        for (radius in listOf(0f, 40f, 0f, -1f)) {
            result.eraseColor(Color.TRANSPARENT)
            state.updateCorners(view, icon, radius, local = true)
            state.draw(canvas) { icon.draw(canvas) }
            for (x in listOf(9, 70)) for (y in listOf(9, 70)) {
                assertEquals(if (radius == 0f) Color.BLUE else Color.TRANSPARENT, result.getPixel(x, y))
                assertEquals(Color.TRANSPARENT, source.getPixel(x, y))
            }
            assertEquals(Color.BLUE, result.getPixel(40, 40))
            assertEquals(Color.TRANSPARENT, result.getPixel(5, 5))
        }
    }

    @Test fun repeatedLayoutsDoNotAccumulateOrWriteAgain() {
        val view = shortcut()
        val original = view.typeface
        val settings = DecorSettings.Default.change(Decor.DesktopIconSize, 125)
            .change(Decor.DesktopLabelSize, 80).change(Decor.DesktopLabelWeight, 700)
            .change(Decor.DesktopLabelGap, -3).change(Decor.DesktopIconRadius, 32)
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
