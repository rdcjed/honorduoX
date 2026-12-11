package io.github.odomu.honorduo

import io.github.odomu.honorduo.model.DesktopLayoutProgress
import io.github.odomu.honorduo.model.DesktopLayoutProgressReporter
import io.github.odomu.honorduo.model.DesktopLayoutStage
import org.junit.Assert.*
import org.junit.Test

class DesktopLayoutProgressTest {
    @Test fun progressNeverMovesBackAndDuplicateUpdatesAreSuppressed() {
        val events = mutableListOf<DesktopLayoutProgress>()
        val reporter = DesktopLayoutProgressReporter(events::add)
        reporter.report(DesktopLayoutStage.READING, 30)
        reporter.report(DesktopLayoutStage.READING, 30)
        reporter.report(DesktopLayoutStage.READING, 20)
        reporter.report(DesktopLayoutStage.CHECKING, 25)
        assertEquals(listOf(DesktopLayoutProgress(DesktopLayoutStage.READING, 30),
            DesktopLayoutProgress(DesktopLayoutStage.CHECKING, 30)), events)
    }

    @Test fun nativeCompletionDoesNotFinishTheWholeOperation() {
        val events = mutableListOf<DesktopLayoutProgress>()
        val reporter = DesktopLayoutProgressReporter(events::add)
        reporter.range(DesktopLayoutStage.READING, 5, 75, 100)
        reporter.range(DesktopLayoutStage.SAVING, 80, 99, 100)
        assertEquals(99, events.last().percent)
        assertTrue(events.none { it.stage == DesktopLayoutStage.COMPLETE })
        reporter.report(DesktopLayoutStage.COMPLETE, 100)
        assertEquals(DesktopLayoutProgress(DesktopLayoutStage.COMPLETE, 100), events.last())
    }

    @Test fun progressParserRejectsErrorsNoiseAndOutOfRangeValues() {
        val prefix = DesktopLayoutProgressReporter.PREFIX
        assertEquals(0, DesktopLayoutProgressReporter.parse(prefix + "0"))
        assertEquals(100, DesktopLayoutProgressReporter.parse(prefix + "100"))
        listOf(prefix + "-1", prefix + "101", prefix + "oops", "HONORDUOX_LAYOUT_ERROR:100", "log 50")
            .forEach { assertNull(DesktopLayoutProgressReporter.parse(it)) }
    }
}
