package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test

class BluetoothVolumePolicyTest {
    @Test fun normalizesTheWholeNativeBroadcastRangeWithoutOverflow() {
        assertEquals(0, BluetoothVolumePolicy.rememberedVolume(0, 8))
        assertEquals(4, BluetoothVolumePolicy.rememberedVolume(40, 8))
        assertEquals(8, BluetoothVolumePolicy.rememberedVolume(80, 8))
        assertEquals(16, BluetoothVolumePolicy.rememberedVolume(160, 8))
        for (index in 1..160) {
            val restored = BluetoothVolumePolicy.rememberedVolume(index, 8)
            assertTrue(restored in 1..16)
            assertTrue(kotlin.math.abs(restored * 10 - index) <= if (index < 5) 9 else 5)
            if (index < 155) assertTrue(restored < 16)
        }
    }

    @Test fun smallLegacyCacheEntriesNeverBecomeMaximum() {
        for (index in 0..16) assertTrue(BluetoothVolumePolicy.rememberedVolume(index, 8) <= 2)
        assertEquals(1, BluetoothVolumePolicy.rememberedVolume(1, 8))
    }

    @Test fun invalidCachesUseOnlyAQuietBoundedDefault() {
        for (index in listOf(-1, Int.MIN_VALUE, 161, 1600, Int.MAX_VALUE)) {
            assertEquals(8, BluetoothVolumePolicy.rememberedVolume(index, 8))
            assertEquals(8, BluetoothVolumePolicy.rememberedVolume(index, 160))
            assertEquals(0, BluetoothVolumePolicy.rememberedVolume(index, -1))
        }
    }
}
