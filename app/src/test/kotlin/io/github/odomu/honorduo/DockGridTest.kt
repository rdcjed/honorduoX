package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.*
import org.junit.Assert.*
import org.junit.Test

class DockGridTest {
    private val base = DecorSettings.Default.change(Decor.Dock, 1)

    @Test fun searchDefaultsAndOverridesAreIndependentForEachRowCount() {
        val two = DecorSettings.read("dock=1;dockRows=2;dockAutoHeight=0")
        assertTrue(two.on(two.dockSearchOption))
        assertFalse(base.on(base.dockSearchOption))
        val visible = two.change(two.dockSearchOption, 0).change(Decor.DockHideSearch, 1)
        val restored = DecorSettings.read(visible.encode())
        assertFalse(restored.on(restored.dockSearchOption))
        val one = restored.change(Decor.DockRows, 1)
        assertTrue(one.on(one.dockSearchOption))
        assertFalse(restored.change(Decor.DockRows, 2).on(Decor.DockDoubleHideSearch))
        val reselected = one.change(Decor.DockHideSearch, 0).change(Decor.DockRows, 2)
        assertTrue(reselected.on(reselected.dockSearchOption))
        assertFalse(reselected.change(Decor.DockRows, 1).on(Decor.DockHideSearch))
    }

    @Test fun insertionUsesTheNewRowLengthsBeforeLayout() {
        for (rtl in listOf(false, true)) for (n in 1..15) {
            val old = DockGrid(n, 2, 830f, 230f, 8f, 12f, rtl)
            val drop = old.withCount(n + 1)
            val laidOut = DockGrid(n + 1, 2, 830f, 230f, 8f, 12f, rtl)
            assertSame(old, old.withCount(n))
            for (rank in 0..n) {
                assertEquals(laidOut.x(rank), drop.x(rank), 0.001f)
                assertEquals(laidOut.y(rank), drop.y(rank), 0.001f)
                assertEquals(rank, laidOut.nearest(drop.x(rank), drop.y(rank)))
            }
        }
    }

    @Test fun dropFollowsScaledIconCenterInBothRows() {
        val grid = DockGrid(8, 2, 500f, 120f, 0f, 0f)
        val scale = grid.iconScale(80f)
        assertEquals(0.75f, scale, 0.001f)
        assertEquals(24f, grid.iconCenterY(0, 100, 12, 60, scale), 0.001f)
        assertEquals(84f, grid.iconCenterY(4, 100, 12, 60, scale), 0.001f)
        assertEquals(90f, grid.iconCenterY(4, 100, 12, null, scale), 0.001f)
        assertEquals(1f, grid.iconScale(52f), 0.001f)
    }

    @Test fun droppingAtEachVisualSlotMapsToItsNativeRankWithoutCrossingNeighbors() {
        for (n in 2..16) for (rtl in listOf(false, true)) {
            val grid = DockGrid(n, 2, 1200f, 360f, 0f, 0f, rtl)
            for (rank in 0 until n) {
                val center = intArrayOf(110 + rank * 220, 286)
                val out = FloatArray(2)
                for (dx in listOf(-120f, 0f, 120f)) {
                    grid.mapDrag(grid.x(rank) + dx, grid.y(rank), rank, center, 220, out)
                    assertTrue(kotlin.math.abs(out[0] - center[0]) < 110)
                    assertEquals(286f, out[1], 0.01f)
                    assertEquals(dx.compareTo(0f), out[0].compareTo(center[0].toFloat()))
                }
            }
        }
    }

    @Test fun capacityKeepsExcessIconsAndDefaults() {
        assertEquals(5, base.dockCapacity(5, 0))
        for (cols in 3..8) for (rows in 1..2) {
            val d = base.change(Decor.DockColumns, cols - 2).change(Decor.DockRows, rows)
            assertEquals(if (rows == 1) cols.coerceIn(4, 6) else rows * cols, d.dockCapacity(5, 0))
            assertEquals(16, d.dockCapacity(5, 16))
            assertEquals(5, d.change(Decor.Dock, 0).dockCapacity(5, 3))
            assertEquals(d, DecorSettings.read(d.encode()))
        }
    }

