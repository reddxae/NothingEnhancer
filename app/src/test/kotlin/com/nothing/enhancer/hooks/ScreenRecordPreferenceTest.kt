package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenRecordPreferenceTest {
    @Test fun absentOrInvalidSettingsUseOneApp() {
        for (value in listOf(null, "", "future", ScreenRecordPreference.ONE_APP)) {
            assertEquals(ScreenRecordPreference.ONE_APP, ScreenRecordPreference.normalize(value))
            for (last in listOf(-1, 0, 1, 2)) assertEquals(0, ScreenRecordPreference.initialMode(value, last))
        }
    }

    @Test fun fixedScreenDoesNotDependOnLastMode() {
        for (last in listOf(-1, 0, 1, 2)) assertEquals(1, ScreenRecordPreference.initialMode(ScreenRecordPreference.THIS_SCREEN, last))
    }

    @Test fun rememberAcceptsOnlyKnownNativeModes() {
        assertEquals(1, ScreenRecordPreference.initialMode(ScreenRecordPreference.REMEMBER, 1))
        for (last in listOf(-1, 0, 2, Int.MAX_VALUE)) assertEquals(0, ScreenRecordPreference.initialMode(ScreenRecordPreference.REMEMBER, last))
    }
}
