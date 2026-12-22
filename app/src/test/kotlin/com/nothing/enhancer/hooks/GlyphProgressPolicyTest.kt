package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlyphProgressPolicyTest {
    @Test fun builtinEntriesMatchOnlyCurrentUserStockSeededApps() {
        assertTrue(GlyphProgressPolicy.isBuiltinEntry("com.ubercab", userId = 0, currentUserId = 0))
        assertTrue(GlyphProgressPolicy.isBuiltinEntry("com.application.zomato", userId = 0, currentUserId = 0))
        assertTrue(GlyphProgressPolicy.isBuiltinEntry("com.google.android.calendar", userId = 0, currentUserId = 0))
        assertFalse(GlyphProgressPolicy.isBuiltinEntry("com.ubercab", userId = 10, currentUserId = 0))
        assertFalse(GlyphProgressPolicy.isBuiltinEntry("ru.dodopizza.app", userId = 0, currentUserId = 0))
        assertFalse(GlyphProgressPolicy.isBuiltinEntry(null, userId = 0, currentUserId = 0))
    }

    @Test fun eligibleOtherAppsSupportPersonalAndWorkProfileWhileExcludingPersonalBuiltinsAndSystem() {
        val promoted = arrayOf(
            "android.permission.INTERNET",
            GlyphProgressPolicy.PERM_POST_PROMOTED_NOTIFICATIONS,
        )
        val regular = arrayOf("android.permission.INTERNET")

        assertTrue(GlyphProgressPolicy.isEligibleOtherApp("ru.dodopizza.app", 0, 0, promoted, existingInDb = false))
        assertTrue(GlyphProgressPolicy.isEligibleOtherApp("ru.yandex.uber", 10, 0, promoted, existingInDb = false))
        assertTrue(GlyphProgressPolicy.isEligibleOtherApp("com.ubercab", 10, 0, promoted, existingInDb = false))
        assertFalse(GlyphProgressPolicy.isEligibleOtherApp("com.example.plain", 0, 0, regular, existingInDb = false))
        assertFalse(GlyphProgressPolicy.isEligibleOtherApp("com.example.plain", 10, 0, null, existingInDb = false))
        assertTrue(GlyphProgressPolicy.isEligibleOtherApp("com.example.plain", 10, 0, regular, existingInDb = true))

        assertFalse(GlyphProgressPolicy.isEligibleOtherApp("com.ubercab", 0, 0, promoted, existingInDb = true))
        assertFalse(GlyphProgressPolicy.isEligibleOtherApp("com.application.zomato", 0, 0, promoted, existingInDb = true))
        assertFalse(GlyphProgressPolicy.isEligibleOtherApp("com.google.android.calendar", 0, 0, promoted, existingInDb = true))
        assertFalse(GlyphProgressPolicy.isEligibleOtherApp(GlyphProgressPolicy.SELF_PACKAGE, 0, 0, promoted, existingInDb = true))
        assertFalse(GlyphProgressPolicy.isEligibleOtherApp(GlyphProgressPolicy.SELF_PACKAGE, 10, 0, promoted, existingInDb = true))
        assertFalse(GlyphProgressPolicy.isEligibleOtherApp("android", 0, 0, promoted, existingInDb = true))
        assertFalse(GlyphProgressPolicy.isEligibleOtherApp("", 0, 0, promoted, existingInDb = true))
        assertFalse(GlyphProgressPolicy.isEligibleOtherApp(null, 0, 0, promoted, existingInDb = true))
    }

    @Test fun evaluateClassicProgressAcceptsValidDeterminateProgressAndNormalizesSafely() {
        assertEquals(
            45,
            GlyphProgressPolicy.evaluateClassicProgress(
                packageName = "ru.dodopizza.app",
                templateName = null,
                category = "progress",
                hasMediaSession = false,
                rawProgress = 45,
                rawMax = 100,
                indeterminate = false,
            ),
        )
        assertEquals(
            0,
            GlyphProgressPolicy.evaluateClassicProgress(
                packageName = "ru.yandex.uber",
                templateName = "android.app.Notification\$BigTextStyle",
                category = null,
                hasMediaSession = false,
                rawProgress = 0,
                rawMax = 100,
                indeterminate = false,
            ),
        )
        assertEquals(
            50,
            GlyphProgressPolicy.evaluateClassicProgress(
                packageName = "com.android.chrome",
                templateName = null,
                category = null,
                hasMediaSession = false,
                rawProgress = 25_000_000,
                rawMax = 50_000_000,
                indeterminate = false,
            ),
        )
        assertEquals(
            100,
            GlyphProgressPolicy.evaluateClassicProgress(
                packageName = "ru.dodopizza.app",
                templateName = null,
                category = null,
                hasMediaSession = false,
                rawProgress = 120,
                rawMax = 100,
                indeterminate = false,
            ),
        )
    }

    @Test fun evaluateClassicProgressRejectsInvalidIndeterminateSelfMediaAndCallNotifications() {
        assertNull(
            GlyphProgressPolicy.evaluateClassicProgress(
                "ru.dodopizza.app", null, null, false, 50, 100, indeterminate = true,
            ),
        )
        assertNull(GlyphProgressPolicy.evaluateClassicProgress("ru.dodopizza.app", null, null, false, 0, 0, false))
        assertNull(GlyphProgressPolicy.evaluateClassicProgress("ru.dodopizza.app", null, null, false, -1, 100, false))
        assertNull(GlyphProgressPolicy.evaluateClassicProgress("ru.dodopizza.app", null, null, false, null, 100, false))
        assertNull(GlyphProgressPolicy.evaluateClassicProgress("ru.dodopizza.app", null, null, false, 10, null, false))
        assertNull(
            GlyphProgressPolicy.evaluateClassicProgress(
                GlyphProgressPolicy.SELF_PACKAGE, null, null, false, 50, 100, false,
            ),
        )
        assertNull(
            GlyphProgressPolicy.evaluateClassicProgress(
                "com.spotify.music", "android.app.Notification\$MediaStyle", null, false, 50, 100, false,
            ),
        )
        assertNull(
            GlyphProgressPolicy.evaluateClassicProgress(
                "com.spotify.music", "android.app.Notification\$DecoratedMediaCustomViewStyle", null, false, 50, 100, false,
            ),
        )
        assertNull(
            GlyphProgressPolicy.evaluateClassicProgress(
                "com.google.android.dialer", "android.app.Notification\$CallStyle", null, false, 50, 100, false,
            ),
        )
        assertNull(
            GlyphProgressPolicy.evaluateClassicProgress(
                "com.spotify.music", null, "transport", false, 50, 100, false,
            ),
        )
        assertNull(
            GlyphProgressPolicy.evaluateClassicProgress(
                "com.google.android.dialer", null, "call", false, 50, 100, false,
            ),
        )
        assertNull(
            GlyphProgressPolicy.evaluateClassicProgress(
                "com.spotify.music", null, null, hasMediaSession = true, 50, 100, false,
            ),
        )
    }

    @Test fun computePercentHandlesBoundariesAndIntMaxWithoutOverflow() {
        assertEquals(0, GlyphProgressPolicy.computePercent(0, 100))
        assertEquals(0, GlyphProgressPolicy.computePercent(-5, 100))
        assertEquals(0, GlyphProgressPolicy.computePercent(50, 0))
        assertEquals(33, GlyphProgressPolicy.computePercent(1, 3))
        assertEquals(100, GlyphProgressPolicy.computePercent(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(49, GlyphProgressPolicy.computePercent(Int.MAX_VALUE / 2, Int.MAX_VALUE))
        assertEquals(50, GlyphProgressPolicy.computePercent(1_000_000_000, 2_000_000_000))
    }
}
