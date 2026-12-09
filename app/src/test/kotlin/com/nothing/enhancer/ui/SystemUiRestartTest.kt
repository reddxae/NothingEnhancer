package com.nothing.enhancer.ui

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class SystemUiRestartTest {
    private class FakeProcess(val completed: Boolean, val status: Int = 0, val interrupt: Boolean = false) : Process() {
        var destroyed = false
        var forced = false
        var timeout = 0L
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getInputStream() = ByteArrayInputStream(byteArrayOf())
        override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
        override fun waitFor() = status
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
            this.timeout = unit.toSeconds(timeout)
            if (interrupt) throw InterruptedException()
            return completed
        }
        override fun exitValue() = status
        override fun isAlive() = !completed && !destroyed
        override fun destroy() { destroyed = true }
        override fun destroyForcibly(): Process { forced = true; destroy(); return this }
    }

    @Test fun commandTargetsOnlyTheExactSystemUiProcess() {
        assertEquals("command -v pkill >/dev/null 2>&1 || exit 127; pkill -x -f com.android.systemui", SystemUiRestart.COMMAND)
    }

    @Test fun successAndRootDenialAreReportedAndCleanedUp() {
        val success = FakeProcess(true)
        assertTrue(SystemUiRestart.finish(success))
        assertEquals(30L, success.timeout)
        assertTrue(success.destroyed)
        val denied = FakeProcess(true, 1)
        assertFalse(SystemUiRestart.finish(denied))
        assertTrue(denied.destroyed)
    }

    @Test fun timeoutTerminatesTheRootHelper() {
        val process = FakeProcess(false)
        assertFalse(SystemUiRestart.finish(process))
        assertTrue(process.forced)
    }

    @Test fun cancellationPreservesInterruptionAndTerminatesTheHelper() {
        val process = FakeProcess(false, interrupt = true)
        try {
            assertFalse(SystemUiRestart.finish(process))
            assertTrue(Thread.currentThread().isInterrupted)
            assertTrue(process.forced)
        } finally { Thread.interrupted() }
    }
}
