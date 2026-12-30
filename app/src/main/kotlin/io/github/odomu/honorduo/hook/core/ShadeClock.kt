package io.github.odomu.honorduo.hook.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.hook.tracker.ScreenStateTracker
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.StatusAppearance
import java.lang.ref.WeakReference
import java.lang.reflect.Method

/** Only the left panel's clock. Never change the shared SystemUI time precision. */
internal object ShadeClock {
    private const val TAG = "HonorDuoX-ShadeClock"
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var owner = WeakReference<Any>(null)
    private var render: Method? = null
    private var ticker: ShadeClockTicker? = null

    // Keyguard exclusions can change while the cached appearance stays the same.
    internal fun secondsEnabled(a: StatusAppearance = ModuleConfig.appearance()): Boolean =
        a.shadeSeconds && ScopeTracker.panelExclusions(a.effectiveScope) and Prefs.SCOPE_BIT_SHADE == 0

    // MagicOS keeps the notification header on screen during a swipe in either direction.
    // Let the native header animation hide it before restoring the minute-only clock.
    internal fun shouldShowSeconds(
        screenOn: Boolean = ScreenStateTracker.isScreenOn,
        enabled: Boolean = secondsEnabled(),
    ): Boolean = screenOn && enabled && (ScopeTracker.shadeActive || ScopeTracker.panelSwiping)

    fun install(module: XposedModule, cl: ClassLoader, interactor: String): Int {
        val header = Refl.cls(interactor, cl) ?: return 0
        val getter = Refl.methodNamed(header, "getClockTime", 0) ?: return 0
        val util = Refl.cls("com.android.systemui.utils.HwNotchUtils", cl) ?: return 0
        val flag = Boolean::class.javaPrimitiveType!!
        render = Refl.method(util, "getDateTime", Context::class.java, flag, flag, flag) ?: return 0
        val count = SystemUiHook.hook(module, getter, "honorduo-shade-clock") { chain ->
            val result = chain.proceed()
            chain.thisObject?.let { bind(it) }
            result
        }
        // A minute / timezone change also writes to this flow. Reapply after
        // the header's own collector, without touching other clocks or dates.
        val mapper = Refl.cls("${interactor}\$special\$\$inlined\$map\$1\$2", cl) ?: return count
        val emit = Refl.methodNamed(mapper, "emit", 2) ?: return count
        return count + SystemUiHook.hook(module, emit, "honorduo-shade-clock-minute") { chain ->
            val result = chain.proceed()
            if (shouldShowSeconds()) {
                main.post { ticker?.refresh() }
            }
            result
        }
    }

    fun bind(header: Any) {
        if (render == null) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { bind(header) }
            return
        }
        if (owner.get() === header) return
        owner = WeakReference(header)
        ticker?.setActive(false)
        ticker = null
        update()
    }

    fun update() {
        if (render == null) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { update() }
            return
        }
        val active = shouldShowSeconds()
        if (active && ticker == null) {
            val header = owner.get() ?: return
            ticker = runCatching { createTicker(header) }.onFailure {
                Log.w(TAG, "Unsupported notification clock, keeping native time", it)
            }.getOrNull()
        }
        ticker?.setActive(active)
    }

    // MagicOS exposes its header time as a ReadonlyStateFlow<String>. Use the
    // host's own formatter and only the backing state of that particular clock.
    private fun createTicker(header: Any): ShadeClockTicker? {
        fun field(obj: Any, name: String) = Refl.get(Refl.field(obj.javaClass, name), obj)
        val host = field(header, "appContext") as? Context ?: return null
        val context = host.applicationContext ?: host
        val flow = field(header, "clockTime") ?: return null
        val state = field(flow, "\$\$delegate_0") ?: return null
        val read = Refl.method(state.javaClass, "getValue") ?: return null
        if (read.invoke(state) !is String) return null
        val write = Refl.method(state.javaClass, "setValue", Any::class.java) ?: return null
        val target = WeakReference(state)
        val format = render ?: return null
        return ShadeClockTicker(main) { seconds ->
            val current = target.get() ?: return@ShadeClockTicker false
            val time = format.invoke(null, context, seconds, false, true) as? String
                ?: return@ShadeClockTicker false
            if (time.isBlank()) return@ShadeClockTicker false
            if (read.invoke(current) != time) write.invoke(current, time)
            true
        }
    }
}

/** Main thread only. A second boundary is scheduled only after a successful draw. */
internal class ShadeClockTicker(
    private val handler: Handler,
    private val display: (Boolean) -> Boolean,
) : Runnable {
    private var active = false

    fun setActive(value: Boolean) {
        if (value == active) return
        active = value
        if (value) run() else {
            handler.removeCallbacks(this)
            show(false)
        }
    }

    fun refresh() {
        if (active) {
            handler.removeCallbacks(this)
            run()
        }
    }

    override fun run() {
        if (!active) return
        if (!show(true)) {
            setActive(false)
            return
        }
        // A flow observer can synchronously close or replace the header during show().
        if (active && !handler.hasCallbacks(this)) {
            handler.postDelayed(this, 1000L - System.currentTimeMillis() % 1000L)
        }
    }

    private fun show(seconds: Boolean) = runCatching { display(seconds) }.getOrDefault(false)
}
