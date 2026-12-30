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
    fun restoresSquareControlCardsIndependentlyOfNotificationCorners() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.setDecor(Decor.PanelSurface, 1)
        store.setDecor(Decor.PanelRadius, 0)
        store.setDecor(Decor.PanelTransparency, 80)
        store.setDecor(Decor.ShadeCardStyle, 1)
        store.setDecor(Decor.ShadeCardRadius, 16)
        val backup = ConfigBackupManager.exportToJson(context)
        assertTrue(backup.contains("panelRadius=0"))
        store.setDecor(Decor.PanelSurface, 0)
        store.setDecor(Decor.PanelRadius, 48)
        store.setDecor(Decor.PanelTransparency, 0)
        store.setDecor(Decor.ShadeCardRadius, 0)
        restore(context, backup)
        val restored = ModuleSettings.fromBundle(store.read().toBundle()).decor
        assertTrue(restored.on(Decor.PanelSurface))
        assertEquals(0, restored[Decor.PanelRadius])
        assertEquals(80, restored[Decor.PanelTransparency])
        assertTrue(restored.on(Decor.ShadeCardStyle))
        assertEquals(16, restored[Decor.ShadeCardRadius])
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

    @Test fun resaveKeepsFutureFieldsWithoutReactivatingLegacyOptions() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        val raw = "futureKey=1;panelSurface=1;speedBold=1;panelTopTransparency=70;more=-4"
        restore(context, """{"preferences":{"appearance_decor":"$raw"}}""")
        store.setDecor(Decor.PanelRadius, 0)
        store.setDecor(Decor.SpeedWeight, 400)
        store.setDecor(Decor.PanelSurface, 0)
        store.setWidgetColor(Decor.WidgetStart, 0x13579B, 61)
        store.setWidgetColor(Decor.BoardEnd, 0x2468AC, 72)
        val exported = ConfigBackupManager.exportToJson(context)
        assertTrue(exported.contains("futureKey=1"))
        assertTrue(exported.contains("more=-4"))
        assertFalse(exported.contains("speedBold="))
        assertFalse(exported.contains("panelTopTransparency="))
        restore(context, exported)
        assertEquals(0, store.read().decor[Decor.PanelRadius])
        assertEquals(400, store.read().decor[Decor.SpeedWeight])
        assertEquals(0x13579B, store.read().decor[Decor.WidgetStart])
        assertEquals(72, store.read().decor[Decor.BoardTransparency])
        assertFalse(store.read().decor.on(Decor.PanelSurface))
    }

    @Test fun duplicateAppearanceKeysDoNotReplaceCurrentOrRecoverySettings() {
        val context = RuntimeEnvironment.getApplication()
        val store = SettingsStore(context)
        store.setDecor(Decor.PanelRadius, 13)
        restore(context, """{"preferences":{"appearance_decor":"panelRadius=8"}}""")
        for (key in listOf("panelRadius", "futureKey", "speedBold")) {
            val raw = "$key=1;$key=0"
            val failure = runCatching { restore(context, """{"preferences":{"appearance_decor":"$raw"}}""") }
            assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
            assertEquals(8, store.read().decor[Decor.PanelRadius])
        }
        ConfigBackupManager.restorePrevious(context, store)
        assertEquals(13, store.read().decor[Decor.PanelRadius])
    }

    @Test fun exportedStaleValuesAreRepairedWithoutEditingTheSource() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putInt("status_icon_scale", 121).putString("launcher_workspace_grid", "5x5")
            .putBoolean("shade_seconds", true).putInt("smallest_display_width", 319).commit()
        val before = prefs.all
        val changes = linkedSetOf<String>()
        val saved = ConfigBackupManager.exportToJson(context, changes)
        assertEquals(before, prefs.all)
        assertEquals(setOf("status_icon_scale", "launcher_workspace_grid", "smallest_display_width"), changes)
        prefs.edit().clear().putString("launcher_workspace_grid", "5x7")
            .putInt("smallest_display_width", 420).commit()
        assertEquals(2, restore(context, saved))
        assertEquals(120, prefs.getInt("status_icon_scale", 0))
        assertEquals("5x7", prefs.getString("launcher_workspace_grid", null))
        assertEquals(420, prefs.getInt("smallest_display_width", 0))
        assertTrue(prefs.getBoolean("shade_seconds", false))
        ConfigBackupManager.restorePrevious(context, SettingsStore(context))
        assertFalse(prefs.contains("shade_seconds"))
        assertEquals("5x7", prefs.getString("launcher_workspace_grid", null))
    }

    @Test fun existingFullBackupAcceptsOldScaleAndSkipsInvalidGrid() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val root = org.json.JSONObject(ConfigBackupManager.exportToJson(context))
        root.getJSONObject("preferences").put("status_icon_scale", 37)
            .put("launcher_folder_grid", "2x3").put("shade_seconds", true)
        prefs.edit().putString("launcher_folder_grid", "4x6").commit()
        restore(context, root.toString())
        assertEquals(50, prefs.getInt("status_icon_scale", 0))
        assertEquals("4x6", prefs.getString("launcher_folder_grid", null))
        assertTrue(prefs.getBoolean("shade_seconds", false))
    }

    @Test fun unknownOnlySnapshotRoundTripsWithoutResettingUserSettings() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean("legacy_unread_value", true).commit()
        val saved = ConfigBackupManager.exportToJson(context)
        assertEquals(1, restore(context, saved))
        prefs.edit().clear().putBoolean(Prefs.KEY_ENABLED, false).commit()
        restore(context, saved)
        assertTrue(prefs.getBoolean("legacy_unread_value", false))
        assertFalse(prefs.getBoolean(Prefs.KEY_ENABLED, true))
    }

    @Test fun oneObsoleteAppearanceValueDoesNotDiscardOtherOptionsOrAllowDuplicates() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(DecorSettings.KEY, "boardRadius=90;widgetRadius=0;future=19").commit()
        val changes = linkedSetOf<String>()
        val json = ConfigBackupManager.exportToJson(context, changes)
        assertTrue("boardRadius" in changes)
        restore(context, json)
        assertEquals("widgetRadius=0;future=19", prefs.getString(DecorSettings.KEY, null))
        val bad = org.json.JSONObject(json)
        bad.getJSONObject("preferences").put(DecorSettings.KEY, "boardRadius=90;boardRadius=14")
        val failure = runCatching { restore(context, bad.toString()) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException && failure.message.orEmpty().contains("boardRadius"))
        assertEquals("widgetRadius=0;future=19", prefs.getString(DecorSettings.KEY, null))
    }

    @Test fun badTypeNamesTheKeyBeforeAnExportOrRestoreCanWrite() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val clean = org.json.JSONObject(ConfigBackupManager.exportToJson(context))
        clean.getJSONObject("preferences").put("enabled", "false")
        val error = runCatching { restore(context, clean.toString()) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException && error.message.orEmpty().contains("enabled"))
        prefs.edit().putString("enabled", "false").commit()
        val exportError = runCatching { ConfigBackupManager.exportToJson(context) }.exceptionOrNull()
        assertTrue(exportError is IllegalArgumentException && exportError.message.orEmpty().contains("enabled"))
    }

    @Test fun failedSecondImportPreservesThePreviousUndoPoint() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val store = SettingsStore(context)
        prefs.edit().clear().putInt(Prefs.KEY_STATUS_ICON_SCALE, 78).commit()
        restore(context, """{"preferences":{"status_icon_scale":95}}""")
        val file = File(context.noBackupFilesDir, ConfigBackupManager.RECOVERY_FILE)
        val undo = file.readText()
        val failure = runCatching {
            ConfigBackupManager.applyAuthorConfig(context, store) { error("offline") }
        }
        assertEquals("offline", failure.exceptionOrNull()?.message)
        assertEquals(95, prefs.getInt(Prefs.KEY_STATUS_ICON_SCALE, 0))
        assertEquals(undo, file.readText())
        ConfigBackupManager.restorePrevious(context, store)
        assertEquals(78, prefs.getInt(Prefs.KEY_STATUS_ICON_SCALE, 0))
    }

    @Test fun undoRestoresTheExactLocalSnapshotIncludingLegacyAndRepeatedOptions() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        for (raw in listOf(null, "boardRadius=21;boardRadius=17")) {
            prefs.edit().clear().putBoolean("legacy_unread_value", true).putString(DecorSettings.KEY, raw).commit()
            val before = prefs.all
            restore(context, """{"preferences":{"status_icon_scale":95}}""")
            ConfigBackupManager.restorePrevious(context, SettingsStore(context))
            assertEquals(before, prefs.all)
        }
    }

    @Test fun duplicateJsonKeysAreRejectedBeforeWriting() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putInt(Prefs.KEY_STATUS_ICON_SCALE, 78).commit()
        val file = File(context.noBackupFilesDir, ConfigBackupManager.RECOVERY_FILE)
        file.writeText("previous")
        for (json in listOf(
            """{"preferences":{"status_icon_scale":81,"status_icon_scale":95}}""",
            """{"preferences":{"status_icon_scale":81,"status_icon_scal\u0065":95}}""",
            """{"preferences":{},"preferences":{"status_icon_scale":95}}""",
            """{"preferences":{"status_icon_scale":95,"a":1},"types":{"a":"long","a":"float"}}""",
        )) {
            assertTrue(runCatching { restore(context, json) }.isFailure)
            assertEquals(78, prefs.getInt(Prefs.KEY_STATUS_ICON_SCALE, 0))
            assertEquals("previous", file.readText())
        }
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