    @Test fun onlyExperimentalDoubleRowOverridesNativeIconGrid() {
        val experimental = base.change(Decor.DockRows, 2)
            .change(Decor.DockWidth, 70).change(Decor.DockIcons, 75).change(Decor.DockGapX, 18)
        assertTrue(experimental.usesExperimentalDockGrid())
        val single = experimental.change(Decor.DockRows, 1).change(Decor.DockSingleColumns, 2)
        assertFalse(single.usesExperimentalDockGrid())
        assertEquals(5, single.dockCapacity(5, 0))
        assertEquals(75, single.change(Decor.DockRows, 2)[Decor.DockIcons])
        assertFalse(experimental.change(Decor.Dock, 0).usesExperimentalDockGrid())
    }

    @Test fun singleRowLimitDoesNotChangeDoubleRowPresetOrRemoveExistingIcons() {
        val previous = base.change(Decor.DockColumns, 6)
        assertEquals(6, previous.dockCapacity(5, 0))
        for (limit in 4..6) {
            val one = DecorSettings.read(previous.change(Decor.DockSingleColumns, limit - 3).encode())
            assertEquals(limit, one.dockCapacity(5, 0))
            assertEquals(8, one.dockCapacity(5, 8))
            val two = one.change(Decor.DockRows, 2)
            assertEquals(16, two.dockCapacity(5, 0))
            assertEquals(limit, two.change(Decor.DockRows, 1).dockCapacity(5, 0))
        }
    }

    @Test fun allSlotsStayInsideAndMapBackToRank() {
        for (n in 1..16) for (rows in 1..2) for (rtl in listOf(false, true)) {
            for (gap in listOf(0f, 1f, 12f, 24f)) {
                val grid = DockGrid(n, rows, 252f, 40f, gap, gap, rtl)
                for (i in 0 until n) {
                    val x = grid.x(i)
                    val y = grid.y(i)
                    assertTrue(x in 0f..252f && y in 0f..40f)
                    assertEquals(i, grid.nearest(x, y))
                    for (j in 0 until i) assertTrue(
                        kotlin.math.abs(grid.x(j) - x) >= grid.cell - 0.01f ||
                        kotlin.math.abs(grid.y(j) - y) >= grid.cell - 0.01f)
                }
            }
        }
    }

    @Test fun fillingFifthSlotDoesNotDisplaceBottomRightIcon() {
        val existing = (0..15).toSet() - 4
        assertTrue(reuseDockVacancy(2, 16, existing.size))
        assertEquals(emptyMap<Int, Int>(), dockRankMoves(16, existing, null, 4, emptySet()))
        assertFalse(reuseDockVacancy(2, 15, 15))
        assertFalse(reuseDockVacancy(1, 6, 5))
    }

    @Test fun everyVacancyAndDropTargetPreservesAllOtherIcons() {
        for (slots in 2..16) {
            val ranks = (0 until slots).toSet()
            assertFalse(reuseDockVacancy(2, slots, slots))
            for (hole in ranks) for (target in ranks) {
                val existing = ranks - hole
                assertTrue(reuseDockVacancy(2, slots, existing.size))
                val moves = checkNotNull(dockRankMoves(slots, existing, null, target, emptySet()))
                assertEquals(ranks - target, existing.map { moves[it] ?: it }.toSet())
                assertEquals(kotlin.math.abs(hole - target), moves.size)
            }
        }
    }

    @Test fun dockRankMoveShiftsOnlyTheIconsBetweenSourceAndTarget() {
        val all = (0..4).toSet()
        assertEquals(mapOf(2 to 1, 3 to 2), dockRankMoves(5, all, 1, 3, emptySet()))
        assertEquals(mapOf(1 to 2, 2 to 3), dockRankMoves(5, all, 3, 1, emptySet()))
        assertNull(dockRankMoves(5, all, 1, 3, setOf(2)))
        assertNull(dockRankMoves(5, all, null, 3, emptySet()))
        assertEquals(mapOf(3 to 4), dockRankMoves(5, setOf(0, 1, 2, 3), null, 3, emptySet()))
    }

