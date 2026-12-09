package com.nothing.enhancer.hooks

internal enum class CallVibrationStrength(val value: String, val intensity: Int?) {
    SYSTEM_DEFAULT("system", null), LOW("low", 1), MEDIUM("medium", 2), HIGH("high", 3);

    val reason: String get() = "NothingEnhancer:CallEvent:$value"

    internal data class Profile(val durationMs: Int, val envelopeScale: Int, val amplitude: Int)

    companion object {
        const val PULSE_GAP_MS = 100L
        const val FALLBACK_DURATION_MS = 95L
        const val FALLBACK_AMPLITUDE = 180

        fun normalize(value: String?): CallVibrationStrength = entries.firstOrNull { it.value == value } ?: SYSTEM_DEFAULT
        fun fromReason(reason: String?): CallVibrationStrength? = entries.firstOrNull { it.reason == reason }

        fun profileForIntensity(level: Int): Profile = when {
            level <= 1 -> Profile(durationMs = 60, envelopeScale = 45, amplitude = 115)
            level == 2 -> Profile(durationMs = 95, envelopeScale = 75, amplitude = 190)
            else -> Profile(durationMs = 150, envelopeScale = 100, amplitude = 255)
        }
    }
}
