package io.github.odomu.honorduo.hook.core

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import androidx.core.content.ContextCompat
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.model.DisplayWidthRestore
import io.github.odomu.honorduo.model.DisplayWidthSettings
import io.github.odomu.honorduo.model.Prefs
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Restores the saved width in SystemUI without starting the settings app or running a polling service. */
internal object DisplayWidthHook {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private val pending = AtomicBoolean(false)
    @Volatile private var preferences: SharedPreferences? = null
    @Volatile private var restore: DisplayWidthRestore? = null
    private var lastFailure: String? = null

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == Prefs.KEY_SMALLEST_DISPLAY_WIDTH) request()
    }

    fun install(module: XposedModule) {
        runCatching {
            val prefs = module.getRemotePreferences(Prefs.NAME)
            preferences = prefs
            prefs.registerOnSharedPreferenceChangeListener(listener)
        }.onFailure { Log.w(Prefs.TAG, "Cannot watch the saved display width", it) }
    }

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext ?: context
        restore = DisplayWidthRestore(
            savedWidth = { preferences?.let(DisplayWidthSettings::read) },
            displaySize = { currentSize(app) },
            applyDensity = { density -> platform.setDensity(density) },
        )
        runCatching {
            ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) { request() }
            }, IntentFilter().apply {
                addAction(Intent.ACTION_LOCKED_BOOT_COMPLETED)
                addAction(Intent.ACTION_BOOT_COMPLETED)
                addAction(Intent.ACTION_USER_UNLOCKED)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { Log.w(Prefs.TAG, "Cannot watch display startup events", it) }
        // Bounded startup checks cover a late framework connection and vendor startup resets.
        // After 90 seconds nothing is scheduled; settings and boot events are the only triggers.
        val main = Handler(Looper.getMainLooper())
        for (delay in longArrayOf(0L, 1_000L, 3_000L, 8_000L, 20_000L, 45_000L, 90_000L)) {
            main.postDelayed({ request() }, delay)
        }
    }

    private fun request() {
        val controller = restore ?: return
        pending.set(true)
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            pending.set(false)
            try {
                val changed = controller.restore()
                if (changed != null) Log.i(Prefs.TAG, "Restored saved display density to $changed dpi")
                lastFailure = null
            } catch (failure: Throwable) {
                val cause = (failure as? java.lang.reflect.InvocationTargetException)?.targetException ?: failure
                val detail = cause.toString()
                if (lastFailure != detail) Log.w(Prefs.TAG, "Cannot restore the saved display width", cause)
                lastFailure = detail
            } finally {
                running.set(false)
                if (pending.get()) request()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun currentSize(context: Context): DisplayWidthRestore.DisplaySize? {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val metrics = DisplayMetrics()
        display.getRealMetrics(metrics)
        return DisplayWidthRestore.DisplaySize(metrics.widthPixels, metrics.heightPixels, platform.density())
    }

    private val platform by lazy { PlatformDensity() }

    /** Calls the privileged window service as SystemUI; no additional root prompt or shell is needed. */
    private class PlatformDensity {
        private val int = Int::class.javaPrimitiveType!!
        private val global = Class.forName("android.view.WindowManagerGlobal")
        private val manager = checkNotNull(Refl.method(global, "getWindowManagerService")).invoke(null)
        private val window = Class.forName("android.view.IWindowManager")
        private val getDensity = checkNotNull(Refl.method(window, "getBaseDisplayDensity", int))
        private val setDensity = checkNotNull(Refl.method(window, "setForcedDisplayDensityForUser", int, int, int))
        private val currentUser = checkNotNull(Refl.method(ActivityManager::class.java, "getCurrentUser"))

        fun density(): Int = (getDensity.invoke(manager, Display.DEFAULT_DISPLAY) as Number).toInt()
        fun setDensity(value: Int) {
            val user = (currentUser.invoke(null) as Number).toInt()
            setDensity.invoke(manager, Display.DEFAULT_DISPLAY, value, user)
        }
    }
}
