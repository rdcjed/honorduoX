/*
 * Copyright (C) 2026 HonorDuoX contributors
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * Uses the native MagicOS MediaCard path verified on WIN, and Android MediaSession
 * playback position semantics (Android Developers: system media controls).
 */
package io.github.odomu.honorduo.hook.core

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.BuildConfig
import io.github.odomu.honorduo.hook.tracker.BarVisibility
import io.github.odomu.honorduo.hook.tracker.ScreenStateTracker
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.StatusState
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * Paint a small progress line at the bottom of the existing native spectrum view.
 * No new capsule, layout/visibility mutation, notification listener or app enumeration.
 * Native media supplies the token. A callback and a 1-second tick exist ONLY while
 * the native music capsule is visible. All asynchronous entry points fail closed.
 */
internal object SmartCapsuleMusicProgressHook {
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var access: NativeAccess? = null
    private var spectrum: WeakReference<Any>? = null
    private var token: MediaSession.Token? = null
    private var binding: Binding? = null
    @Volatile private var enabled = false
    private var faulted = false
    private var diagnosticModule: XposedModule? = null
    private var lastDiagnostic = ""
    private fun diagnostic(message: String) {
        if (!BuildConfig.DEBUG || lastDiagnostic == message) return
        lastDiagnostic = message
        runCatching { diagnosticModule?.log(4, "HonorDuoXMusic", message) }
    }
    private val syncTask = Runnable { safe { sync() } }
    private val tick = Runnable { safe { update() } }

    internal fun acceptsNativeMediaKey(key: Any?): Boolean = key == null || key == "MediaCard"

    internal fun progressTrackWidth(viewWidth: Float, waveWidth: Float): Float {
        if (viewWidth <= 0f || !viewWidth.isFinite()) return 0f
        // Native bitmap occupies the center of its ImageView. If a skin reports
        // stretched bounds, fall back to the measured WIN visual proportion.
        return if (waveWidth.isFinite() && waveWidth in (viewWidth * .35f)..(viewWidth * .85f))
            waveWidth else viewWidth * .64f
    }

    internal fun fraction(duration: Long, position: Long, updated: Long, now: Long, speed: Float, playing: Boolean): Float? {
        if (duration <= 0L || position < 0L) return null
        val base = position.toDouble()
        val drift = if (playing && updated > 0L && now >= updated && speed.isFinite() && speed > 0f)
            (now - updated).toDouble() * speed else 0.0
        return ((base + drift).coerceIn(0.0, duration.toDouble()) / duration).toFloat()
    }

    fun install(module: XposedModule, cl: ClassLoader): Int {
        diagnosticModule = module
        val native = runCatching { NativeAccess(cl) }.onFailure {
            diagnostic("native symbols unavailable: ${it.javaClass.simpleName} ${it.message}")
        }.getOrNull() ?: return 0
        access = native
        var n = SystemUiHook.hook(module, native.updateMedia, "honorduo-music-progress-session") { chain ->
            val result = chain.proceed()
            runCatching {
                val data = chain.getArg(0)
                val incoming = data?.let { native.tokenField.get(it) as? MediaSession.Token }
                val owner = chain.thisObject?.let { native.spectrumField.get(it) }
                handler.post {
                    safe {
                        token = incoming
                        if (owner != null) spectrum = WeakReference(owner)
                        if (enabled) scheduleSync()
                    }
                }
            }
            result
        }
        n += SystemUiHook.hook(module, native.removeMedia, "honorduo-music-progress-remove") { chain ->
            val result = chain.proceed()
            runCatching { handler.post { safe { token = null; detach() } } }
            result
        }
        n += SystemUiHook.hook(module, native.updateRunState, "honorduo-music-progress-visible") { chain ->
            val result = chain.proceed()
            runCatching {
                val owner = chain.thisObject
                if (owner != null) {
                    // This native callback is a state transition, not a spectrum frame.
                    handler.post { safe { spectrum = WeakReference(owner); if (enabled) scheduleSync() } }
                }
            }
            result
        }
        n += SystemUiHook.hook(module, native.displayState, "honorduo-music-progress-collapse") { chain ->
            val result = chain.proceed()
            if (enabled) runCatching { handler.post { safe { scheduleSync() } } }
            result
        }
        diagnostic("native hooks=$n"); if (n != 4) { faulted = true; return n }
        ScreenStateTracker.addListener { on -> if (enabled) handler.post { safe { if (on) scheduleSync() else detach() } } }
        BarVisibility.addListener { on -> if (enabled) handler.post { safe { if (on) scheduleSync() else detach() } } }
        handler.post { safe { onConfigChanged() } }
        return n
    }

