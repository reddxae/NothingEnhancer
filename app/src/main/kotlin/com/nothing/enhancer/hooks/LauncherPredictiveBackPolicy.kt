package com.nothing.enhancer.hooks

internal enum class PostAnimationStartAction {
    NONE,
    START_TRANSITION,
    TRY_START_AND_TRANSITION,
    FINISH_IMMEDIATELY,
}

internal enum class PostBackInvokedAction {
    NONE,
    TRY_START_AND_TRANSITION,
    FINISH_IMMEDIATELY,
}

internal class BackControllerRaceTracker(
    private val raceWindowMs: Long = RACE_WINDOW_MS,
) {
    companion object {
        const val RACE_WINDOW_MS = 1_500L
    }

    private var pendingInvokeAtMs: Long = 0L
    private var finishedWithoutCallbackAtMs: Long = 0L

    fun onInitBackMotion() {
        pendingInvokeAtMs = 0L
        finishedWithoutCallbackAtMs = 0L
    }

    fun onBackInvoked(hasBackTarget: Boolean, nowMs: Long) {
        if (!hasBackTarget) {
            pendingInvokeAtMs = nowMs
            finishedWithoutCallbackAtMs = 0L
        }
    }

    fun onFinishAnimation(hadFinishedCallback: Boolean, nowMs: Long) {
        if (hadFinishedCallback) {
            pendingInvokeAtMs = 0L
            finishedWithoutCallbackAtMs = 0L
        } else if (pendingInvokeAtMs == 0L) {
            finishedWithoutCallbackAtMs = nowMs
        }
    }

    fun onAnimationStart(
        hasBackTarget: Boolean,
        hasFinishedCallback: Boolean,
        launcherDestroyed: Boolean,
        backInProgress: Boolean,
        nowMs: Long,
    ): PostAnimationStartAction {
        if (!hasFinishedCallback) {
            expireStale(nowMs)
            return PostAnimationStartAction.NONE
        }

        if (isFresh(pendingInvokeAtMs, nowMs)) {
            pendingInvokeAtMs = 0L
            finishedWithoutCallbackAtMs = 0L
            if (!hasBackTarget || launcherDestroyed) {
                return PostAnimationStartAction.FINISH_IMMEDIATELY
            }
            return if (backInProgress) {
                PostAnimationStartAction.START_TRANSITION
            } else {
                PostAnimationStartAction.TRY_START_AND_TRANSITION
            }
        }

        if (!backInProgress && isFresh(finishedWithoutCallbackAtMs, nowMs)) {
            finishedWithoutCallbackAtMs = 0L
            return PostAnimationStartAction.FINISH_IMMEDIATELY
        }

        expireStale(nowMs)
        return PostAnimationStartAction.NONE
    }

    // Guards mWaitStartTransition stall when targets arrive before initBackMotion.
    fun onPostBackInvoked(
        waitStartTransition: Boolean,
        hasBackTarget: Boolean,
        hasFinishedCallback: Boolean,
        backInProgress: Boolean,
        launcherDestroyed: Boolean,
    ): PostBackInvokedAction {
        if (!waitStartTransition || !hasFinishedCallback || backInProgress) {
            return PostBackInvokedAction.NONE
        }
        return if (launcherDestroyed || !hasBackTarget) {
            PostBackInvokedAction.FINISH_IMMEDIATELY
        } else {
            PostBackInvokedAction.TRY_START_AND_TRANSITION
        }
    }

    private fun isFresh(timestampMs: Long, nowMs: Long): Boolean =
        timestampMs != 0L && nowMs >= timestampMs && (nowMs - timestampMs) <= raceWindowMs

    private fun expireStale(nowMs: Long) {
        if (pendingInvokeAtMs != 0L && !isFresh(pendingInvokeAtMs, nowMs)) {
            pendingInvokeAtMs = 0L
        }
        if (finishedWithoutCallbackAtMs != 0L && !isFresh(finishedWithoutCallbackAtMs, nowMs)) {
            finishedWithoutCallbackAtMs = 0L
        }
    }
}

internal object PredictiveRevealScalePolicy {
    const val SCALE_EPSILON = 0.995f
    const val MIN_VALID_SCALE = 0.1f
    const val REVEAL_RESET_GUARD_MS = 650L

    fun shouldPreserveScale(fromPredictiveBack: Boolean, currentScale: Float): Boolean =
        fromPredictiveBack && currentScale > MIN_VALID_SCALE && currentScale < SCALE_EPSILON

    fun shouldSuppressAlphaDim(
        fromPredictiveBack: Boolean,
        fromAlpha: Float,
        toAlpha: Float,
        savedAlpha: Float,
    ): Boolean = fromPredictiveBack && savedAlpha >= 0.99f && fromAlpha < 0.99f && toAlpha >= 0.99f

