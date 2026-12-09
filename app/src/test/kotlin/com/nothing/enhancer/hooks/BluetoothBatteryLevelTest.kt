package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test

class BluetoothBatteryLevelTest {
    @Test fun followsLineageBucketsAndRejectsUnknownLevels() {
        for (percent in -20..120) {
            val expected = if (percent in 10..100) percent / 10 - 1 else null
            assertEquals(expected, BluetoothBatteryIcons.level(percent))
        }
    }
}
