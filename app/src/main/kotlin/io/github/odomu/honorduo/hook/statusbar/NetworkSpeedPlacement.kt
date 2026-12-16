package io.github.odomu.honorduo.hook.statusbar

import android.graphics.Canvas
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
    View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {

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
    private var overlayHost: ViewGroup? = null
    private var nativeParams: ViewGroup.LayoutParams? = null
    private var nativeWidth = 0
    private var nativeTextAlpha: Float? = null

    fun setPosition(next: Int) {
        if (position == next) return
        val row = rowRef.get() ?: return
        position = next
        if (next == Prefs.NETWORK_SPEED_SYSTEM) {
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
            singleLine = null
            rowRef.get()?.invalidate()
        }
    }

    private fun detach(row: View) {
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
        if (!runCatching { place(row, text) }.getOrDefault(false)) restore(row)
        return true
    }

    private fun place(row: View, text: TextView): Boolean {
        if (StatusBarRowManager.suppressed || !row.isShown || text.visibility != View.VISIBLE) return false
        val host = StatusBarIconManager.contentsOf(row) ?: return false
        if (host.height <= 0 || host.width <= 0 || StatusBarIconManager.isKeyguardTree(host)) return false
        // The system supplies the reading. Reuse the formatted text across
        // animation frames, but measure its position against the live anchors.
        val value = singleLine ?: text.text.toString().replace('\n', ' ').replace('\r', ' ').trim()
            .also { singleLine = it }
        if (value.isEmpty()) return false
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
        paint.getTextBounds(value, 0, value.length, ink)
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
        if (ink.height() > room) {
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

        val params = row.layoutParams ?: return false
        if (overlayHost !== host) {
            overlayHost?.overlay?.remove(label)
            host.overlay.add(label)
            overlayHost = host
        }
        label.setBounds(0, 0, host.width, host.height)
        label.update(value, x, baseline, paint)
        if (nativeParams !== params || params.width != 0) {
            nativeParams = params
            nativeWidth = params.width
            if (params.width != 0) {
                params.width = 0
                row.layoutParams = params
            }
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

    private fun restore(row: View) {
        overlayHost?.overlay?.remove(label)
        overlayHost = null
        val params = nativeParams
        if (params != null && row.layoutParams === params && params.width == 0 && nativeWidth != 0) {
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

        fun update(text: String, anchorX: Float, anchorBaseline: Float, style: Paint) {
            if (value == text && x == anchorX && baseline == anchorBaseline &&
                paint.color == style.color && paint.textSize == style.textSize &&
                paint.typeface == style.typeface && paint.textScaleX == style.textScaleX
            ) return
            value = text
            x = anchorX
            baseline = anchorBaseline
            paint.set(style)
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) = canvas.drawText(value, x, baseline, paint)
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Required by Drawable")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
