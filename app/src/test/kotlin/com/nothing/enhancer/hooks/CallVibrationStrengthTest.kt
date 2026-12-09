package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test

class CallVibrationStrengthTest {
    @Test fun usesThreeNativeIntensitiesWithUnmodifiedSystemDefault() {
        assertEquals(listOf(null, 1, 2, 3), CallVibrationStrength.entries.map { it.intensity })
        assertEquals(listOf("system", "low", "medium", "high"), CallVibrationStrength.entries.map { it.value })
        for (value in listOf(null, "", "off", "HIGH", "4", "unknown"))
            assertEquals(CallVibrationStrength.SYSTEM_DEFAULT, CallVibrationStrength.normalize(value))
        for (strength in CallVibrationStrength.entries) {
            assertEquals(strength, CallVibrationStrength.normalize(strength.value))
            assertEquals(strength, CallVibrationStrength.fromReason(strength.reason))
        }
        for (value in listOf(null, "", "low", "NothingEnhancer:CallEvent:4", "NothingEnhancer:CallEvent:high:extra"))
            assertNull(CallVibrationStrength.fromReason(value))
    }

    @Test fun richTapProfilesAreStrictlyIncreasingAndUseEnvelopePath() {
        val low = CallVibrationStrength.profileForIntensity(1)
        val medium = CallVibrationStrength.profileForIntensity(2)
        val high = CallVibrationStrength.profileForIntensity(3)
        assertTrue(low.durationMs > 55)
        assertTrue(low.durationMs < medium.durationMs && medium.durationMs < high.durationMs)
        assertTrue(low.envelopeScale < medium.envelopeScale && medium.envelopeScale < high.envelopeScale)
        assertTrue(low.amplitude < medium.amplitude && medium.amplitude < high.amplitude)
        assertEquals(255, high.amplitude)
        assertEquals(100, high.envelopeScale)
        assertEquals(low, CallVibrationStrength.profileForIntensity(0))
        assertEquals(high, CallVibrationStrength.profileForIntensity(4))
    }
}
