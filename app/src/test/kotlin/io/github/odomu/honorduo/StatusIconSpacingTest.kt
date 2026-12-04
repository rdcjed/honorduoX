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
}
