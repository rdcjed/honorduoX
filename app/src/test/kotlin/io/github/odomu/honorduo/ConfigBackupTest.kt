package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.net.Uri
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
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
    fun newNamesUseHonorDuoXAndOldBackupFilesStillRestore() {
        assertTrue(ConfigBackupManager.createBackupFileName().startsWith("HonorDuoX_Backup_"))
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.setDecor(Decor.Size, 80)
        val oldFile = File(context.cacheDir, "HonorDuo_Backup_20261213_155040.json")
        try {
            oldFile.writeText(ConfigBackupManager.exportToJson(context))
            store.setDecor(Decor.Size, 100)
            ConfigBackupManager.importFromJson(context, Uri.fromFile(oldFile), store)
            assertEquals(80, store.read().decor[Decor.Size])
        } finally {
            oldFile.delete()
        }
    }

    @Test
    fun appearanceSurvivesExportAndRestoreAtSliderLimits() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        var expected = DecorSettings.Default
        for (key in Decor.entries) {
            val value = if (key.default == key.range.last) key.range.first else key.range.last
            store.setDecor(key, value)
            expected = expected.change(key, value)
        }
        store.setDecor(Decor.Size, 30)
        val backup = ConfigBackupManager.exportToJson(context)
        store.setDecor(Decor.Size, 100)
        store.setDecor(Decor.Dock, 0)
        restore(context, backup)
        assertEquals(expected.change(Decor.Size, 30), ModuleSettings.fromBundle(store.read().toBundle()).decor)
    }

    @Test
    fun olderBackupsClearNewAppearanceOptions() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        for (version in 1..2) {
            store.setDecor(Decor.Bar, 1)
            store.setDecor(Decor.Colored, 1)
            restore(context, """{"version":$version,"preferences":{"status_icon_scale":92}}""")
            assertEquals(DecorSettings.Default, store.read().decor)
            assertEquals(92, context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
                .getInt(Prefs.KEY_STATUS_ICON_SCALE, 100))
        }
    }

    @Test
    fun invalidAppearanceTypeDoesNotReplaceExistingPreferences() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.setDecor(Decor.Size, 65)
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val before = prefs.all
        val failure = runCatching {
            restore(context, """{"version":2,"preferences":{"appearance_decor":1}}""")
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(before, prefs.all)
        assertEquals(65, store.read().decor[Decor.Size])
    }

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
    fun invalidOrRemovedSavedWidthDisablesAutomaticRestore() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val key = Prefs.KEY_SMALLEST_DISPLAY_WIDTH
        prefs.edit().putString(key, "460").commit()
        assertEquals(null, io.github.odomu.honorduo.model.DisplayWidthSettings.read(prefs))
        prefs.edit().putInt(key, 319).commit()
        assertEquals(null, io.github.odomu.honorduo.model.DisplayWidthSettings.read(prefs))
        prefs.edit().putInt(key, 460).commit()
        assertEquals(460, io.github.odomu.honorduo.model.DisplayWidthSettings.read(prefs))
        prefs.edit().remove(key).commit()
        assertEquals(null, io.github.odomu.honorduo.model.DisplayWidthSettings.read(prefs))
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
        assertEquals(Prefs.STACK_STYLE_ROWS, legacy.selectedStackStyle)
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
    fun stackPickerPreservesOrderAndRestoresEveryStyle() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        val styles = io.github.odomu.honorduo.ui.component.signalStyles.map { it.first }
        assertEquals(listOf(1, 0, 2, 3, 4, 5, 6, 7, 8, 9), styles)
        for (style in styles) {
            store.setOutsideSignalStack(true, style)
            store.setOutsideSignalStack(false)
            store.setOutsideSignalStack(true)
            store.setMobileSignalPosition(false)
            store.setMobileSignalPosition(true)
            val backup = ConfigBackupManager.exportToJson(context)
            store.setOutsideSignalStack(true, (style + 1) % styles.size)
            restore(context, backup)
            val restored = ModuleSettings.fromBundle(store.read().toBundle())
            assertEquals(style, restored.selectedStackStyle)
            assertEquals(style != Prefs.STACK_STYLE_DOTS, restored.screenshotSignal)
            assertTrue(restored.stackedSignal)
        }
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
    fun blackAndPurpleSurviveBackupAndConfigDelivery() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.setBatteryIconColor(Prefs.ICON_COLOR_BLACK)
        store.setWifiIconColor(Prefs.ICON_COLOR_PURPLE)
        store.setBluetoothIconColor(Prefs.ICON_COLOR_BLACK)
        store.setBluetoothDeviceIconColor(Prefs.ICON_COLOR_PURPLE)
        val colors = listOf(Decor.Normal, Decor.Fast, Decor.Super, Decor.Ultra, Decor.BarColor)
        colors.forEach { store.setDecor(it, Prefs.ICON_COLOR_PURPLE) }
        val backup = ConfigBackupManager.exportToJson(context)
        colors.forEach { store.setDecor(it, Prefs.ICON_COLOR_SYSTEM) }
        store.setBatteryIconColor(Prefs.ICON_COLOR_SYSTEM)
        store.setWifiIconColor(Prefs.ICON_COLOR_SYSTEM)
        store.setBluetoothIconColor(Prefs.ICON_COLOR_SYSTEM)
        store.setBluetoothDeviceIconColor(Prefs.ICON_COLOR_SYSTEM)
        restore(context, backup)
        val restored = ModuleSettings.fromBundle(store.read().toBundle())
        assertEquals(0xff000000.toInt(), StatusIconPalette.presetColor(restored.batteryIconColor))
        assertEquals(0xff9c5cff.toInt(), StatusIconPalette.presetColor(restored.wifiIconColor))
        assertEquals(Prefs.ICON_COLOR_BLACK, restored.bluetoothIconColor)
        assertEquals(Prefs.ICON_COLOR_PURPLE, restored.bluetoothDeviceIconColor)
        colors.forEach { assertEquals(Prefs.ICON_COLOR_PURPLE, restored.decor[it]) }
        assertEquals(Prefs.ICON_COLOR_RED, DecorSettings.read("normal=8")[Decor.Normal])
    }

    @Test
    fun restoresNewPaletteForAllStatusIconsAndIncludesBatteryInConfigDelivery() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.setBatteryIconColor(Prefs.ICON_COLOR_YELLOW)
        store.setWifiIconColor(Prefs.ICON_COLOR_ORANGE)
        store.setBluetoothIconColor(Prefs.ICON_COLOR_RED)
        store.setBluetoothDeviceIconColor(Prefs.ICON_COLOR_YELLOW)
        val backup = ConfigBackupManager.exportToJson(context)
        store.setBatteryIconColor(Prefs.ICON_COLOR_SYSTEM)
        store.setWifiIconColor(Prefs.ICON_COLOR_SYSTEM)
        store.setBluetoothIconColor(Prefs.ICON_COLOR_SYSTEM)
        store.setBluetoothDeviceIconColor(Prefs.ICON_COLOR_SYSTEM)
        restore(context, backup)
        val restored = ModuleSettings.fromBundle(store.read().copy().toBundle())
        val applied = ModuleSettings.defaults()
        assertTrue(applied.applyKeyFrom(restored, Prefs.KEY_BATTERY_ICON_COLOR))
        assertEquals(Prefs.ICON_COLOR_YELLOW, applied.batteryIconColor)
        assertEquals(0xfffff2ab.toInt(), StatusIconPalette.presetColor(restored.batteryIconColor))
        assertEquals(0xffee7800.toInt(), StatusIconPalette.presetColor(restored.wifiIconColor))
        assertEquals(0xfff44336.toInt(), StatusIconPalette.presetColor(restored.bluetoothIconColor))
        assertEquals(0xfffff2ab.toInt(), StatusIconPalette.presetColor(restored.bluetoothDeviceIconColor))
        assertEquals(Prefs.ICON_COLOR_SYSTEM, Prefs.normalizeIconColor(1))
        assertEquals(Prefs.ICON_COLOR_SYSTEM, Prefs.normalizeIconColor(99))
    }

    @Test
    fun authorPresetRestoresEveryBundledParameterAndPreservesInstallationState() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val store = SettingsStore(context)
        prefs.edit().clear().putString(Prefs.KEY_IGNORE_UPDATE_VERSION, "9.9.9")
            .putBoolean("app_first_launch", false).putInt("obsolete_parameter", 1).commit()
        store.setWifiIconColor(Prefs.ICON_COLOR_RED)
        store.setBatteryIconColor(Prefs.ICON_COLOR_ORANGE)
        setLauncherIconHidden(context, true)
        val bundled = context.resources.openRawResource(R.raw.author_config).bufferedReader().use { it.readText() }
        val expected = org.json.JSONObject(bundled).getJSONObject("preferences")

        ConfigBackupManager.applyAuthorConfig(context, store)

        expected.keys().forEach { key -> assertEquals(key, expected.get(key), prefs.all[key]) }
        assertFalse(prefs.contains("obsolete_parameter"))
        assertEquals("9.9.9", prefs.getString(Prefs.KEY_IGNORE_UPDATE_VERSION, ""))
        assertFalse(prefs.getBoolean("app_first_launch", true))
        assertTrue(isLauncherIconHidden(context))
        assertEquals(480, store.getSmallestDisplayWidth())
        assertEquals("5x8", prefs.getString("launcher_workspace_grid", ""))
        assertEquals("5x7", prefs.getString("launcher_folder_grid", ""))
        val restored = store.read()
        assertEquals(Prefs.ICON_COLOR_SYSTEM, restored.wifiIconColor)
        assertTrue(restored.showMobileIndicator)
        assertEquals(Prefs.SIGNAL_OUT_RING, restored.signalMode)
        assertEquals(Prefs.STACK_STYLE_PULSE, restored.stackStyle)
        assertEquals(600, restored.decor[Decor.SpeedWeight])
        assertEquals(4, restored.decor[Decor.SpeedMode])
        assertEquals(8, restored.decor[Decor.BtDeviceShape])
        assertTrue(restored.decor.on(Decor.Dock))
        assertEquals(24, restored.decor[Decor.DockGapX])
        assertTrue(restored.decor.on(Decor.ChargeColors))
        assertEquals(Prefs.ICON_COLOR_SYSTEM, store.read().batteryIconColor)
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

    @Test
    fun malformedBackupCannotReplacePreferencesOrOverwriteRecovery() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean(Prefs.KEY_ENABLED, true).commit()
        val recovery = File(context.noBackupFilesDir, ConfigBackupManager.RECOVERY_FILE)
        recovery.writeText("previous")
        val before = prefs.all
        for (bad in listOf(
            """{"preferences":{"status_icon_scale":92}}{"preferences":{}}""",
            """{"preferences":{"status_icon_scale":92}}trailing""",
            """{"preferences":{"status_icon_scale":92}}""" + "\u0000",
            """{"preferences":{"status_icon_scale":92,"unknown":"""" + "x".repeat(4 * 1024 * 1024) + "\"}}",
            """{"package":"another.app","preferences":{"status_icon_scale":92}}""",
            """{"package":null,"preferences":{"status_icon_scale":92}}""",
            """{"package":"${context.packageName}","preferences":{"unknown":true}}""",
            """{"preferences":{"unknown":1}}""",
            """{"preferences":{"enabled":true}}""",
            """{"preferences":{"launcher_workspace_grid":"999x999"}}""",
            """{"preferences":{}}""",
            """{"preferences":{"enabled":"false"}}""",
            """{"preferences":{"app_language":true}}""",
            """{"preferences":{"appearance_decor":"dock=oops"}}""",
            """{"preferences":{"appearance_decor":"dock=2"}}""",
            """{"preferences":{"smallest_display_width":-1}}""",
            """{"preferences":{"status_icon_scale":121}}""",
            """{"preferences":{"app_language":12}}""",
            """{"preferences":{"enabled":true},"launcherIconHidden":"bad"}""",
            """{"preferences":{"enabled":true},"types":{"enabled":"long"}}""",
            """{"preferences":{"items":["a",1]}}""",
            """{"preferences":{"${Prefs.styledKey(Prefs.KEY_SHOW_WIFI, Prefs.STYLE_CAPSULE)}":3}}""",
        )) {
            assertTrue(bad.take(100), runCatching { restore(context, bad) }.isFailure)
            assertEquals(before, prefs.all)
            assertEquals("previous", recovery.readText())
        }
    }

    @Test
    fun oldPackageNamesAndGridOnlyBackupsRemainImportable() {
        val context = RuntimeEnvironment.getApplication()
        for (owner in listOf("io.github.odomu.honorduo", "com.honor.duo")) {
            assertEquals(1, restore(context, """{"package":"$owner","preferences":{"launcher_workspace_grid":"5x7"}}"""))
            assertEquals("5x7", SettingsStore(context).readLauncherGrid().workspace?.storedValue())
        }
    }

    @Test
    fun explicitBackupOfFreshInstallCanRestoreDefaults() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val defaults = ConfigBackupManager.exportToJson(context)
        prefs.edit().putBoolean(Prefs.KEY_ENABLED, false).commit()
        assertEquals(0, restore(context, defaults))
        assertTrue(prefs.all.isEmpty())
        assertTrue(SettingsStore(context).read().enabled)
    }

    @Test
    fun recoveryPreservesItsSourceOnFailureAndCanBeUndone() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putInt(Prefs.KEY_STATUS_ICON_SCALE, 78).commit()
        restore(context, """{"version":2,"preferences":{"status_icon_scale":95}}""")
        val recovery = File(context.noBackupFilesDir, ConfigBackupManager.RECOVERY_FILE)
        val original = recovery.readText()
        val failure = runCatching {
            ConfigBackupManager.restorePrevious(context, store) { error("offline") }
        }
        assertEquals("offline", failure.exceptionOrNull()?.message)
        assertEquals(95, prefs.getInt(Prefs.KEY_STATUS_ICON_SCALE, 0))
        assertEquals(original, recovery.readText())
        ConfigBackupManager.restorePrevious(context, store)
        assertEquals(78, prefs.getInt(Prefs.KEY_STATUS_ICON_SCALE, 0))
        ConfigBackupManager.restorePrevious(context, store)
        assertEquals(95, prefs.getInt(Prefs.KEY_STATUS_ICON_SCALE, 0))
    }

    @Test
    fun failureAfterWriteRollsBackAndLeavesOneUsableBackup() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putInt(Prefs.KEY_APP_LANGUAGE, 2).putLong("value", 2L)
            .putStringSet("set", setOf("a", "b")).commit()
        val before = prefs.all
        val failure = runCatching {
            ConfigBackupManager.applyAuthorConfig(context, SettingsStore(context)) {
                assertFalse(prefs.contains("set"))
                error("simulated apply failure")
            }
        }.exceptionOrNull()
        assertEquals("simulated apply failure", failure?.message)
        assertEquals(before, prefs.all)
        val recovery = File(context.noBackupFilesDir, ConfigBackupManager.RECOVERY_FILE)
        val saved = recovery.readText()
        prefs.edit().clear().putInt(Prefs.KEY_APP_LANGUAGE, 1).commit()
        restore(context, saved)
        assertEquals(before, prefs.all)
        assertEquals(1, org.json.JSONObject(recovery.readText()).getJSONObject("preferences")
            .getInt(Prefs.KEY_APP_LANGUAGE))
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
