package io.github.odomu.honorduo.hook.launcher

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.hook.core.Refl
import io.github.odomu.honorduo.model.Decor
import io.github.odomu.honorduo.model.DecorSettings
import io.github.odomu.honorduo.model.LauncherGridSettings
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

/** Launcher icon badge drawing: system default, a colored dot, or hidden. */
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
    private var checkStatus: Method? = null

    fun configure(settings: DecorSettings) {
        val next = settings[Decor.BadgeStyle]
        if (next == mode) return
        mode = next
        observed.keys.toList().forEach { view -> runCatching { view.invalidate() } }
    }

    internal fun dotRadius(iconSize: Int, density: Float): Float =
        maxOf(4.5f * density, iconSize * 0.11f)

    internal fun drawDot(canvas: Canvas, bounds: Rect, scale: Float, density: Float) {
        val factor = scale.coerceIn(0f, 1f)
        if (factor <= 0f || bounds.width() <= 0 || bounds.height() <= 0) return
        val radius = dotRadius(bounds.width(), density) * factor
        val cx = bounds.right - radius * 0.35f
        val cy = bounds.top + radius * 0.35f
        canvas.drawCircle(cx, cy, radius, paint)
    }

    internal fun track(view: View) {
        observed[view] = true
    }

    private fun drawOn(canvas: Canvas, view: View, bounds: Rect, scale: Float, translate: Boolean) {
        if (bounds.width() <= 0 || bounds.height() <= 0) return
        val save = canvas.save()
        try {
            if (translate) canvas.translate(view.scrollX.toFloat(), view.scrollY.toFloat())
            drawDot(canvas, bounds, scale, view.resources.displayMetrics.density)
        } finally {
            canvas.restoreToCount(save)
        }
    }

    internal fun badgePolicy(toggle: Class<*>, shortcut: Class<*>): Method? {
        // 18.0.0.363 declares getCheckStatus(Object), even for a ShortcutInfo.
        return (Refl.method(toggle, "getCheckStatus", shortcut)
            ?: Refl.method(toggle, "getCheckStatus", Any::class.java))
            ?.takeIf { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.returnType == Boolean::class.javaPrimitiveType }
    }

    fun install(module: XposedModule, loader: ClassLoader, initial: DecorSettings) {
        configure(initial)
        val pkg = LauncherGridSettings.PACKAGE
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
                if (mode == SYSTEM) return@intercept chain.proceed()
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
                drawOn(canvas, view, rect, scale, translate = chain.getArg(3) != true)
                null
            }
        }
        val drawUnread = Refl.method(helper, "drawUnReadMark", canvasType)
        if (drawUnread != null) {
            module.launcherHook(drawUnread).setId("honorduox-badge-unread").intercept { chain ->
                if (mode == SYSTEM) return@intercept chain.proceed()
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
                val rect = Rect()
                val iconSize = (Refl.invoke(iconSizeMethod, view) as? Number)?.toInt() ?: view.width
                Refl.invoke(boundsThree, view, rect, (view.width - iconSize) shr 1, view.paddingTop)
                val scale = (Refl.get(unreadScale, helperObj) as? Number)?.toFloat() ?: 1f
                drawOn(canvas, view, rect, scale, translate = true)
                null
            }
        }
    }
}
