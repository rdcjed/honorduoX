package io.github.odomu.honorduo

import android.app.Application
import android.view.View
import android.widget.FrameLayout
import io.github.odomu.honorduo.hook.launcher.DockSlots
import io.github.odomu.honorduo.hook.launcher.DockUnlock
import io.github.odomu.honorduo.hook.launcher.LauncherRotation
import io.github.odomu.honorduo.model.DecorSettings
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Exercise the real slot transforms with the launcher's linear, persisted cell ranks. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], manifest = Config.NONE)
class DockLifecycleTest {
    class Cell(@JvmField var cellX: Int) : FrameLayout.LayoutParams(100, 100) {
        @JvmField var tmpCellX = cellX
        @JvmField var useTmpCoords = false
        @JvmField var cellXPort = cellX
        @JvmField var usePortCoords = false
    }

    class Host : FrameLayout(RuntimeEnvironment.getApplication()) {
        var icons = FrameLayout(context)
        fun getCountX() = icons.childCount
        init {
            addView(icons)
            layout(0, 0, 720, 240)
            icons.layout(0, 0, 720, 240)
        }
    }

    private val previous = mutableMapOf<java.lang.reflect.Field, Any?>()
    private val options = DecorSettings.read("dock=1;dockRows=2;dockGapX=12;dockGapY=4")
    private val saved = mapOf("A" to 0, "B" to 1, "C" to 2, "D" to 3, "E" to 4)

    @Before fun bindLauncherFields() {
        // Substitute only the handles that are normally discovered in the launcher process.
        fun bind(name: String, value: Any?) {
            val field = DockSlots::class.java.getDeclaredField(name).apply { isAccessible = true }
            previous[field] = field.get(DockSlots)
            field.set(DockSlots, value)
        }
        bind("occupied", 0)
        bind("container", Host::class.java.getMethod("getIcons"))
        bind("countX", Host::class.java.getMethod("getCountX"))
        bind("rankField", Cell::class.java.getField("cellX"))
        bind("portraitRankField", Cell::class.java.getField("cellXPort"))
        bind("usePortraitRank", Cell::class.java.getField("usePortCoords"))
        bind("temporary", Cell::class.java.getField("useTmpCoords"))
        bind("tmpField", Cell::class.java.getField("tmpCellX"))
        bind("ready", true)
    }

    @After fun restoreLauncherFields() {
        previous.forEach { (field, value) -> field.set(DockSlots, value) }
    }

    private fun Host.bindIcon(id: String) {
        val rank = saved.getValue(id)
        val child = View(context).apply { tag = id }
        icons.addView(child, Cell(rank))
        child.layout(rank * 120, 60, rank * 120 + 100, 160)
    }

    private fun host(order: List<String>) = Host().apply { order.forEach { bindIcon(it) } }
    private fun Host.children() = List(icons.childCount) { icons.getChildAt(it) }
    private fun Host.positions() = children().associate { it.tag to listOf(it.left, it.top, it.scaleX, it.scaleY) }
    private fun Host.applyRows() = DockSlots.apply(this, options, 640f, 192f)

    @Test fun aThousandRebuildsLeaveNoDockEntriesEvenBeforeGarbageCollection() {
        val maps = listOf("layouts", "clipState", "edges", "saved").map { name ->
            DockSlots::class.java.getDeclaredField(name).apply { isAccessible = true }.get(DockSlots) as Map<*, *>
        }
        val baseline = maps.map { it.size }
        val detach = DockSlots::class.java.getDeclaredField("hostDetach").apply { isAccessible = true }
            .get(DockSlots) as View.OnAttachStateChangeListener
        repeat(1_000) {
            val dock = host(saved.keys.toList())
            dock.applyRows()
            dock.applyRows()
            detach.onViewDetachedFromWindow(dock)
            assertEquals(baseline, maps.map { it.size })
            dock.assertRanks()
        }
    }

    @Test fun replacingIconContainerAndDetachingHostRestoresBothTrees() {
        val dock = host(saved.keys.toList())
        val original = dock.positions()
        val old = dock.icons
        dock.applyRows()
        assertNotEquals(original, dock.positions())
        dock.removeView(old)
        dock.icons = FrameLayout(dock.context)
        dock.addView(dock.icons)
        dock.icons.layout(0, 0, 720, 240)
        saved.keys.forEach { dock.bindIcon(it) }
        dock.applyRows()
        assertTrue(old.clipChildren)
        assertEquals(60, old.getChildAt(0).top)
        assertEquals(1f, old.getChildAt(0).scaleX, 0f)
        val detach = DockSlots::class.java.getDeclaredField("hostDetach").apply { isAccessible = true }
            .get(DockSlots) as View.OnAttachStateChangeListener
        repeat(20) {
            dock.applyRows()
            detach.onViewDetachedFromWindow(dock)
            assertEquals(original, dock.positions())
            assertTrue(dock.clipChildren)
            assertTrue(dock.icons.clipChildren)
            dock.assertRanks()
        }
    }

