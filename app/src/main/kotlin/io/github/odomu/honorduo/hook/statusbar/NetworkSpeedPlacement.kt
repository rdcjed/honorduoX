package io.github.odomu.honorduo.hook.statusbar

import android.graphics.Canvas
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.Speed
import io.github.odomu.honorduo.model.SpeedMode
import io.github.odomu.honorduo.model.sameSpeedSampling
import io.github.odomu.honorduo.model.speedMode
import io.github.odomu.honorduo.ui.render.SpeedLayout
import io.github.odomu.honorduo.hook.tracker.SpeedSampler
import kotlin.math.ceil
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import io.github.odomu.honorduo.model.Prefs
import io.github.odomu.honorduo.ui.view.GlyphView
import io.github.odomu.honorduo.ui.view.StandaloneBatteryView
import java.lang.ref.WeakReference

/** Maps the painted edge to the overlay, including scaling of the view and its parents. */
internal class SpeedAnchor {
    private val transform = Matrix()
    private val point = FloatArray(2)
    private val bounds = Rect()

    // The overlay can be inset or scaled independently of the status bar window.
    fun centerX(host: View): Float = edgeX(host, host.rootView, Prefs.NETWORK_SPEED_CENTER)

    fun edgeX(host: View, anchor: View, position: Int): Float {
        val x = when (position) {
            Prefs.NETWORK_SPEED_LEFT_TOP -> if (anchor is TextView) {
                BarClockManager.blockInkLeft(anchor, bounds)
            } else anchor.paddingLeft.toFloat()
            Prefs.NETWORK_SPEED_RIGHT_TOP -> when (anchor) {
                is StandaloneBatteryView -> anchor.batteryInkRight
                is GlyphView -> anchor.batteryInkRight.takeIf { it > 0f } ?: anchor.width.toFloat()
                else -> (anchor.width - anchor.paddingRight).toFloat()
            }
            else -> anchor.width / 2f
        }
        transform.reset()
        anchor.transformMatrixToGlobal(transform)
        host.transformMatrixToLocal(transform)
        point[0] = x
        point[1] = 0f
        transform.mapPoints(point)
        return point[0]
    }
}

/** Some ROMs describe a centered circular camera as a narrow, full-height reserved column. */
internal fun speedCutoutTop(cutout: Rect, position: Int, windowCenter: Float): Int {
    if (position != Prefs.NETWORK_SPEED_CENTER || cutout.top != 0 ||
        cutout.left >= windowCenter || cutout.right <= windowCenter ||
        cutout.width() <= 0 || cutout.height() <= cutout.width()
    ) return cutout.top
    // Estimate the clear band from the diameter and equal space above and below the lens.
    return (cutout.height() - cutout.width()) / 2
}

