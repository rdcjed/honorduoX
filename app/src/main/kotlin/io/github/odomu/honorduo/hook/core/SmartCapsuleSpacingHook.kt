package io.github.odomu.honorduo.hook.core

import android.content.res.Configuration
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.ui.render.SmartCapsuleThemeRenderer
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * One rule for the native compact capsule, independent of its record/app.
 * The vendor measures and lays out its content first; adjust the two native
 * content groups within the same layout pass, before any frame is drawn.
 * Neither measured sizes nor native animated transforms are changed.
 */
internal object SmartCapsuleSpacingHook {
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val hosts = WeakHashMap<View, Unit>()
    private var lastConfig: List<Any>? = null
    private val refresh = Runnable {
        for (host in hosts.keys.toList()) if (host.isAttachedToWindow) host.requestLayout()
    }

    internal fun desiredGapDp(widthOffset: Int): Float =
        (8f + widthOffset.coerceIn(-20, 20) * (if (widthOffset < 0) .15f else .2f)).coerceIn(5f, 12f)

    /** Largest allowed common outer gap, leaving a protected center interval. */
    internal fun commonGap(width: Float, hole: Float, leftWidth: Float,
        rightWidth: Float, desired: Float, minimum: Float, guard: Float): Float? {
        if (!width.isFinite() || !hole.isFinite() || !leftWidth.isFinite() ||
            !rightWidth.isFinite() || !desired.isFinite() || !minimum.isFinite() || !guard.isFinite() ||
            width <= 0f || hole <= 0f || hole >= width || leftWidth <= 0f || rightWidth <= 0f ||
            minimum < 0f || guard < 0f) return null
        val max = (width - hole) / 2f - guard - maxOf(leftWidth, rightWidth)
        if (max < minimum) return null
        return desired.coerceIn(minimum,max)
    }

    internal fun groupShifts(width: Float, leftEdge: Float, rightEdge: Float,
        gap: Float): Pair<Int, Int> =
        (gap-leftEdge).roundToInt() to (width-gap-rightEdge).roundToInt()

    fun install(module: XposedModule, cl: ClassLoader): Int {
        val n = runCatching { NativeAccess(cl) }.getOrNull() ?: return 0
        return SystemUiHook.hook(module,n.layout,"honorduo-capsule-adaptive-spacing-layout") { chain ->
            val result = chain.proceed()
            runCatching {
                val host = chain.thisObject as? ViewGroup ?: return@runCatching
                hosts[host] = Unit
                align(host,n)
            }
            result
        }
    }