    fun shouldSkipHardReset(
        isAnimating: Boolean,
        inNormalState: Boolean,
        workspaceScale: Float,
        lastRevealAtMs: Long,
        nowMs: Long,
    ): Boolean = isAnimating &&
        inNormalState &&
        workspaceScale < 0.999f &&
        lastRevealAtMs != 0L &&
        nowMs >= lastRevealAtMs &&
        (nowMs - lastRevealAtMs) <= REVEAL_RESET_GUARD_MS
}

internal object LauncherBackStartGuardPolicy {
    const val TRANSITION_WATCHDOG_MS = 800L

    fun shouldAbortStartTransition(
        launcherDestroyed: Boolean,
        launcherFinishing: Boolean,
        hasValidBackTarget: Boolean,
    ): Boolean = launcherDestroyed || launcherFinishing || !hasValidBackTarget
}

internal enum class SystemUiBackAbortAction {
    NONE,
    CANCEL_WAITING,
    CANCEL_AND_FINISH_NOW,
}

internal object SystemUiBackAbortPolicy {
    const val TRANSIT_PREPARE_BACK_NAVIGATION = 13
    const val TRANSIT_CLOSE_PREDICTIVE_BACK = 14
    const val WAITING_ANIMATION_TIMEOUT_MS = 350L

    fun decideTransitionAbort(
        hadPrepareOpenTransition: Boolean,
        prepareOpenTransitionCleared: Boolean,
        transitionType: Int?,
        changesEmpty: Boolean,
        closeTransitionRequested: Boolean,
        hasApps: Boolean,
        hasActiveCallback: Boolean,
        isWaitingAnimation: Boolean,
        hasTimeoutScheduled: Boolean,
        startAnimationRejected: Boolean = false,
    ): SystemUiBackAbortAction {
        val prepareAbortedWhileWaiting =
            hadPrepareOpenTransition && prepareOpenTransitionCleared && isWaitingAnimation && !hasActiveCallback
        val prepareRejectedInStartAnimation =
            startAnimationRejected &&
                transitionType == TRANSIT_PREPARE_BACK_NAVIGATION &&
                prepareOpenTransitionCleared &&
                !hasActiveCallback &&
                isWaitingAnimation
        val emptyCloseWhileWaiting =
            transitionType == TRANSIT_CLOSE_PREDICTIVE_BACK &&
                changesEmpty &&
                !closeTransitionRequested &&
                prepareOpenTransitionCleared &&
                !hasApps
        if (!prepareAbortedWhileWaiting && !prepareRejectedInStartAnimation && !emptyCloseWhileWaiting) {
            return SystemUiBackAbortAction.NONE
        }
        return when {
            hasTimeoutScheduled -> SystemUiBackAbortAction.CANCEL_AND_FINISH_NOW
            isWaitingAnimation -> SystemUiBackAbortAction.CANCEL_WAITING
            else -> SystemUiBackAbortAction.NONE
        }
    }

    fun decideInvalidTargetsAbort(
        targetsValid: Boolean,
        isWaitingAnimation: Boolean,
        hasTimeoutScheduled: Boolean,
    ): SystemUiBackAbortAction {
        if (targetsValid) return SystemUiBackAbortAction.NONE
        return when {
            hasTimeoutScheduled -> SystemUiBackAbortAction.CANCEL_AND_FINISH_NOW
            isWaitingAnimation -> SystemUiBackAbortAction.CANCEL_WAITING
            else -> SystemUiBackAbortAction.NONE
        }
    }

    fun decideStartSystemAnimationAbort(
        hasBackNavigationInfo: Boolean,
        hasActiveCallback: Boolean,
        isWaitingAnimation: Boolean,
        hasTimeoutScheduled: Boolean,
    ): SystemUiBackAbortAction {
        if (!hasBackNavigationInfo || hasActiveCallback) return SystemUiBackAbortAction.NONE
        return when {
            hasTimeoutScheduled -> SystemUiBackAbortAction.CANCEL_AND_FINISH_NOW
            isWaitingAnimation -> SystemUiBackAbortAction.CANCEL_WAITING
            else -> SystemUiBackAbortAction.NONE
        }
    }

    fun shouldFinishUncompletablePostCommit(
        wasInProgress: Boolean,
        nowInProgress: Boolean,
        hasLiveActiveCallback: Boolean,
        triggerBack: Boolean,
        onBackStartDispatched: Boolean,
        dispatchToAnimator: Boolean = false,
        hasValidApps: Boolean = true,
    ): Boolean = !wasInProgress &&
        nowInProgress &&
        (!hasLiveActiveCallback || (dispatchToAnimator && !hasValidApps) || (!triggerBack && !onBackStartDispatched))

    fun shouldShortenWaitingTimeout(
        wasPostCommit: Boolean,
        nowPostCommit: Boolean,
        wasTimeoutScheduled: Boolean,
        nowTimeoutScheduled: Boolean,
        isWaitingAnimation: Boolean,
    ): Boolean = !wasPostCommit &&
        !nowPostCommit &&
        !wasTimeoutScheduled &&
        nowTimeoutScheduled &&
        isWaitingAnimation
}
