package io.github.odomu.honorduo.hook.statusbar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.hook.core.SystemUiHook
import io.github.odomu.honorduo.hook.tracker.ScopeTracker
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.ModuleConfig
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt

internal data class NotificationGrid(val size: Int, val columns: Int, val rows: Int, val dx: Int, val dy: Int) {
    val capacity get() = columns * rows
    fun column(i: Int, vertical: Boolean) = if (vertical) i / rows else i % columns
    fun row(i: Int, vertical: Boolean) = if (vertical) i % rows else i / columns

    companion object {
        fun fit(w: Int, h: Int, native: Int, density: Float, d: DecorSettings, limit: Int): NotificationGrid? {
            val dual = d.on(Decor.TwoRows)
            val gapX = if (dual) (density * d[Decor.GapX]).roundToInt() else 0
            val gapY = if (dual) (density * d[Decor.GapY]).roundToInt() else 0
            val rows = if (dual) 2 else 1
            val size = minOf((native * d[Decor.Size] / 100f).roundToInt(), (h - gapY) / rows)
            if (size < 1 || size > w) return null
            val dx = size + gapX
            val columns = minOf(if (dual) d[Decor.Columns] else limit, 1 + (w - size) / dx)
            return if (columns < 1) null else NotificationGrid(size, columns, rows, dx, size + gapY)
        }
    }
}

/** Keep SystemUI's actual notification collection, grouping and accessibility views intact. */
internal object NotificationDecor {
    private val layers = WeakHashMap<ViewGroup, Layer>()
    private val handoffs = WeakHashMap<ViewGroup, Handoff>()
    private var suppressed = false
    private var current = DecorSettings.Default
    fun install(module: XposedModule, cl: ClassLoader): Int {
        val container = Refl.cls("com.android.systemui.statusbar.phone.HwNotificationIconContainer", cl) ?: return 0
        val icon = Refl.cls("com.android.systemui.statusbar.StatusBarIconView", cl) ?: return 0
        current = ModuleConfig.appearance().decor
        var count = SystemUiHook.hook(module, Refl.methodNamed(container, "onLayout", 5), "honorduox-notification-layout") { chain ->
            val result = chain.proceed()
            (chain.thisObject as? ViewGroup)?.let(::observeHome)
            result
        }
        for ((method, arity) in listOf("updateDrawable" to 1, "onDarkChanged" to 3, "setNotification" to 2)) {
            count += SystemUiHook.hook(module, Refl.methodNamed(icon, method, arity), "honorduox-notification-$method") { chain ->
                val result = chain.proceed()
                val parent = (chain.thisObject as? View)?.parent as? ViewGroup
                if (parent != null && container.isInstance(parent) && Looper.myLooper() == Looper.getMainLooper()) {
                    layers[parent]?.schedule(parent)
                }
                result
            }
        }
        return count
    }

    fun configure(hidden: Boolean) {
        val d = ModuleConfig.appearance().decor
        if (hidden == suppressed && current == d) return
        current = d
        suppressed = hidden
        if (hidden || !d.on(Decor.TwoRows) && !d.on(Decor.Colored)) {
            handoffs.keys.toList().forEach { handoffs.remove(it)?.remove(it) }
            layers.keys.toList().forEach { layers.remove(it)?.remove(it) }
            return
        }
        for (row in StatusBarRowManager.snapshot()) {
            val contents = StatusBarIconManager.contentsOf(row.row) ?: continue
            val id = Refl.resId(contents.resources, "notificationIcons")
            if (id != 0) (contents.findViewById<View>(id) as? ViewGroup)?.let(::observeHome)
        }
    }

    // On return from the control center the host can expose its native row via a
    // visibility/clip change without another notification onLayout. Reconcile the
    // home row before the compositor can display a native-single-row frame.
    private fun observeHome(host: ViewGroup) {
        val d = current
        if (!suppressed && (d.on(Decor.TwoRows) || d.on(Decor.Colored)) && host.isAttachedToWindow) {
            val area = host.parent as? ViewGroup
            if (area?.javaClass?.name?.endsWith(".StatusBarNotificationView") == true && isManagedStatusBar(area)) {
                handoffs.getOrPut(host) { Handoff(host, area) }
            }
        }
        refresh(host)
    }

    private fun isManagedStatusBar(area: View): Boolean {
        var node: View? = area
        while (node != null) {
            val name = node.javaClass.name
            if (name.endsWith("KeyguardStatusBarView")) return false
            if (name.endsWith("PhoneStatusBarView")) return true
            // MagicOS displays a separate status-bar tree while the panel closes.
            // If only the phone tree is decorated, that overlay exposes native single-row icons.
            if (name.endsWith(".HnOverlayStatusBarView")) return !ScopeTracker.lockscreenActive
            node = node.parent as? View
        }
        return false
    }