    @Test fun dockDropPlanKeepsPreviewUntilTheLauncherConfirmsAValidResult() {
        val plan = DockDropPlan(1)
        plan.hover(4)
        assertEquals(4, plan.target(6))
        assertNull(plan.target(4))
        assertFalse(plan.nativeResult(-1, 6))
        assertEquals(4, plan.target(6))
        assertTrue(plan.nativeResult(3, 6))
        plan.hover(4)
        assertEquals(3, plan.target(6))
        plan.hover(5)
        assertEquals(5, plan.target(6))
    }

    @Test fun visualRowOffsetDoesNotMoveOutsideNativeDockRow() {
        val grid = DockGrid(6, 2, 500f, 120f, 0f, 0f)
        val out = FloatArray(2)
        for (rank in 0 until grid.count) {
            for (dy in listOf(-40f, 0f, 40f)) {
                grid.mapDrag(grid.x(rank), grid.y(rank) + dy, rank, intArrayOf(160, 90), 100, out)
                assertEquals(90f, out[1], 0.01f)
            }
        }
    }

    @Test fun denseRowsReduceSpacingBeforeShrinkingIcons() {
        val full = DockGrid(16, 2, 1215f, 360f, 64f, 0f)
        assertEquals(1215f / 8, full.cell, 0.01f)
        val partial = DockGrid(12, 2, 1215f, 360f, 64f, 0f)
        assertEquals(180f, partial.cell, 0.01f)
        assertEquals(207f, partial.x(1) - partial.x(0), 0.01f)
        assertEquals(full.cell, full.withCount(15).cell, 0.01f)
    }

    @Test fun horizontalGapStartsAtZeroWithoutSwitchingLayoutModes() {
        val zero = DockGrid(8, 2, 500f, 100f, 0f, 0f)
        val one = DockGrid(8, 2, 500f, 100f, 1f, 0f)
        assertEquals(zero.cell, zero.x(1) - zero.x(0), 0.01f)
        assertEquals(one.cell + 1f, one.x(1) - one.x(0), 0.01f)
    }

    @Test fun verticalGapNeverPullsRowsTogetherOnNarrowGrids() {
        for (count in 2..16) for (width in listOf(280f, 320f, 460f)) for (gapX in listOf(0f, 24f)) {
            var previous = 68f
            for (gap in 0..24) {
                val grid = DockGrid(count, 2, width, 136f, gapX, gap.toFloat())
                val distance = grid.y(count - 1) - grid.y(0)
                assertTrue(distance >= previous && distance <= previous + 1f)
                assertTrue(grid.y(0) >= grid.cell / 2f)
                assertTrue(grid.y(count - 1) <= 136f - grid.cell / 2f)
                previous = distance
            }
        }
    }

    @Test fun dragRetainsSlotAcrossSmallBoundaryJitter() {
        val g = DockGrid(8, 2, 500f, 100f, 0f, 0f)
        val x = g.x(0)
        assertEquals(0, g.nearest(x, 52f, 0))
        assertEquals(4, g.nearest(x, 57f, 0))
        assertEquals(4, g.nearest(x, 48f, 4))
        assertEquals(0, g.nearest(x, 43f, 4))
        val midpoint = (x + g.x(1)) / 2
        assertEquals(0, g.nearest(midpoint + 2f, g.y(0), 0))
        assertEquals(1, g.nearest(midpoint + 8f, g.y(0), 0))
    }

    @Test fun doubleRowCentersOddCountAndAutoHeightPreservesManualValue() {
        val grid = DockGrid(5, 2, 360f, 120f, 0f, 0f)
        assertEquals(30f, grid.y(2), 0f)
        assertEquals(90f, grid.y(3), 0f)
        assertEquals(360f, grid.x(3) + grid.x(4), 0.01f)
        val d = base.change(Decor.DockHeight, 70).change(Decor.DockRows, 2)
        assertEquals(136, d.dockHeight())
        val manual = d.change(Decor.DockAutoHeight, 0).change(Decor.DockDoubleHeight, 142)
        assertEquals(142, manual.dockHeight())
        assertEquals(70, manual.change(Decor.DockRows, 1).dockHeight())
        assertEquals(112, manual.change(Decor.DockDoubleHeight, 40).dockHeight())
        assertEquals(144, d.change(Decor.DockGapY, 24).dockHeight())
    }
}
