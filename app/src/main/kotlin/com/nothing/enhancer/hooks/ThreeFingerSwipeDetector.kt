package com.nothing.enhancer.hooks

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

internal class ThreeFingerSwipeDetector {
    companion object {
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val ACTION_CANCEL = 3
        const val ACTION_POINTER_DOWN = 5
        const val ACTION_POINTER_UP = 6

        private const val FINGER_COUNT = 3
        private const val SWIPE_THRESHOLD_DP = 64f
        private const val MAX_SHORT_SIDE_RATIO = 0.14f
        private const val MIN_FINGER_RATIO = 0.6f
        private const val MAX_NEIGHBOR_SHORT_SIDE_RATIO = 0.75f
        private const val MAX_ALL_DOWN_WINDOW_MS = 650L
        private const val MAX_JOIN_WINDOW_MS = 500L
    }

    private data class DownPoint(val x: Float, val y: Float, val time: Long)
    private data class StartPoint(val x: Float, val y: Float)

    private val downPoints = HashMap<Int, DownPoint>(4)
    private val trackedStarts = HashMap<Int, StartPoint>(FINGER_COUNT)
    private var armed = false
    private var triggered = false
    private var suppressed = false

    fun reset() {
        armed = false
        triggered = false
        suppressed = false
        downPoints.clear()
        trackedStarts.clear()
    }

    fun suppressCurrentGesture() {
        suppressed = true
        armed = false
    }

    fun onEvent(
        actionMasked: Int,
        actionIndex: Int,
        eventTime: Long,
        pointerCount: Int,
        pointerIds: IntArray,
        xs: FloatArray,
        ys: FloatArray,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
    ): Boolean {
        when (actionMasked) {
            ACTION_DOWN -> {
                reset()
                if (pointerCount > 0) {
                    downPoints[pointerIds[0]] = DownPoint(xs[0], ys[0], eventTime)
                }
                return false
            }

            ACTION_POINTER_DOWN -> {
                if (actionIndex in 0 until pointerCount) {
                    downPoints[pointerIds[actionIndex]] =
                        DownPoint(xs[actionIndex], ys[actionIndex], eventTime)
                }
                if (triggered || suppressed) return false
                if (pointerCount == FINGER_COUNT) {
                    tryArm(eventTime, pointerIds, xs, ys, screenWidth, screenHeight)
                }
                return false
            }

            ACTION_MOVE -> {
                if (!armed || triggered || suppressed || pointerCount != FINGER_COUNT) return false
                if (matchesSwipe(pointerIds, xs, ys, screenWidth, screenHeight, density)) {
                    triggered = true
                    armed = false
                    return true
                }
                return false
            }

            ACTION_POINTER_UP -> {
                val fired = armed && !triggered && !suppressed && pointerCount == FINGER_COUNT &&
                    matchesSwipe(pointerIds, xs, ys, screenWidth, screenHeight, density)
                if (fired) {
                    triggered = true
                    armed = false
                }
                if (actionIndex in 0 until pointerCount) {
                    val liftedId = pointerIds[actionIndex]
                    downPoints.remove(liftedId)
                    if (trackedStarts.containsKey(liftedId)) {
                        armed = false
                    }
                }
                return fired
            }

            ACTION_UP, ACTION_CANCEL -> {
                reset()
                return false
            }

            else -> return false
        }
    }

    private fun tryArm(
        eventTime: Long,
        pointerIds: IntArray,
        xs: FloatArray,
        ys: FloatArray,
        screenWidth: Int,
        screenHeight: Int,
    ) {
        val t0 = downPoints[pointerIds[0]]?.time ?: eventTime
        val t1 = downPoints[pointerIds[1]]?.time ?: eventTime
        val t2 = downPoints[pointerIds[2]]?.time ?: eventTime
        val earliest = minOf(t0, t1, t2)
        val middle = t0 + t1 + t2 - earliest - maxOf(t0, t1, t2)

        val useDownPoints = when {
            eventTime - earliest <= MAX_ALL_DOWN_WINDOW_MS -> true
            eventTime - middle <= MAX_JOIN_WINDOW_MS -> false
            else -> {
                armed = false
                return
            }
        }

        val maxNeighborDist = min(screenWidth, screenHeight) * MAX_NEIGHBOR_SHORT_SIDE_RATIO
        if (maxNeighborDist > 0f && !hasValidSpacing(xs, ys, maxNeighborDist)) {
            armed = false
            return
        }

        trackedStarts.clear()
        for (i in 0 until FINGER_COUNT) {
            val id = pointerIds[i]
            val curX = xs[i]
            val curY = ys[i]
            val down = if (useDownPoints) downPoints[id] else null
            val start = if (down != null && down.y < curY) {
                StartPoint(down.x, down.y)
            } else {
                StartPoint(curX, curY)
            }
            trackedStarts[id] = start
        }
        armed = true
    }

    private fun hasValidSpacing(xs: FloatArray, ys: FloatArray, maxNeighborDist: Float): Boolean {
        val d01 = hypot(xs[0] - xs[1], ys[0] - ys[1])
        val d02 = hypot(xs[0] - xs[2], ys[0] - ys[2])
        val d12 = hypot(xs[1] - xs[2], ys[1] - ys[2])
        return min(d01, d02) < maxNeighborDist &&
            min(d01, d12) < maxNeighborDist &&
            min(d02, d12) < maxNeighborDist
    }

    private fun matchesSwipe(
        pointerIds: IntArray,
        xs: FloatArray,
        ys: FloatArray,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
    ): Boolean {
        val threshold = swipeThresholdPx(screenWidth, screenHeight, density)
        if (threshold <= 0f) return false
        val minFingerDelta = threshold * MIN_FINGER_RATIO

        var sumDy = 0f
        for (i in 0 until FINGER_COUNT) {
            val start = trackedStarts[pointerIds[i]] ?: return false
            val dx = xs[i] - start.x
            val dy = ys[i] - start.y
            if (dy < minFingerDelta || dy <= abs(dx)) return false
            sumDy += dy
        }
        return sumDy / FINGER_COUNT >= threshold
    }

    internal fun swipeThresholdPx(screenWidth: Int, screenHeight: Int, density: Float): Float {
        val shortSide = min(screenWidth, screenHeight)
        if (shortSide <= 0 || density <= 0f) return 0f
        return min(SWIPE_THRESHOLD_DP * density, shortSide * MAX_SHORT_SIDE_RATIO)
    }
}