    private class Handoff(host: ViewGroup, area: ViewGroup) :
        ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private val view = WeakReference(host)
        private val parent = WeakReference(area)
        private var observer: ViewTreeObserver? = host.viewTreeObserver

        init {
            observer?.addOnPreDrawListener(this)
            host.addOnAttachStateChangeListener(this)
        }

        override fun onPreDraw(): Boolean {
            val host = view.get() ?: return true
            val area = parent.get() ?: return true
            if (host.parent !== area || (ScopeTracker.lockscreenActive && !isManagedStatusBar(area))) {
                handoffs.remove(host)?.remove(host)
                layers.remove(host)?.remove(host)
                return true
            }
            if (!host.isShown || area.width <= 0 || area.height <= 0 || host.childCount == 0) return true
            val layer = layers[host]
            if (layer == null) refresh(host)
            else layer.keepNativeClipped(host)
            return true
        }

        fun remove(host: ViewGroup) {
            val original = observer
            if (original?.isAlive == true) original.removeOnPreDrawListener(this)
            else if (host.viewTreeObserver.isAlive) host.viewTreeObserver.removeOnPreDrawListener(this)
            observer = null
            host.removeOnAttachStateChangeListener(this)
        }

        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            if (v is ViewGroup) handoffs.remove(v)?.remove(v)
        }
    }

    /** Keep the vendor's last clip, but never paint its single row over our overlay. */
    internal class NativeClip {
        private val tmp = Rect()
        private val empty = Rect()
        private var original: Rect? = null
        private var owned = false

        fun hide(host: View) {
            val hasClip = host.getClipBounds(tmp)
            if (owned && hasClip && tmp.isEmpty) return
            original = if (hasClip) Rect(tmp) else null
            owned = true
            if (!hasClip || !tmp.isEmpty) host.clipBounds = empty
        }

        fun restore(host: View) {
            // If the vendor has already supplied a new clip, don't roll it back.
            if (owned && host.getClipBounds(tmp) && tmp.isEmpty) host.clipBounds = original
            owned = false
            original = null
        }
    }

    private fun refresh(host: ViewGroup) {
        val d = current
        if (suppressed || (!d.on(Decor.TwoRows) && !d.on(Decor.Colored)) || host.childCount == 0) {
            layers.remove(host)?.remove(host)
            return
        }
        val area = host.parent as? ViewGroup ?: return
        if (!area.javaClass.name.endsWith(".StatusBarNotificationView")) return
        runCatching {
            if (!isManagedStatusBar(area) || area.width <= 0 || area.height <= 0) {
                layers.remove(host)?.remove(host)
                return
            }
            val layer = layers.getOrPut(host) { Layer(host, area) }
            if (!layer.update(host, area, d)) layers.remove(host)?.remove(host)
        }.onFailure { layers.remove(host)?.remove(host) }
    }

    internal fun capsuleActive(host: ViewGroup): Boolean =
        Refl.getBool(Refl.field(host.javaClass, "mIsShowCapsule"), host, false) ||
            Refl.getBool(Refl.field(host.javaClass, "mIsInAlphaAnim"), host, false) ||
            Refl.getBool(Refl.field(host.javaClass, "mIsInWidthAnim"), host, false) ||
            Refl.getBool(Refl.field(host.javaClass, "mIsInScaleAnim"), host, false)

    // A zero result leaves SystemUI's contrasting foreground or plate intact.
    internal fun readableAccent(accent: Int, background: Int): Int {
        if (accent == 0) return 0
        val opaque = accent or Color.BLACK
        return if (ColorUtils.calculateContrast(opaque, background) >= 3.0) opaque else 0
    }

    // Inspect the actual status icon, never substitute the app or launcher icon. Work only
    // on a private drawable so a notification's tint in the shade is never changed.
    internal class OriginalColors {
        private val sample = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(sample)
        private val pixels = IntArray(256)
        private data class Entry(val accent: Int, val drawable: Drawable?)
        private val copies = WeakHashMap<Drawable, Entry>()

        fun resolve(source: Drawable, accent: Int): Drawable? {
            copies[source]?.let { if (it.accent == accent) return it.drawable }
            val copy = runCatching { original(source, accent) }.getOrNull()
            copies[source] = Entry(accent, copy)
            return copy
        }

        private fun original(source: Drawable, accent: Int): Drawable? {
            if (source is android.graphics.drawable.Animatable) return null
            val icon = source.constantState?.newDrawable()?.mutate() ?: return null
            if (icon === source) return null
            icon.state = source.state
            icon.level = source.level
            icon.setTintList(null)
            icon.clearColorFilter()
            icon.setBounds(0, 0, 16, 16)
            sample.eraseColor(0)
            icon.draw(canvas)
            sample.getPixels(pixels, 0, 16, 0, 0, 16, 16)
            val colored = pixels.any {
                val r = it shr 16 and 255
                val g = it shr 8 and 255
                val b = it and 255
                it ushr 24 > 64 && maxOf(r, g, b) - minOf(r, g, b) > 20
            }
            if (!colored) {
                if (accent == 0) return null
                icon.setTint(accent or 0xff000000.toInt())
            }
            return icon
        }
    }

    internal class Layer(host: ViewGroup, area: ViewGroup) : Drawable(), View.OnAttachStateChangeListener {
        private val owner = WeakReference(area)
        private val nativeClip = NativeClip()
        private val icons = ArrayList<WeakReference<ImageView>>()
        private val colors = ArrayList<Drawable?>()
        private val backgrounds = ArrayList<Int>()
        private val cornerRatios = ArrayList<Float>()
        private val outline = Outline()
        private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var originals: OriginalColors? = null
        private val target = Rect()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var grid: NotificationGrid? = null
        private var overflow = false
        private var added = false
        private var scheduled = false
        private var decor = DecorSettings.Default
        private val container = WeakReference(host)
        private val position = IntArray(2)
        private var capsule: WeakReference<View>? = null
        private val capsuleLayout = View.OnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (l != oldL || r != oldR) container.get()?.let { schedule(it) }
        }

        private fun watchCapsule(area: ViewGroup, active: Boolean): View? {
            val previous = capsule?.get()
            if (active && previous != null && previous.isAttachedToWindow) return previous
            previous?.removeOnLayoutChangeListener(capsuleLayout)
            capsule = null
            if (!active) return null
            val id = Refl.resId(area.resources, "dynamic_capsule_expand")
            if (id == 0) return null
            val view = area.rootView.findViewById<View>(id) ?: return null
            capsule = WeakReference(view)
            view.addOnLayoutChangeListener(capsuleLayout)
            return view
        }

        // The native container measures whole single-row icons. Use its visual budget
        // and the capsule edge instead, so a narrow native layout never drops row two.
        private fun availableWidth(host: ViewGroup, area: ViewGroup, active: Boolean): Int {
            val scale = area.scaleX.coerceAtLeast(0.01f)
            var pixels = area.width
            val island = watchCapsule(area, active)
            if (active) {
                val limit = Refl.getInt(Refl.field(host.javaClass, "mMaxVisualWidthInCapsule"), host, 0)
                if (limit > 0) pixels = minOf(pixels, limit)
                if (island != null && island.visibility == View.VISIBLE && island.width > 0) {
                    area.getLocationOnScreen(position)
                    val start = position[0]
                    island.getLocationOnScreen(position)
                    val gap = if (area.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                        start + area.width * scale - position[0] - island.width * island.scaleX
                    } else (position[0] - start).toFloat()
                    pixels = minOf(pixels, (gap - 2f * area.resources.displayMetrics.density).toInt())
                }
            }
            return minOf(area.width, (pixels / scale).toInt())
        }

        fun schedule(host: ViewGroup) {
            if (scheduled) return
            scheduled = true
            host.post {
                scheduled = false
                if (host.isAttachedToWindow && layers[host] === this) refresh(host)
            }
        }

        fun update(host: ViewGroup, area: ViewGroup, d: DecorSettings): Boolean {
            val active = capsuleActive(host)
            if (active && !d.on(Decor.TwoRows)) return false
            val metrics = host.resources.displayMetrics
            val width = Refl.getInt(Refl.field(host.javaClass, "mIconWidth"), host, host.getChildAt(0).width)
            val limit = Refl.getInt(Refl.field(host.javaClass, "mMaxIcons"), host, 5)
            val available = availableWidth(host, area, active)
            val fit = NotificationGrid.fit(available, area.height, width, metrics.density, d, limit)
            if (fit == null && !active) return false
            decor = d
            grid = fit
            icons.clear()
            colors.clear()
            backgrounds.clear()
            cornerRatios.clear()
            // No complete column fits. Keep the native row clipped until space returns.
            if (fit == null) return show(host, area)
            if (!d.on(Decor.Colored)) originals = null
            else if (originals == null) originals = OriginalColors()
            paint.color = StatusBarIconManager.foreground(host, Color.WHITE)
            val shade = if (ColorUtils.calculateLuminance(paint.color) > 0.5) Color.BLACK else Color.WHITE
            overflow = false
            for (i in 0 until host.childCount) {
                val child = host.getChildAt(i) as? ImageView ?: continue
                if (child.visibility != View.VISIBLE || child.drawable == null) continue
                val n = Refl.get(Refl.field(child.javaClass, "mNotification"), child) as? StatusBarNotification ?: continue
                if (icons.size >= fit.capacity) {
                    overflow = d.on(Decor.OverflowDot) || fit.rows == 1
                    break
                }
                icons.add(WeakReference(child))
                // MagicOS draws some white glyphs on a separate rounded view background.
                // Keep the glyph and its insets, applying the accent to that background.
                val bg = (child.background as? ColorDrawable)?.color ?: 0
                val backed = bg != 0 && child.clipToOutline && child.width > 0
                val accent = if (originals != null) readableAccent(
                    n.notification.color, if (backed) Color.WHITE else shade,
                ) else 0
                if (backed) {
                    outline.setEmpty()
                    child.outlineProvider?.getOutline(child, outline)
                }
                backgrounds.add(if (!backed) 0 else if (accent != 0) accent else bg)
                cornerRatios.add(if (backed) outline.radius.coerceAtLeast(0f) / child.width else 0f)
                colors.add(if (backed) null else originals?.resolve(child.drawable, accent))
            }
            if (icons.isEmpty()) return false
            return show(host, area)
        }

        private fun show(host: ViewGroup, area: ViewGroup): Boolean {
            setBounds(0, 0, area.width, area.height)
            if (!added) {
                area.overlay.add(this)
                host.addOnAttachStateChangeListener(this)
                added = true
            }
            keepNativeClipped(host)
            invalidateSelf()
            return true
        }

        fun keepNativeClipped(host: ViewGroup) {
            if (added) nativeClip.hide(host)
        }

        override fun draw(canvas: Canvas) {
            val layout = grid ?: return
            val vertical = decor.on(Decor.VerticalFirst) && layout.rows == 2
            val needsSecondRow = layout.rows == 2 && icons.size > (if (vertical) 1 else layout.columns)
            val top = (bounds.height() - layout.size - (if (needsSecondRow) layout.dy else 0)) / 2
            for (i in icons.indices) {
                val view = icons[i].get() ?: continue
                val x = layout.column(i, vertical) * layout.dx
                val y = top + layout.row(i, vertical) * layout.dy
                val left = if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.width() - x - layout.size else x
                target.set(left, y, left + layout.size, y + layout.size)
                if (overflow && i == layout.capacity - 1) {
                    val dots = if (layout.rows == 2) 1 else 0
                    for (offset in -dots..dots) {
                        canvas.drawCircle(target.exactCenterX() + offset * layout.size * 0.3f,
                            target.exactCenterY(), layout.size / 10f, paint)
                    }
                    break
                }
                val original = view.drawable ?: continue
                val src = original.bounds
                if (src.isEmpty) continue
                val drawable = colors[i]?.also { it.bounds = src } ?: original
                val save = canvas.save()
                val bg = backgrounds[i]
                var contentSize = layout.size.toFloat()
                if (bg != 0) {
                    backgroundPaint.color = bg
                    val r = layout.size * cornerRatios[i]
                    canvas.drawRoundRect(left.toFloat(), y.toFloat(), target.right.toFloat(), target.bottom.toFloat(),
                        r, r, backgroundPaint)
                    contentSize *= 1f - (view.paddingLeft + view.paddingRight).toFloat() / view.width.coerceAtLeast(1)
                }
                val ratio = contentSize.coerceAtLeast(1f) / maxOf(src.width(), src.height())
                canvas.translate(target.exactCenterX(), target.exactCenterY())
                canvas.scale(ratio, ratio)
                canvas.translate(-src.exactCenterX(), -src.exactCenterY())
                drawable.draw(canvas)
                canvas.restoreToCount(save)
            }
        }

        fun remove(view: View) {
            view.removeOnAttachStateChangeListener(this)
            capsule?.get()?.removeOnLayoutChangeListener(capsuleLayout)
            capsule = null
            owner.get()?.overlay?.remove(this)
            if (added) nativeClip.restore(view)
            added = false
        }
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            if (v is ViewGroup) layers.remove(v)?.remove(v)
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Android")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
