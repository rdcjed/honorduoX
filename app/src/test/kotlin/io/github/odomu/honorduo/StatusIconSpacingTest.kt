package io.github.odomu.honorduo

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import io.github.odomu.honorduo.hook.statusbar.StatusBarRowManager
import io.github.odomu.honorduo.hook.statusbar.StatusIconSpacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class StatusIconSpacingTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private class LayoutCountingView(context: Context) : View(context) {
        var writes = 0
        override fun setLayoutParams(params: ViewGroup.LayoutParams?) {
            writes++
            super.setLayoutParams(params)
        }
    }

    private fun component(root: LinearLayout): LayoutCountingView {
        if (root.childCount == 0) root.addView(View(root.context), LinearLayout.LayoutParams(20, 20).apply {
            marginEnd = (4 * root.resources.displayMetrics.density).roundToInt()
        })
        return LayoutCountingView(root.context).also {
            root.addView(it, LinearLayout.LayoutParams(100, 20).apply { gravity = Gravity.CENTER_VERTICAL })
            it.writes = 0
        }
    }

    /** Exercise the actual component layout writer, followed by the real spacing pass. */
    private fun syncComponent(view: View, baseStartDp: Int = 0, gapEndDp: Int = 0) {
        val method = StatusBarRowManager::class.java.getDeclaredMethod(
            "size", View::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Float::class.javaPrimitiveType,
        )
        method.isAccessible = true
        method.invoke(StatusBarRowManager, view, 100, 20, gapEndDp, baseStartDp, view.resources.displayMetrics.density)
    }

    @Test
    fun nonzeroSpacingDoesNotKeepRequestingLayoutsDuringComponentSync() {
        val root = LinearLayout(context)
        val view = component(root)
        try {
            for (spacing in listOf(2, -2, 3)) {
                syncComponent(view)
                StatusIconSpacing.applyRight(root, spacing)
                val settledWrites = view.writes
                repeat(30) {
                    syncComponent(view)
                    StatusIconSpacing.applyRight(root, spacing)
                }
                assertEquals("Settled spacing must not start another layout", settledWrites, view.writes)
                assertEquals((spacing * view.resources.displayMetrics.density).roundToInt(),
                    (view.layoutParams as LinearLayout.LayoutParams).marginStart)
            }
        } finally {
            StatusIconSpacing.applyRight(root, 0)
        }
    }

    @Test
    fun componentBaseMarginCanChangeAndZeroRestoresItWithoutTouchingItsEndGap() {
        val root = LinearLayout(context)
        val view = component(root)
        val density = view.resources.displayMetrics.density
        try {
            syncComponent(view, baseStartDp = 1, gapEndDp = 4)
            StatusIconSpacing.applyRight(root, 2)
            syncComponent(view, baseStartDp = 3, gapEndDp = 4)
            StatusIconSpacing.applyRight(root, 2)
            val params = view.layoutParams as LinearLayout.LayoutParams
            assertEquals((3 * density).roundToInt() + (2 * density).roundToInt(), params.marginStart)
            assertEquals((4 * density).roundToInt(), params.marginEnd)
            StatusIconSpacing.applyRight(root, 0)
            assertEquals((3 * density).roundToInt(), params.marginStart)
            val settledWrites = view.writes
            repeat(30) {
                syncComponent(view, baseStartDp = 3, gapEndDp = 4)
                StatusIconSpacing.applyRight(root, 0)
            }
            assertEquals(settledWrites, view.writes)
        } finally {
            StatusIconSpacing.applyRight(root, 0)
        }
    }

    @Test
    fun negativeSpacingDoesNotPullTheFirstVisibleIconOutsideItsParent() {
        val root = LinearLayout(context)
        val emptyGroup = View(context)
        root.addView(emptyGroup, LinearLayout.LayoutParams(0, 20))
        val signal = LayoutCountingView(context)
        root.addView(signal, LinearLayout.LayoutParams(100, 20))
        try {
            StatusIconSpacing.applyRight(root, -3)
            root.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 300, 20)
            assertEquals(0, (emptyGroup.layoutParams as LinearLayout.LayoutParams).marginStart)
            assertEquals(0, signal.left)
        } finally { StatusIconSpacing.applyRight(root, 0) }
    }

    @Test
    fun negativeSpacingConsumesOnlyTheAvailableGapBetweenTightIcons() {
        val root = LinearLayout(context)
        val signal = View(context)
        val battery = View(context)
        root.addView(signal, LinearLayout.LayoutParams(100, 20).apply { marginEnd = 2 })
        root.addView(battery, LinearLayout.LayoutParams(50, 20))
        try {
            StatusIconSpacing.applyRight(root, -3)
            root.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 300, 20)
            assertEquals(0, signal.left)
            assertEquals(signal.right, battery.left)
        } finally { StatusIconSpacing.applyRight(root, 0) }
    }

    @Test
    fun negativeSpacingPreservesScaledFootprintsAndThenRestoresTheNativeGap() {
        val root = LinearLayout(context)
        val signal = View(context)
        val battery = View(context)
        root.addView(signal, LinearLayout.LayoutParams(100, 20))
        root.addView(battery, LinearLayout.LayoutParams(50, 20).apply { marginStart = 2 })
        try {
            for (scale in listOf(0.5f, 0.8f, 1.2f)) {
                signal.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY))
                io.github.odomu.honorduo.hook.statusbar.StatusBarIconScale.apply(signal, scale)
                StatusIconSpacing.applyRight(root, -3)
                root.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 300, 20)
                assertEquals(signal.left + 100 * scale, battery.left.toFloat(), 0.01f)
            }
            StatusIconSpacing.applyRight(root, 0)
            assertEquals(2, (battery.layoutParams as LinearLayout.LayoutParams).marginStart)
        } finally {
            StatusIconSpacing.applyRight(root, 0)
            io.github.odomu.honorduo.hook.statusbar.StatusBarIconScale.restore(signal)
        }
    }

    @Test
    fun nativeGroupLeadingIconIsNotIndentedOrClippedAndGapChangesRemainStable() {
        val base = context.resources
        val groupId = View.generateViewId()
        val resources = object : Resources(base.assets, base.displayMetrics, base.configuration) {
            override fun getIdentifier(name: String?, defType: String?, defPackage: String?): Int =
                if (name == "signalIcons") groupId else 0
        }
        val wrapped = object : ContextWrapper(context) {
            override fun getResources(): Resources = resources
        }
        val root = LinearLayout(wrapped)
        val group = LinearLayout(wrapped).apply { id = groupId }
        val first = LayoutCountingView(wrapped)
        val second = LayoutCountingView(wrapped)
        group.addView(first, LinearLayout.LayoutParams(50, 20).apply { marginEnd = 4 })
        group.addView(second, LinearLayout.LayoutParams(40, 20))
        root.addView(group, LinearLayout.LayoutParams(-2, 20))
        try {
            fun pass() {
                StatusIconSpacing.applyRight(root, -3)
                root.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 300, 20)
            }
            repeat(3) { pass() }
            assertEquals(0, first.left)
            assertEquals(0, (group.layoutParams as LinearLayout.LayoutParams).marginStart)
            assertEquals(51, second.left)
            val writes = first.writes + second.writes
            repeat(30) { pass() }
            assertEquals(writes, first.writes + second.writes)
        } finally { StatusIconSpacing.applyRight(root, 0) }
    }

    @Test
    fun disappearingLeadingIconRestoresTheNewLeadingMarginWithoutRepeatedLayouts() {
        val root = LinearLayout(context)
        val wifi = LayoutCountingView(context)
        val signal = LayoutCountingView(context)
        root.addView(wifi, LinearLayout.LayoutParams(20, 20).apply { marginEnd = 4 })
        root.addView(signal, LinearLayout.LayoutParams(100, 20))
        fun pass() {
            StatusIconSpacing.applyRight(root, -3)
            root.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 300, 20)
        }
        try {
            repeat(3) {
                wifi.visibility = View.VISIBLE
                repeat(3) { pass() }
                assertEquals(21, signal.left)
                wifi.visibility = View.GONE
                repeat(3) { pass() }
                assertEquals(0, signal.left)
                val writes = signal.writes
                repeat(30) { pass() }
                assertEquals(writes, signal.writes)
            }
        } finally { StatusIconSpacing.applyRight(root, 0) }
    }


    @Test
    fun negativeRightSpacingUsesNativeWifiGuttersBetweenBluetoothAndSignal() {
        val base = context.resources
        val wifiGroupId = View.generateViewId()
        val wifiComboId = View.generateViewId()
        val resources = object : Resources(base.assets, base.displayMetrics, base.configuration) {
            override fun getIdentifier(name: String?, defType: String?, defPackage: String?): Int =
                when (name) {
                    "wifi_group" -> wifiGroupId
                    "wifi_combo" -> wifiComboId
                    else -> 0
                }
        }
        val wrapped = object : ContextWrapper(context) {
            override fun getResources(): Resources = resources
        }
        val root = LinearLayout(wrapped)
        val bluetooth = View(wrapped)
        val wifi = android.widget.FrameLayout(wrapped).apply { id = wifiComboId }
        val wifiGroup = LinearLayout(wrapped).apply { id = wifiGroupId }
        val wifiIcon = View(wrapped).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        val signal = View(wrapped)
        wifiGroup.addView(wifiIcon, LinearLayout.LayoutParams(20, 20))
        val edge = View(wrapped).apply { visibility = View.INVISIBLE }
        wifiGroup.addView(edge, LinearLayout.LayoutParams(4, 20))
        wifi.addView(wifiGroup, android.widget.FrameLayout.LayoutParams(-2, 20).apply { marginStart = 5 })
        root.addView(bluetooth, LinearLayout.LayoutParams(20, 20))
        root.addView(wifi, LinearLayout.LayoutParams(-2, 20))
        root.addView(signal, LinearLayout.LayoutParams(20, 20))
        fun layout(spacing: Int) {
            StatusIconSpacing.applyRight(root, spacing)
            root.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 300, 20)
        }
        fun gaps(): Pair<Int, Int> {
            val wifiStart = wifi.left + wifiGroup.left + wifiIcon.left
            return (wifiStart - bluetooth.right) to (signal.left - wifiStart - wifiIcon.width)
        }
        try {
            layout(0)
            assertEquals(5 to 4, gaps())
            layout(2)
            assertEquals(7 to 6, gaps())
            layout(-2)
            assertEquals(3 to 2, gaps())
            repeat(10) { layout(-8) }
            assertEquals(0 to 0, gaps())
            // If the same edge is occupied by an indicator, it is no longer usable space.
            edge.setBackgroundColor(android.graphics.Color.BLACK)
            edge.visibility = View.VISIBLE
            layout(-8)
            assertEquals(0 to 4, gaps())
            edge.visibility = View.INVISIBLE
            layout(0)
            assertEquals(5 to 4, gaps())
        } finally { StatusIconSpacing.applyRight(root, 0) }
    }
    @Test
    fun missingVendorResourceNamesAreNotSearchedAgainOnEveryLayout() {
        val base = context.resources
        var lookups = 0
        val resources = object : Resources(base.assets, base.displayMetrics, base.configuration) {
            override fun getIdentifier(name: String?, defType: String?, defPackage: String?): Int {
                lookups++
                return 0
            }
        }
        val wrapped = object : ContextWrapper(context) {
            override fun getResources(): Resources = resources
        }
        val root = LinearLayout(wrapped)
        component(root)
        try {
            StatusIconSpacing.applyRight(root, 2)
            val firstLookups = lookups
            assertTrue(firstLookups > 0)
            repeat(30) { StatusIconSpacing.applyRight(root, 2) }
            assertEquals(firstLookups, lookups)
        } finally {
            StatusIconSpacing.applyRight(root, 0)
        }
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun statusTailAndAsymmetricWifiInsetAreBalancedAcrossSpacingSettings() {
        val base = context.resources
        val statusId = View.generateViewId()
        // Resource IDs are process-wide, including the cached "wifi_signal" lookup.
        val wifiId = android.R.id.icon
        val resources = object : Resources(base.assets, base.displayMetrics, base.configuration) {
            override fun getIdentifier(name: String?, defType: String?, defPackage: String?) = when (name) {
                "statusIcons" -> statusId
                "wifi_signal" -> wifiId
                else -> 0
            }
        }
        val wrapped = object : ContextWrapper(context) {
            override fun getResources(): Resources = resources
        }
        var draws = 0
        var writes = 0
        fun icon(width: Int, start: Int, end: Int) = object : android.widget.ImageView(wrapped) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                draws++
                super.onDraw(canvas)
            }
            override fun setLayoutParams(params: ViewGroup.LayoutParams?) {
                writes++
                super.setLayoutParams(params)
            }
        }.apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_XY
            val bitmap = android.graphics.Bitmap.createBitmap(width, 32, android.graphics.Bitmap.Config.ARGB_8888)
            for (x in start until width - end) bitmap.setPixel(x, 16, android.graphics.Color.BLACK)
            setImageBitmap(bitmap)
        }
        val root = LinearLayout(wrapped)
        val status = LinearLayout(wrapped).apply { id = statusId }
        status.addView(icon(33, 3, 4), LinearLayout.LayoutParams(33, 32))
        val wifi = icon(64, 15, 13).apply { id = wifiId }
        val speed = View(wrapped)
        root.addView(status, LinearLayout.LayoutParams(-2, 32))
        root.addView(speed, LinearLayout.LayoutParams(0, 32))
        root.addView(wifi, LinearLayout.LayoutParams(64, 32))
        fun layout(gap: Int) {
            StatusIconSpacing.applyRight(root, gap)
            root.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(32, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 300, 32)
        }
        try {
            layout(0)
            assertEquals(33, wifi.left)
            layout(0)
            assertEquals(29, wifi.left)
            val settledWrites = writes
            repeat(30) { layout(0) }
            assertEquals(settledWrites, writes)
            assertEquals(2, draws)
            layout(-1)
            assertEquals(28, wifi.left)
            repeat(10) { layout(-8) }
            assertEquals(7, wifi.left + 15 - (status.right - 4))
            speed.layoutParams = LinearLayout.LayoutParams(51, 32)
            repeat(3) { layout(0) }
            assertEquals(speed.right, wifi.left)
            repeat(3) { layout(-8) }
            assertEquals(-8, wifi.left - speed.right)
            speed.visibility = View.GONE
            repeat(3) { layout(-8) }
            assertEquals(7, wifi.left + 15 - (status.right - 4))
            layout(2)
            assertEquals(31, wifi.left)
            layout(0)
            assertEquals(29, wifi.left)
            StatusIconSpacing.restoreRight(root)
            assertEquals(0, (wifi.layoutParams as LinearLayout.LayoutParams).marginStart)
            repeat(3) { layout(0) }
            assertEquals(29, wifi.left)
        } finally { StatusIconSpacing.restoreRight(root) }
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun negativeSpacingUsesTransparentWifiArtworkMargins() {
        val base = context.resources
        val wifiId = android.R.id.icon
        val resources = object : Resources(base.assets, base.displayMetrics, base.configuration) {
            override fun getIdentifier(name: String?, defType: String?, defPackage: String?): Int =
                when (name) {
                    "wifi_signal" -> wifiId
                    "statusIcons" -> android.R.id.content
                    else -> 0
                }
        }
        val wrapped = object : ContextWrapper(context) {
            override fun getResources(): Resources = resources
        }
        val root = LinearLayout(wrapped)
        val bt = View(wrapped)
        var draws = 0
        val wifi = object : android.widget.ImageView(wrapped) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                draws++
                super.onDraw(canvas)
            }
        }.apply {
            id = wifiId
            scaleType = android.widget.ImageView.ScaleType.FIT_XY
            val bitmap = android.graphics.Bitmap.createBitmap(40, 20, android.graphics.Bitmap.Config.ARGB_8888)
            for (y in 1..18) for (x in 6..33) bitmap.setPixel(x, y, android.graphics.Color.BLACK)
            setImageBitmap(bitmap)
        }
        val signal = View(wrapped)
        root.addView(bt, LinearLayout.LayoutParams(20, 20))
        root.addView(wifi, LinearLayout.LayoutParams(40, 20))
        root.addView(signal, LinearLayout.LayoutParams(20, 20))
        fun layout(spacing: Int, balance: Boolean = true) {
            StatusIconSpacing.applyRight(root, spacing, balanceWifi = balance)
            root.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 300, 20)
        }
        try {
            layout(0)
            assertEquals(20, wifi.left)
            assertEquals(60, signal.left)
            repeat(3) { layout(-3, balance = false) }
            assertEquals(17, wifi.left)
            assertEquals(54, signal.left)
            repeat(3) { layout(-3) }
            // Optical balancing trims another pixel, retaining the 2px ink guard.
            assertEquals(2, signal.left - (wifi.left + 34))
            repeat(3) { layout(-12) }
            assertEquals(16, wifi.left) // Keep 2px by the visible pixels on each side.
            assertEquals(52, signal.left)
            assertEquals(1, draws)
            // The next cache miss must see only the new, asymmetric artwork.
            val next = android.graphics.Bitmap.createBitmap(40, 20, android.graphics.Bitmap.Config.ARGB_8888)
            next.setPixel(12, 1, android.graphics.Color.BLACK)
            next.setPixel(30, 17, android.graphics.Color.BLACK)
            wifi.setImageBitmap(next)
            repeat(10) { layout(-12) }
            assertEquals(2, draws)
            assertEquals(10, wifi.left)
            assertEquals(43, signal.left)
            layout(0)
            assertEquals(20, wifi.left)
            assertEquals(60, signal.left)
        } finally { StatusIconSpacing.applyRight(root, 0) }
    }

}
