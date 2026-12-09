package com.nothing.enhancer.hooks

internal enum class KeyguardTransitionWakeAction {
    HOLD,
    CLEAR_HELD,
    NONE,
}

internal enum class LightRevealWakeAction {
    HOLD,
    CLEAR_HELD,
    NONE,
}

internal object LockScreenWakeSyncPolicy {
    const val SAFETY_RELEASE_MS = 350L

    private val SLEEP_STATES = setOf("DOZING", "AOD", "OFF")
    private const val LOCKSCREEN_STATE = "LOCKSCREEN"

    fun isSleepState(stateName: String?): Boolean = stateName in SLEEP_STATES

    fun decideKeyguardTransition(
        fromState: String?,
        toState: String?,
        isDozing: Boolean,
    ): KeyguardTransitionWakeAction {
        if (toState == LOCKSCREEN_STATE && fromState in SLEEP_STATES) {
            return if (isDozing) KeyguardTransitionWakeAction.HOLD else KeyguardTransitionWakeAction.NONE
        }
        return KeyguardTransitionWakeAction.CLEAR_HELD
    }

    fun decideLightReveal(
        reveal: Boolean,
        isDozing: Boolean,
    ): LightRevealWakeAction {
        if (!reveal) return LightRevealWakeAction.CLEAR_HELD
        return if (isDozing) LightRevealWakeAction.HOLD else LightRevealWakeAction.NONE
    }
}
