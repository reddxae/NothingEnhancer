package com.nothing.enhancer.hooks

internal object OverlayPolicy {
    const val DEFAULT_OVERLAY_TIMEOUT_MS = 6_000
    const val SCREENSHOT_PROCESS_NAME = "com.android.systemui:screenshot"

    // Portrait anchors preview_border top to actions_container; landscape already anchors to clipboard_preview.
    fun shouldMatchActionsMinHeight(
        borderTopToTop: Int,
        actionsContainerId: Int,
        clipboardPreviewId: Int,
        previewHeightPx: Int,
        noId: Int = -1,
    ): Boolean = actionsContainerId != noId &&
        clipboardPreviewId != noId &&
        actionsContainerId != clipboardPreviewId &&
        borderTopToTop == actionsContainerId &&
        previewHeightPx > 0

    fun effectiveDefaultTimeoutMs(defaultTimeoutMs: Int): Long =
        (if (defaultTimeoutMs > 0) defaultTimeoutMs else DEFAULT_OVERLAY_TIMEOUT_MS).toLong()

    fun isScreenshotProcessName(rawCmdline: String?): Boolean {
        if (rawCmdline.isNullOrEmpty()) return false
        val end = rawCmdline.indexOf('\u0000')
        val name = (if (end >= 0) rawCmdline.substring(0, end) else rawCmdline).trim()
        return name == SCREENSHOT_PROCESS_NAME
    }

    // IntPair(clientState, relevantEventTypes): clear high 32-bit state flags.
    fun clearAddClientStateFlags(packedStateAndEvents: Long): Long =
        packedStateAndEvents and 0x0000_0000_FFFF_FFFFL
}
