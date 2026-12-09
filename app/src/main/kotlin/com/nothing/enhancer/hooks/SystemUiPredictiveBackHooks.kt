package com.nothing.enhancer.hooks

import android.os.IBinder
import android.os.IInterface
import com.nothing.enhancer.MainHook
import java.lang.reflect.Method

class SystemUiPredictiveBackHooks : HookModule {
    companion object {
        private const val BACK_ANIMATION_CONTROLLER = "com.android.wm.shell.back.BackAnimationController"
        private const val BACK_TRANSITION_HANDLER =
            "com.android.wm.shell.back.BackAnimationController\$BackTransitionHandler"
        private const val BACK_ANIMATION_RUNNER = "android.window.IBackAnimationRunner"
        private const val EXTRA_HAD_PREPARE_OPEN = "ne_had_prepare_open"
        private const val EXTRA_WAS_POST_COMMIT = "ne_was_post_commit"
        private const val EXTRA_WAS_TIMEOUT_SCHEDULED = "ne_was_timeout_scheduled"
    }

    @Volatile
    private var prefEnabled: Boolean = false
    private var validateTargetsMethod: Method? = null
    private var shouldDispatchToAnimatorMethod: Method? = null

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        prefs.addListener {
            prefEnabled = prefs.getBoolean(SettingKeys.LAUNCHER_FIX_PREDICTIVE_BACK, false)
        }
        prefEnabled = prefs.getBoolean(SettingKeys.LAUNCHER_FIX_PREDICTIVE_BACK, false)

        val controllerClass = Reflect.findClassIfExists(BACK_ANIMATION_CONTROLLER, scope.classLoader)
        val handlerClass = Reflect.findClassIfExists(BACK_TRANSITION_HANDLER, scope.classLoader)

