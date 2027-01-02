package io.github.odomu.honorduo.hook.launcher

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.BADGE_CUSTOM
import io.github.odomu.honorduo.model.BadgePattern
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
import io.github.odomu.honorduo.ui.render.BadgeMark
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

/** The launcher owns unread counts and per-app visibility, we only replace the drawing. */
internal object Badges {
    const val SYSTEM = 0
    const val DOT = 1
    const val HIDDEN = 2
    private const val DOT_COLOR = 0xFFF44336.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DOT_COLOR
        style = Paint.Style.FILL
    }

    @Volatile private var mode = SYSTEM
    @Volatile private var pattern: BadgePattern? = null
    @Volatile private var sizePercent = Decor.BadgeSize.default
    private val mark by lazy { BadgeMark() }
    private val art = NativeBadgeArt()
    private val observed = WeakHashMap<View, Boolean>()

    private var iconView: Field? = null
    private var forceHide: Field? = null
    private var badgeScale: Field? = null
    private var unreadScale: Field? = null
    private var iconBounds: Field? = null
    private var hasBadge: Method? = null
    private var boundsThree: Method? = null
    private var iconSizeMethod: Method? = null
    private var unreadBitmap: Method? = null
    private var unreadCount: Method? = null
    private var notificationCount: Method? = null
    private var checkStatus: Method? = null

    fun configure(settings: DecorSettings) {
        val next = settings[Decor.BadgeStyle]
        val design = if (next == BADGE_CUSTOM) BadgePattern.entries[settings[Decor.BadgeDesign]] else null
        val size = settings[Decor.BadgeSize]
        if (next == mode && design == pattern && (size == sizePercent || next == HIDDEN)) return
        if (design != pattern) art.clear()
        sizePercent = size
        pattern = design
        mode = next
        observed.keys.toList().forEach { view -> runCatching { view.invalidate() } }
    }

    internal fun dotRadius(iconSize: Int, density: Float): Float =
        maxOf(4.5f * density, iconSize * 0.11f)

    internal fun drawDot(canvas: Canvas, bounds: Rect, scale: Float, density: Float) {
        val factor = scale.coerceIn(0f, 1f)
        if (factor <= 0f || bounds.width() <= 0 || bounds.height() <= 0) return
        val radius = dotRadius(bounds.width(), density) * factor * sizePercent / 100f
        val cx = bounds.right - radius * 0.35f
        val cy = bounds.top + radius * 0.35f
        canvas.drawCircle(cx, cy, radius, paint)
    }

    internal fun track(view: View) {
        observed[view] = true
    }

    private fun drawOn(canvas: Canvas, view: View, bounds: Rect, scale: Float, translate: Boolean) {
        val save = canvas.save()
        try {
            if (translate) canvas.translate(view.scrollX.toFloat(), view.scrollY.toFloat())
            drawDot(canvas, bounds, scale, view.resources.displayMetrics.density)
        } finally {
            canvas.restoreToCount(save)
        }
    }

    private fun isDark(view: View) = view.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    internal fun badgePolicy(toggle: Class<*>, shortcut: Class<*>): Method? {
        // 18.0.0.363 declares getCheckStatus(Object), even for a ShortcutInfo.
        return (Refl.method(toggle, "getCheckStatus", shortcut)
            ?: Refl.method(toggle, "getCheckStatus", Any::class.java))
            ?.takeIf { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.returnType == Boolean::class.javaPrimitiveType }
    }

    // FolderIcon draws its own aggregate, bypassing the shortcut badge helper.
    // A card folder reports a single cell's width but starts at the leftmost cell.
    internal class FolderMarks(folder: Class<*>, private val card: Class<*>?) {
        private val readBounds = Refl.method(folder, "getIconBounds", Rect::class.java)
        private val readCount = Refl.method(folder, "getUnreadNumberOfBadge")
        private val unreadScale = Refl.field(folder, "mUnreadScale")
        private val badgeScale = Refl.field(folder, "mBadgeScale")
        private val bounds = Rect()

        fun draw(view: View, canvas: Canvas, nativeBounds: Rect? = null): Boolean {
            if (mode != DOT) return mode == HIDDEN
            val scaleField = if (nativeBounds == null) unreadScale else badgeScale
            val scale = (Refl.get(scaleField, view) as? Number)?.toFloat() ?: return false
            if (scale <= 0f) return true
            if (nativeBounds == null) {
                val count = (Refl.invoke(readCount, view) as? Number)?.toInt() ?: return false
                if (count <= 0) return true
            }
            if (nativeBounds != null) {
                bounds.set(nativeBounds)
            } else {
                bounds.setEmpty()
                Refl.invoke(readBounds, view, bounds)
            }
            if (bounds.isEmpty || view.width <= 0) return false
            if (card?.isInstance(view) == true && bounds.right < view.width - bounds.left) {
                bounds.offsetTo(view.width - bounds.right, bounds.top)
            }
            drawOn(canvas, view, bounds, scale, false)
            return true
        }
    }

    // The launcher clamps its animation scale to 1. Keep that animation intact and
    // scale just the native drawing around the icon corner, including above 100%.
    internal inline fun <T> drawNative(canvas: Canvas, x: Float, y: Float, draw: () -> T): T {
        val percent = sizePercent
        if (percent == 100) return draw()
        val save = canvas.save()
        try {
            val factor = percent / 100f
            canvas.scale(factor, factor, x, y)
            return draw()
        } finally {
            canvas.restoreToCount(save)
        }
    }

    private fun installNativeNumbers(module: XposedModule, loader: ClassLoader, pkg: String) {
        val utils = Refl.cls("$pkg.BadgeUtils", loader) ?: return
        val markInfo = Refl.cls("$pkg.BadgeUtils\$BadgeIconInfo", loader) ?: return
        val bubble = Refl.cls("$pkg.BubbleTextView", loader)
        val folder = Refl.cls("$pkg.FolderIcon", loader)
        val background = Refl.method(folder, "getPreviewBackground")
        val folderCount = Refl.method(folder, "getUnreadNumberOfBadge")
        val bitmap = Refl.field(markInfo, "mBitmap")
        val draw = Refl.method(utils, "drawMarkOnTopWithScale", Canvas::class.java, View::class.java,
            markInfo, Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!) ?: return
        module.launcherHook(draw).setId("honorduox-native-number-size").intercept { chain ->
            val design = pattern
            if ((design == null && sizePercent == 100) || chain.getArg(4) != true) return@intercept chain.proceed()
            val canvas = chain.getArg(0) as? Canvas ?: return@intercept chain.proceed()
            val view = chain.getArg(1) as? View ?: return@intercept chain.proceed()
            val isFolder = folder?.isInstance(view) == true
            val width = when {
                isFolder -> (Refl.invoke(background, view) as? View)?.width
                bubble?.isInstance(view) == true -> chain.getArg(3) as? Int
                else -> null
            } ?: return@intercept chain.proceed()
            if (width <= 0 || view.width <= 0) return@intercept chain.proceed()
            val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val x = (view.width + if (rtl) -width else width) * .5f
            drawNative(canvas, x, view.paddingTop.coerceAtLeast(0).toFloat()) {
                val holder = chain.getArg(2)
                if (design == null || holder == null || bitmap == null) return@drawNative chain.proceed()
                val value = if (isFolder) Refl.invoke(folderCount, view) else Refl.invoke(unreadCount, view.tag)
                val count = (value as? Number)?.toInt() ?: return@drawNative chain.proceed()
                art.withArtwork(holder, bitmap, count, design, isDark(view)) { chain.proceed() }
            }
        }
    }

    // Notification mode draws the final bitmap inside BadgeRenderer.drawDot.
    // Carry just the count and appearance through that synchronous call.
    private class DotArt(val design: BadgePattern, val count: Int, val dark: Boolean)
    private val notificationArt = ThreadLocal<DotArt>()

    private fun installNativeDot(module: XposedModule, renderer: Class<*>) {
        val f = Float::class.javaPrimitiveType!!
        val dot = Refl.method(renderer, "drawDot", Canvas::class.java, f, f, f, f, Bitmap::class.java) ?: return
        module.launcherHook(dot).setId("honorduox-native-dot-art").intercept { chain ->
            val active = notificationArt.get() ?: return@intercept chain.proceed()
            val canvas = chain.getArg(0) as? Canvas ?: return@intercept chain.proceed()
            val image = chain.getArg(5) as? Bitmap ?: return@intercept chain.proceed()
            val x = chain.getArg(1) as Float
            val y = chain.getArg(2) as Float
            val offset = chain.getArg(3) as Float
            val scale = chain.getArg(4) as Float
            if (scale <= 0f) return@intercept null
            val save = canvas.save()
            try {
                canvas.translate(x, y)
                canvas.scale(scale, scale)
                canvas.translate(-offset, offset)
                mark.draw(canvas, image.width / 2f, image.height / 2f, image.width.toFloat(),
                    image.height.toFloat(), active.design, active.count, active.dark)
            } finally {
                canvas.restoreToCount(save)
            }
            null
        }
    }

    private fun installFolders(module: XposedModule, loader: ClassLoader, pkg: String) {
        val folder = Refl.cls("$pkg.FolderIcon", loader) ?: return
        val marks = FolderMarks(folder, Refl.cls("$pkg.cardstyle.cardfolder.CardFolderIcon", loader))
        Refl.method(folder, "onAttachedToWindow")?.takeIf { it.declaringClass == folder }?.let { attach ->
            module.launcherHook(attach).setId("honorduox-folder-badge-attach").intercept { chain ->
                val result = chain.proceed()
                (chain.thisObject as? View)?.let(::track)
                result
            }
        }
        // Numeric badges. The launcher applies its editing and visibility policy before this call.
        Refl.method(folder, "drawCustomizeIcon", Canvas::class.java)?.let { draw ->
            module.launcherHook(draw).setId("honorduox-folder-unread").intercept { chain ->
                if (mode == SYSTEM || mode == BADGE_CUSTOM) return@intercept chain.proceed()
                val view = chain.thisObject as? View ?: return@intercept chain.proceed()
                val canvas = chain.getArg(0) as? Canvas ?: return@intercept chain.proceed()
                if (marks.draw(view, canvas)) null else chain.proceed()
            }
        }
        // Both shortcuts and folders share this renderer for notification dots.
        val bubble = Refl.cls("$pkg.BubbleTextView", loader)
        val renderer = Refl.cls("$pkg.badge.BadgeRenderer", loader) ?: return
        val palette = Refl.cls("$pkg.graphics.IconPalette", loader) ?: return
        val info = Refl.cls("$pkg.badge.BadgeInfo", loader) ?: return
        notificationCount = Refl.methodNamed(info, "getNotificationCount", 0)
        installNativeDot(module, renderer)
        val draw = Refl.method(renderer, "draw", Canvas::class.java, palette, info, Rect::class.java,
            android.graphics.Point::class.java, View::class.java) ?: return
        module.launcherHook(draw).setId("honorduox-folder-notification").intercept { chain ->
            if (mode == SYSTEM && sizePercent == 100) return@intercept chain.proceed()
            val view = chain.getArg(5) as? View ?: return@intercept chain.proceed()
            val isFolder = folder.isInstance(view)
            if (!isFolder && bubble?.isInstance(view) != true) return@intercept chain.proceed()
            val canvas = chain.getArg(0) as? Canvas ?: return@intercept chain.proceed()
            val rect = chain.getArg(3) as? Rect ?: return@intercept chain.proceed()
            if (mode == DOT || mode == HIDDEN) {
                return@intercept if (isFolder && marks.draw(view, canvas, rect)) null else chain.proceed()
            }
            val x = if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) rect.left else rect.right
            drawNative(canvas, x.toFloat(), rect.top.toFloat()) {
                val design = pattern ?: return@drawNative chain.proceed()
                val count = (Refl.invoke(notificationCount, chain.getArg(2)) as? Number)?.toInt()
                    ?.takeIf { it > 0 } ?: return@drawNative chain.proceed()
                val previous = notificationArt.get()
                notificationArt.set(DotArt(design, count, isDark(view)))
                try {
                    chain.proceed()
                } finally {
                    if (previous == null) notificationArt.remove() else notificationArt.set(previous)
                }
            }
        }
    }

    fun install(module: XposedModule, loader: ClassLoader, initial: DecorSettings) {
        configure(initial)
        val pkg = LauncherGridSettings.PACKAGE
        runCatching { installFolders(module, loader, pkg) }
        runCatching { installNativeNumbers(module, loader, pkg) }
        val helper = Refl.cls("$pkg.views.icon.IconViewBadgeHelper", loader) ?: return
        iconView = Refl.field(helper, "mIconView")
        forceHide = Refl.field(helper, "mHasForceHideBadge")
        badgeScale = Refl.field(helper, "mBadgeScale")
        unreadScale = Refl.field(helper, "mUnreadScale")
        iconBounds = Refl.field(helper, "mTempIconBounds")
        hasBadge = Refl.methodNamed(helper, "hasBadge", 0)
        val bubble = Refl.cls("$pkg.BubbleTextView", loader)
        boundsThree = Refl.method(bubble, "getIconBounds", Rect::class.java,
            Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
        iconSizeMethod = Refl.methodNamed(bubble, "getIconSize", 0)
        // Observe once on attachment, including when the initial mode is SYSTEM.
        // Switching away from native badges must redraw already cached icons.
        Refl.method(bubble, "onAttachedToWindow")?.let { attach ->
            module.launcherHook(attach).setId("honorduox-badge-attach").intercept { chain ->
                val result = chain.proceed()
                (chain.thisObject as? View)?.let(::track)
                result
            }
        }
        val shortcut = Refl.cls("$pkg.ShortcutInfo", loader)
        unreadBitmap = Refl.methodNamed(shortcut, "getUnReadNumBitmap", 0)
        unreadCount = Refl.methodNamed(shortcut, "getUnreadCount", 0)
        val toggle = Refl.cls("$pkg.preference.BadgeIconSwitchPreference", loader)
        if (toggle != null && shortcut != null) {
            checkStatus = badgePolicy(toggle, shortcut)
        }

        val canvasType = Canvas::class.java
        val int = Int::class.javaPrimitiveType!!
        val boolean = Boolean::class.javaPrimitiveType!!
        val drawBadge = Refl.method(helper, "drawBadgeIfNecessary", canvasType, int, int, boolean)
        if (drawBadge != null) {
            module.launcherHook(drawBadge).setId("honorduox-badge-draw").intercept { chain ->
                if (mode == SYSTEM || mode == BADGE_CUSTOM) return@intercept chain.proceed()
                val helperObj = chain.thisObject ?: return@intercept chain.proceed()
                val canvas = chain.getArg(0) as? Canvas ?: return@intercept chain.proceed()
                if (mode == HIDDEN) return@intercept null
                val view = Refl.get(iconView, helperObj) as? View ?: return@intercept chain.proceed()
                if (boundsThree == null || badgeScale == null || hasBadge == null) return@intercept chain.proceed()
                if (Refl.getBool(forceHide, helperObj, false)) return@intercept null
                val scale = (Refl.get(badgeScale, helperObj) as? Number)?.toFloat() ?: 0f
                val present = Refl.invoke(hasBadge, helperObj) == true
                if (!present && scale <= 0f) return@intercept null
                val rect = Refl.get(iconBounds, helperObj) as? Rect ?: Rect()
                Refl.invoke(boundsThree, view, rect, chain.getArg(1) as Int, chain.getArg(2) as Int)
                drawOn(canvas, view, rect, scale, chain.getArg(3) != true)
                null
            }
        }
        val drawUnread = Refl.method(helper, "drawUnReadMark", canvasType)
        if (drawUnread != null) {
            module.launcherHook(drawUnread).setId("honorduox-badge-unread").intercept { chain ->
                if (mode == SYSTEM || mode == BADGE_CUSTOM) return@intercept chain.proceed()
                val helperObj = chain.thisObject ?: return@intercept chain.proceed()
                val canvas = chain.getArg(0) as? Canvas ?: return@intercept chain.proceed()
                if (mode == HIDDEN) return@intercept null
                val view = Refl.get(iconView, helperObj) as? View ?: return@intercept chain.proceed()
                if (boundsThree == null || unreadBitmap == null || checkStatus == null) return@intercept chain.proceed()
                val tag = view.tag ?: return@intercept null
                if (Refl.invoke(unreadBitmap, tag) == null) return@intercept null
                // Mirrors the native check that decides whether the unread mark is drawn.
                val enabled = Refl.invoke(checkStatus, null, tag) as? Boolean ?: return@intercept chain.proceed()
                if (!enabled) return@intercept null
                val rect = Refl.get(iconBounds, helperObj) as? Rect ?: Rect()
                val iconSize = (Refl.invoke(iconSizeMethod, view) as? Number)?.toInt() ?: view.width
                Refl.invoke(boundsThree, view, rect, (view.width - iconSize) shr 1, view.paddingTop)
                val scale = (Refl.get(unreadScale, helperObj) as? Number)?.toFloat() ?: 1f
                drawOn(canvas, view, rect, scale, true)
                null
            }
        }
    }
}
