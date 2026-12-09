package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test

class EssentialKeyGestureDetectorTest {
    private class Clock : EssentialKeyScheduler {
        data class Job(val time: Long, val action: () -> Unit, var canceled: Boolean = false)
        private val jobs = mutableListOf<Job>()
        override fun at(uptime: Long, action: () -> Unit): EssentialKeyCancellation {
            val job = Job(uptime, action); jobs += job
            return EssentialKeyCancellation { job.canceled = true }
        }
        fun advance(time: Long) {
            while (true) {
                val job = jobs.filter { !it.canceled && it.time <= time }.minByOrNull { it.time } ?: return
                job.canceled = true; job.action()
            }
        }
    }
    @Test fun singleRunsAtReleaseWithoutAssignedMultiTap() {
        val clock = Clock(); val events = mutableListOf<EssentialGesture>()
        val detector = EssentialKeyGestureDetector(clock, { 1 }, events::add)
        detector.down(100, 0); detector.up(100, 130, false)
        assertEquals(listOf(EssentialGesture.SINGLE), events)
        clock.advance(1000); assertEquals(1, events.size)
    }
    @Test fun terminalGestureRunsAtReleaseAndExtraTapsDoNotMisfire() {
        for (maximum in 2..3) for (taps in 1..5) {
            val clock = Clock(); val events = mutableListOf<EssentialGesture>()
            val detector = EssentialKeyGestureDetector(clock, { maximum }, events::add)
            for (tap in 0 until taps) {
                val time = 100L + 100 * tap
                clock.advance(time); detector.down(time, 0); detector.up(time, time + 20, false)
                assertEquals(if (tap + 1 >= maximum) 1 else 0, events.size)
            }
            val deadline = 100L + 100 * (taps - 1) + 20 + 400
            clock.advance(deadline - 1)
            assertEquals(if (taps >= maximum) 1 else 0, events.size)
            clock.advance(deadline)
            assertEquals(listOf(when (minOf(taps, maximum)) { 1 -> EssentialGesture.SINGLE; 2 -> EssentialGesture.DOUBLE; else -> EssentialGesture.TRIPLE }), events)
            assertFalse(detector.pending)
            detector.down(deadline + 1, 0); detector.up(deadline + 1, deadline + 20, false)
            clock.advance(deadline + 420); assertEquals(2, events.size)
        }
    }
    @Test fun doubleStillWaitsIfTripleIsAssignedAndThirdHoldRemainsLong() {
        val clock = Clock(); val events = mutableListOf<EssentialGesture>()
        val detector = EssentialKeyGestureDetector(clock, { 3 }, events::add)
        detector.down(100, 0); detector.up(100, 120, false)
        detector.down(200, 0); detector.up(200, 220, false)
        clock.advance(619); assertTrue(events.isEmpty())
        clock.advance(620); assertEquals(listOf(EssentialGesture.DOUBLE), events)
        detector.down(1000, 0); detector.up(1000, 1020, false)
        detector.down(1100, 0); detector.up(1100, 1120, false)
        detector.down(1200, 0); clock.advance(1700)
        assertEquals(listOf(EssentialGesture.DOUBLE, EssentialGesture.LONG), events)
        detector.up(1200, 1800, false); clock.advance(2500); assertEquals(2, events.size)
    }
    @Test fun holdFiresOnceWithoutWaitingForReleaseAndRepeatsAreIgnored() {
        val clock = Clock(); val events = mutableListOf<EssentialGesture>()
        val detector = EssentialKeyGestureDetector(clock, { 3 }, events::add)
        detector.down(100, 0); detector.down(100, 1)
        clock.advance(599); assertTrue(events.isEmpty())
        clock.advance(600); assertEquals(listOf(EssentialGesture.LONG), events)
        detector.down(100, 2); detector.up(100, 1100, false)
        clock.advance(2000); assertEquals(1, events.size)
    }
    @Test fun physicalDurationSurvivesBusyHandlerAndOrphanReleasesDoNothing() {
        val clock = Clock(); val events = mutableListOf<EssentialGesture>()
        val detector = EssentialKeyGestureDetector(clock, { 3 }, events::add)
        detector.up(1, 100, false); assertTrue(events.isEmpty())
        detector.down(100, 0); detector.up(100, 600, false)
        assertEquals(listOf(EssentialGesture.LONG), events)
        clock.advance(2000); assertEquals(1, events.size)
    }
    @Test fun cancellationsAndHeldFollowupCannotRunAnOldTap() {
        val clock = Clock(); val events = mutableListOf<EssentialGesture>()
        val detector = EssentialKeyGestureDetector(clock, { 3 }, events::add)
        detector.down(100, 0); detector.up(100, 120, false); detector.reset()
        clock.advance(1000); assertTrue(events.isEmpty())
        detector.down(1100, 0); detector.up(1100, 1120, false)
        detector.down(1300, 0); clock.advance(1800)
        assertEquals(listOf(EssentialGesture.LONG), events)
        detector.up(1300, 1900, false); clock.advance(2500); assertEquals(1, events.size)
        detector.down(3000, 0); detector.up(3000, 3020, true)
        clock.advance(4000); assertEquals(1, events.size)
    }
}