        if (handlerClass != null) {
            installTransitionHandlerHooks(handlerClass)
        }
        if (controllerClass != null) {
            installControllerHooks(controllerClass, scope.classLoader)
        }
    }

    private fun installTransitionHandlerHooks(handlerClass: Class<*>) {
        val enabledGuard: (Any?) -> Boolean = { prefEnabled }
        val mergeAnimation = handlerClass.declaredMethods.firstOrNull {
            it.name == "mergeAnimation" && it.parameterCount == 6
        }
        if (mergeAnimation != null) {
            Hooks.hook(mergeAnimation, intercept(
                accepts = enabledGuard,
                before = before@{ call ->
                    call.setObjectExtra(EXTRA_HAD_PREPARE_OPEN, hasPrepareOpenTransition(call.thisObject))
                },
                after = after@{ call ->
                    if (call.hasThrowable() || !prefEnabled) return@after
                    val hadPrepareOpen = call.getObjectExtra(EXTRA_HAD_PREPARE_OPEN) as? Boolean ?: false
                    handlePossibleTransitionAbort(
                        handler = call.thisObject,
                        transitionInfo = call.args.getOrNull(1),
                        hadPrepareOpen = hadPrepareOpen,
                        startAnimationRejected = false,
                    )
                },
            ))
        }

        val startAnimation = handlerClass.declaredMethods.firstOrNull {
            it.name == "startAnimation" && it.parameterCount == 5
        }
        if (startAnimation != null) {
            Hooks.hook(startAnimation, intercept(
                accepts = enabledGuard,
                before = before@{ call ->
                    call.setObjectExtra(EXTRA_HAD_PREPARE_OPEN, hasPrepareOpenTransition(call.thisObject))
                },
                after = after@{ call ->
                    if (call.hasThrowable() || !prefEnabled) return@after
                    val hadPrepareOpen = call.getObjectExtra(EXTRA_HAD_PREPARE_OPEN) as? Boolean ?: false
                    val rejected = call.result == false
                    handlePossibleTransitionAbort(
                        handler = call.thisObject,
                        transitionInfo = call.args.getOrNull(1),
                        hadPrepareOpen = hadPrepareOpen,
                        startAnimationRejected = rejected,
                    )
                },
            ))
        }

        val onTransitionConsumed = handlerClass.declaredMethods.firstOrNull {
            it.name == "onTransitionConsumed" && it.parameterCount == 3
        }
        if (onTransitionConsumed != null) {
            Hooks.hook(onTransitionConsumed, intercept(
                accepts = enabledGuard,
                before = before@{ call ->
                    call.setObjectExtra(EXTRA_HAD_PREPARE_OPEN, hasPrepareOpenTransition(call.thisObject))
                },
                after = after@{ call ->
                    if (call.hasThrowable() || !prefEnabled) return@after
                    val hadPrepareOpen = call.getObjectExtra(EXTRA_HAD_PREPARE_OPEN) as? Boolean ?: false
                    handlePossibleTransitionAbort(
                        handler = call.thisObject,
                        transitionInfo = null,
                        hadPrepareOpen = hadPrepareOpen,
                        startAnimationRejected = false,
                    )
                },
            ))
        }
    }

    private fun installControllerHooks(controllerClass: Class<*>, classLoader: ClassLoader) {
        val enabledGuard: (Any?) -> Boolean = { prefEnabled }
        validateTargetsMethod = controllerClass.declaredMethods.firstOrNull {
            it.name == "validateAnimationTargets" && it.parameterCount == 1
        }?.apply { isAccessible = true }
        shouldDispatchToAnimatorMethod = controllerClass.declaredMethods.firstOrNull {
            it.name == "shouldDispatchToAnimator" && it.parameterCount == 0
        }?.apply { isAccessible = true }

        val startSystemAnimation = controllerClass.declaredMethods.firstOrNull {
            it.name == "startSystemAnimation" && it.parameterCount == 0
        }
        if (startSystemAnimation != null) {
            Hooks.hook(startSystemAnimation, intercept(accepts = enabledGuard, after = after@{ call ->
                if (call.hasThrowable() || !prefEnabled) return@after
                val controller = call.thisObject ?: return@after
                val hasActiveCallback = runCatching {
                    Reflect.getObjectField(controller, "mActiveCallback") != null
                }.getOrDefault(false)
                if (hasActiveCallback) return@after

                val backType = readBackType(controller) ?: return@after
                val registry = runCatching {
                    Reflect.getObjectField(controller, "mShellBackAnimationRegistry")
                }.getOrNull() ?: return@after
                val isWaiting = isWaitingAnimation(registry, backType)
                val hasTimeout = hasTimeoutScheduled(controller)

                applyAbortAction(
                    SystemUiBackAbortPolicy.decideStartSystemAnimationAbort(
                        hasBackNavigationInfo = true,
                        hasActiveCallback = false,
                        isWaitingAnimation = isWaiting,
                        hasTimeoutScheduled = hasTimeout,
                    ),
                    controller,
                    registry,
                    backType,
                )
            }))
        }

        val startPostCommit = controllerClass.declaredMethods.firstOrNull {
            it.name == "startPostCommitAnimation" && it.parameterCount == 0
        }
        if (startPostCommit != null) {
            Hooks.hook(startPostCommit, intercept(
                accepts = enabledGuard,
                before = before@{ call ->
                    val controller = call.thisObject ?: return@before
                    val wasInProgress = runCatching {
                        Reflect.getBooleanField(controller, "mPostCommitAnimationInProgress")
                    }.getOrDefault(false)
                    call.setObjectExtra(EXTRA_WAS_POST_COMMIT, wasInProgress)
                },
                after = after@{ call ->
                    if (call.hasThrowable() || !prefEnabled) return@after
                    val controller = call.thisObject ?: return@after
                    val wasInProgress = call.getObjectExtra(EXTRA_WAS_POST_COMMIT) as? Boolean ?: return@after
                    val nowInProgress = runCatching {
                        Reflect.getBooleanField(controller, "mPostCommitAnimationInProgress")
                    }.getOrDefault(false)
                    if (!nowInProgress || wasInProgress) return@after

                    val activeCallback = runCatching {
                        Reflect.getObjectField(controller, "mActiveCallback")
                    }.getOrNull()
                    val hasLiveCallback = isLiveCallback(activeCallback)
                    val triggerBack = runCatching {
                        val tracker = Reflect.getObjectField(controller, "mCurrentTracker")
                        tracker != null && Reflect.callMethod(tracker, "getTriggerBack") == true
                    }.getOrDefault(false)
                    val startDispatched = runCatching {
                        Reflect.getBooleanField(controller, "mOnBackStartDispatched")
                    }.getOrDefault(false)
                    val dispatchToAnimator = isDispatchToAnimator(controller)
                    val hasValidApps = if (dispatchToAnimator) hasValidAnimationApps(controller) else true

                    if (
                        SystemUiBackAbortPolicy.shouldFinishUncompletablePostCommit(
                            wasInProgress = wasInProgress,
                            nowInProgress = nowInProgress,
                            hasLiveActiveCallback = hasLiveCallback,
                            triggerBack = triggerBack,
                            onBackStartDispatched = startDispatched,
                            dispatchToAnimator = dispatchToAnimator,
                            hasValidApps = hasValidApps,
                        )
                    ) {
                        runCatching { Reflect.callMethod(controller, "finishBackAnimation") }
                    }
                },
            ))
        }

        val onGestureFinished = controllerClass.declaredMethods.firstOrNull {
            it.name == "onGestureFinished" && it.parameterCount == 0
        }
        if (onGestureFinished != null) {
            Hooks.hook(onGestureFinished, intercept(
                accepts = enabledGuard,
                before = before@{ call ->
                    val controller = call.thisObject ?: return@before
                    val wasPostCommit = runCatching {
                        Reflect.getBooleanField(controller, "mPostCommitAnimationInProgress")
                    }.getOrDefault(false)
                    call.setObjectExtra(EXTRA_WAS_POST_COMMIT, wasPostCommit)
                    call.setObjectExtra(EXTRA_WAS_TIMEOUT_SCHEDULED, hasTimeoutScheduled(controller))
                },
                after = after@{ call ->
                    if (call.hasThrowable() || !prefEnabled) return@after
                    val controller = call.thisObject ?: return@after
                    val wasPostCommit = call.getObjectExtra(EXTRA_WAS_POST_COMMIT) as? Boolean ?: return@after
                    val wasTimeoutScheduled = call.getObjectExtra(EXTRA_WAS_TIMEOUT_SCHEDULED) as? Boolean ?: return@after
                    if (wasPostCommit || wasTimeoutScheduled) return@after

                    val nowPostCommit = runCatching {
                        Reflect.getBooleanField(controller, "mPostCommitAnimationInProgress")
                    }.getOrDefault(false)
                    if (nowPostCommit) return@after

                    val nowTimeoutScheduled = hasTimeoutScheduled(controller)
                    if (!nowTimeoutScheduled) return@after

                    val backType = readBackType(controller) ?: return@after
                    val registry = runCatching {
                        Reflect.getObjectField(controller, "mShellBackAnimationRegistry")
                    }.getOrNull() ?: return@after
                    val isWaiting = isWaitingAnimation(registry, backType)

                    if (
                        SystemUiBackAbortPolicy.shouldShortenWaitingTimeout(
                            wasPostCommit = false,
                            nowPostCommit = false,
                            wasTimeoutScheduled = false,
                            nowTimeoutScheduled = true,
                            isWaitingAnimation = isWaiting,
                        )
                    ) {
                        shortenWaitingTimeout(controller)
                    }
                },
            ))
        }

        val runnerInterface = Reflect.findClassIfExists(BACK_ANIMATION_RUNNER, classLoader) ?: return
        val validateTargets = validateTargetsMethod ?: return
        val runnerStartLambda = findRunnerStartExecutorMethod(controllerClass, runnerInterface) ?: return
        Hooks.hook(runnerStartLambda, intercept(accepts = enabledGuard, after = after@{ call ->
            if (call.hasThrowable() || !prefEnabled) return@after
            val runner = call.thisObject ?: return@after
            val apps = call.args.getOrNull(0)
            val targetsValid = runCatching { validateTargets.invoke(null, apps) == true }.getOrDefault(true)
            if (targetsValid) return@after

            val finishedCallback = call.args.getOrNull(1)
            if (finishedCallback != null) {
                runCatching { Reflect.callMethod(finishedCallback, "onAnimationFinished", false) }
            }

            val controller = runCatching { Reflect.getObjectField(runner, "this\$0") }.getOrNull() ?: return@after
            val backType = readBackType(controller) ?: return@after
            val registry = runCatching {
                Reflect.getObjectField(controller, "mShellBackAnimationRegistry")
            }.getOrNull() ?: return@after
            val isWaiting = isWaitingAnimation(registry, backType)
            val hasTimeout = hasTimeoutScheduled(controller)

            applyAbortAction(
                SystemUiBackAbortPolicy.decideInvalidTargetsAbort(
                    targetsValid = false,
                    isWaitingAnimation = isWaiting,
                    hasTimeoutScheduled = hasTimeout,
                ),
                controller,
                registry,
                backType,
            )
        }))
    }

    private fun findRunnerStartExecutorMethod(controllerClass: Class<*>, runnerInterface: Class<*>): Method? {
        for (inner in controllerClass.declaredClasses) {
            if (!runnerInterface.isAssignableFrom(inner)) continue
            val lambda = inner.declaredMethods.firstOrNull { method ->
                method.name != "onAnimationStart" &&
                    method.name.contains("onAnimationStart") &&
                    method.parameterCount == 3 &&
                    method.parameterTypes[0].isArray &&
                    IBinder::class.java.isAssignableFrom(method.parameterTypes[2])
            }
            if (lambda != null) return lambda
        }
        return null
    }

    private fun hasPrepareOpenTransition(handler: Any?): Boolean =
        handler != null && runCatching {
            Reflect.getObjectField(handler, "mPrepareOpenTransition") != null
        }.getOrDefault(false)

    private fun handlePossibleTransitionAbort(
        handler: Any?,
        transitionInfo: Any?,
        hadPrepareOpen: Boolean,
        startAnimationRejected: Boolean,
    ) {
        if (handler == null) return
        val prepareOpenCleared = !hasPrepareOpenTransition(handler)
        if (!prepareOpenCleared) return

        val transitionType = transitionInfo?.let {
            runCatching { Reflect.callMethod(it, "getType") as? Int }.getOrNull()
        }
        val changesEmpty = transitionInfo?.let {
            runCatching { (Reflect.callMethod(it, "getChanges") as? List<*>)?.isEmpty() == true }.getOrDefault(false)
        } ?: false
        val closeRequested = runCatching {
            Reflect.getBooleanField(handler, "mCloseTransitionRequested")
        }.getOrDefault(false)

        val controller = runCatching { Reflect.getObjectField(handler, "this\$0") }.getOrNull() ?: return
        val apps = runCatching { Reflect.getObjectField(controller, "mApps") as? Array<*> }.getOrNull()
        val hasApps = apps != null && apps.isNotEmpty()
        val hasActiveCallback = runCatching {
            Reflect.getObjectField(controller, "mActiveCallback") != null
        }.getOrDefault(false)
        val backType = readBackType(controller) ?: return
        val registry = runCatching {
            Reflect.getObjectField(controller, "mShellBackAnimationRegistry")
        }.getOrNull() ?: return
        val isWaiting = isWaitingAnimation(registry, backType)
        val hasTimeout = hasTimeoutScheduled(controller)

        applyAbortAction(
            SystemUiBackAbortPolicy.decideTransitionAbort(
                hadPrepareOpenTransition = hadPrepareOpen,
                prepareOpenTransitionCleared = true,
                transitionType = transitionType,
                changesEmpty = changesEmpty,
                closeTransitionRequested = closeRequested,
                hasApps = hasApps,
                hasActiveCallback = hasActiveCallback,
                isWaitingAnimation = isWaiting,
                hasTimeoutScheduled = hasTimeout,
                startAnimationRejected = startAnimationRejected,
            ),
            controller,
            registry,
            backType,
        )
    }

    private fun isDispatchToAnimator(controller: Any): Boolean {
        val method = shouldDispatchToAnimatorMethod
        if (method != null) {
            return runCatching { method.invoke(controller) == true }.getOrDefault(false)
        }
        val backType = readBackType(controller) ?: return false
        return backType in 1..3
    }

    private fun hasValidAnimationApps(controller: Any): Boolean {
        val apps = runCatching { Reflect.getObjectField(controller, "mApps") }.getOrNull() ?: return false
        val method = validateTargetsMethod
        if (method != null) {
            return runCatching { method.invoke(null, apps) == true }.getOrDefault(false)
        }
        return (apps as? Array<*>)?.isNotEmpty() == true
    }

    private fun shortenWaitingTimeout(controller: Any) {
        val executor = runCatching { Reflect.getObjectField(controller, "mShellExecutor") }.getOrNull() ?: return
        val timeoutRunnable = runCatching {
            Reflect.getObjectField(controller, "mAnimationTimeoutRunnable")
        }.getOrNull() ?: return
        runCatching {
            Reflect.callMethod(executor, "removeCallbacks", timeoutRunnable)
            Reflect.callMethod(
                executor,
                "executeDelayed",
                timeoutRunnable,
                SystemUiBackAbortPolicy.WAITING_ANIMATION_TIMEOUT_MS,
            )
        }
    }

    private fun readBackType(controller: Any): Int? {
        val backNavInfo = runCatching { Reflect.getObjectField(controller, "mBackNavigationInfo") }.getOrNull()
            ?: return null
        return runCatching { Reflect.callMethod(backNavInfo, "getType") as? Int }.getOrNull()
    }

    private fun isWaitingAnimation(registry: Any, backType: Int): Boolean = runCatching {
        Reflect.callMethod(registry, "isWaitingAnimation", backType) == true
    }.getOrDefault(false)

    private fun hasTimeoutScheduled(controller: Any): Boolean {
        val executor = runCatching { Reflect.getObjectField(controller, "mShellExecutor") }.getOrNull() ?: return false
        val timeoutRunnable = runCatching {
            Reflect.getObjectField(controller, "mAnimationTimeoutRunnable")
        }.getOrNull() ?: return false
        return runCatching {
            Reflect.callMethod(executor, "hasCallback", timeoutRunnable) == true
        }.getOrDefault(false)
    }

    private fun isLiveCallback(callback: Any?): Boolean {
        if (callback == null) return false
        val binder = (callback as? IInterface)?.asBinder()
            ?: runCatching { Reflect.callMethod(callback, "asBinder") as? IBinder }.getOrNull()
        return binder == null || binder.isBinderAlive
    }

    private fun applyAbortAction(
        action: SystemUiBackAbortAction,
        controller: Any,
        registry: Any,
        backType: Int,
    ) {
        when (action) {
            SystemUiBackAbortAction.NONE -> Unit
            SystemUiBackAbortAction.CANCEL_WAITING -> {
                runCatching { Reflect.callMethod(registry, "cancel", backType) }
            }
            SystemUiBackAbortAction.CANCEL_AND_FINISH_NOW -> {
                runCatching { Reflect.callMethod(registry, "cancel", backType) }
                runCatching { Reflect.callMethod(controller, "finishBackAnimation") }
            }
        }
    }
}
