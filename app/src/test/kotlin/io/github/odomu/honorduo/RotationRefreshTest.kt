package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.ModuleSettings
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class RotationRefreshTest {
    @Test fun unusedLandscapeVariantsDoNotRegisterUntilAttached() {
        val before = StatusBarRowManager.rowsCount()
        repeat(100) {
            val host = RecordingLayout(RuntimeEnvironment.getApplication())
            StatusBarRowManager.onInflated(host)
            assertTrue(host.tasks.isEmpty())
        }
        assertEquals(before, StatusBarRowManager.rowsCount())
    }

    @Test fun remoteSyncCoalescesAndDoesNotOverwriteNewerBroadcast() {
        val app = RuntimeEnvironment.getApplication()
        val remote = app.getSharedPreferences("rotation", Context.MODE_PRIVATE)
        val before = ModuleConfig.get()
        val listener = field(ModuleConfig::class.java, "listener") as SharedPreferences.OnSharedPreferenceChangeListener
        val publish = ModuleConfig::class.java.getDeclaredMethod("publish", ModuleSettings::class.java)
            .apply { isAccessible = true }
        val main = shadowOf(Looper.getMainLooper())
        var updates = 0
        val observer = ModuleConfig.Listener { updates++ }
        ModuleConfig.addListener(observer)
        try {
            publish.invoke(ModuleConfig, ModuleSettings().apply { enabled = true })
            remote.edit().putBoolean(Prefs.KEY_ENABLED, false).putInt(Prefs.KEY_EFFECTIVE_SCOPE, 3).commit()
            fun burst() {
                repeat(155) { listener.onSharedPreferenceChanged(remote, Prefs.KEY_EFFECTIVE_SCOPE) }
                main.idleFor(20, TimeUnit.MILLISECONDS)
            }
            burst()
            assertEquals(1, updates)
            assertEquals(3, ModuleConfig.get().effectiveScope)
            assertTrue(ModuleConfig.get().enabled)
            burst()
            assertEquals(1, updates)
            listener.onSharedPreferenceChanged(remote, Prefs.KEY_ENABLED)
            val intent = Intent(Prefs.ACTION_RELOAD).putExtra(Prefs.KEY_ENABLED, true)
            ModuleConfig::class.java.getDeclaredMethod("onReloadBroadcast", Intent::class.java)
                .apply { isAccessible = true }.invoke(ModuleConfig, intent)
            main.idleFor(20, TimeUnit.MILLISECONDS)
            assertTrue(ModuleConfig.get().enabled)
            assertEquals(1, updates)
        } finally {
            (field(ModuleConfig::class.java, "listeners") as MutableList<*>).remove(observer)
            publish.invoke(ModuleConfig, before)
        }
    }

    @Test fun detachedRowsCannotRunQueuedWorkOnReusedContainers() {
        val host = RecordingLayout(RuntimeEnvironment.getApplication())
        val battery = View(host.context)
        host.addView(battery)
        val row = StatusBarRowManager.Row(host, host, battery, StatusState(battery))
        @Suppress("UNCHECKED_CAST")
        val rows = field(StatusBarRowManager::class.java, "ROWS") as MutableList<StatusBarRowManager.Row>
        rows.add(row)
        try {
            repeat(155) { row.scheduleSync(relayout = true) }
            val pending = host.tasks.single()
            StatusBarRowManager.drop(host)
            assertFalse(host.tasks.contains(pending))
            rows.add(StatusBarRowManager.Row(host, host, battery, StatusState(battery)))
            host.layouts = 0
            pending.run()
            assertEquals(0, host.layouts)
            assertEquals(1, host.childCount)
        } finally {
            rows.removeAll { it.row === host }
        }
    }

    private class RecordingLayout(context: Context) : LinearLayout(context) {
        val tasks = mutableListOf<Runnable>()
        var layouts = 0
        override fun post(action: Runnable): Boolean = tasks.add(action)
        override fun removeCallbacks(action: Runnable): Boolean = tasks.remove(action)
        override fun requestLayout() { layouts++ }
    }

    private fun field(owner: Class<*>, name: String): Any? =
        owner.getDeclaredField(name).apply { isAccessible = true }.get(null)
}
