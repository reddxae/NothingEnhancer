package com.nothing.enhancer.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherHapticPolicyTest {
    @Test fun recentsScrollSeedsFirstPageWithoutTickingThenTicksOnCardChange() {
        val tracker = RecentsScrollHapticTracker(minGapMs = 40L)
        assertFalse(tracker.onScroll(overviewEnabled = true, pageCount = 4, centeredPage = 0, activeInteraction = true, nowMs = 100L))
        assertFalse(tracker.onScroll(overviewEnabled = true, pageCount = 4, centeredPage = 0, activeInteraction = true, nowMs = 120L))
        assertTrue(tracker.onScroll(overviewEnabled = true, pageCount = 4, centeredPage = 1, activeInteraction = true, nowMs = 150L))
        assertFalse(tracker.onScroll(overviewEnabled = true, pageCount = 4, centeredPage = 2, activeInteraction = true, nowMs = 170L))
        assertTrue(tracker.onScroll(overviewEnabled = true, pageCount = 4, centeredPage = 3, activeInteraction = true, nowMs = 190L))
    }

    @Test fun recentsScrollSkipsNonInteractiveRelayoutAndResetsOnExit() {
        val tracker = RecentsScrollHapticTracker(minGapMs = 40L)
        assertFalse(tracker.onScroll(overviewEnabled = true, pageCount = 3, centeredPage = 0, activeInteraction = true, nowMs = 100L))
        assertFalse(tracker.onScroll(overviewEnabled = true, pageCount = 3, centeredPage = 1, activeInteraction = false, nowMs = 200L))
        assertFalse(tracker.onScroll(overviewEnabled = false, pageCount = 3, centeredPage = 0, activeInteraction = true, nowMs = 300L))
        assertFalse(tracker.onScroll(overviewEnabled = true, pageCount = 3, centeredPage = 2, activeInteraction = true, nowMs = 400L))
        assertTrue(tracker.onScroll(overviewEnabled = true, pageCount = 3, centeredPage = 1, activeInteraction = true, nowMs = 500L))
        tracker.reset()
        assertFalse(tracker.onScroll(overviewEnabled = true, pageCount = 3, centeredPage = 0, activeInteraction = true, nowMs = 600L))
    }

    @Test fun allAppsOpenAndDockSearchHapticsAreIndependentlyGatedAndSessionLatched() {
        val tracker = AllAppsOpenHapticTracker(minGapMs = 300L, rearmTimeoutMs = 1_500L)
        assertFalse(
            tracker.shouldVibrate(
                fromNormal = false,
                toAllApps = true,
                source = AllAppsOpenSource.APP_DRAWER,
                appDrawerEnabled = true,
                dockSearchEnabled = true,
                nowMs = 100L,
            )
        )
        assertFalse(
            tracker.shouldVibrate(
                fromNormal = true,
                toAllApps = false,
                source = AllAppsOpenSource.APP_DRAWER,
                appDrawerEnabled = true,
                dockSearchEnabled = true,
                nowMs = 100L,
            )
        )
        assertFalse(
            tracker.shouldVibrate(
                fromNormal = true,
                toAllApps = true,
                source = AllAppsOpenSource.DOCK_UNIVERSAL_SEARCH,
                appDrawerEnabled = true,
                dockSearchEnabled = false,
                nowMs = 100L,
            )
        )
        assertTrue(
            tracker.shouldVibrate(
                fromNormal = true,
                toAllApps = true,
                source = AllAppsOpenSource.APP_DRAWER,
                appDrawerEnabled = true,
                dockSearchEnabled = false,
                nowMs = 100L,
            )
        )
        assertFalse(
            tracker.shouldVibrate(
                fromNormal = true,
                toAllApps = true,
                source = AllAppsOpenSource.DOCK_UNIVERSAL_SEARCH,
                appDrawerEnabled = true,
                dockSearchEnabled = true,
                nowMs = 550L,
            )
        )
        tracker.onLeftAllApps()
        assertFalse(
            tracker.shouldVibrate(
                fromNormal = true,
                toAllApps = true,
                source = AllAppsOpenSource.APP_DRAWER,
                appDrawerEnabled = false,
                dockSearchEnabled = true,
                nowMs = 600L,
            )
        )
        assertTrue(
            tracker.shouldVibrate(
                fromNormal = true,
                toAllApps = true,
                source = AllAppsOpenSource.DOCK_UNIVERSAL_SEARCH,
                appDrawerEnabled = false,
                dockSearchEnabled = true,
                nowMs = 600L,
            )
        )
        assertFalse(
            tracker.shouldVibrate(
                fromNormal = true,
                toAllApps = true,
                source = AllAppsOpenSource.DOCK_UNIVERSAL_SEARCH,
                appDrawerEnabled = false,
                dockSearchEnabled = true,
                nowMs = 1_400L,
            )
        )
        assertTrue(
            tracker.shouldVibrate(
                fromNormal = true,
                toAllApps = true,
                source = AllAppsOpenSource.DOCK_UNIVERSAL_SEARCH,
                appDrawerEnabled = false,
                dockSearchEnabled = true,
                nowMs = 2_200L,
            )
        )
    }

    @Test fun taskDismissOnlyVibratesOnUpwardCompletedDismissWithDebounce() {
        val tracker = TaskDismissHapticTracker(minGapMs = 120L)
        assertFalse(tracker.shouldVibrate(goingUp = false, goingToEnd = true, nowMs = 100L))
        assertFalse(tracker.shouldVibrate(goingUp = true, goingToEnd = false, nowMs = 100L))
        assertTrue(tracker.shouldVibrate(goingUp = true, goingToEnd = true, nowMs = 100L))
        assertFalse(tracker.shouldVibrate(goingUp = true, goingToEnd = true, nowMs = 180L))
        assertTrue(tracker.shouldVibrate(goingUp = true, goingToEnd = true, nowMs = 230L))
    }

    @Test fun hiddenPageHapticGuardAllowsUserSwipeOrFlingToHiddenPageOnly() {
        assertFalse(HiddenPageHapticPolicy.shouldAllowHaptic(isHandlingTouch = false, scrollerActive = false, destinationPage = 1))
        assertFalse(HiddenPageHapticPolicy.shouldAllowHaptic(isHandlingTouch = false, scrollerActive = false, destinationPage = 0))
        assertFalse(HiddenPageHapticPolicy.shouldAllowHaptic(isHandlingTouch = false, scrollerActive = true, destinationPage = 1))
        assertTrue(HiddenPageHapticPolicy.shouldAllowHaptic(isHandlingTouch = true, scrollerActive = false, destinationPage = 1))
        assertTrue(HiddenPageHapticPolicy.shouldAllowHaptic(isHandlingTouch = false, scrollerActive = true, destinationPage = 0))
    }
}
