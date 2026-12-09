package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test

class SignalIconOrderTest {
    @Test fun swapsOnlyTheTwoSlotsWithoutMutatingNativeInput() {
        val source = arrayOf("clock", "wifi", "alarm", "mobile", "battery")
        assertArrayEquals(arrayOf("clock", "mobile", "alarm", "wifi", "battery"), SignalIconOrder.reorder(source, true))
        assertArrayEquals(arrayOf("clock", "wifi", "alarm", "mobile", "battery"), source)
    }

    @Test fun preservesMissingSlotsNativeReverseOrderAndDisabledFeature() {
        for (source in listOf(emptyArray(), arrayOf("wifi"), arrayOf("mobile"), arrayOf("mobile", "wifi")))
            assertSame(source, SignalIconOrder.reorder(source, true))
        val source = arrayOf("wifi", "mobile")
        assertSame(source, SignalIconOrder.reorder(source, false))
    }
}
