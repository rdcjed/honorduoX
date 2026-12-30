package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
        val save = canvas.save()
        canvas.clipOutPath(path)
        canvas.drawColor(Color.BLUE)
        canvas.restoreToCount(save)
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(42, 2))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(117, 77))
        assertEquals(Color.BLUE, bitmap.getPixel(80, 40))
        assertEquals(Color.BLUE, bitmap.getPixel(42, 96))
        assertEquals(Color.BLUE, bitmap.getPixel(125, 5))
        state.apply(view, settings.change(Decor.DesktopIconSize, 75))
        assertSame(path, state.corners)
        canvas.clipOutPath(path)
        canvas.drawColor(Color.RED)
        assertEquals(Color.RED, bitmap.getPixel(42, 2))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(52, 2))
        state.apply(view, DecorSettings.Default)
        assertNull(state.corners)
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
