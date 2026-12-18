package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import io.github.odomu.honorduo.hook.core.StatusBluetoothDrawable
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.render.BluetoothMark
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BluetoothIconTest {
    @Test fun allStylesAreDistinctAndStayInBounds() {
        val mark = BluetoothMark()
        val sheet = Bitmap.createBitmap(384, 240, Bitmap.Config.ARGB_8888)
        val gallery = Canvas(sheet)
        gallery.drawColor(Color.WHITE)
        val rendered = mutableSetOf<List<Int>>()
        fun sample(id: Int, connected: Boolean, device: Boolean) {
            val image = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            if (device) mark.drawDevice(canvas, 24f, 24f, 32f, id)
            else mark.draw(canvas, 24f, 24f, 32f, id, connected)
            val pixels = IntArray(48 * 48)
            image.getPixels(pixels, 0, 48, 0, 0, 48, 48)
            assertTrue(pixels.count { it != 0 } > 70)
            for (i in pixels.indices) if (pixels[i] != 0)
                assertTrue(i % 48 in 8..39 && i / 48 in 8..39)
            assertTrue("Duplicate style $id, device=$device connected=$connected", rendered.add(pixels.toList()))
            val x = if (device) id else id % 4 + if (connected) 4 else 0
            val y = if (device) 4 else id / 4
            gallery.drawBitmap(image, x * 48f, y * 48f, null)
        }
        for (id in Decor.BtShape.range) {
            sample(id, false, false)
            sample(id, true, false)
        }
        for (id in 1..Decor.BtDeviceShape.range.last) sample(id, false, true)
        if (java.lang.Boolean.getBoolean("render.dump")) {
            java.io.File("build/bluetooth-icons.png").outputStream().use {
                sheet.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test fun deviceStylePreservesBatteryPixelsAndOriginalMode() {
        val bitmap = Bitmap.createBitmap(88, 60, Bitmap.Config.ARGB_8888)
        for (y in 10..49) for (x in 12..51) bitmap.setPixel(x, y, Color.RED)
        for (y in 16..49) for (x in 58..79) bitmap.setPixel(x, y, Color.GREEN)
        val drawable = StatusBluetoothDrawable(
            BitmapDrawable(RuntimeEnvironment.getApplication().resources, bitmap), true, false, true)
        drawable.setBounds(0, 0, 88, 60)
        val s = ModuleSettings.defaults().apply { enabled = true; bluetoothDeviceIconColor = 0 }
        for (id in Decor.BtDeviceShape.range.reversed()) {
            s.decor = s.decor.change(Decor.BtDeviceShape, id)
            val target = Bitmap.createBitmap(88, 60, Bitmap.Config.ARGB_8888)
            drawable.drawWith(Canvas(target), StatusAppearance.of(s))
            for (y in 0 until 60) for (x in 54..87) assertEquals(bitmap.getPixel(x,y), target.getPixel(x,y))
            if (id == 0) assertTrue(bitmap.sameAs(target))
            else assertNotEquals(Color.RED, target.getPixel(30, 30))
        }
    }

    @Test fun recognizesOnlyCompleteDeviceAndBatteryResources() {
        for (name in listOf("ic_hnstatusbar_earphone_battery50", "ic_hnstatusbar_earservices_battery100",
            "ic_hnstatusbar_loudspeaker_battery20", "ic_hnstatusbar_bluetooth_battery10",
            "stat_sys_data_bluetooth_register_battery1"))
            assertTrue(StatusBluetoothDrawable.hasDeviceAndBattery(name))
        for (name in listOf("ic_hnstatusbar_bluetooth_battery_level50", "ic_hnstatusbar_magicpencil_battery20",
            "ic_hnstatusbar_earphone_battery", "stat_sys_data_bluetooth_unregister_battery_bg"))
            assertFalse(StatusBluetoothDrawable.hasDeviceAndBattery(name))
    }

    @Test fun oldStylesKeepTheirIndicesAndDeviceChoiceIsIndependent() {
        for (style in 0..3) {
            val d = DecorSettings.read("btShape=$style")
            assertEquals(0, d[Decor.BtDeviceShape])
            val next = d.change(Decor.BtDeviceShape, 7)
            assertEquals(style, next[Decor.BtShape])
            assertEquals(next, DecorSettings.read(next.encode()))
        }
    }
}
