package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.net.Uri
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import io.github.odomu.honorduo.ui.manager.ConfigBackupManager
import io.github.odomu.honorduo.ui.manager.SettingsStore
import io.github.odomu.honorduo.ui.manager.isLauncherIconHidden
import io.github.odomu.honorduo.ui.manager.setLauncherIconHidden
import io.github.odomu.honorduo.ui.render.StatusIconPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ConfigBackupTest {
    @Test
    fun restoresBothStylesAndAllPreferenceTypes() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val ring = Prefs.styledKey(Prefs.KEY_SHOW_WIFI, Prefs.STYLE_RING)
        val capsule = Prefs.styledKey(Prefs.KEY_SHOW_WIFI, Prefs.STYLE_CAPSULE)
        prefs.edit().clear()
            .putBoolean(ring, true)
            .putBoolean(capsule, false)
            .putBoolean(Prefs.KEY_SHADE_LUNAR, true)
            .putInt(Prefs.KEY_APP_LANGUAGE, 2)
            .putString(Prefs.KEY_CLOCK_TIME_PATTERN, "HH:mm:ss")
            .putInt(Prefs.KEY_SMALLEST_DISPLAY_WIDTH, 427)
            .putString(Prefs.KEY_FONT_PATH, "/storage/emulated/0/example/font.ttf")
            .putFloat("test_float", 2f)
            .putLong("test_long", 7L)
            .putStringSet("test_set", setOf("a", "b"))
            .commit()
        setLauncherIconHidden(context, true)
        val expected = prefs.all
        val backup = ConfigBackupManager.exportToJson(context)
        prefs.edit().clear().putBoolean("stale_setting", true).commit()
        setLauncherIconHidden(context, false)

        assertEquals(expected.size, restore(context, backup))
        assertEquals(expected, prefs.all)
        assertEquals(427, SettingsStore(context).getSmallestDisplayWidth())
        assertEquals("/storage/emulated/0/example/font.ttf", SettingsStore(context).read().fontPath)
        assertTrue(isLauncherIconHidden(context))
    }

    @Test
    fun acceptsVersionOneBackupsWithoutChangingTheLauncherState() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(Prefs.KEY_SHADE_LUNAR, true).commit()
        setLauncherIconHidden(context, false)

        val restored = restore(context, """{"version":1,"preferences":{"shade_weather":true}}""")

        assertEquals(1, restored)
        assertTrue(prefs.getBoolean(Prefs.KEY_SHADE_WEATHER, false))
        assertFalse(prefs.contains(Prefs.KEY_SHADE_LUNAR))
        assertFalse(isLauncherIconHidden(context))
    }

    @Test
    fun restoresOriginalSignalAndKeepsItsStyleWhenSwitchingPositions() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        restore(context, """{"version":1,"preferences":{"enabled":true,"screenshot_signal":true}}""")

        val legacy = store.read()
        assertEquals(Prefs.SIGNAL_IN_RING, legacy.signalMode)
        assertFalse(legacy.stackedSignal)
        assertTrue(StatusAppearance.of(legacy).stackedOut())

        store.setMobileSignalPosition(false)
        val inside = store.read()
        assertFalse(StatusAppearance.of(inside).signalOutOfRing)
        assertFalse(inside.screenshotSignal)

        store.setMobileSignalPosition(true)
        assertTrue(store.read().screenshotSignal)
        store.setOutsideSignalStack(false)
        val disabled = store.read()
        assertEquals(Prefs.SIGNAL_OUT_RING, disabled.signalMode)
        assertEquals(Prefs.STACK_STYLE_ROWS, disabled.stackStyle)
        assertFalse(disabled.stackedSignal)
        assertFalse(disabled.screenshotSignal)

        store.setOutsideSignalStack(true)
        assertTrue(store.read().screenshotSignal)
        store.setOutsideSignalStack(true, Prefs.STACK_STYLE_DOTS)
        val dots = store.read()
        assertTrue(dots.stackedSignal)
        assertFalse(dots.screenshotSignal)
        assertEquals(Prefs.STACK_STYLE_DOTS, dots.stackStyle)
    }

    @Test
    fun restoresIndependentWifiAndBluetoothPaletteChoices() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.setWifiIconColor(Prefs.ICON_COLOR_SKY_BLUE)
        store.setBluetoothIconColor(Prefs.ICON_COLOR_DEEP_BLUE)
        store.setBluetoothDeviceIconColor(Prefs.ICON_COLOR_PINK)
        val backup = ConfigBackupManager.exportToJson(context)
        store.setWifiIconColor(Prefs.ICON_COLOR_SYSTEM)
        store.setBluetoothIconColor(Prefs.ICON_COLOR_SYSTEM)
        store.setBluetoothDeviceIconColor(Prefs.ICON_COLOR_SYSTEM)

        restore(context, backup)
        val settings = ModuleSettings.fromBundle(store.read().toBundle())
        assertEquals(Prefs.ICON_COLOR_SKY_BLUE, settings.wifiIconColor)
        assertEquals(Prefs.ICON_COLOR_DEEP_BLUE, settings.bluetoothIconColor)
        assertEquals(Prefs.ICON_COLOR_PINK, settings.bluetoothDeviceIconColor)
        val appearance = StatusAppearance.of(settings)
        assertEquals(0xff0c80f6.toInt(), StatusIconPalette.color(appearance.wifiIconColor, appearance, -1))
        assertEquals(0xff005fb5.toInt(), StatusIconPalette.color(appearance.bluetoothIconColor, appearance, -1))
        assertEquals(0xffef4999.toInt(), StatusIconPalette.color(appearance.bluetoothDeviceIconColor, appearance, -1))
    }

    @Test
    fun restoresAndResetsSeparateTimeColors() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        val darkColor = 0xff66ccff.toInt()
        val lightColor = 0xff125588.toInt()
        store.setClockTimeColor(true, darkColor)
        store.setClockTimeColor(false, lightColor)
        val backup = ConfigBackupManager.exportToJson(context)
        store.resetRoleColors()
        assertEquals(0, store.read().clockTimeColorOnDark)
        assertEquals(0, store.read().clockTimeColorOnLight)

        restore(context, backup)
        val appearance = StatusAppearance.of(ModuleSettings.fromBundle(store.read().toBundle()))
        assertEquals(darkColor, appearance.clockTimeColor(true, -1))
        assertEquals(lightColor, appearance.clockTimeColor(false, -1))
    }

    private fun restore(context: Context, json: String): Int {
        val file = File.createTempFile("backup", ".json", context.cacheDir)
        return try {
            file.writeText(json)
            ConfigBackupManager.importFromJson(context, Uri.fromFile(file), SettingsStore(context))
        } finally {
            file.delete()
        }
    }
}
