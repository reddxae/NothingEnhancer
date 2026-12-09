package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockScreenWakeSyncPolicyTest {

    @Test
    fun holdsWakeToLockscreenWhileDozing() {
        for (from in listOf("DOZING", "AOD", "OFF")) {
            assertEquals(
                KeyguardTransitionWakeAction.HOLD,
                LockScreenWakeSyncPolicy.decideKeyguardTransition(from, "LOCKSCREEN", isDozing = true),
            )
            assertTrue(LockScreenWakeSyncPolicy.isSleepState(from))
        }
    }

    @Test
    fun doesNotHoldWakeToLockscreenWhenAlreadyAwake() {
        for (from in listOf("DOZING", "AOD", "OFF")) {
            assertEquals(
                KeyguardTransitionWakeAction.NONE,
                LockScreenWakeSyncPolicy.decideKeyguardTransition(from, "LOCKSCREEN", isDozing = false),
            )
        }
    }

    @Test
    fun clearsHeldOnNonLockscreenOrNonWakeTransitions() {
        assertEquals(
            KeyguardTransitionWakeAction.CLEAR_HELD,
            LockScreenWakeSyncPolicy.decideKeyguardTransition("DOZING", "GONE", isDozing = true),
        )
        assertEquals(
            KeyguardTransitionWakeAction.CLEAR_HELD,
            LockScreenWakeSyncPolicy.decideKeyguardTransition("LOCKSCREEN", "DOZING", isDozing = false),
        )
        assertEquals(
            KeyguardTransitionWakeAction.CLEAR_HELD,
            LockScreenWakeSyncPolicy.decideKeyguardTransition("LOCKSCREEN", "GONE", isDozing = false),
        )
        assertEquals(
            KeyguardTransitionWakeAction.CLEAR_HELD,
            LockScreenWakeSyncPolicy.decideKeyguardTransition("PRIMARY_BOUNCER", "LOCKSCREEN", isDozing = true),
        )
        assertFalse(LockScreenWakeSyncPolicy.isSleepState("LOCKSCREEN"))
        assertFalse(LockScreenWakeSyncPolicy.isSleepState("GONE"))
        assertFalse(LockScreenWakeSyncPolicy.isSleepState(null))
    }

    @Test
    fun lightRevealHeldOnlyWhenRevealingWhileDozing() {
        assertEquals(
            LightRevealWakeAction.HOLD,
            LockScreenWakeSyncPolicy.decideLightReveal(reveal = true, isDozing = true),
        )
        assertEquals(
            LightRevealWakeAction.NONE,
            LockScreenWakeSyncPolicy.decideLightReveal(reveal = true, isDozing = false),
        )
        assertEquals(
            LightRevealWakeAction.CLEAR_HELD,
            LockScreenWakeSyncPolicy.decideLightReveal(reveal = false, isDozing = true),
        )
        assertEquals(
            LightRevealWakeAction.CLEAR_HELD,
            LockScreenWakeSyncPolicy.decideLightReveal(reveal = false, isDozing = false),
        )
    }
}