/** Draws the current native reading in the top band while its producer stays attached. */
internal class NetworkSpeedPlacement(row: View, text: TextView) :
    View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener, SpeedSampler.Listener {

    private val rowRef = WeakReference(row)
    private val textRef = WeakReference(text)
    private val label = SpeedLabel()
    private val speedAnchor = SpeedAnchor()
    private val hostLocation = IntArray(2)
    private val anchorLocation = IntArray(2)
    private val ink = Rect()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val capsuleIds = listOf("dynamic_capsule", "status_capsule_container", "colored_capsule_parent")
        .map { row.resources.getIdentifier(it, "id", "com.android.systemui") }.filter { it != 0 }

    private var position = Prefs.NETWORK_SPEED_SYSTEM
    private var observer: ViewTreeObserver? = null
    private var watcher: TextWatcher? = null
    private var singleLine: String? = null
    private var overlayHost: View? = null
    private var nativeParams: ViewGroup.LayoutParams? = null
    private var nativeWidth = 0
    private var nativeTextAlpha: Float? = null

    private var options = DecorSettings.Default
    private var subscribed = false
    private var speed: Speed? = null
    private var layout: SpeedLayout? = null
    private var compact: SpeedLayout? = null
    private var lastSize = 0f
    private var lastDensity = 0f
    private var lastColor = 0
    private val custom get() = options.speedMode != SpeedMode.Native

    override fun onSpeed(value: Speed?) {
        if (value == speed) return
        speed = value
        layout = null
        compact = null
        rowRef.get()?.let { row -> (row.parent as? View ?: row).invalidate() }
    }

    private fun demand(row: View, active: Boolean) {
        if (active == subscribed) return
        subscribed = active
        if (active) SpeedSampler.subscribe(this, row.context, options)
        else {
            SpeedSampler.unsubscribe(this)
            onSpeed(null)
        }
    }

    fun setPosition(next: Int, settings: DecorSettings) {
        if (position == next && options == settings) return
        val row = rowRef.get() ?: return
        if (custom && settings.speedMode != SpeedMode.Native && options.sameSpeedSampling(settings)) {
            options = settings
            position = next
            layout = null
            compact = null
            row.invalidate()
            return
        }
        demand(row, false)
        singleLine = null
        restore(row)
        options = settings
        position = next
        if (!custom && next == Prefs.NETWORK_SPEED_SYSTEM) {
            row.removeOnAttachStateChangeListener(this)
            detach(row)
        } else {
            row.removeOnAttachStateChangeListener(this)
            row.addOnAttachStateChangeListener(this)
            if (row.isAttachedToWindow) observe(row)
            row.invalidate()
        }
    }

    override fun onViewAttachedToWindow(v: View) = observe(v)
    override fun onViewDetachedFromWindow(v: View) = detach(v)

    private fun observe(row: View) {
        if (observer?.isAlive == true) return
        observer = row.viewTreeObserver.also { it.addOnPreDrawListener(this) }
        val text = textRef.get() ?: return
        if (watcher == null) watcher = text.doAfterTextChanged {
            if (custom) return@doAfterTextChanged
            singleLine = null
            rowRef.get()?.invalidate()
        }
    }

    private fun detach(row: View) {
        demand(row, false)
        singleLine = null
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        observer = null
        watcher?.let { textRef.get()?.removeTextChangedListener(it) }
        watcher = null
        restore(row)
    }

    override fun onPreDraw(): Boolean {
        val row = rowRef.get() ?: return true
        val text = textRef.get() ?: return true
        // The panel hides the status bar without detaching it. Restoring WRAP_CONTENT
        // here would insert the native speed slot between statusIcons and Wi-Fi for
        // one frame when the row comes back (onPreDraw runs after measurement).
        if (!row.isShown || text.visibility != View.VISIBLE || row.windowVisibility != View.VISIBLE) {
            demand(row, false)
            removeLabel()
            return true
        }
        val placed = runCatching {
            val host = if (!StatusBarRowManager.suppressed) StatusBarIconManager.contentsOf(row) else null
            val available = host != null && host.height > 0 && host.width > 0 &&
                !StatusBarIconManager.isKeyguardTree(host)
            demand(row, available && custom)
            if (!available) false
            else if (!custom) place(row, text, host)
            else {
                val value = speed
                if (value == null) {
                    removeLabel()
                    reserve(row, text, 0)
                } else {
                    val density = row.resources.displayMetrics.density
                    val color = StatusBarIconManager.foreground(row, text.currentTextColor)
                    if (layout == null || lastColor != color || lastSize != text.textSize || lastDensity != density) {
                        lastColor = color
                        lastSize = text.textSize
                        lastDensity = density
                        layout = SpeedLayout(value, options, density, lastSize, color)
                        compact = null
                    }
                    (position != Prefs.NETWORK_SPEED_SYSTEM && place(row, text, host)) ||
                        inlineLabel(row, text, host, requireNotNull(layout))
                }
            }
        }.getOrDefault(false)
        if (!placed) restore(row)
        return true
    }

    private fun inlineLabel(row: View, text: TextView, host: ViewGroup, content: SpeedLayout): Boolean {
        val height = row.height.takeIf { it > 0 } ?: host.height
        val reserved = minOf(content.reservedWidth * minOf(1f, height / content.height), host.width * 0.32f)
        val scale = minOf(1f, height / content.height, reserved / content.width)
        val width = ceil(reserved).toInt() + row.paddingLeft + row.paddingRight
        if (!reserve(row, text, width)) return false
        showLabel(row)
        label.updateLayout(content, row.paddingLeft + (reserved - content.width * scale) / 2f, (height - content.height * scale) / 2f, scale)
        return true
    }

    private fun place(row: View, text: TextView, host: ViewGroup): Boolean {
        // The system supplies the reading. Reuse the formatted text across
        // animation frames, but measure its position against the live anchors.
        val value = if (custom) "" else singleLine ?: text.text.toString().replace('\n', ' ').replace('\r', ' ').trim()
            .also { singleLine = it }
        if (!custom && value.isEmpty()) return false
        host.getLocationInWindow(hostLocation)
        val cutouts = host.rootWindowInsets?.displayCutout?.boundingRects.orEmpty()
        val battery = host.findViewById<View>(StatusBarIconManager.batteryId)
        val rightRow = battery?.let(StatusBarRowManager::rowOfBattery)
        val batteryAnchor = rightRow?.verticalBattery?.takeIf { it.isShown }
            ?: rightRow?.glyph?.takeIf { it.isShown } ?: battery?.takeIf { it.isShown }
        val clock = host.findViewById<View>(StatusBarIconManager.clockId)?.takeIf { it.isShown && it.width > 0 }
        val anchor = when (position) {
            Prefs.NETWORK_SPEED_RIGHT_TOP -> batteryAnchor
            Prefs.NETWORK_SPEED_LEFT_TOP -> clock ?: rightRow?.leftReadouts?.takeIf { it.isShown }
            Prefs.NETWORK_SPEED_CENTER -> capsuleAnchor(host)
            else -> return false
        }
        val centered = position == Prefs.NETWORK_SPEED_CENTER
        val reference = if (centered) {
            anchor ?: clock ?: batteryAnchor ?: return false
        } else {
            anchor?.takeIf { it.width > 0 } ?: return false
        }
        val alignment = when (position) {
            Prefs.NETWORK_SPEED_LEFT_TOP -> 0f
            Prefs.NETWORK_SPEED_RIGHT_TOP -> 1f
            else -> 0.5f
        }
        // An animated capsule only limits vertical space. Its horizontal position can drift.
        val anchorX = if (centered) speedAnchor.centerX(host) else speedAnchor.edgeX(host, reference, position)
        reference.getLocationInWindow(anchorLocation)
        val anchorTop = anchorLocation[1] - hostLocation[1]
        val density = host.resources.displayMetrics.density
        val edgePadding = density.coerceAtLeast(1f)
        val anchorGap = if (centered) edgePadding else 2f * density
        paint.set(text.paint)
        paint.textAlign = Paint.Align.LEFT
        paint.color = StatusBarIconManager.foreground(anchor ?: text, text.currentTextColor)
        var content = if (custom) layout else null
        if (content != null && options.speedMode == SpeedMode.Stack &&
            content.height > anchorTop - anchorGap - edgePadding) {
            content = compact ?: SpeedLayout(requireNotNull(speed), options, density, lastSize, lastColor, true)
                .also { compact = it }
        }
        if (content == null) paint.getTextBounds(value, 0, value.length, ink)
        else ink.set(0, -ceil(content.height).toInt(), ceil(content.width).toInt(), 0)
        if (ink.isEmpty) return false
        val windowCenter = if (centered) host.rootView.width / 2f else 0f
        val windowAnchor = hostLocation[0] + anchorX
        val requestedLeft = windowAnchor - ink.width() * alignment
        var cutoutTop = host.height
        for (cutout in cutouts) {
            if (cutout.left < requestedLeft + ink.width() && cutout.right > requestedLeft && cutout.bottom > hostLocation[1]) {
                cutoutTop = minOf(cutoutTop, speedCutoutTop(cutout, position, windowCenter) - hostLocation[1])
            }
        }
        val bottom = minOf(anchorTop - anchorGap, cutoutTop - edgePadding, host.height - edgePadding)
        val room = bottom - edgePadding
        if (room < minOf(5f * density, ink.height().toFloat())) return false
        val scale = minOf(1f, room / ink.height())
        if (content != null) {
            ink.set(0, -ceil(content.height * scale).toInt(), ceil(content.width * scale).toInt(), 0)
        } else if (ink.height() > room) {
            paint.textSize *= room / ink.height()
            paint.getTextBounds(value, 0, value.length, ink)
        }
        val inkWidth = ink.width()
        val rightLimit = host.width - inkWidth - edgePadding
        if (rightLimit < edgePadding) return false
        val inkLeft = (anchorX - inkWidth * alignment).coerceIn(edgePadding, rightLimit)
        val x = inkLeft - ink.left
        val baseline = bottom - ink.bottom
        val left = hostLocation[0] + inkLeft
        val top = hostLocation[1] + baseline + ink.top
        if (cutouts.any { it.left < left + inkWidth && it.right > left &&
                speedCutoutTop(it, position, windowCenter) < hostLocation[1] + bottom && it.bottom > top
            }) return false

        showLabel(host)
        if (content == null) label.update(value, x, baseline, paint)
        else label.updateLayout(content, x, bottom - content.height * scale, scale)
        return reserve(row, text, 0)
    }

    private fun showLabel(host: View) {
        if (overlayHost !== host) {
            overlayHost?.overlay?.remove(label)
            host.overlay.add(label)
            overlayHost = host
        }
        label.setBounds(0, 0, host.width, host.height)
    }

    private fun reserve(row: View, text: TextView, width: Int): Boolean {
        val params = row.layoutParams ?: return false
        if (nativeParams !== params) {
            nativeParams = params
            nativeWidth = params.width
        }
        if (params.width != width) {
            params.width = width
            row.layoutParams = params
        }
        if (nativeTextAlpha == null || text.alpha != 0f) nativeTextAlpha = text.alpha
        if (text.alpha != 0f) text.alpha = 0f
        return true
    }

    private fun capsuleAnchor(host: ViewGroup): View? = capsuleIds.firstNotNullOfOrNull { id ->
        host.rootView.findViewById<View>(id)?.takeIf {
            it.isShown && it.width in 1..(host.width * 3 / 4) && it.height in 1 until host.height
        }
    }

    private fun removeLabel() {
        overlayHost?.overlay?.remove(label)
        overlayHost = null
    }

    private fun restore(row: View) {
        removeLabel()
        val params = nativeParams
        if (params != null && row.layoutParams === params && params.width != nativeWidth) {
            params.width = nativeWidth
            row.layoutParams = params
        }
        nativeParams = null
        val text = textRef.get()
        val alpha = nativeTextAlpha
        if (text != null && alpha != null && text.alpha == 0f) text.alpha = alpha
        nativeTextAlpha = null
    }

    private class SpeedLabel : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var value = ""
        private var x = 0f
        private var baseline = 0f

        private var layout: SpeedLayout? = null
        private var scale = 1f

        fun updateLayout(content: SpeedLayout, left: Float, top: Float, factor: Float) {
            if (layout === content && x == left && baseline == top && scale == factor) return
            layout = content
            x = left
            baseline = top
            scale = factor
            invalidateSelf()
        }

        fun update(text: String, anchorX: Float, anchorBaseline: Float, style: Paint) {
            if (layout == null && value == text && x == anchorX && baseline == anchorBaseline &&
                paint.color == style.color && paint.textSize == style.textSize &&
                paint.typeface == style.typeface && paint.textScaleX == style.textScaleX
            ) return
            layout = null
            value = text
            x = anchorX
            baseline = anchorBaseline
            paint.set(style)
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            layout?.draw(canvas, x, baseline, scale) ?: canvas.drawText(value, x, baseline, paint)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Required by Drawable")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
