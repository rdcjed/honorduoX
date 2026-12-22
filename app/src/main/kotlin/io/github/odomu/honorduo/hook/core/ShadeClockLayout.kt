package io.github.odomu.honorduo.hook.core

import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import io.github.libxposed.api.XposedModule
import io.github.odomu.honorduo.model.ModuleConfig
import io.github.odomu.honorduo.model.StatusState
import java.lang.ref.WeakReference
import java.lang.reflect.Method

/** Reserve room for the date before MagicOS measures the clock first. */
internal object ShadeClockLayout {
    private const val HEADER = "com.android.systemui.statusbar.notification.panelheader.compose.NotifCenterHeaderKt"
    @Volatile var dateLine = ""
    private var width = 0
    private var lastConstraints: Long? = null
    private val paint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD } }
    private var cached: Fit? = null
    private data class Fit(val original: Any, val adjusted: Any, val date: String, val width: Int, val density: Float, val slotDp: Float)

    fun install(module: XposedModule, cl: ClassLoader): Int {
        val layout = Refl.cls("${HEADER}\$DateAndTime\$2\$1", cl) ?: return 0
        val measure = layout.declaredMethods.firstOrNull { it.name.startsWith("measure-") &&
            it.parameterCount == 3 && it.parameterTypes.last() == Long::class.javaPrimitiveType } ?: return 0
        val constraints = Refl.cls("androidx.compose.ui.unit.Constraints", cl) ?: return 0
        val maxWidth = Refl.methodNamed(constraints, "getMaxWidth-impl", 1) ?: return 0
        val header = Refl.cls(HEADER, cl) ?: return 0
        val text = header.declaredMethods.firstOrNull { it.name.startsWith("OverrideTextColorText-") &&
            it.parameterCount == 10 && it.parameterTypes[5].name == "androidx.compose.ui.text.TextStyle" } ?: return 0
        val merge = text.parameterTypes[5].declaredMethods.firstOrNull {
            it.name.startsWith("merge-") && it.name.endsWith("\$default") && it.parameterCount == 9
        } ?: return 0

        // Use SystemUI's Compose classes, not the module's own copy of Compose.
        val sizeKt = Refl.cls("androidx.compose.foundation.layout.SizeKt", cl)
        val slot = sizeKt?.declaredMethods?.firstOrNull {
            it.name.startsWith("width-") && it.parameterCount == 2 &&
                it.parameterTypes[0] == text.parameterTypes[2] && it.parameterTypes[1] == Float::class.javaPrimitiveType
        }?.let { method -> ClockSlot { base, dp -> Refl.invoke(method, null, base, dp) } }

        val n = SystemUiHook.hook(module, measure, "honorduo-shade-clock-width") { chain ->
            val packed = chain.getArg(2) as? Long
            if (packed != null && lastConstraints != packed) {
                lastConstraints = packed
                val px = Refl.invoke(maxWidth, null, packed) as? Int
                if (px != null && px in 1 until Int.MAX_VALUE) width = px
            }
            chain.proceed()
        }
        if (n == 0) return 0
        return n + SystemUiHook.hook(module, text, "honorduo-shade-clock-fit") { chain ->
            val style = chain.getArg(5)
            if (chain.getArg(1) != "clock" || style == null) return@hook chain.proceed()
            val modifier = chain.getArg(2) ?: return@hook chain.proceed()
            val old = cached
            val original = if (style === old?.adjusted) old.original else style
            val fit = runCatching { fit(original, merge) }.getOrNull()
            val adjusted = fit?.adjusted ?: original
            val sized = slot?.applyTo(modifier, fit?.slotDp) ?: modifier
            if (sized === modifier && adjusted === style) chain.proceed()
            else chain.proceed(chain.args.toTypedArray().apply {
                this[2] = sized
                this[5] = adjusted
            })
        }
    }

    private fun fit(original: Any, merge: Method): Fit? {
        val old = cached
        val date = dateLine
        if (!ModuleConfig.appearance().shadeSeconds || date.isBlank() || width <= 0) return null
        val res = StatusState.appContext()?.resources ?: return null
        val density = res.displayMetrics.density
        if (old != null && original === old.original && date == old.date &&
            width == old.width && density == old.density) return old

        val span = Refl.get(Refl.field(original.javaClass, "spanStyle"), original) ?: return null
        val unit = Refl.get(Refl.field(span.javaClass, "fontSize"), span) as? Long ?: return null
        val sp = Float.fromBits(unit.toInt())
        if (unit ushr 32 != 1L || !sp.isFinite() || sp <= 0f) return null
        paint.textSize = res.getDimension(Refl.resId(res, "notif_center_header_clock_date_size", "dimen"))
        val dateWidth = paint.measureText(date)
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, res.displayMetrics)
        // Proportional digits vary in width. Reserve six widest digits plus
        // both separators once, independent of the currently displayed second.
        val digit = ('0'..'9').maxOf { paint.measureText(it.toString()) }
        val clockWidth = digit * 6 + paint.measureText("::")
        val scale = scaleFor(width, dateWidth, clockWidth, density)
        val slotDp = kotlin.math.ceil(clockWidth * TYPEFACE_ALLOWANCE * scale) / density
        if (slotDp <= 0f || !slotDp.isFinite()) return null
        // Compose TextUnit packs the unit type above the float. Merge only
        // fontSize, retaining the native weight, colour and font family.
        val size = (unit and -0x100000000L) or ((sp * scale).toRawBits().toLong() and 0xffffffffL)
        val adjusted = if (scale == 1f) original else
            merge.invoke(null, original, 0L, size, null, null, 0L, 0, 0L, 0xfffffd) ?: original
        return Fit(original, adjusted, date, width, density, slotDp).also { cached = it }
    }

    private const val TYPEFACE_ALLOWANCE = 1.14f

    internal fun scaleFor(width: Int, dateWidth: Float, clockWidth: Float, density: Float): Float {
        if (width <= 0 || clockWidth <= 0 || dateWidth <= 0) return 1f
        // Keep a gap and allow for the vendor clock's wider figures. Even on
        // very narrow panels the time keeps at least its original HH:mm width.
        return ((width - dateWidth - 12f * density) / (clockWidth * TYPEFACE_ALLOWANCE)).coerceIn(5f / 8f, 1f)
    }
}

/** A recomposition can hand back the previous modifier. Never stack widths or
 * retain Compose nodes (and the click listeners they contain) after disposal. */
internal class ClockSlot(private val withWidth: (Any, Float) -> Any?) {
    private var base = WeakReference<Any>(null)
    private var sized = WeakReference<Any>(null)
    private var widthDp = 0f

    fun applyTo(modifier: Any, dp: Float?): Any {
        val previous = sized.get()
        val original = if (modifier === previous) base.get() ?: modifier else modifier
        if (dp == null) return original
        if (previous != null && original === base.get() && dp == widthDp) return previous
        val result = withWidth(original, dp) ?: return original
        base = WeakReference(original)
        sized = WeakReference(result)
        widthDp = dp
        return result
    }
}