    fun onConfigChanged() {
        val a = ModuleConfig.appearance()
        val values = listOf(ModuleConfig.get().enabled,a.smartCapsuleWidthOffset,
            a.smartCapsuleHeightOffset,a.smartCapsuleTheme)
        if (lastConfig == values) return
        lastConfig = values
        // Only a configuration change requests layout. No media event, delay,
        // animation-end listener or recurring frame callback drives spacing.
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    private data class Piece(val root: View, val bounds: RectF)

    private fun visual(view: View, x: Float, y: Float, depth: Int = 0): RectF? {
        if (view.visibility == View.GONE || view.width <= 0 || view.height <= 0) return null
        val local = RectF()
        when (view) {
            is ImageView -> {
                val d = view.drawable
                if (d != null && !d.bounds.isEmpty) {
                    local.set(d.bounds)
                    view.imageMatrix.mapRect(local)
                    local.offset(view.paddingLeft.toFloat(),view.paddingTop.toFloat())
                } else {
                    // A native image slot can be laid out before its first drawable.
                    // Use its geometry immediately rather than wait for a callback.
                    local.set(view.paddingLeft.toFloat(),view.paddingTop.toFloat(),
                        (view.width-view.paddingRight).toFloat(),(view.height-view.paddingBottom).toFloat())
                }
                // Include any module-owned decoration drawn over the native
                // image (line or ring) when measuring the visual outer edge.
                SmartCapsuleMusicProgressHook.overlayVisualBounds(view)?.let {
                    if (local.isEmpty) local.set(it) else local.union(it)
                }
            }
            is TextView -> {
                val lines = view.layout
                if (lines != null && lines.lineCount > 0 && view.text.isNotEmpty()) {
                    var l = Float.POSITIVE_INFINITY
                    var r = Float.NEGATIVE_INFINITY
                    for (i in 0 until lines.lineCount) {
                        l = minOf(l,lines.getLineLeft(i))
                        r = maxOf(r,lines.getLineRight(i))
                    }
                    local.set(l+view.totalPaddingLeft-view.scrollX,
                        (view.totalPaddingTop-view.scrollY+lines.getLineTop(0)).toFloat(),
                        r+view.totalPaddingLeft-view.scrollX,
                        (view.totalPaddingTop-view.scrollY+lines.getLineBottom(lines.lineCount-1)).toFloat())
                }
            }
            is ViewGroup -> {
                if (depth < 4) for (i in 0 until view.childCount) {
                    val child = view.getChildAt(i)
                    if (child.visibility != View.VISIBLE) continue
                    val rect = visual(child,child.left.toFloat()-view.scrollX,
                        child.top.toFloat()-view.scrollY,depth+1) ?: continue
                    if (local.isEmpty) local.set(rect) else local.union(rect)
                }
            }
        }
        if (local.isEmpty) {
            // Unknown native content (clock/wave/control) uses its padded box.
            local.set(view.paddingLeft.toFloat(),view.paddingTop.toFloat(),
                (view.width-view.paddingRight).toFloat(),(view.height-view.paddingBottom).toFloat())
        }
        if (local.isEmpty || !local.left.isFinite() || !local.top.isFinite() ||
            !local.right.isFinite() || !local.bottom.isFinite()) return null
        local.offset(x,y)
        return local
    }

    private fun collect(host: ViewGroup, fields: List<java.lang.reflect.Field?>): List<Piece> {
        val result = ArrayList<Piece>(3)
        for (field in fields) {
            val root = field?.get(host) as? View ?: continue
            if (root.parent !== host || root.visibility != View.VISIBLE ||
                result.any { it.root === root }) continue
            val rect = visual(root,root.left.toFloat(),root.top.toFloat()) ?: continue
            result.add(Piece(root,rect))
        }
        return result
    }

    private fun union(pieces: List<Piece>): RectF? {
        if (pieces.isEmpty()) return null
        val out = RectF(pieces[0].bounds)
        for (i in 1 until pieces.size) out.union(pieces[i].bounds)
        return out
    }

    private fun align(host: ViewGroup,n: NativeAccess) {
        if (!ModuleConfig.get().enabled ||
            host.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
            host.layoutDirection != View.LAYOUT_DIRECTION_LTR ||
            !SmartCapsuleSizeHook.supportsCategory((n.category.get(host) as? Enum<*>)?.name) ||
            n.empty.getBoolean(host) || n.holeMode.getInt(host) != 1) return
        val w = host.width.toFloat()
        val h = host.height.toFloat()
        val hole = n.cutoutWidth.getInt(host).toFloat()
        val holeHeight = n.cutoutHeight.getInt(host).toFloat()
        val density = host.resources.displayMetrics.density
        if (w <= 0f || h <= 0f || density <= 0f || holeHeight <= 0f || h < holeHeight) return

        // These are the actual vendor content slots, covering image/image,
        // image/text, text/image, text/text, mixed content and wave/text.
        // No MediaCard, app package, controller or active-animation checks.
        val left = collect(host,n.leftSlots)
        val right = collect(host,n.rightSlots)
        val l = union(left) ?: return
        val r = union(right) ?: return
        if (l.centerX() >= w/2 || r.centerX() <= w/2 || l.right <= 0f || r.left >= w) return
        val a = ModuleConfig.appearance()
        val minimum = 5f*density
        val guard = 3f*density
        val gap = commonGap(w,hole,l.width(),r.width(),desiredGapDp(a.smartCapsuleWidthOffset)*density,
            minimum,guard) ?: return
        val maxGap = commonGap(w,hole,l.width(),r.width(),w,minimum,guard) ?: return
        // Geometry may be narrower during the vendor opening/closing animation.
        // Respect the exact current bounds and shape every layout; where there
        // is no safe solution, leave the native positions untouched.
        val style = a.smartCapsuleTheme
        val shape: Path = if (style != 0 && style in SmartCapsuleThemeRenderer.ids && !n.specialCharge.getBoolean(host))
            SmartCapsuleThemeRenderer.Artwork(style,w,h,holeHeight,density).path
        else (n.boundary.get(host) as? Path) ?: return
        val region = Region()
        region.setPath(shape,Region(0,0,ceil(w).toInt(),ceil(h).toInt()))
        fun fits(rect: RectF, dx: Int): Boolean {
            val q = Region(floor(rect.left+dx-density*.5f).toInt(),
                floor(rect.top-density*.5f).toInt(),ceil(rect.right+dx+density*.5f).toInt(),
                ceil(rect.bottom+density*.5f).toInt())
            q.op(region,Region.Op.DIFFERENCE)
            return q.isEmpty
        }
        var candidate = gap
        repeat(12) {
            if (candidate > maxGap) return
            val (lx,rx) = groupShifts(w,l.left,r.right,candidate)
            if (kotlin.math.abs(lx) <= 20*density && kotlin.math.abs(rx) <= 20*density &&
                left.all { fits(it.bounds,lx) } && right.all { fits(it.bounds,rx) }) {
                // All content in a side moves together. Internal image/text/clock
                // spacing, the native background, and progress overlay remain intact.
                for (piece in left) if (lx != 0) {
                    piece.root.offsetLeftAndRight(lx)
                    SmartCapsuleMusicProgressHook.onContentPositionChanged(piece.root)
                }
                for (piece in right) if (rx != 0) {
                    piece.root.offsetLeftAndRight(rx)
                    SmartCapsuleMusicProgressHook.onContentPositionChanged(piece.root)
                }
                return
            }
            candidate += density
        }
    }

    private class NativeAccess(cl: ClassLoader) {
        private val cls = cl.loadClass("com.hihonor.systemui.dynamicserver.view.dynamiccapsule.HnDynamicCapsuleLayout")
        val layout = Refl.methodNamed(cls,"onLayout",5) ?: error("layout")
        fun field(s: String) = Refl.field(cls,s) ?: error(s)
        val leftSlots = listOf(field("mLeftImageView"),field("mLeftContainer"),Refl.field(cls,"mWaveView"))
        val rightSlots = listOf(field("mRightImageView"),field("mRightContainer"))
        val category = field("mCapsuleCategoryType")
        val empty = field("mIsEmpty")
        val specialCharge = field("mIsChargeNewCapsule")
        val holeMode = field("mHoleMode")
        val cutoutWidth = field("mDrawHoleWidth")
        val cutoutHeight = field("mHoleHeight")
        val boundary = field("mBoundaryPath")
    }
}
