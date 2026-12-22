package com.nothing.enhancer.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreeFingerSwipeDetectorTest {
    private val width = 1260
    private val height = 2800
    private val density = 2.8f

    private fun ThreeFingerSwipeDetector.send(
        action: Int,
        actionIndex: Int,
        time: Long,
        vararg pointers: Triple<Int, Float, Float>,
        w: Int = width,
        h: Int = height,
    ): Boolean {
        val ids = IntArray(pointers.size) { pointers[it].first }
        val xs = FloatArray(pointers.size) { pointers[it].second }
        val ys = FloatArray(pointers.size) { pointers[it].third }
        return onEvent(action, actionIndex, time, pointers.size, ids, xs, ys, w, h, density)
    }

    @Test fun triggersMidSwipeDuringActionMoveOnceOnly() {
        val d = ThreeFingerSwipeDetector()
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_DOWN, 0, 100L, Triple(0, 300f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 1, 120L,
            Triple(0, 300f, 800f), Triple(1, 600f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 2, 140L,
            Triple(0, 300f, 800f), Triple(1, 600f, 800f), Triple(2, 900f, 800f)))

        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 180L,
            Triple(0, 300f, 920f), Triple(1, 600f, 920f), Triple(2, 900f, 920f)))

        assertTrue(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 210L,
            Triple(0, 300f, 990f), Triple(1, 600f, 990f), Triple(2, 900f, 990f)))

        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 240L,
            Triple(0, 300f, 1200f), Triple(1, 600f, 1200f), Triple(2, 900f, 1200f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_UP, 2, 260L,
            Triple(0, 300f, 1200f), Triple(1, 600f, 1200f), Triple(2, 900f, 1200f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_UP, 0, 280L, Triple(0, 300f, 1200f)))
    }

    @Test fun allowsWiderFingerSpacingThanStock500PxAndStaggeredLanding() {
        val d = ThreeFingerSwipeDetector()
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_DOWN, 0, 100L, Triple(0, 100f, 700f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 1, 130L,
            Triple(0, 100f, 760f), Triple(1, 660f, 720f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 2, 160L,
            Triple(0, 100f, 820f), Triple(1, 660f, 770f), Triple(2, 1200f, 740f)))

        assertTrue(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 220L,
            Triple(0, 100f, 920f), Triple(1, 660f, 920f), Triple(2, 1200f, 870f)))
    }

    @Test fun rejectsHorizontalAndPinchGesturesAndFourFingerSwipes() {
        val d = ThreeFingerSwipeDetector()
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_DOWN, 0, 100L, Triple(0, 300f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 1, 110L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 2, 120L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f), Triple(2, 700f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 200L,
            Triple(0, 600f, 1020f), Triple(1, 800f, 1020f), Triple(2, 1000f, 1020f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_UP, 0, 240L, Triple(0, 600f, 1020f)))

        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_DOWN, 0, 500L, Triple(0, 300f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 1, 510L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 2, 520L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f), Triple(2, 700f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 3, 530L,
            Triple(0, 300f, 850f), Triple(1, 500f, 850f), Triple(2, 700f, 850f), Triple(3, 50f, 2500f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 550L,
            Triple(0, 300f, 1100f), Triple(1, 500f, 1100f), Triple(2, 700f, 1100f), Triple(3, 50f, 2500f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_UP, 3, 560L,
            Triple(0, 300f, 1100f), Triple(1, 500f, 1100f), Triple(2, 700f, 1100f), Triple(3, 50f, 2500f)))
        assertTrue(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 570L,
            Triple(0, 300f, 1120f), Triple(1, 500f, 1120f), Triple(2, 700f, 1120f)))
    }

    @Test fun partialScreenshotSuppressionBlocksFullScreenshotUntilNextGesture() {
        val d = ThreeFingerSwipeDetector()
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_DOWN, 0, 100L, Triple(0, 300f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 1, 110L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 2, 120L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f), Triple(2, 700f, 800f)))

        d.suppressCurrentGesture()
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 700L,
            Triple(0, 300f, 1200f), Triple(1, 500f, 1200f), Triple(2, 700f, 1200f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_UP, 2, 720L,
            Triple(0, 300f, 1200f), Triple(1, 500f, 1200f), Triple(2, 700f, 1200f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_UP, 0, 740L, Triple(0, 300f, 1200f)))

        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_DOWN, 0, 1000L, Triple(0, 300f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 1, 1010L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 2, 1020L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f), Triple(2, 700f, 800f)))
        assertTrue(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 1080L,
            Triple(0, 300f, 1020f), Triple(1, 500f, 1020f), Triple(2, 700f, 1020f)))
    }

    @Test fun worksWhenFirstFingerWasAlreadyRestingOnScreen() {
        val d = ThreeFingerSwipeDetector()
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_DOWN, 0, 100L, Triple(0, 300f, 400f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 1, 1600L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f)))
        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_POINTER_DOWN, 2, 1640L,
            Triple(0, 300f, 800f), Triple(1, 500f, 800f), Triple(2, 700f, 800f)))

        assertFalse(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 1660L,
            Triple(0, 300f, 850f), Triple(1, 500f, 850f), Triple(2, 700f, 850f)))
        assertTrue(d.send(ThreeFingerSwipeDetector.ACTION_MOVE, 0, 1720L,
            Triple(0, 300f, 1000f), Triple(1, 500f, 1000f), Triple(2, 700f, 1000f)))
    }
}
