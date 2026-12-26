package io.github.odomu.honorduo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import io.github.odomu.honorduo.hook.core.BtBatteryHook
import io.github.odomu.honorduo.hook.core.StatusBluetoothDrawable
import io.github.odomu.honorduo.hook.core.StatusBluetoothDrawable.DeviceArtwork
import io.github.odomu.honorduo.model.BluetoothStyles
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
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
    @Test fun proxyAccessTracksHostPermissionAndStopsAfterRevocation() {
        val context = object : android.content.ContextWrapper(RuntimeEnvironment.getApplication()) {
            var allowed = false
            override fun checkSelfPermission(permission: String): Int {
                assertEquals(android.Manifest.permission.BLUETOOTH_CONNECT, permission)
                return if (allowed) android.content.pm.PackageManager.PERMISSION_GRANTED
                    else android.content.pm.PackageManager.PERMISSION_DENIED
            }
        }
        assertFalse(BtBatteryHook.canConnect(context))
        context.allowed = true
        assertTrue(BtBatteryHook.canConnect(context))
        context.allowed = false
        assertFalse(BtBatteryHook.canConnect(context))
    }

    @Test fun disconnectedOrConflictingRoutesNeverUseAnotherHeadsetsBattery() {
        val devices = listOf("earbuds", "watch")
        val none = emptyList<String>()
        assertNull(BtBatteryHook.selectHeadset(devices, devices, listOf("watch"), "earbuds"))
        assertNull(BtBatteryHook.selectHeadset(devices, listOf("removed"), none, "watch"))
        assertNull(BtBatteryHook.selectHeadset(listOf("watch"), none, none, "earbuds"))
        assertEquals("earbuds", BtBatteryHook.selectHeadset(devices.reversed(), none, listOf("earbuds"), "watch"))
    }

    @Test fun fallbackSelectsOnlyTheRoutedHeadsetAndNeverGuessesBetweenDevices() {
        val both = listOf("first", "second")
        val none = emptyList<String>()
        assertEquals("second", BtBatteryHook.selectHeadset(both, none, listOf("second"), "first"))
        assertEquals("first", BtBatteryHook.selectHeadset(both, listOf("first"), listOf("second"), "second"))
        assertEquals("second", BtBatteryHook.selectHeadset(both, none, none, "second"))
        assertNull(BtBatteryHook.selectHeadset(both, none, none, null))
        assertNull(BtBatteryHook.selectHeadset(both, none, both, "first"))
        assertNull(BtBatteryHook.selectHeadset(both, none, listOf("gone"), null))
        assertEquals("first", BtBatteryHook.selectHeadset(listOf("first"), none, none, null))
        assertNull(BtBatteryHook.selectHeadset(none, none, none, null))
    }

    private class Controller(@JvmField var mIsBluetoothEarBattery: Boolean, @JvmField var mBluetoothBatteryLevel: Int)
    private class LegacyController(@JvmField var mBluetoothBatteryLevel: Int)
    private class Policy(@JvmField var mBluetooth: Any?)

    @Test fun invalidHeadsetFlagOverridesCachedPercentageAndLegacyControllersStillWork() {
        val controller = Controller(true, 12)
        val policy = Policy(controller)
        assertEquals(12, BtBatteryHook.readLevel(policy))
        controller.mIsBluetoothEarBattery = false
        assertNull(BtBatteryHook.readLevel(policy))
        policy.mBluetooth = null
        assertNull(BtBatteryHook.readLevel(policy))
        policy.mBluetooth = LegacyController(0)
        assertEquals(0, BtBatteryHook.readLevel(policy))
        policy.mBluetooth = LegacyController(101)
        assertEquals(-1, BtBatteryHook.readLevel(policy))
    }

    @Test fun sameBluetoothDrawableCanBeShownAgainWithoutReloadingTheResource() {
        val icon = StatusBluetoothDrawable(ColorDrawable(Color.BLUE), false, true)
        icon.setBounds(0, 0, 32, 32)
        val s = ModuleSettings.defaults().apply { enabled = true; bluetoothIconColor = 0 }
        for (hide in listOf(true, false, true, false)) {
            s.hideBluetoothIcon = hide
            val image = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            icon.drawWith(Canvas(image), StatusAppearance.of(s))
            assertEquals(if (hide) Color.TRANSPARENT else Color.BLUE, image.getPixel(16, 16))
        }
    }

    @Test fun lowBatteryColorsDeviceAndBatteryTogetherWithoutSeparateReading() {
        val s = ModuleSettings.defaults().apply {
            enabled = true
            btBatteryMode = 0
            bluetoothDeviceIconColor = Prefs.ICON_COLOR_SKY_BLUE
            decor = decor.change(Decor.BtAlert, 1)
        }
        val icon = StatusBluetoothDrawable(ColorDrawable(Color.WHITE), true, false, DeviceArtwork.WithBattery)
        icon.setBounds(0, 0, 88, 60)
        for (shape in Decor.BtDeviceShape.range) {
            s.decor = s.decor.change(Decor.BtDeviceShape, shape)
            for (level in listOf(21, 20, 0, -1, 60)) {
                val image = Bitmap.createBitmap(88, 60, Bitmap.Config.ARGB_8888)
                icon.drawWith(Canvas(image), StatusAppearance.of(s), level)
                val expected = if (level in 0..20) 0xfff44336.toInt() else 0xff0c80f6.toInt()
                assertEquals(expected, image.getPixel(70, 30))
                val artworkColor = when {
                    level in 0..20 -> expected
                    shape == BluetoothStyles.NEON -> 0xff08aba9.toInt()
                    shape == BluetoothStyles.CANDY -> 0xffe95579.toInt()
                    else -> expected
                }
                assertTrue((0 until 54).any { x -> (0 until 60).any { y -> image.getPixel(x, y) == artworkColor } })
            }
        }
    }

    @Test fun allStylesAreDistinctAndStayInBounds() {
        val mark = BluetoothMark()
        val sheet = Bitmap.createBitmap(480, 240, Bitmap.Config.ARGB_8888)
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

    @Test fun deviceStylePreservesBatteryPixelsIncludingInFormerOriginalMode() {
        val bitmap = Bitmap.createBitmap(88, 60, Bitmap.Config.ARGB_8888)
        for (y in 10..49) for (x in 12..51) bitmap.setPixel(x, y, Color.RED)
        for (y in 16..49) for (x in 58..79) bitmap.setPixel(x, y, Color.GREEN)
        val drawable = StatusBluetoothDrawable(
            BitmapDrawable(RuntimeEnvironment.getApplication().resources, bitmap), true, false,
            StatusBluetoothDrawable.deviceArtwork("ic_hnstatusbar_earphone_battery50"))
        drawable.setBounds(0, 0, 88, 60)
        val s = ModuleSettings.defaults().apply { enabled = true; bluetoothDeviceIconColor = 0 }
        for (id in Decor.BtDeviceShape.range.reversed()) {
            s.decor = s.decor.change(Decor.BtDeviceShape, id)
            val target = Bitmap.createBitmap(88, 60, Bitmap.Config.ARGB_8888)
            drawable.drawWith(Canvas(target), StatusAppearance.of(s))
            for (y in 0 until 60) for (x in 54..87) assertEquals(bitmap.getPixel(x,y), target.getPixel(x,y))
            assertNotEquals(Color.RED, target.getPixel(30, 30))
        }
    }

    @Test fun classifiesKnownResourcesWithoutReplacingBatteryLayersOrBadges() {
        for (name in listOf("ic_hnstatusbar_earphone_battery50", "ic_hnstatusbar_earservices_battery100",
            "ic_hnstatusbar_loudspeaker_battery20", "ic_hnstatusbar_bluetooth_battery10",
            "stat_sys_data_bluetooth_register_battery1", "ic_hnstatusbar_bluetooth_device_default"))
            assertEquals(name, DeviceArtwork.WithBattery, StatusBluetoothDrawable.deviceArtwork(name))
        assertEquals(DeviceArtwork.Standalone,
            StatusBluetoothDrawable.deviceArtwork("stat_sys_data_bluetooth_voice_id_connected"))
        for (name in listOf("ic_hnstatusbar_bluetooth_battery_level50", "ic_hnstatusbar_magicpencil_battery20",
            "ic_hnstatusbar_earphone_battery", "stat_sys_data_bluetooth_unregister_battery_bg",
            "stat_sys_data_bluetooth_voice_battery_level1", "stat_sys_data_bluetooth_voice_id_registered",
            "ic_hnstatusbar_bluetooth_device_unknown"))
            assertEquals(name, DeviceArtwork.Original, StatusBluetoothDrawable.deviceArtwork(name))
    }

    @Test fun standaloneArtworkUsesChosenShapeWithoutChangingOriginalOrUnknownResources() {
        val source = Bitmap.createBitmap(56, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val settings = ModuleSettings.defaults().apply { enabled = true; bluetoothDeviceIconColor = 0 }
        fun draw(entry: String, choice: Int): Bitmap {
            settings.decor = settings.decor.change(Decor.BtDeviceShape, choice)
            val drawable = StatusBluetoothDrawable(
                BitmapDrawable(RuntimeEnvironment.getApplication().resources, source), true, false,
                StatusBluetoothDrawable.deviceArtwork(entry))
            drawable.setBounds(0, 0, source.width, source.height)
            return Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888).also {
                drawable.drawWith(Canvas(it), StatusAppearance.of(settings))
            }
        }
        val entry = "stat_sys_data_bluetooth_voice_id_connected"
        val custom = draw(entry, 1)
        assertTrue((0 until custom.width).any { x -> custom.getPixel(x, 30) != 0 })
        assertEquals(0, custom.getPixel(0, 0))
        assertNotEquals(Color.RED, custom.getPixel(28, 30))
        assertFalse(custom.sameAs(draw(entry, 5)))
        assertTrue(custom.sameAs(draw(entry, 0)))
        assertTrue(custom.sameAs(draw(entry, 7)))
        assertTrue(source.sameAs(draw("stat_sys_data_bluetooth_voice_battery_level1", 1)))
        assertTrue(source.sameAs(draw("stat_sys_data_bluetooth_voice_id_registered", 1)))
    }

    @Test fun defaultMagicOsArtworkKeepsItsRightHandBatteryPlaceholder() {
        val bitmap = Bitmap.createBitmap(71, 60, Bitmap.Config.ARGB_8888)
        for (y in 9..51) for (x in 4..35) bitmap.setPixel(x, y, Color.RED)
        for (y in 9..51) for (x in 41..63) bitmap.setPixel(x, y, Color.GREEN)
        val drawable = StatusBluetoothDrawable(
            BitmapDrawable(RuntimeEnvironment.getApplication().resources, bitmap), true, false,
            StatusBluetoothDrawable.deviceArtwork("ic_hnstatusbar_bluetooth_device_default"))
        drawable.setBounds(0, 0, 71, 60)
        val settings = ModuleSettings.defaults().apply {
            enabled = true
            bluetoothDeviceIconColor = 0
            decor = decor.change(Decor.BtDeviceShape, 2)
        }
        val rendered = Bitmap.createBitmap(71, 60, Bitmap.Config.ARGB_8888)
        drawable.drawWith(Canvas(rendered), StatusAppearance.of(settings))
        for (y in 0 until 60) for (x in 37 until 71) assertEquals(bitmap.getPixel(x, y), rendered.getPixel(x, y))
        assertNotEquals(Color.RED, rendered.getPixel(19, 30))
    }

    @Test fun pickerOrderMatchesApprovedRowsAndOldValuesResolveSafely() {
        assertEquals(listOf(0, 3, 4, 5, 6, 8, 10, 11), BluetoothStyles.symbolOrder)
        assertEquals(listOf(1, 8, 9, 2, 3, 4, 5, 6), BluetoothStyles.deviceOrder)
        for (id in listOf(1, 2, 7, 9)) assertEquals(0, BluetoothStyles.symbol(id))
        for (id in BluetoothStyles.symbolOrder) assertEquals(id, BluetoothStyles.symbol(id))
        for (id in BluetoothStyles.deviceOrder) {
            assertEquals(id, BluetoothStyles.device(id))
            assertEquals(id, DecorSettings.read("btDeviceShape=$id")[Decor.BtDeviceShape])
        }
        assertEquals(1, BluetoothStyles.device(0))
        assertEquals(1, BluetoothStyles.device(7))
    }

    @Test fun colorfulDevicesKeepTheirArtworkColorsWithCustomTint() {
        for ((id, colors) in listOf(
            BluetoothStyles.NEON to listOf(0xff6372f4.toInt(), 0xff08aba9.toInt(), 0xff9956dc.toInt()),
            BluetoothStyles.CANDY to listOf(0xffe95579.toInt(), 0xff1189c5.toInt()),
        )) {
            val s = ModuleSettings.defaults().apply {
                enabled = true
                bluetoothDeviceIconColor = Prefs.ICON_COLOR_SKY_BLUE
                decor = decor.change(Decor.BtDeviceShape, id)
            }
            val icon = StatusBluetoothDrawable(ColorDrawable(Color.WHITE), true, false, DeviceArtwork.Standalone)
            icon.setTint(Color.BLACK)
            icon.setBounds(0, 0, 48, 48)
            val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            icon.drawWith(Canvas(bitmap), StatusAppearance.of(s), 60)
            val pixels = IntArray(48 * 48)
            bitmap.getPixels(pixels, 0, 48, 0, 0, 48, 48)
            for (color in colors) assertTrue("Missing artwork color $color for $id", color in pixels)
        }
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