    fun onConfigChanged() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { safe { onConfigChanged() } }; return
        }
        safe {
            val settings = ModuleConfig.get()
            val next = !faulted && access != null && settings.enabled && settings.smartCapsuleMusicProgress
            if (enabled == next) return@safe
            enabled = next; diagnostic("enabled=$next")
            if (next) scheduleSync() else detach()
        }
    }

    private inline fun safe(work: () -> Unit) {
        try { work() } catch (t: Throwable) {
            if (faulted) return
            faulted = true
            enabled = false
            runCatching { detach() }
            runCatching { SystemUiHook.log(SystemUiHook.LOG_WARN, "music progress disabled: ${t.javaClass.simpleName}") }
        }
    }

    private fun scheduleSync() {
        handler.removeCallbacks(syncTask)
        if (enabled) handler.postDelayed(syncTask, 160L)
    }

    private fun eligibleImage(): ImageView? {
        if (!enabled || !ScreenStateTracker.isScreenOn || !BarVisibility.shown) { diagnostic("gates enabled=$enabled screen=${ScreenStateTracker.isScreenOn} bar=${BarVisibility.shown}"); return null }
        val native = access ?: return null
        val owner = spectrum?.get() ?: run { diagnostic("no spectrum owner; token=${token != null}"); return null }
        // Some native MediaCards have no top-key (observed on WIN). The native spectrum
        // controller only binds this image from the MediaCard record. Accept null, but
        // never accept a different non-null key; still require the actual visible view.
        val key = native.topKey.get(owner)
        if (!acceptsNativeMediaKey(key) ||
            !native.capsuleVisible.getBoolean(owner) || native.keyguard.getBoolean(owner)) { diagnostic("native media=${native.topKey.get(owner) == "MediaCard"} keyNull=${native.topKey.get(owner) == null} visible=${native.capsuleVisible.getBoolean(owner)} locked=${native.keyguard.getBoolean(owner)}"); return null }
        val view = native.image.get(owner) as? ImageView ?: run { diagnostic("native image missing"); return null }
        if (!view.isAttachedToWindow || !view.isShown || view.width <= 0 || view.height <= 0) { diagnostic("image attached=${view.isAttachedToWindow} shown=${view.isShown} size=${view.width}x${view.height}"); return null }
        var node: View? = view
        repeat(10) {
            val current = node ?: run { diagnostic("no native set ancestor"); return null }
            if (native.setClass.isInstance(current)) {
                // Same state contract used by the existing native capsule-size feature:
                // 0 = full compact pill; 1 = collapsed dot. Never paint on the dot.
                return if (native.state.getInt(current) == 0) view else { diagnostic("set state=${native.state.getInt(current)}"); null }
            }
            node = current.parent as? View
        }
        return null
    }

    private fun sync() {
        val image = eligibleImage() ?: run { detach(); return }
        val mediaToken = token ?: run { diagnostic("visible native image but no media token"); detach(); return }
        val existing = binding
        if (existing?.view === image && existing.token == mediaToken) { update(); return }
        detach()
        val context = StatusState.appContext() ?: run { diagnostic("no SystemUI context"); return }
        val controller = MediaController(context,mediaToken)
        val line = ProgressLine(image.resources.displayMetrics.density)
        val next = Binding(image, mediaToken, controller, line)
        binding = next
        image.overlay.add(line)
        line.updateGeometry(image)
        image.addOnAttachStateChangeListener(next.attachListener)
        image.addOnLayoutChangeListener(next.layoutListener)
        controller.registerCallback(next.callback,handler)
        // Only numeric duration and state; no artist/title/artwork or other sessions.
        next.duration = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        next.state = controller.playbackState
        diagnostic("attached native progress duration=${next.duration} state=${next.state?.state}"); SystemUiHook.log(SystemUiHook.LOG_INFO,"native music progress attached")
        update()
    }

    private fun update() {
        handler.removeCallbacks(tick)
        val current = binding ?: return
        if (eligibleImage() !== current.view || token != current.token) { detach(); return }
        val state = current.state
        val playing = state?.state == PlaybackState.STATE_PLAYING
        val value = state?.let { fraction(current.duration, it.position, it.lastPositionUpdateTime,
            SystemClock.elapsedRealtime(), it.playbackSpeed, playing) }
        current.line.setFraction(value)
        if (playing && value != null && value < 1f) handler.postDelayed(tick,1000L)
    }

    private fun detach() {
        handler.removeCallbacks(syncTask)
        handler.removeCallbacks(tick)
        val current = binding ?: return
        binding = null
        runCatching { current.controller.unregisterCallback(current.callback) }
        runCatching { current.view.removeOnAttachStateChangeListener(current.attachListener) }
        runCatching { current.view.removeOnLayoutChangeListener(current.layoutListener) }
        runCatching { current.view.overlay.remove(current.line) }
    }

    private class Binding(val view: ImageView,val token: MediaSession.Token,val controller: MediaController,val line: ProgressLine) {
        var duration = 0L
        var state: PlaybackState? = null
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) { safe {
                if (binding === this@Binding) { this@Binding.state = state; update() }
            } }
            override fun onMetadataChanged(metadata: MediaMetadata?) { safe {
                if (binding === this@Binding) { duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L; update() }
            } }
            override fun onSessionDestroyed() { safe {
                if (binding === this@Binding) { SmartCapsuleMusicProgressHook.token = null; detach() }
            } }
        }
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { safe { if (binding === this@Binding) detach() } }
        }
        val layoutListener = View.OnLayoutChangeListener { v,_,_,_,_,_,_,_,_ -> safe {
            if (binding === this@Binding) line.updateGeometry(view)
        } }
    }

    /** The native wave remains untouched; this is a non-interactive overlay inside its bounds. */
    private class ProgressLine(private val density: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private var progress: Float? = null
        private val waveBounds = RectF()
        private var trackWidth = 0f
        private var trackCenter = 0f
        fun updateGeometry(view: ImageView) {
            setBounds(0,0,view.width,view.height)
            val drawable = view.drawable
            waveBounds.setEmpty()
            if (drawable != null && !drawable.bounds.isEmpty) {
                waveBounds.set(drawable.bounds)
                view.imageMatrix.mapRect(waveBounds)
                waveBounds.offset(view.paddingLeft.toFloat(),view.paddingTop.toFloat())
            }
            val measured = waveBounds.width()
            val w = view.width.toFloat()
            trackWidth = progressTrackWidth(w, measured)
            trackCenter = if (measured.isFinite() && measured in (w * .35f)..(w * .85f))
                waveBounds.centerX().coerceIn(trackWidth/2,w-trackWidth/2) else w/2
            invalidateSelf()
        }
        fun setFraction(value: Float?) {
            val old = progress
            if (old == value || (old != null && value != null && abs(old-value) < .001f)) return
            progress = value
            invalidateSelf()
        }
        override fun draw(canvas: Canvas) {
            val p = progress ?: return
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 4*density || h <= 4*density) return
            val stroke = minOf(1.25f*density,h/7)
            val width = trackWidth.takeIf { it > 0f } ?: progressTrackWidth(w,0f)
            if (width <= stroke) return
            val center = trackCenter.takeIf { it > 0f } ?: w/2
            val x = bounds.left + center - width/2 + stroke/2
            val end = bounds.left + center + width/2 - stroke/2
            val y = bounds.bottom - stroke
            paint.strokeWidth = stroke
            paint.color = 0x66FFFFFF
            canvas.drawLine(x,y,end,y,paint)
            paint.color = Color.WHITE
            if (p > 0f) canvas.drawLine(x,y,x+(end-x)*p,y,paint)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Exact native symbols from the WIN SystemUI APK. Missing symbols disable this feature only. */
    private class NativeAccess(cl: ClassLoader) {
        private val media = cl.loadClass("com.android.systemui.media.HnMediaDynamicControllerImpl")
        private val mediaData = cl.loadClass("com.android.systemui.media.controls.shared.model.MediaData")
        private val spec = cl.loadClass("com.android.systemui.media.HnMediaCapsuleSpectrumController")
        val setClass = cl.loadClass("com.hihonor.systemui.dynamicserver.view.dynamiccapsule.HnDynamicCapsuleSetLayout")
        val updateMedia = media.getDeclaredMethod("updateCapsuleData", mediaData).apply { isAccessible = true }
        val removeMedia = media.getDeclaredMethod("removeCapsuleForMedia").apply { isAccessible = true }
        val updateRunState = spec.getDeclaredMethod("updateSpectrumRunState").apply { isAccessible = true }
        val displayState = setClass.getDeclaredMethod("setDisplayState", Int::class.javaPrimitiveType!!,Boolean::class.javaPrimitiveType!!).apply { isAccessible = true }
        val tokenField = mediaData.getDeclaredField("token").apply { isAccessible = true }
        val spectrumField = media.getDeclaredField("mSpectrumController").apply { isAccessible = true }
        val image = spec.getDeclaredField("mCapsuleImageView").apply { isAccessible = true }
        val capsuleVisible = spec.getDeclaredField("mIsCapsuleVisible").apply { isAccessible = true }
        val keyguard = spec.getDeclaredField("mIsKeyguardShowing").apply { isAccessible = true }
        val topKey = spec.getDeclaredField("mTopCapsuleKey").apply { isAccessible = true }
        val state = setClass.getDeclaredField("mDisplayState").apply { isAccessible = true }
    }
}
