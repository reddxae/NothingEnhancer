package com.nothing.enhancer.hooks

internal class RecentsScrollHapticTracker(
    private val minGapMs: Long = DEFAULT_SCROLL_MIN_GAP_MS,
) {
    companion object {
        const val DEFAULT_SCROLL_MIN_GAP_MS = 40L
    }

    private var lastCenteredPage = -1
    private var lastTickMs = Long.MIN_VALUE

    fun reset() {
        lastCenteredPage = -1
    }

    fun onScroll(
        overviewEnabled: Boolean,
        pageCount: Int,
        centeredPage: Int,
        activeInteraction: Boolean,
        nowMs: Long,
    ): Boolean {
        if (!overviewEnabled || pageCount <= 1 || centeredPage < 0) {
            lastCenteredPage = -1
            return false
        }
        if (lastCenteredPage == -1) {
            lastCenteredPage = centeredPage
            return false
        }
        if (centeredPage == lastCenteredPage) return false
        lastCenteredPage = centeredPage
        if (!activeInteraction) return false
        if (lastTickMs != Long.MIN_VALUE && nowMs - lastTickMs < minGapMs) return false
        lastTickMs = nowMs
        return true
    }
}

internal enum class AllAppsOpenSource {
    APP_DRAWER,
    DOCK_UNIVERSAL_SEARCH,
}

internal class AllAppsOpenHapticTracker(
    private val minGapMs: Long = DEFAULT_OPEN_MIN_GAP_MS,
    private val rearmTimeoutMs: Long = DEFAULT_REARM_TIMEOUT_MS,
) {
    companion object {
        const val DEFAULT_OPEN_MIN_GAP_MS = 300L
        const val DEFAULT_REARM_TIMEOUT_MS = 1_500L
    }

    private var lastTickMs = Long.MIN_VALUE
    private var latchedInAllApps = false

    fun onLeftAllApps() {
        latchedInAllApps = false
    }

    fun shouldVibrate(
        fromNormal: Boolean,
        toAllApps: Boolean,
        source: AllAppsOpenSource,
        appDrawerEnabled: Boolean,
        dockSearchEnabled: Boolean,
        nowMs: Long,
    ): Boolean {
        if (!toAllApps) {
            latchedInAllApps = false
            return false
        }
        if (!fromNormal) return false
        val enabled = when (source) {
            AllAppsOpenSource.APP_DRAWER -> appDrawerEnabled
            AllAppsOpenSource.DOCK_UNIVERSAL_SEARCH -> dockSearchEnabled
        }
        if (!enabled) return false
        if (lastTickMs != Long.MIN_VALUE) {
            val elapsed = nowMs - lastTickMs
            if (elapsed < minGapMs) return false
            if (latchedInAllApps && elapsed < rearmTimeoutMs) return false
        }
        lastTickMs = nowMs
        latchedInAllApps = true
        return true
    }
}

internal class TaskDismissHapticTracker(
    private val minGapMs: Long = DEFAULT_DISMISS_MIN_GAP_MS,
) {
    companion object {
        const val DEFAULT_DISMISS_MIN_GAP_MS = 120L
    }

    private var lastTickMs = Long.MIN_VALUE

    fun shouldVibrate(goingUp: Boolean, goingToEnd: Boolean, nowMs: Long): Boolean {
        if (!goingUp || !goingToEnd) return false
        if (lastTickMs != Long.MIN_VALUE && nowMs - lastTickMs < minGapMs) return false
        lastTickMs = nowMs
        return true
    }
}

internal object HiddenPageHapticPolicy {
    const val PAGE_HIDDEN_APPS = 0

    fun shouldAllowHaptic(
        isHandlingTouch: Boolean,
        scrollerActive: Boolean,
        destinationPage: Int,
    ): Boolean = isHandlingTouch || (scrollerActive && destinationPage == PAGE_HIDDEN_APPS)
}
