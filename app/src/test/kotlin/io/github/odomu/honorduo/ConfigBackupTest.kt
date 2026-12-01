package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.net.Uri
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.manager.ConfigBackupManager
import io.github.odomu.honorduo.ui.manager.SettingsStore
import io.github.odomu.honorduo.ui.manager.isLauncherIconHidden
import io.github.odomu.honorduo.ui.manager.setLauncherIconHidden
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
