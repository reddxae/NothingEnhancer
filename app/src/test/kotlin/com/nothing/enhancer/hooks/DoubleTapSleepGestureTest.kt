package com.nothing.enhancer.hooks

import com.nothing.enhancer.hooks.DoubleTapSleepGesture.Action.*
import com.nothing.enhancer.hooks.DoubleTapSleepGesture.Result.*
import org.junit.Assert.assertEquals
import org.junit.Test

class DoubleTapSleepGestureTest {
    private val gesture = DoubleTapSleepGesture()
    private fun send(action: DoubleTapSleepGesture.Action, down: Long, time: Long,
        x: Float = 20f, y: Float = 10f, eligible: Boolean = true, pointers: Int = 1) =
        gesture.onEvent(DoubleTapSleepGesture.Event(action, down, time, x, y, pointers), eligible, 8f, 40f, 300)

    @Test fun doubleTapSleepsOnceAcrossDuplicateDispatchLayers() {
        assertEquals(PASS, send(DOWN, 100, 100))
        assertEquals(PASS, send(DOWN, 100, 100))
        assertEquals(PASS, send(UP, 100, 130))
        assertEquals(PASS, send(UP, 100, 130))
        assertEquals(SLEEP, send(DOWN, 200, 200))
        assertEquals(CONSUME, send(DOWN, 200, 200))
        assertEquals(CONSUME, send(UP, 200, 230, eligible = false))
        assertEquals(PASS, send(DOWN, 400, 400, eligible = false))
    }

    @Test fun draggingNeverSleepsEvenWhenFingerReturnsToStart() {
        send(DOWN, 100, 100)
        send(MOVE, 100, 120, y = 30f)
        send(MOVE, 100, 125)
        send(UP, 100, 130)
        assertEquals(PASS, send(DOWN, 200, 200))
    }

    @Test fun sleepsOnSecondDownWithoutWaitingForTimeoutOrUp() {
        assertEquals(PASS, send(DOWN, 100, 100))
        assertEquals(PASS, send(UP, 100, 130))
        assertEquals(SLEEP, send(DOWN, 131, 131))
        assertEquals(CONSUME, send(UP, 131, 150))
    }

    @Test fun cancelMultitouchAndOutOfBoundsDiscardFirstTap() {
        for (interrupt in listOf(CANCEL, OTHER, MOVE)) {
            gesture.reset()
            send(DOWN, 100, 100)
            send(UP, 100, 130)
            send(interrupt, 100, 140, pointers = 2)
            assertEquals(PASS, send(DOWN, 200, 200))
        }
        gesture.reset()
        send(DOWN, 100, 100, eligible = false)
        send(UP, 100, 130, eligible = false)
        assertEquals(PASS, send(DOWN, 200, 200))
    }

    @Test fun timeoutDistanceAndLongPressAreNotDoubleTaps() {
        send(DOWN, 100, 100)
        send(UP, 100, 130)
        assertEquals(PASS, send(DOWN, 500, 500))
        send(UP, 500, 520)
        assertEquals(PASS, send(DOWN, 600, 600, x = 80f))
        gesture.reset()
        send(DOWN, 100, 100)
        send(UP, 100, 500)
        assertEquals(PASS, send(DOWN, 600, 600))
    }
}
