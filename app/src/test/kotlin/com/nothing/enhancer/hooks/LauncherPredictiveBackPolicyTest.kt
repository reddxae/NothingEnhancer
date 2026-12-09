package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherPredictiveBackPolicyTest {
    @Test fun normalOrderReturnsNone() {
        val tracker = BackControllerRaceTracker()
        tracker.onInitBackMotion()
        val startAction = tracker.onAnimationStart(
            hasBackTarget = true,
            hasFinishedCallback = true,
            launcherDestroyed = false,
            backInProgress = true,
            nowMs = 1_000L,
        )
        assertEquals(PostAnimationStartAction.NONE, startAction)
        tracker.onBackInvoked(hasBackTarget = true, nowMs = 1_050L)
        tracker.onFinishAnimation(hadFinishedCallback = true, nowMs = 1_300L)
    }

    @Test fun invokeBeforeAnimationStartTriggersTransitionOnceTargetsArrive() {
        val tracker = BackControllerRaceTracker()
        tracker.onBackInvoked(hasBackTarget = false, nowMs = 2_000L)
        tracker.onFinishAnimation(hadFinishedCallback = false, nowMs = 2_001L)

        val action = tracker.onAnimationStart(
            hasBackTarget = true,
            hasFinishedCallback = true,
            launcherDestroyed = false,
            backInProgress = false,
            nowMs = 2_015L,
        )
        assertEquals(PostAnimationStartAction.TRY_START_AND_TRANSITION, action)
    }

    @Test fun invokeBeforeAnimationStartWithInProgressSkipsTryStart() {
        val tracker = BackControllerRaceTracker()
        tracker.onBackInvoked(hasBackTarget = false, nowMs = 2_000L)

        val action = tracker.onAnimationStart(
            hasBackTarget = true,
            hasFinishedCallback = true,
            launcherDestroyed = false,
            backInProgress = true,
            nowMs = 2_010L,
        )
        assertEquals(PostAnimationStartAction.START_TRANSITION, action)
    }

    @Test fun invokeBeforeAnimationStartWithMissingTargetOrDestroyedLauncherFinishesImmediately() {
        val tracker = BackControllerRaceTracker()
        tracker.onBackInvoked(hasBackTarget = false, nowMs = 3_000L)
        assertEquals(
            PostAnimationStartAction.FINISH_IMMEDIATELY,
            tracker.onAnimationStart(
                hasBackTarget = false,
                hasFinishedCallback = true,
                launcherDestroyed = false,
                backInProgress = false,
                nowMs = 3_020L,
            ),
        )

        tracker.onBackInvoked(hasBackTarget = false, nowMs = 4_000L)
        assertEquals(
            PostAnimationStartAction.FINISH_IMMEDIATELY,
            tracker.onAnimationStart(
                hasBackTarget = true,
                hasFinishedCallback = true,
                launcherDestroyed = true,
                backInProgress = false,
                nowMs = 4_020L,
            ),
        )
    }

    @Test fun finishBeforeCallbackArrivalFinishesImmediatelyWhenCallbackArrives() {
        val tracker = BackControllerRaceTracker()
        tracker.onInitBackMotion()
        tracker.onBackInvoked(hasBackTarget = true, nowMs = 5_000L)
        tracker.onFinishAnimation(hadFinishedCallback = false, nowMs = 5_250L)

        val action = tracker.onAnimationStart(
            hasBackTarget = true,
            hasFinishedCallback = true,
            launcherDestroyed = false,
            backInProgress = false,
            nowMs = 5_260L,
        )
        assertEquals(PostAnimationStartAction.FINISH_IMMEDIATELY, action)
    }

    @Test fun stalePendingInvokeExpiresAfterWindow() {
        val tracker = BackControllerRaceTracker(raceWindowMs = 1_500L)
        tracker.onBackInvoked(hasBackTarget = false, nowMs = 1_000L)
        val action = tracker.onAnimationStart(
            hasBackTarget = true,
            hasFinishedCallback = true,
            launcherDestroyed = false,
            backInProgress = false,
            nowMs = 3_000L,
        )
        assertEquals(PostAnimationStartAction.NONE, action)
    }

    @Test fun initBackMotionClearsStalePendingState() {
        val tracker = BackControllerRaceTracker()
        tracker.onBackInvoked(hasBackTarget = false, nowMs = 1_000L)
        tracker.onInitBackMotion()
        val action = tracker.onAnimationStart(
            hasBackTarget = true,
            hasFinishedCallback = true,
            launcherDestroyed = false,
            backInProgress = true,
            nowMs = 1_050L,
        )
        assertEquals(PostAnimationStartAction.NONE, action)
    }

    @Test fun scaleAlphaAndResetPoliciesGuardPredictiveBackReveal() {
        assertTrue(PredictiveRevealScalePolicy.shouldPreserveScale(true, 0.90f))
        assertFalse(PredictiveRevealScalePolicy.shouldPreserveScale(false, 0.90f))
        assertFalse(PredictiveRevealScalePolicy.shouldPreserveScale(true, 1.0f))

        assertTrue(
            PredictiveRevealScalePolicy.shouldSuppressAlphaDim(
                fromPredictiveBack = true,
                fromAlpha = 0.5f,
                toAlpha = 1.0f,
                savedAlpha = 1.0f,
            )
        )
        assertFalse(
            PredictiveRevealScalePolicy.shouldSuppressAlphaDim(
                fromPredictiveBack = true,
                fromAlpha = 0.5f,
                toAlpha = 1.0f,
                savedAlpha = 0.5f,
            )
        )

        assertTrue(
            PredictiveRevealScalePolicy.shouldSkipHardReset(
                isAnimating = true,
                inNormalState = true,
                workspaceScale = 0.97f,
                lastRevealAtMs = 10_000L,
                nowMs = 10_350L,
            )
        )
        assertFalse(
            PredictiveRevealScalePolicy.shouldSkipHardReset(
                isAnimating = false,
                inNormalState = true,
                workspaceScale = 0.97f,
                lastRevealAtMs = 10_000L,
                nowMs = 10_350L,
            )
        )
        assertFalse(
            PredictiveRevealScalePolicy.shouldSkipHardReset(
                isAnimating = true,
                inNormalState = true,
                workspaceScale = 1.0f,
                lastRevealAtMs = 10_000L,
                nowMs = 10_350L,
            )
        )
        assertFalse(
            PredictiveRevealScalePolicy.shouldSkipHardReset(
                isAnimating = true,
                inNormalState = true,
                workspaceScale = 0.97f,
                lastRevealAtMs = 10_000L,
                nowMs = 10_700L,
            )
        )
    }

    @Test fun postBackInvokedRecoversWhenTargetsArrivedWithoutBackInProgress() {
        val tracker = BackControllerRaceTracker()
        assertEquals(
            PostBackInvokedAction.TRY_START_AND_TRANSITION,
            tracker.onPostBackInvoked(
                waitStartTransition = true,
                hasBackTarget = true,
                hasFinishedCallback = true,
                backInProgress = false,
                launcherDestroyed = false,
            ),
        )
        assertEquals(
            PostBackInvokedAction.FINISH_IMMEDIATELY,
            tracker.onPostBackInvoked(
                waitStartTransition = true,
                hasBackTarget = false,
                hasFinishedCallback = true,
                backInProgress = false,
                launcherDestroyed = false,
            ),
        )
        assertEquals(
            PostBackInvokedAction.FINISH_IMMEDIATELY,
            tracker.onPostBackInvoked(
                waitStartTransition = true,
                hasBackTarget = true,
                hasFinishedCallback = true,
                backInProgress = false,
                launcherDestroyed = true,
            ),
        )
        assertEquals(
            PostBackInvokedAction.NONE,
            tracker.onPostBackInvoked(
                waitStartTransition = true,
                hasBackTarget = true,
                hasFinishedCallback = true,
                backInProgress = true,
                launcherDestroyed = false,
            ),
        )
        assertEquals(
            PostBackInvokedAction.NONE,
            tracker.onPostBackInvoked(
                waitStartTransition = false,
                hasBackTarget = true,
                hasFinishedCallback = true,
                backInProgress = false,
                launcherDestroyed = false,
            ),
        )
    }

    @Test fun systemUiBackAbortCoversTransitionAbortsInvalidTargetsAndUncompletablePostCommit() {
        assertEquals(
            SystemUiBackAbortAction.CANCEL_WAITING,
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = false,
                prepareOpenTransitionCleared = true,
                transitionType = SystemUiBackAbortPolicy.TRANSIT_CLOSE_PREDICTIVE_BACK,
                changesEmpty = true,
                closeTransitionRequested = false,
                hasApps = false,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = false,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.CANCEL_AND_FINISH_NOW,
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = false,
                prepareOpenTransitionCleared = true,
                transitionType = SystemUiBackAbortPolicy.TRANSIT_CLOSE_PREDICTIVE_BACK,
                changesEmpty = true,
                closeTransitionRequested = false,
                hasApps = false,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.CANCEL_WAITING,
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = true,
                prepareOpenTransitionCleared = true,
                transitionType = 2,
                changesEmpty = false,
                closeTransitionRequested = false,
                hasApps = true,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = false,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.CANCEL_AND_FINISH_NOW,
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = true,
                prepareOpenTransitionCleared = true,
                transitionType = null,
                changesEmpty = false,
                closeTransitionRequested = false,
                hasApps = false,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.NONE,
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = true,
                prepareOpenTransitionCleared = true,
                transitionType = 13,
                changesEmpty = false,
                closeTransitionRequested = false,
                hasApps = true,
                hasActiveCallback = true,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.NONE,
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = false,
                prepareOpenTransitionCleared = true,
                transitionType = 13,
                changesEmpty = true,
                closeTransitionRequested = false,
                hasApps = false,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = false,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.CANCEL_WAITING,
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = false,
                prepareOpenTransitionCleared = true,
                transitionType = SystemUiBackAbortPolicy.TRANSIT_PREPARE_BACK_NAVIGATION,
                changesEmpty = false,
                closeTransitionRequested = false,
                hasApps = false,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = false,
                startAnimationRejected = true,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.CANCEL_AND_FINISH_NOW,
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = false,
                prepareOpenTransitionCleared = true,
                transitionType = SystemUiBackAbortPolicy.TRANSIT_PREPARE_BACK_NAVIGATION,
                changesEmpty = false,
                closeTransitionRequested = false,
                hasApps = false,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
                startAnimationRejected = true,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.NONE,
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = false,
                prepareOpenTransitionCleared = true,
                transitionType = 2,
                changesEmpty = false,
                closeTransitionRequested = false,
                hasApps = false,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
                startAnimationRejected = true,
            ),
        )

        assertEquals(
            SystemUiBackAbortAction.NONE,
            SystemUiBackAbortPolicy.decideStartSystemAnimationAbort(
                hasBackNavigationInfo = true,
                hasActiveCallback = true,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.NONE,
            SystemUiBackAbortPolicy.decideStartSystemAnimationAbort(
                hasBackNavigationInfo = false,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.CANCEL_WAITING,
            SystemUiBackAbortPolicy.decideStartSystemAnimationAbort(
                hasBackNavigationInfo = true,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = false,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.CANCEL_AND_FINISH_NOW,
            SystemUiBackAbortPolicy.decideStartSystemAnimationAbort(
                hasBackNavigationInfo = true,
                hasActiveCallback = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
            ),
        )

        assertEquals(
            SystemUiBackAbortAction.NONE,
            SystemUiBackAbortPolicy.decideInvalidTargetsAbort(
                targetsValid = true,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.CANCEL_WAITING,
            SystemUiBackAbortPolicy.decideInvalidTargetsAbort(
                targetsValid = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = false,
            ),
        )
        assertEquals(
            SystemUiBackAbortAction.CANCEL_AND_FINISH_NOW,
            SystemUiBackAbortPolicy.decideInvalidTargetsAbort(
                targetsValid = false,
                isWaitingAnimation = true,
                hasTimeoutScheduled = true,
            ),
        )

        assertTrue(
            SystemUiBackAbortPolicy.shouldFinishUncompletablePostCommit(
                wasInProgress = false,
                nowInProgress = true,
                hasLiveActiveCallback = false,
                triggerBack = true,
                onBackStartDispatched = true,
            )
        )
        assertTrue(
            SystemUiBackAbortPolicy.shouldFinishUncompletablePostCommit(
                wasInProgress = false,
                nowInProgress = true,
                hasLiveActiveCallback = true,
                triggerBack = false,
                onBackStartDispatched = false,
            )
        )
        assertTrue(
            SystemUiBackAbortPolicy.shouldFinishUncompletablePostCommit(
                wasInProgress = false,
                nowInProgress = true,
                hasLiveActiveCallback = true,
                triggerBack = true,
                onBackStartDispatched = false,
                dispatchToAnimator = true,
                hasValidApps = false,
            )
        )
        assertFalse(
            SystemUiBackAbortPolicy.shouldFinishUncompletablePostCommit(
                wasInProgress = false,
                nowInProgress = true,
                hasLiveActiveCallback = true,
                triggerBack = true,
                onBackStartDispatched = false,
                dispatchToAnimator = false,
                hasValidApps = false,
            )
        )
        assertFalse(
            SystemUiBackAbortPolicy.shouldFinishUncompletablePostCommit(
                wasInProgress = false,
                nowInProgress = true,
                hasLiveActiveCallback = true,
                triggerBack = true,
                onBackStartDispatched = false,
                dispatchToAnimator = true,
                hasValidApps = true,
            )
        )
        assertFalse(
            SystemUiBackAbortPolicy.shouldFinishUncompletablePostCommit(
                wasInProgress = false,
                nowInProgress = true,
                hasLiveActiveCallback = true,
                triggerBack = true,
                onBackStartDispatched = false,
            )
        )
        assertFalse(
            SystemUiBackAbortPolicy.shouldFinishUncompletablePostCommit(
                wasInProgress = false,
                nowInProgress = true,
                hasLiveActiveCallback = true,
                triggerBack = false,
                onBackStartDispatched = true,
            )
        )
        assertFalse(
            SystemUiBackAbortPolicy.shouldFinishUncompletablePostCommit(
                wasInProgress = true,
                nowInProgress = true,
                hasLiveActiveCallback = false,
                triggerBack = true,
                onBackStartDispatched = false,
            )
        )
    }

    @Test fun waitingTimeoutShorteningAndLauncherStartGuardPolicies() {
        assertTrue(
            SystemUiBackAbortPolicy.shouldShortenWaitingTimeout(
                wasPostCommit = false,
                nowPostCommit = false,
                wasTimeoutScheduled = false,
                nowTimeoutScheduled = true,
                isWaitingAnimation = true,
            )
        )
        assertFalse(
            SystemUiBackAbortPolicy.shouldShortenWaitingTimeout(
                wasPostCommit = false,
                nowPostCommit = true,
                wasTimeoutScheduled = false,
                nowTimeoutScheduled = true,
                isWaitingAnimation = true,
            )
        )
        assertFalse(
            SystemUiBackAbortPolicy.shouldShortenWaitingTimeout(
                wasPostCommit = false,
                nowPostCommit = false,
                wasTimeoutScheduled = true,
                nowTimeoutScheduled = true,
                isWaitingAnimation = true,
            )
        )
        assertFalse(
            SystemUiBackAbortPolicy.shouldShortenWaitingTimeout(
                wasPostCommit = false,
                nowPostCommit = false,
                wasTimeoutScheduled = false,
                nowTimeoutScheduled = true,
                isWaitingAnimation = false,
            )
        )

        assertFalse(
            LauncherBackStartGuardPolicy.shouldAbortStartTransition(
                launcherDestroyed = false,
                launcherFinishing = false,
                hasValidBackTarget = true,
            )
        )
        assertTrue(
            LauncherBackStartGuardPolicy.shouldAbortStartTransition(
                launcherDestroyed = true,
                launcherFinishing = false,
                hasValidBackTarget = true,
            )
        )
        assertTrue(
            LauncherBackStartGuardPolicy.shouldAbortStartTransition(
                launcherDestroyed = false,
                launcherFinishing = true,
                hasValidBackTarget = true,
            )
        )
        assertTrue(
            LauncherBackStartGuardPolicy.shouldAbortStartTransition(
                launcherDestroyed = false,
                launcherFinishing = false,
                hasValidBackTarget = false,
            )
        )
    }
}
