package com.nothing.enhancer.hooks

import kotlin.math.hypot

internal class DoubleTapSleepGesture {
    enum class Action { DOWN, MOVE, UP, CANCEL, OTHER }
    enum class Result { PASS, SLEEP, CONSUME }
    data class Event(val action: Action, val downTime: Long, val time: Long,
        val x: Float, val y: Float, val pointers: Int = 1)

    private var previous: Event? = null
    private var lastResult = Result.PASS
    private var consumedDown: Long? = null
    private var down: Event? = null
    private var firstUp: Event? = null

    fun isActive(): Boolean = down != null || consumedDown != null || firstUp != null

    fun reset() {
        previous = null
        lastResult = Result.PASS
        consumedDown = null
        down = null
        firstUp = null
    }

    fun onEvent(event: Event, eligible: Boolean, touchSlop: Float,
        doubleTapSlop: Float, timeout: Long): Result {
        if (event == previous) return if (lastResult == Result.SLEEP) Result.CONSUME else lastResult
        previous = event
        if (consumedDown == event.downTime) {
            lastResult = Result.CONSUME
            return lastResult
        }
        consumedDown = null
        lastResult = Result.PASS
        if (!eligible || event.pointers != 1) {
            down = null
            firstUp = null
            return lastResult
        }
        when (event.action) {
            Action.DOWN -> {
                val first = firstUp
                firstUp = null
                if (first != null && event.time - first.time in 1..timeout &&
                    hypot(event.x - first.x, event.y - first.y) <= doubleTapSlop) {
                    consumedDown = event.downTime
                    down = null
                    lastResult = Result.SLEEP
                } else down = event
            }
            Action.MOVE -> down?.let {
                if (hypot(event.x - it.x, event.y - it.y) > touchSlop) {
                    down = null
                    firstUp = null
                }
            }
            Action.UP -> {
                val start = down
                firstUp = if (start != null && start.downTime == event.downTime &&
                    event.time - start.time in 0..timeout &&
                    hypot(event.x - start.x, event.y - start.y) <= touchSlop) event else null
                down = null
            }
            Action.CANCEL, Action.OTHER -> { down = null; firstUp = null }
        }
        return lastResult
    }
}
