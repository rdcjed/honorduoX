package io.github.odomu.honorduo.hook.statusbar

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.github.odomu.honorduo.hook.core.SystemUiHook

/** Keeps the user's percentage preference even after the native icon has been hidden. */
internal object BatteryPercentVisibility {
    private const val HONOR = "battery_percent_switch"
    private const val HONOR_INSIDE = "battery_percent_switch_in"
    private const val AOSP = "status_bar_show_battery_percent"
    @Volatile private var initialized = false
    @Volatile private var visible: Boolean? = null

    fun read(context: Context): Boolean? {
        if (!initialized) initialize(context)
        return visible
    }

    @Synchronized
    private fun initialize(context: Context) {
        if (initialized) return
        val resolver = (context.applicationContext ?: context).contentResolver
        fun setting(key: String) = runCatching { Settings.System.getInt(resolver, key, -1) }.getOrDefault(-1)
        fun reload() = resolve(setting(HONOR), setting(HONOR_INSIDE), setting(AOSP))
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                val next = reload()
                if (next == visible) return
                visible = next
                SystemUiHook.invalidateHosts()
            }
        }
        for (key in listOf(HONOR, HONOR_INSIDE, AOSP)) {
            runCatching { resolver.registerContentObserver(Settings.System.getUriFor(key), false, observer) }
        }
        visible = reload()
        initialized = true
    }

    /** Honor uses its own toggle; AOSP often reports zero even while Honor shows a number. */
    internal fun resolve(honor: Int, inside: Int, aosp: Int): Boolean? = when {
        honor in 0..1 -> honor == 1
        inside == 1 -> true
        aosp in 0..1 -> aosp == 1
        else -> null
    }
}
