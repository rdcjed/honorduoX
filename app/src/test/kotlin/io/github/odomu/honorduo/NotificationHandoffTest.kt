package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Rect
import android.view.View
import io.github.odomu.honorduo.hook.statusbar.NotificationDecor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.LEGACY)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class NotificationHandoffTest {
    private fun host() = View(RuntimeEnvironment.getApplication())

    @Test
    fun suppressesNativeRowAgainAfterHostResetsItsClipBeforeDrawing() {
        val view = host()
        val clip = NotificationDecor.NativeClip()
        clip.hide(view)
        assertEquals(Rect(), view.clipBounds)

        val vendorClip = Rect(2, 0, 120, 30)
        view.clipBounds = vendorClip
        clip.hide(view)
        clip.hide(view) // Another pre-draw must not forget the vendor's geometry.
        assertEquals(Rect(), view.clipBounds)
        clip.restore(view)
        assertEquals(vendorClip, view.clipBounds)
    }

    @Test
    fun restoresUnclippedHostAndNeverOverridesAClipTheVendorAlreadyRestored() {
        val view = host()
        val clip = NotificationDecor.NativeClip()
        clip.hide(view)
        clip.restore(view)
        assertNull(view.clipBounds)

        clip.hide(view)
        val vendorClip = Rect(0, 0, 70, 20)
        view.clipBounds = vendorClip
        clip.restore(view)
        assertEquals(vendorClip, view.clipBounds)
    }
}
