package com.nothing.enhancer.hooks

internal object BluetoothVolumePolicy {
    const val COARSE_MAX = 16
    const val FINE_MAX = 160

    // Broadcasts use 0..160; restore path expects 0..16.
    fun rememberedVolume(index: Int, defaultVolume: Int): Int = when {
        index !in 0..FINE_MAX -> defaultVolume.coerceIn(0, COARSE_MAX / 2)
        index == 0 -> 0
        else -> ((index + 5) / 10).coerceIn(1, COARSE_MAX)
    }
}
