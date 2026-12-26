package io.github.odomu.honorduo.hook.tracker

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager
import io.github.odomu.honorduo.model.*
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Main thread owns subscribers and deltas. Only one counter read can be in flight per generation. */
internal object SpeedSampler {
    interface Listener { fun onSpeed(value: Speed?) }
    private val clients = WeakHashMap<Listener, Boolean>()
    private val main = Handler(Looper.getMainLooper())
    private val worker = java.util.concurrent.ThreadPoolExecutor(
        0, 1, 10, TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(),
        Executors.defaultThreadFactory()
    )
    private var connectivity: ConnectivityManager? = null
    private var options = DecorSettings.Default
    private var meter: SpeedMeter? = null
    private val tick = Runnable { poll() }

    init {
        ScreenStateTracker.addListener { main.post { sync() } }
        BarVisibility.addListener { main.post { sync() } }
    }

    fun subscribe(client: Listener, context: Context, settings: DecorSettings) {
        connectivity = (context.applicationContext ?: context).getSystemService(ConnectivityManager::class.java)
        clients[client] = true
        if (!options.sameSpeedSampling(settings)) {
            options = settings
            stop()
        }
        sync()
    }

    fun unsubscribe(client: Listener) {
        clients.remove(client)
        sync()
    }

    private fun needed() = clients.isNotEmpty() && ScreenStateTracker.isScreenOn &&
        BarVisibility.shown && !StatusBarRowManager.suppressed

    private fun stop() {
        main.removeCallbacks(tick)
        val hadMeter = meter != null
        meter = null
        if (clients.isEmpty()) connectivity = null
        if (hadMeter) dispatch(null)
    }

    private fun dispatch(value: Speed?) {
        // A detached view may unsubscribe or replace the meter from its callback.
        val generation = meter
        for (listener in clients.keys.toList()) {
            if (meter !== generation) break
            if (clients.containsKey(listener)) runCatching { listener.onSpeed(value) }
        }
    }

    private fun sync() {
        if (!needed()) stop()
        else if (meter == null) {
            meter = SpeedMeter()
            main.post(tick)
        }
    }

    private fun poll() {
        if (!needed()) return stop()
        val active = meter ?: return
        val config = options
        val cm = connectivity
        worker.execute {
            val counters = runCatching { read(cm, config[Decor.Network]) }.getOrNull()
            main.post {
                if (active === meter) {
                    if (!needed()) stop()
                    else {
                        val value = active.sample(counters, config)
                        dispatch(value)
                        if (active === meter && needed()) {
                            main.postDelayed(tick, config[Decor.Interval] * 1000L)
                        } else if (active === meter) stop()
                    }
                }
            }
        }
    }

    private fun read(cm: ConnectivityManager?, scope: Int): Counters? {
        val network = cm?.activeNetwork ?: return null
        if (scope != 0) {
            val transport = if (scope == 1) NetworkCapabilities.TRANSPORT_WIFI
                else NetworkCapabilities.TRANSPORT_CELLULAR
            if (cm.getNetworkCapabilities(network)?.hasTransport(transport) != true) return null
        }
        return Counters(network.networkHandle, SystemClock.elapsedRealtime(),
            TrafficStats.getTotalTxBytes(), TrafficStats.getTotalRxBytes())
    }
}
