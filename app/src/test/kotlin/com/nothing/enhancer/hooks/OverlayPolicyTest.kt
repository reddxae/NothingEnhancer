package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPolicyTest {
    @Test fun matchesActionsMinHeightOnlyWhenPortraitAnchorsToActionsContainer() {
        val actionsId = 101
        val previewId = 202
        assertTrue(
            OverlayPolicy.shouldMatchActionsMinHeight(
                borderTopToTop = actionsId,
                actionsContainerId = actionsId,
                clipboardPreviewId = previewId,
                previewHeightPx = 480,
            )
        )
        assertFalse(
            OverlayPolicy.shouldMatchActionsMinHeight(
                borderTopToTop = previewId,
                actionsContainerId = actionsId,
                clipboardPreviewId = previewId,
                previewHeightPx = 480,
            )
        )
        assertFalse(
            OverlayPolicy.shouldMatchActionsMinHeight(
                borderTopToTop = actionsId,
                actionsContainerId = actionsId,
                clipboardPreviewId = previewId,
                previewHeightPx = -2,
            )
        )
        assertFalse(
            OverlayPolicy.shouldMatchActionsMinHeight(
                borderTopToTop = -1,
                actionsContainerId = -1,
                clipboardPreviewId = previewId,
                previewHeightPx = 480,
            )
        )
        assertFalse(
            OverlayPolicy.shouldMatchActionsMinHeight(
                borderTopToTop = actionsId,
                actionsContainerId = actionsId,
                clipboardPreviewId = actionsId,
                previewHeightPx = 480,
            )
        )
    }

    @Test fun effectiveDefaultTimeoutPreservesValidDefaultAndFallsBackOnInvalid() {
        assertEquals(6_000L, OverlayPolicy.effectiveDefaultTimeoutMs(6_000))
        assertEquals(4_500L, OverlayPolicy.effectiveDefaultTimeoutMs(4_500))
        assertEquals(6_000L, OverlayPolicy.effectiveDefaultTimeoutMs(0))
        assertEquals(6_000L, OverlayPolicy.effectiveDefaultTimeoutMs(-100))
    }

    @Test fun identifiesOnlySystemUiScreenshotProcessAndClearsStateFlags() {
        assertTrue(OverlayPolicy.isScreenshotProcessName("com.android.systemui:screenshot"))
        assertTrue(OverlayPolicy.isScreenshotProcessName("com.android.systemui:screenshot\u0000\u0000"))
        assertFalse(OverlayPolicy.isScreenshotProcessName("com.android.systemui\u0000"))
        assertFalse(OverlayPolicy.isScreenshotProcessName("com.nothing.launcher\u0000"))
        assertFalse(OverlayPolicy.isScreenshotProcessName(""))
        assertFalse(OverlayPolicy.isScreenshotProcessName(null))

        val clientState = 0x3L shl 32
        val relevantEvents = 0x0000_00FFL
        val packedEnabled = clientState or relevantEvents
        assertEquals(relevantEvents, OverlayPolicy.clearAddClientStateFlags(packedEnabled))
        assertEquals(0L, OverlayPolicy.clearAddClientStateFlags(1L shl 32))
        assertEquals(0xFFFF_FFFFL, OverlayPolicy.clearAddClientStateFlags(-1L))
    }
}
