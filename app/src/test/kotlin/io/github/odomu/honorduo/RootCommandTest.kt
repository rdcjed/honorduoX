package io.github.odomu.honorduo

import io.github.odomu.honorduo.ui.manager.collectRootOutput
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class RootCommandTest {
    private class Command(val exit: Int? = 0) : Process() {
        var stopped = false
        var budget = 0L
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getInputStream(): Nothing = error("Must not wait for pipe EOF")
        override fun getErrorStream(): Nothing = error("Merged stderr")
        override fun waitFor(): Nothing = error("Unbounded wait")
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
            budget = unit.toMillis(timeout)
            return exit != null
        }
        override fun isAlive() = exit == null && !stopped
        override fun exitValue() = checkNotNull(exit)
        override fun destroy() { stopped = true }
    }

    @Test fun timedOutShellIsTerminatedAndOutputRemoved() {
        val shell = Command(null)
        lateinit var capture: File
        var attempts = 0
        assertThrows(TimeoutException::class.java) {
            collectRootOutput(30_000L) { capture = it; attempts++; shell }
        }
        assertEquals(1, attempts)
        assertEquals(30_000L, shell.budget)
        assertTrue(shell.stopped)
        assertFalse(capture.exists())
    }

    @Test fun preservesOutputAndExitErrorsAndCleansUpEvenWhenStartFails() {
        assertEquals("requested", collectRootOutput(1000) { it.writeText("requested\n"); Command() })
        val failure = assertThrows(IllegalStateException::class.java) {
            collectRootOutput(1000) { it.writeText("access denied"); Command(1) }
        }
        assertEquals("access denied", failure.message)
        lateinit var capture: File
        assertThrows(IllegalStateException::class.java) {
            collectRootOutput(1000) { capture = it; error("Missing su") }
        }
        assertFalse(capture.exists())
    }
}
