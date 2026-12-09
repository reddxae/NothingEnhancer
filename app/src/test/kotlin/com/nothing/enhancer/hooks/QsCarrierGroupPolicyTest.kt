package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QsCarrierGroupPolicyTest {
    @Test fun mobileSlotsToggleInsideInvisibleTransitionWindow() {
        // Disabled -> never hide slots.
        assertFalse(QsCarrierGroupPolicy.shouldIgnoreMobileSlots(false, false, 1.0f))
        assertFalse(QsCarrierGroupPolicy.shouldIgnoreMobileSlots(false, true, 0.0f))

        // Portrait -> hides at/above 0.35 (midpoint of 0.14..0.58 fade-out window).
        assertFalse(QsCarrierGroupPolicy.shouldIgnoreMobileSlots(true, false, 0.0f))
        assertFalse(QsCarrierGroupPolicy.shouldIgnoreMobileSlots(true, false, 0.14f))
        assertFalse(QsCarrierGroupPolicy.shouldIgnoreMobileSlots(true, false, 0.34f))
        assertTrue(QsCarrierGroupPolicy.shouldIgnoreMobileSlots(true, false, 0.35f))
        assertTrue(QsCarrierGroupPolicy.shouldIgnoreMobileSlots(true, false, 0.58f))
        assertTrue(QsCarrierGroupPolicy.shouldIgnoreMobileSlots(true, false, 1.0f))

        // Large screen / split shade -> hides regardless of expansion fraction.
        assertTrue(QsCarrierGroupPolicy.shouldIgnoreMobileSlots(true, true, 0.0f))
    }

    @Test fun carrierClicksEnabledOnlyWhenExpandedOrLargeScreen() {
        assertFalse(QsCarrierGroupPolicy.shouldEnableCarrierClicks(false, false, 1.0f))
        assertFalse(QsCarrierGroupPolicy.shouldEnableCarrierClicks(false, true, 1.0f))
        assertFalse(QsCarrierGroupPolicy.shouldEnableCarrierClicks(true, false, 0.0f))
        assertFalse(QsCarrierGroupPolicy.shouldEnableCarrierClicks(true, false, 0.58f))
        assertFalse(QsCarrierGroupPolicy.shouldEnableCarrierClicks(true, false, 0.64f))
        assertTrue(QsCarrierGroupPolicy.shouldEnableCarrierClicks(true, false, 0.65f))
        assertTrue(QsCarrierGroupPolicy.shouldEnableCarrierClicks(true, false, 1.0f))
        assertTrue(QsCarrierGroupPolicy.shouldEnableCarrierClicks(true, true, 0.0f))
    }

    @Test fun singleCarrierIconShownWhenEnabledAndRestoredWhenDisabled() {
        // Enabled: both 1 SIM and 2 SIM respect base visibility.
        assertTrue(QsCarrierGroupPolicy.resolveCarrierIconVisible(enabled = true, baseVisible = true, isSingleCarrier = true))
        assertTrue(QsCarrierGroupPolicy.resolveCarrierIconVisible(enabled = true, baseVisible = true, isSingleCarrier = false))
        assertFalse(QsCarrierGroupPolicy.resolveCarrierIconVisible(enabled = true, baseVisible = false, isSingleCarrier = true))
        assertFalse(QsCarrierGroupPolicy.resolveCarrierIconVisible(enabled = true, baseVisible = false, isSingleCarrier = false))

        // Disabled: original AOSP suppression hides icon when isSingleCarrier == true.
        assertFalse(QsCarrierGroupPolicy.resolveCarrierIconVisible(enabled = false, baseVisible = true, isSingleCarrier = true))
        assertTrue(QsCarrierGroupPolicy.resolveCarrierIconVisible(enabled = false, baseVisible = true, isSingleCarrier = false))
    }

    @Test fun simSettingsActionResolutionFollowsFallbackChain() {
        assertEquals(
            QsCarrierGroupPolicy.ACTION_MOBILE_NETWORK_LIST,
            QsCarrierGroupPolicy.resolveSimSettingsAction { it == QsCarrierGroupPolicy.ACTION_MOBILE_NETWORK_LIST },
        )
        assertEquals(
            QsCarrierGroupPolicy.ACTION_MANAGE_ALL_SIM_PROFILES,
            QsCarrierGroupPolicy.resolveSimSettingsAction { it == QsCarrierGroupPolicy.ACTION_MANAGE_ALL_SIM_PROFILES },
        )
        assertEquals(
            QsCarrierGroupPolicy.ACTION_WIRELESS_SETTINGS,
            QsCarrierGroupPolicy.resolveSimSettingsAction { it == QsCarrierGroupPolicy.ACTION_WIRELESS_SETTINGS },
        )
        assertEquals(
            QsCarrierGroupPolicy.ACTION_WIRELESS_SETTINGS,
            QsCarrierGroupPolicy.resolveSimSettingsAction { false },
        )
    }

    @Test fun ignoredSlotListMergesMobileAndStackedSlotWithoutDuplicates() {
        assertEquals(
            listOf("mobile", "mobile_stacked"),
            QsCarrierGroupPolicy.computeIgnoredSlotList(listOf("mobile"), "mobile_stacked"),
        )
        assertEquals(
            listOf("mobile"),
            QsCarrierGroupPolicy.computeIgnoredSlotList(listOf("mobile"), null),
        )
        assertEquals(
            listOf("mobile"),
            QsCarrierGroupPolicy.computeIgnoredSlotList(listOf("mobile"), "mobile"),
        )
        assertEquals(
            listOf("mobile", "mobile_stacked"),
            QsCarrierGroupPolicy.computeIgnoredSlotList(emptyList(), "mobile_stacked"),
        )
    }

    @Test fun carrierStartPaddingClearsClockAndPreservesMinimumCarrierSpace() {
        // Standard portrait width (1080px header, 240px scaled clock + 24px gap = 264px).
        assertEquals(
            264,
            QsCarrierGroupPolicy.computeCarrierStartPaddingPx(
                scaledClockWidthPx = 240,
                gapPx = 24,
                containerWidthPx = 1080,
                minCarrierWidthPx = 288,
            ),
        )
        // Narrow container caps padding so carrier block still has minCarrierWidthPx.
        assertEquals(
            212,
            QsCarrierGroupPolicy.computeCarrierStartPaddingPx(
                scaledClockWidthPx = 400,
                gapPx = 24,
                containerWidthPx = 500,
                minCarrierWidthPx = 288,
            ),
        )
        // Unmeasured container (0) still returns desired clearance.
        assertEquals(
            264,
            QsCarrierGroupPolicy.computeCarrierStartPaddingPx(
                scaledClockWidthPx = 240,
                gapPx = 24,
                containerWidthPx = 0,
                minCarrierWidthPx = 288,
            ),
        )
    }

    @Test fun widestClockSampleStabilizesDigitsFor12h24hAndSeconds() {
        assertEquals("88:88", QsCarrierGroupPolicy.widestClockSample("9:05", "8", showSeconds = false))
        assertEquals("88:88", QsCarrierGroupPolicy.widestClockSample("14:23", "8", showSeconds = false))
        assertEquals("88:88:88", QsCarrierGroupPolicy.widestClockSample("14:23", "8", showSeconds = true))
        assertEquals("88:88:88", QsCarrierGroupPolicy.widestClockSample("9:05:11", "8", showSeconds = true))
        assertEquals("88:88", QsCarrierGroupPolicy.widestClockSample("14:23:09", "8", showSeconds = false))
        assertEquals("88:88 AM", QsCarrierGroupPolicy.widestClockSample("9:05 AM", "8", showSeconds = false))
        assertEquals("88:88:88 AM", QsCarrierGroupPolicy.widestClockSample("9:05 AM", "8", showSeconds = true))
        assertEquals("88:88:88", QsCarrierGroupPolicy.widestClockSample("", "8", showSeconds = true))
        assertEquals("88:88", QsCarrierGroupPolicy.widestClockSample(null, "8", showSeconds = false))
    }
}
