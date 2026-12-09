package com.nothing.enhancer.hooks

internal fun interface EssentialKeyCancellation { fun cancel() }
internal fun interface EssentialKeyScheduler {
    fun at(uptime: Long, action: () -> Unit): EssentialKeyCancellation
}

internal class EssentialKeyGestureDetector(private val scheduler: EssentialKeyScheduler,
    private val maxTapCount: () -> Int, private val onGesture: (EssentialGesture) -> Unit) {
    companion object {
        const val LONG_PRESS_MS = 500L
        const val MULTI_TAP_MS = 400L
    }
    private var lastDown: Long? = null
    private var held = false
    private var taps = 0
    private var completedUntil: Long? = null
    private var trailingDown = false
    val pending: Boolean get() = held || taps != 0
    private var holdTimer: EssentialKeyCancellation? = null
    private var tapTimer: EssentialKeyCancellation? = null

    fun down(downTime: Long, repeat: Int) {
        if (repeat != 0 || lastDown == downTime) return
        val deadline = completedUntil
        if (deadline != null && downTime < deadline) {
            lastDown = downTime; trailingDown = true
            return // Ignore trailing taps in an already-dispatched burst.
        }
        completedUntil = null; trailingDown = false
        tapTimer?.cancel(); tapTimer = null
        holdTimer?.cancel()
        lastDown = downTime
        held = true
        holdTimer = scheduler.at(downTime + LONG_PRESS_MS) {
            if (held && lastDown == downTime) emit(EssentialGesture.LONG)
        }
    }

    fun up(downTime: Long, eventTime: Long, canceled: Boolean) {
        if (trailingDown && lastDown == downTime) {
            trailingDown = false
            if (canceled || eventTime < downTime) reset() else completedUntil = eventTime + MULTI_TAP_MS
            return
        }
        if (!held || lastDown != downTime) return
        held = false
        holdTimer?.cancel(); holdTimer = null
        if (canceled || eventTime < downTime) { reset(); return }
        if (eventTime - downTime >= LONG_PRESS_MS) { emit(EssentialGesture.LONG); return }
        taps = (taps + 1).coerceAtMost(3)
        val maximum = maxTapCount().coerceIn(1, 3)
        if (taps >= maximum) {
            val gesture = when (taps) { 1 -> EssentialGesture.SINGLE; 2 -> EssentialGesture.DOUBLE; else -> EssentialGesture.TRIPLE }
            emit(gesture)
            if (maximum > 1) completedUntil = eventTime + MULTI_TAP_MS
            return
        }
        tapTimer?.cancel()
        tapTimer = scheduler.at(eventTime + MULTI_TAP_MS) {
            emit(when (taps) { 1 -> EssentialGesture.SINGLE; 2 -> EssentialGesture.DOUBLE; else -> EssentialGesture.TRIPLE })
        }
    }

    fun reset() {
        holdTimer?.cancel(); holdTimer = null
        tapTimer?.cancel(); tapTimer = null
        held = false
        taps = 0
        completedUntil = null; trailingDown = false
    }
    private fun emit(gesture: EssentialGesture) { reset(); onGesture(gesture) }
}
