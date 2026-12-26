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
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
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
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.model.SmartCapsuleProgressShape
import io.github.odomu.honorduo.model.StatusState
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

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
    // Attached views own their binding through the listeners below. Do not keep
    // the view tree alive from the process singleton if a vendor skips detach.
    private var bindingRef = WeakReference<Binding>(null)
    private val binding: Binding? get() = bindingRef.get()
    private var observedImage: WeakReference<ImageView>? = null
    @Volatile private var enabled = false
    private var progressStyle = Prefs.SMART_CAPSULE_PROGRESS_LINEAR
    internal class Recovery {
        var incompatible = false
            private set
        var paused = false
            private set
        private var failures = 0
        private var lastFailure = 0L

        fun resetSession() {
            failures = 0
            paused = false
        }

        fun failed(error: Throwable, now: Long): Long? {
            if (error is LinkageError || error is VirtualMachineError ||
                error is NoSuchFieldException || error is NoSuchMethodException || error is IllegalAccessException) {
                incompatible = true
            }
            if (incompatible || paused) return null
            if (now - lastFailure > 30_000L) failures = 0
            lastFailure = now
            return when (++failures) {
                1 -> 500L
                2 -> 2_000L
                else -> { paused = true; null }
            }
        }
    }
    private val recovery = Recovery()
    private val recoverTask = Runnable { onConfigChanged() }
    private var diagnosticModule: XposedModule? = null
    private var lastDiagnostic = ""
    private fun diagnostic(message: String) {
        if (!BuildConfig.DEBUG || lastDiagnostic == message) return
        lastDiagnostic = message
        runCatching { diagnosticModule?.log(4, "HonorDuoXMusic", message) }
    }
    private val syncTask = Runnable { safe { sync(true) } }
    private val retryTask = Runnable { safe { sync(false) } }
    private val tick = Runnable { safe { update() } }

    /** Visual decorations owned by this feature, relative to the native image.
     * Container spacing uses the actual drawn extent, not a player-specific rule. */
    internal fun overlayVisualBounds(view: ImageView): RectF? {
        val current = binding ?: return null
        if (!enabled || current.view !== view) return null
        return current.visualBounds()
    }

    internal fun onContentPositionChanged(view: View) {
        val current = binding ?: return
        if (current.view === view) current.syncOverlayPosition()
    }

    internal fun acceptsNativeMediaKey(key: Any?): Boolean = key == null || key == "MediaCard"
    internal fun nativeMediaVisible(activeHost: Boolean, controllerVisible: Boolean): Boolean = activeHost || controllerVisible

    internal fun matchesNativeSelection(selected: Any?, selectedUser: Int, incoming: Any?, incomingUser: Int): Boolean =
        selected is String && selected.isNotEmpty() && selected == incoming && selectedUser == incomingUser

    internal fun progressTrackWidth(viewWidth: Float, waveWidth: Float): Float {
        if (viewWidth <= 0f || !viewWidth.isFinite()) return 0f
        // Native bitmap occupies the center of its ImageView. If a skin reports
        // stretched bounds, fall back to the measured WIN visual proportion.
        return if (waveWidth.isFinite() && waveWidth in (viewWidth * .35f)..(viewWidth * .85f))
            waveWidth else viewWidth * .64f
    }

    internal data class RingGeometry(val cx: Float,val cy: Float,val radius: Float,val stroke: Float,val innerRadius: Float)
    internal fun ringDiameter(viewWidth: Float,viewHeight: Float,hostHeight: Float,density: Float): Float {
        if (!viewWidth.isFinite() || !viewHeight.isFinite() || !hostHeight.isFinite() ||
            !density.isFinite() || density <= 0f || viewWidth <= 0f || viewHeight <= 0f) return 0f
        // The ring is hosted in the whole pill; the original waveform slot remains
        // the positioning anchor. Use a larger diameter without resizing the pill.
        return if (hostHeight > viewHeight) minOf(21f*density,hostHeight*.70f,viewWidth-density)
            .coerceAtLeast(0f).roundToInt().toFloat()
        else minOf(viewWidth,viewHeight).roundToInt().toFloat()
    }


    internal fun ringGeometry(width: Float,height: Float,density: Float,wave: Boolean = false): RingGeometry? {
        if (!width.isFinite() || !height.isFinite() || !density.isFinite() ||
            density <= 0f || width <= 5*density || height <= 5*density) return null
        val stroke = minOf(1.25f*density,minOf(width,height)/8f)
        val radius = minOf(width,height)/2f - .5f*density - stroke/2f
        val inner = (if (wave) SmartCapsuleProgressShape.waveInnerCenterRadius(radius) else radius) - stroke/2f - density
        if (inner <= 0f) return null
        return RingGeometry(width/2f,height/2f,radius,stroke,inner)
    }

    internal fun ringWaveScale(width: Float,height: Float,innerRadius: Float): Float {
        if (width <= 0f || height <= 0f || innerRadius <= 0f ||
            !width.isFinite() || !height.isFinite() || !innerRadius.isFinite()) return 0f
        val corner = kotlin.math.sqrt((width/2f)*(width/2f)+(height/2f)*(height/2f))
        return (innerRadius/corner).coerceIn(0f,1f)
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
                val data = chain.getArg(0) ?: return@runCatching
                val controller = chain.thisObject ?: return@runCatching
                val incoming = native.tokenField.get(data) as? MediaSession.Token
                val owner = native.spectrumField.get(controller)
                // The vendor discards stale async MediaData from a different
                // package/user after switching songs or players. Match that same
                // native selection before replacing the progress token.
                if (native.selectedPackage != null && native.selectedUser != null &&
                    native.dataPackage != null && native.dataUser != null &&
                    !matchesNativeSelection(native.selectedPackage.get(controller),
                        native.selectedUser.getInt(controller),native.dataPackage.get(data),
                        native.dataUser.getInt(data))) return@runCatching
                handler.post {
                    safe {
                        val changed = token != incoming
                        token = incoming
                        if (owner != null) spectrum = WeakReference(owner)
                        if (changed) {
                            // Release the previous session immediately. Its destroy callback
                            // can arrive before the new card finishes its layout transition.
                            detach()
                            handler.removeCallbacks(recoverTask)
                            recovery.resetSession()
                            if (!enabled) onConfigChanged()
                        }
                        if (enabled) scheduleSync()
                    }
                }
            }
            result
        }
        n += SystemUiHook.hook(module, native.removeMedia, "honorduo-music-progress-remove") { chain ->
            val result = chain.proceed()
            runCatching { handler.post { safe {
                handler.removeCallbacks(recoverTask)
                token = null
                observedImage = null
                detach()
            } } }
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
        if (n != 4) { access = null; diagnostic("native hooks=$n"); return n }
        // Media image rebinding belongs to the progress feature, not to the
        // capsule spacing hook. It can occur after the native run-state callback.
        if (native.updateImage != null && native.recordKey != null) {
            n += SystemUiHook.hook(module,native.updateImage,"honorduo-music-progress-image") { chain ->
                val result = chain.proceed()
                runCatching {
                    val record = chain.getArg(0)
                    val owner = chain.thisObject
                    if (record != null && owner != null && native.recordKey.get(record) == "MediaCard") {
                        val image = native.image.get(owner) as? ImageView
                        if (image != null) {
                            val notifyImage = {
                                safe {
                                    val changed = observedImage?.get() !== image || spectrum?.get() !== owner
                                    observedImage = WeakReference(image)
                                    spectrum = WeakReference(owner)
                                    if (enabled && token != null && (changed ||
                                            (binding?.view !== image && image.isShown &&
                                                native.capsuleVisible.getBoolean(owner) &&
                                                !native.keyguard.getBoolean(owner) &&
                                                !handler.hasCallbacks(syncTask) && !handler.hasCallbacks(retryTask)))) {
                                        scheduleSync()
                                    }
                                }
                            }
                            if (Looper.myLooper() == Looper.getMainLooper()) notifyImage()
                            else handler.post { notifyImage() }
                        }
                    }
                }
                result
            }
        }
        // A MediaCard layout can finish after the controller's visibility event.
        // Reconcile only the native visible MediaCard and only while unbound.
        if (native.mediaLayout != null && native.layoutKey != null) {
            n += SystemUiHook.hook(module,native.mediaLayout,"honorduo-music-progress-layout-ready") { chain ->
                val result = chain.proceed()
                if (enabled && binding == null && token != null && !handler.hasCallbacks(syncTask) &&
                    !handler.hasCallbacks(retryTask)) runCatching {
                    val host = chain.thisObject as? View ?: return@runCatching
                    if (native.layoutKey.get(host) == "MediaCard" &&
                        eligibleImage()?.parent === host) scheduleSync()
                }
                result
            }
        }
        diagnostic("native hooks=$n")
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
            val requested = settings.enabled && settings.smartCapsuleMusicProgress
            if (!requested) {
                handler.removeCallbacks(recoverTask)
                recovery.resetSession()
            }
            val next = requested && access != null && !recovery.incompatible &&
                !recovery.paused && !handler.hasCallbacks(recoverTask)
            val nextStyle = Prefs.normalizeSmartCapsuleProgressStyle(settings.smartCapsuleMusicProgressStyle)
            val styleChanged = progressStyle != nextStyle
            progressStyle = nextStyle
            if (enabled == next) {
                if (next && styleChanged) {
                    if (binding != null) update() else scheduleSync()
                }
                return@safe
            }
            enabled = next; diagnostic("enabled=$next")
            if (next) scheduleSync() else detach()
        }
    }

    private inline fun safe(work: () -> Unit) {
        try { work() } catch (t: Throwable) {
            val delay = recovery.failed(t, SystemClock.elapsedRealtime())
            enabled = false
            runCatching { detach() }
            handler.removeCallbacks(recoverTask)
            if (delay != null && token != null) handler.postDelayed(recoverTask, delay)
            runCatching { SystemUiHook.log(SystemUiHook.LOG_WARN, "music progress detached: ${t.javaClass.simpleName}") }
        }
    }

    private fun scheduleSync() {
        // Coalesce on the first pending callback. Constant vendor updates must
        // not keep moving the deadline into the future.
        if (!enabled || token == null || !ScreenStateTracker.isScreenOn || !BarVisibility.shown ||
            handler.hasCallbacks(syncTask)) return
        handler.removeCallbacks(retryTask)
        handler.postDelayed(syncTask, 80L)
    }

    private fun eligibleImage(): ImageView? {
        if (!enabled || !ScreenStateTracker.isScreenOn || !BarVisibility.shown) { diagnostic("gates enabled=$enabled screen=${ScreenStateTracker.isScreenOn} bar=${BarVisibility.shown}"); return null }
        val native = access ?: return null
        val owner = spectrum?.get() ?: run { diagnostic("no spectrum owner; token=${token != null}"); return null }
        // Some native MediaCards have no top-key (observed on WIN). The native spectrum
        // controller only binds this image from the MediaCard record. Accept null, but
        // never accept a different non-null key; still require the actual visible view.
        val key = native.topKey.get(owner)
        if (native.keyguard.getBoolean(owner)) return null
        val controllerVisible = acceptsNativeMediaKey(key) && native.capsuleVisible.getBoolean(owner)
        val view = native.image.get(owner) as? ImageView ?: run { diagnostic("native image missing"); return null }
        if (!view.isAttachedToWindow || !view.isShown || view.width <= 0 || view.height <= 0) { diagnostic("image attached=${view.isAttachedToWindow} shown=${view.isShown} size=${view.width}x${view.height}"); return null }
        var node: View? = view
        var mediaHost: View? = null
        repeat(10) {
            val current = node ?: run { diagnostic("no native set ancestor"); return null }
            if (native.layoutClass?.isInstance(current) == true && native.layoutKey != null) {
                if (native.layoutKey.get(current) != "MediaCard") return null
                mediaHost = current
            }
            if (native.setClass.isInstance(current)) {
                // A current, explicitly identified native MediaCard is stronger
                // evidence than controller flags that lag during a transition.
                val active = native.activeCapsule
                val exact = active != null && mediaHost != null && active.get(current) === mediaHost
                // Either of the two native signals can lag when another
                // capsule becomes top or disappears. The exact MediaCard host
                // and attached/shown right image were already verified above.
                val shown = nativeMediaVisible(exact,controllerVisible)
                return if (native.state.getInt(current) == 0 && shown) view else null
            }
            node = current.parent as? View
        }
        return null
    }

    private fun sync(allowRetry: Boolean) {
        val image = eligibleImage() ?: run {
            detach()
            // Retry once when the actual native media card exists but has not
            // finished its transition. No retries for hidden/locked capsules.
            val owner = spectrum?.get()
            val native = access
            if (allowRetry && enabled && token != null && owner != null && native != null &&
                ScreenStateTracker.isScreenOn && BarVisibility.shown &&
                native.capsuleVisible.getBoolean(owner) && !native.keyguard.getBoolean(owner) &&
                acceptsNativeMediaKey(native.topKey.get(owner))) {
                handler.postDelayed(retryTask,240L)
            }
            return
        }
        val mediaToken = token ?: run { diagnostic("visible native image but no media token"); detach(); return }
        val existing = binding
        if (existing?.view === image && existing.token == mediaToken) { update(); return }
        detach()
        val context = StatusState.appContext() ?: run { diagnostic("no SystemUI context"); return }
        val controller = MediaController(context,mediaToken)
        val line = ProgressLine(image.resources.displayMetrics.density)
        val next = Binding(image, mediaToken, controller, line)
        bindingRef = WeakReference(next)
        image.addOnAttachStateChangeListener(next.attachListener)
        image.addOnLayoutChangeListener(next.layoutListener)
        next.attachOverlay()
        next.syncOverlayPosition()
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
        if (eligibleImage() !== current.view || token != current.token) {
            // An old media tick/callback must not cancel a newer native sync.
            detach(cancelPending = false)
            if (enabled && token != null && ScreenStateTracker.isScreenOn && BarVisibility.shown)
                scheduleSync()
            return
        }
        val state = current.state
        val playing = state?.state == PlaybackState.STATE_PLAYING
        val value = state?.let { fraction(current.duration, it.position, it.lastPositionUpdateTime,
            SystemClock.elapsedRealtime(), it.playbackSpeed, playing) }
        current.applyStyle(if (value != null) progressStyle else Prefs.SMART_CAPSULE_PROGRESS_LINEAR)
        current.line.setFraction(value)
        if (playing && value != null && value < 1f) handler.postDelayed(tick,1000L)
    }

    private fun detach(cancelPending: Boolean = true) {
        if (cancelPending) {
            handler.removeCallbacks(syncTask)
            handler.removeCallbacks(retryTask)
        }
        handler.removeCallbacks(tick)
        val current = binding ?: return
        bindingRef.clear()
        runCatching { current.controller.unregisterCallback(current.callback) }
        runCatching { current.view.removeOnAttachStateChangeListener(current.attachListener) }
        runCatching { current.view.removeOnLayoutChangeListener(current.layoutListener) }
        runCatching { current.restoreNativeWave() }
        runCatching { current.detachOverlay() }
    }

    private class Binding(val view: ImageView,val token: MediaSession.Token,val controller: MediaController,val line: ProgressLine) {
        var duration = 0L
        var state: PlaybackState? = null
        private var ringApplied = false
        private var savedScaleType: ImageView.ScaleType? = null
        private var savedMatrix: Matrix? = null
        private var matrixKey: List<Int>? = null
        private var overlayHost: View = view

        fun attachOverlay() { overlayHost.overlay.add(line) }
        fun detachOverlay() { overlayHost.overlay.remove(line) }
        private fun moveOverlayTo(target: View) {
            if (overlayHost === target) return
            overlayHost.overlay.remove(line)
            overlayHost = target
            overlayHost.overlay.add(line)
            matrixKey = null
        }
        fun syncOverlayPosition() { line.updateGeometry(view,overlayHost) }
        fun visualBounds(): RectF? = line.visualBounds(view.width.toFloat(),view.height.toFloat(),overlayHost.height.toFloat())

        // Spectrum updates repaint the same native bitmap. Fit that bitmap inside
        // the circle only on geometry/style changes, never on the spectrum tick.
        fun applyStyle(style: Int) {
            if (style == Prefs.SMART_CAPSULE_PROGRESS_LINEAR) {
                if (ringApplied) restoreNativeWave()
                return
            }
            if (!ringApplied) {
                savedScaleType = view.scaleType
                savedMatrix = Matrix(view.imageMatrix)
                ringApplied = true

            }
            line.setStyle(style)
            val host = (view.parent as? View)?.takeIf { it.height > 0 && it.width > 0 } ?: view
            moveOverlayTo(host)
            updateRingMatrix()
        }
        private fun updateRingMatrix() {
            if (!ringApplied) return
            val density = view.resources.displayMetrics.density
            val size = ringDiameter(view.width.toFloat(),view.height.toFloat(),overlayHost.height.toFloat(),density)
            val g = ringGeometry(size,size,density,line.isWaveRing) ?: return
            val d = view.drawable ?: return
            val dw = d.intrinsicWidth
            val dh = d.intrinsicHeight
            if (dw <= 0 || dh <= 0) return
            val key = listOf(view.width,view.height,view.paddingLeft,view.paddingTop,dw,dh,size.roundToInt(),if (line.isWaveRing) 1 else 0)
            if (key == matrixKey && view.scaleType == ImageView.ScaleType.MATRIX) return
            val scale = ringWaveScale(dw.toFloat(),dh.toFloat(),g.innerRadius)
            if (scale <= 0f) return
            matrixKey = key
            val m = Matrix()
            m.setScale(scale,scale)
            m.postTranslate(view.width/2f-view.paddingLeft-dw*scale/2f,view.height/2f-view.paddingTop-dh*scale/2f)
            if (view.scaleType != ImageView.ScaleType.MATRIX) view.scaleType = ImageView.ScaleType.MATRIX
            view.imageMatrix = m
            syncOverlayPosition()
        }
        fun restoreNativeWave() {
            if (!ringApplied) return
            ringApplied = false
            matrixKey = null
            val original = savedScaleType
            if (original != null && view.scaleType == ImageView.ScaleType.MATRIX) {
                view.scaleType = original
                if (original == ImageView.ScaleType.MATRIX) savedMatrix?.let { view.imageMatrix = it }
            }
            savedScaleType = null
            savedMatrix = null
            line.setStyle(Prefs.SMART_CAPSULE_PROGRESS_LINEAR)
            moveOverlayTo(view)
            syncOverlayPosition()
        }
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) { safe {
                if (binding === this@Binding) { this@Binding.state = state; update() }
            } }
            override fun onMetadataChanged(metadata: MediaMetadata?) { safe {
                if (binding === this@Binding) { duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L; update() }
            } }
            override fun onSessionDestroyed() { safe {
                if (binding === this@Binding && SmartCapsuleMusicProgressHook.token == this@Binding.token) {
                    SmartCapsuleMusicProgressHook.token = null
                    observedImage = null
                    detach()
                }
            } }
        }
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { safe { if (binding === this@Binding) detach() } }
        }
        val layoutListener = View.OnLayoutChangeListener { v,_,_,_,_,_,_,_,_ -> safe {
            if (binding === this@Binding) { updateRingMatrix(); syncOverlayPosition() }
        } }
    }

    /** Non-interactive progress decoration, anchored to the original native wave. */
    private class ProgressLine(private val density: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private var progress: Float? = null
        private var style = Prefs.SMART_CAPSULE_PROGRESS_LINEAR
        private val ring get() = style != Prefs.SMART_CAPSULE_PROGRESS_LINEAR
        val isWaveRing get() = style == Prefs.SMART_CAPSULE_PROGRESS_WAVE_RING
        private val waveTrack = Path()
        private val waveSegment = Path()
        private val waveMeasure = PathMeasure()
        private val wavePathBounds = Rect()
        private var waveProgress = -1f
        fun setStyle(value: Int) { if (style != value) { style = value; invalidateSelf() } }
        private val waveBounds = RectF()
        private var trackWidth = 0f
        private var trackCenter = 0f
        fun updateGeometry(view: ImageView,host: View) {
            if (ring) {
                val diameter = ringDiameter(view.width.toFloat(),view.height.toFloat(),host.height.toFloat(),density).roundToInt()
                if (diameter <= 0) return
                val cx = view.width/2f + if (host === view) 0f else view.left.toFloat()
                val cy = view.height/2f + if (host === view) 0f else view.top.toFloat()
                val l = (cx-diameter/2f).roundToInt()
                val t = (cy-diameter/2f).roundToInt()
                setBounds(l,t,l+diameter,t+diameter)
                invalidateSelf()
                return
            }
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
        fun visualBounds(w: Float,h: Float,hostHeight:Float): RectF? {
            if (progress == null || w <= 4*density || h <= 4*density) return null
            if (ring) {
                val size = ringDiameter(w,h,hostHeight,density)
                val g = ringGeometry(size,size,density,isWaveRing) ?: return null
                val outer = g.radius+g.stroke/2f
                return RectF(w/2f-outer,h/2f-outer,w/2f+outer,h/2f+outer)
            }
            val stroke = minOf(1.25f*density,h/7)
            val width = trackWidth.takeIf { it > 0f } ?: progressTrackWidth(w,0f)
            if (width <= stroke) return null
            val center = trackCenter.takeIf { it > 0f } ?: w/2
            return RectF(center-width/2,h-stroke*1.5f,center+width/2,h-stroke*.5f)
        }
        override fun draw(canvas: Canvas) {
            val p = progress ?: return
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 4*density || h <= 4*density) return
            if (ring) {
                val g = ringGeometry(w,h,density,isWaveRing) ?: return
                val cx = bounds.left+g.cx
                val cy = bounds.top+g.cy
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = g.stroke
                paint.color = 0x55FFFFFF
                if (isWaveRing) {
                    if (wavePathBounds != bounds) {
                        wavePathBounds.set(bounds)
                        waveTrack.reset()
                        for (i in 0..SmartCapsuleProgressShape.WAVE_SEGMENTS) {
                            val angle = -Math.PI/2 + Math.PI*2*i/SmartCapsuleProgressShape.WAVE_SEGMENTS
                            val r = SmartCapsuleProgressShape.waveRadius(g.radius,angle)
                            val x = cx + r*kotlin.math.cos(angle).toFloat()
                            val y = cy + r*kotlin.math.sin(angle).toFloat()
                            if (i == 0) waveTrack.moveTo(x,y) else waveTrack.lineTo(x,y)
                        }
                        waveTrack.close()
                        waveMeasure.setPath(waveTrack,true)
                        waveProgress = -1f
                    }
                    canvas.drawPath(waveTrack,paint)
                    if (p > 0f) {
                        paint.color = Color.WHITE
                        if (p >= 1f) canvas.drawPath(waveTrack,paint)
                        else {
                            if (waveProgress != p) {
                                waveSegment.reset()
                                waveMeasure.getSegment(0f,waveMeasure.length*p,waveSegment,true)
                                waveProgress = p
                            }
                            canvas.drawPath(waveSegment,paint)
                        }
                    }
                    paint.style = Paint.Style.FILL
                    return
                }
                canvas.drawCircle(cx,cy,g.radius,paint)
                if (p > 0f) {
                    paint.color = Color.WHITE
                    val r = g.radius
                    canvas.drawArc(cx-r,cy-r,cx+r,cy+r,-90f,360f*p,false,paint)
                }
                paint.style = Paint.Style.FILL
                return
            }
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
        val updateImage = Refl.methodNamed(spec,"updateMediaCapsuleRightImage",1)
        val recordKey = updateImage?.let { Refl.field(it.parameterTypes[0],"key") }
        val layoutClass = Refl.cls("com.hihonor.systemui.dynamicserver.view.dynamiccapsule.HnDynamicCapsuleLayout",cl)
        val mediaLayout = Refl.methodNamed(layoutClass,"onLayout",5)
        val layoutKey = Refl.field(layoutClass,"mKey")
        val activeCapsule = Refl.field(setClass,"mVisibleCapsule")
        val selectedPackage = Refl.field(media,"prevPackageName")
        val selectedUser = Refl.field(media,"mUserId")
        val dataPackage = Refl.field(mediaData,"packageName")
        val dataUser = Refl.field(mediaData,"userId")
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