    @Test fun cancelledDragReleasesOnlyItsOwnHostAndCannotAffectAnotherDock() {
        val first = host(saved.keys.toList())
        val second = host(saved.keys.toList())
        val field = DockSlots::class.java.getDeclaredField("activePlan").apply { isAccessible = true }
        val select = DockSlots::class.java.getDeclaredMethod(
            "selectRank", View::class.java, Integer.TYPE, Integer.TYPE,
        ).apply { isAccessible = true }
        select.invoke(DockSlots, first, 2, 5)
        val old = field.get(DockSlots) as View.OnAttachStateChangeListener
        select.invoke(DockSlots, second, 1, 5)
        val active = field.get(DockSlots) as View.OnAttachStateChangeListener
        old.onViewDetachedFromWindow(first)
        DockSlots.restore(first)
        assertSame(active, field.get(DockSlots))
        active.onViewDetachedFromWindow(second)
        assertNull(field.get(DockSlots))
        select.invoke(DockSlots, first, 3, 5)
        DockSlots.restore(first)
        assertNull(field.get(DockSlots))
    }
    private fun Host.assertRanks() = assertEquals(saved, children().associate {
        it.tag to (it.layoutParams as Cell).cellX
    })

    @Test fun coldBindUsesSavedRanksEvenWhenViewsArriveInDifferentOrder() {
        val expected = host(saved.keys.toList()).run {
            try {
                applyRows()
                assertEquals(listOf(3, 2), children().groupingBy { it.top }.eachCount().toSortedMap().values.toList())
                assertEquals(saved.keys.toList(), children().sortedWith(compareBy({ it.top }, { it.left })).map { it.tag })
                positions()
            } finally { DockSlots.restore(this) }
        }
        val restarted = Host()
        try {
            for (id in listOf("E", "C", "B", "D", "A")) {
                restarted.bindIcon(id)
                restarted.applyRows()
            }
            assertEquals(expected, restarted.positions())
            restarted.assertRanks()
        } finally { DockSlots.restore(restarted) }
    }

    @Test fun portraitRebindUsesPortraitRanksWithoutOverwritingLandscapeSlots() {
        val host = host(saved.keys.toList())
        try {
            host.applyRows()
            val portrait = host.positions()
            DockSlots.restore(host)
            for (child in host.children()) {
                val lp = child.layoutParams as Cell
                lp.cellX = saved.size - 1 - lp.cellXPort
                lp.usePortCoords = true
            }
            host.applyRows()
            assertEquals(portrait, host.positions())
            for (child in host.children()) {
                val lp = child.layoutParams as Cell
                assertEquals(saved[child.tag], lp.cellXPort)
                assertEquals(saved.size - 1 - lp.cellXPort, lp.cellX)
            }
        } finally { DockSlots.restore(host) }
    }

    @Test fun unlockAndPortraitReturnDoNotAccumulateOffsetsOrPersistTemporaryRanks() {
        val host = host(saved.keys.toList())
        val native = host.positions()
        try {
            host.applyRows()
            val portrait = host.positions()
            val first = host.icons.getChildAt(0).layoutParams as Cell
            first.tmpCellX = 4
            first.useTmpCoords = true
            host.applyRows()
            assertNotEquals(portrait, host.positions())
            first.useTmpCoords = false
            for (rotation in listOf(1, 3, 1)) {
                assertFalse(LauncherRotation.portraitWindow(2400, 1080, rotation))
                DockSlots.restore(host)
                assertEquals(native, host.positions())
                assertTrue(host.clipChildren && host.icons.clipChildren)
                assertTrue(LauncherRotation.portraitWindow(1080, 2400, 0))
                repeat(2) {
                    host.applyRows()
                    val targets = host.children().toMutableList<View?>()
                    DockUnlock.groupTargets(targets) { it === host }
                    assertEquals(listOf(host), targets)
                    assertEquals(portrait, host.positions())
                    host.assertRanks()
                }
            }
        } finally { DockSlots.restore(host) }
        assertEquals(native, host.positions())
    }
}
