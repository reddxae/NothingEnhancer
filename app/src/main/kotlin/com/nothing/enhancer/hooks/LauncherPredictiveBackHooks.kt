package com.nothing.enhancer.hooks

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.FloatProperty
import android.view.SurfaceControl
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.nothing.enhancer.MainHook
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.Executors

class LauncherPredictiveBackHooks : HookModule {
    companion object {
        private const val BACK_CONTROLLER = "com.android.quickstep.LauncherBackAnimationController"
        private const val BACK_CALLBACK_STUB =
            "com.android.quickstep.LauncherBackAnimationController\$OnBackInvokedCallbackStub"
        private const val REMOTE_RUNNER_STUB =
            "com.android.quickstep.LauncherBackAnimationController\$RemoteAnimationRunnerStub"
        private const val QUICKSTEP_TRANSITION_MANAGER = "com.android.launcher3.QuickstepTransitionManager"
        private const val LAUNCHER_ANIM_UTILS = "com.android.launcher3.LauncherAnimUtils"
        private const val LAUNCHER_STATE = "com.android.launcher3.LauncherState"
        private const val WORKSPACE_REVEAL_ANIM = "com.android.quickstep.util.WorkspaceRevealAnim"
        private const val SCALING_WORKSPACE_REVEAL_ANIM = "com.android.quickstep.util.ScalingWorkspaceRevealAnim"
        private const val ALL_APPS_STATE = "com.android.launcher3.uioverrides.states.AllAppsState"
        private const val NT_LAUNCHER = "com.nothing.launcher.NTLauncher"

        private const val EXTRA_BACK_TARGET = "ne_back_target"
        private const val EXTRA_LAUNCHER_TARGET = "ne_launcher_target"
        private const val CANCEL_ROLLBACK_DURATION_MS = 220L
        private const val SCALE_INDEX_STATE = 2
    }

    private data class ActivePredictiveReveal(
        val launcher: Any,
        val workspace: View,
        val hotseat: View,
        val savedScale: Float,
        val savedAlpha: Float,
    )

    private val leashReleaseExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NothingEnhancer-BackLeashRelease").apply { isDaemon = true }
    }

    private val raceTrackers = WeakHashMap<Any, BackControllerRaceTracker>()
    private val cancelRollbacks = WeakHashMap<Any, ValueAnimator>()
    private val transitionWatchdogs = WeakHashMap<Any, Runnable>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var prefEnabled: Boolean = false

    @Volatile
    private var lastPredictiveRevealAtMs: Long = 0L

    private val inCancelFinished = ThreadLocal<Boolean>()
    private val activeReveal = ThreadLocal<ActivePredictiveReveal?>()
    private val suppressAlphaDim = ThreadLocal<ActivePredictiveReveal?>()

    private var workspaceScaleProperty: FloatProperty<View>? = null
    private var hotseatScaleProperty: FloatProperty<View>? = null
    private var viewAlphaProperty: Any? = null
    private var normalState: Any? = null
    private var controllerLauncherField: Field? = null
    private var launcherGetWorkspaceMethod: Method? = null
    private var launcherGetHotseatMethod: Method? = null
    private var workspaceSetPivotMethod: Method? = null
    private var managerLauncherField: Field? = null
    private var managerIsAnimatingMethod: Method? = null
    private var managerSpringFields: List<Field> = emptyList()
    private var springCancelMethod: Method? = null

    private val enabledGuard: (Any?) -> Boolean = { prefEnabled }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_LAUNCHER) return
        prefs.addListener {
            prefEnabled = prefs.getBoolean(SettingKeys.LAUNCHER_FIX_PREDICTIVE_BACK, false)
        }
        prefEnabled = prefs.getBoolean(SettingKeys.LAUNCHER_FIX_PREDICTIVE_BACK, false)
        resolveSharedConstants(scope.classLoader)
        installBackControllerHooks(scope, prefs)
        installWorkspaceRevealHooks(scope, prefs)
        installAllAppsCancelHook(scope, prefs)
    }

    @Suppress("UNCHECKED_CAST")
    private fun resolveSharedConstants(classLoader: ClassLoader) {
        val animUtils = Reflect.findClassIfExists(LAUNCHER_ANIM_UTILS, classLoader)
        if (animUtils != null) {
            workspaceScaleProperty = runCatching {
                val factory = Reflect.getStaticObjectField(animUtils, "WORKSPACE_SCALE_PROPERTY_FACTORY")
                Reflect.callMethod(factory, "get", SCALE_INDEX_STATE) as? FloatProperty<View>
            }.getOrNull()
            hotseatScaleProperty = runCatching {
                val factory = Reflect.getStaticObjectField(animUtils, "HOTSEAT_SCALE_PROPERTY_FACTORY")
                Reflect.callMethod(factory, "get", SCALE_INDEX_STATE) as? FloatProperty<View>
            }.getOrNull()
            viewAlphaProperty = runCatching {
                Reflect.getStaticObjectField(animUtils, "VIEW_ALPHA")
            }.getOrNull()
        }
        val stateClass = Reflect.findClassIfExists(LAUNCHER_STATE, classLoader)
        if (stateClass != null) {
            normalState = runCatching { Reflect.getStaticObjectField(stateClass, "NORMAL") }.getOrNull()
        }
    }

    private fun trackerFor(controller: Any): BackControllerRaceTracker = synchronized(raceTrackers) {
        raceTrackers.getOrPut(controller) { BackControllerRaceTracker() }
    }

    private fun isEnabled(prefs: Prefs): Boolean = prefEnabled

    private fun installBackControllerHooks(scope: HookScope, prefs: Prefs) {
        val controllerClass = Reflect.findClassIfExists(BACK_CONTROLLER, scope.classLoader) ?: return
        val callbackStubClass = Reflect.findClassIfExists(BACK_CALLBACK_STUB, scope.classLoader)
        val runnerStubClass = Reflect.findClassIfExists(REMOTE_RUNNER_STUB, scope.classLoader)

        controllerLauncherField = resolveField(controllerClass, "mLauncher")
        val launcherClass = controllerLauncherField?.type
        if (launcherClass != null) {
            launcherGetWorkspaceMethod = runCatching { Reflect.method(launcherClass, "getWorkspace") }.getOrNull()
            launcherGetHotseatMethod = runCatching { Reflect.method(launcherClass, "getHotseat") }.getOrNull()
            val workspaceClass = launcherGetWorkspaceMethod?.returnType
            val hotseatClass = launcherGetHotseatMethod?.returnType
            if (workspaceClass != null && hotseatClass != null) {
                workspaceSetPivotMethod = runCatching {
                    Reflect.method(workspaceClass, "setPivotToScaleWithSelf", hotseatClass)
                }.getOrNull() ?: workspaceClass.methods.firstOrNull {
                    it.name == "setPivotToScaleWithSelf" && it.parameterCount == 1
                }?.apply { isAccessible = true }
            }
        }

        val finishAnimation = runCatching { Reflect.method(controllerClass, "finishAnimation") }.getOrNull()
        val tryStartBack = runCatching { Reflect.method(controllerClass, "tryStartBackAnimation") }.getOrNull()
        val startTransition = runCatching { Reflect.method(controllerClass, "startTransition") }.getOrNull()
        val onCancelFinished = runCatching { Reflect.method(controllerClass, "onCancelFinished") }.getOrNull()
        val setLauncherScale = runCatching {
            Reflect.method(controllerClass, "setLauncherScale", Float::class.javaPrimitiveType!!)
        }.getOrNull()
        val initBackMotion = controllerClass.declaredMethods.firstOrNull {
            it.name == "initBackMotion" && it.parameterCount == 1
        }

        if (initBackMotion != null) {
            Hooks.hook(initBackMotion, intercept(accepts = enabledGuard, before = before@{ call ->
                val controller = call.thisObject ?: return@before
                cancelTransitionWatchdog(controller)
                synchronized(raceTrackers) { trackerFor(controller).onInitBackMotion() }
            }))
        }

        if (finishAnimation != null) {
            Hooks.hook(finishAnimation, intercept(
                accepts = enabledGuard,
                before = before@{ call ->
                    val controller = call.thisObject ?: return@before
                    cancelTransitionWatchdog(controller)
                    val backTarget = runCatching { Reflect.getObjectField(controller, "mBackTarget") }.getOrNull()
                    val launcherTarget = runCatching { Reflect.getObjectField(controller, "mLauncherTarget") }.getOrNull()
                    val hadCallback = runCatching {
                        Reflect.getObjectField(controller, "mAnimationFinishedCallback") != null
                    }.getOrDefault(false)

                    // Clear targets on main thread before stock's async finish lambda can race the next gesture.
                    runCatching { Reflect.setObjectField(controller, "mBackTarget", null) }
                    runCatching { Reflect.setObjectField(controller, "mLauncherTarget", null) }
                    runCatching { Reflect.setBooleanField(controller, "mWaitStartTransition", false) }
                    call.setObjectExtra(EXTRA_BACK_TARGET, backTarget)
                    call.setObjectExtra(EXTRA_LAUNCHER_TARGET, launcherTarget)

                    synchronized(raceTrackers) {
                        trackerFor(controller).onFinishAnimation(hadCallback, SystemClock.uptimeMillis())
                    }
                },
                after = after@{ call ->
                    val backTarget = call.getObjectExtra(EXTRA_BACK_TARGET)
                    val launcherTarget = call.getObjectExtra(EXTRA_LAUNCHER_TARGET)
                    if (backTarget != null || launcherTarget != null) {
                        releaseTargetLeashesAsync(backTarget, launcherTarget)
                    }
                    if (!isEnabled(prefs)) return@after
                    val controller = call.thisObject ?: return@after
                    val launcher = runCatching { Reflect.getObjectField(controller, "mLauncher") }.getOrNull()
                        ?: return@after
                    if (inCancelFinished.get() == true) return@after
                    if ((launcher as? Activity)?.isDestroyed == true) return@after
                    val workspace = workspaceOf(launcher) ?: return@after
                    if (workspace.scaleX >= PredictiveRevealScalePolicy.SCALE_EPSILON) return@after
                    if (isContentAnimRunning(launcher) || hasRunningCancelRollback(launcher)) return@after
                    val hotseat = hotseatOf(launcher) ?: return@after
                    startSmoothScaleRollback(launcher, workspace, hotseat)
                },
            ))
        }

        if (startTransition != null) {
            Hooks.hook(startTransition, intercept(
                accepts = enabledGuard,
                before = before@{ call ->
                    val controller = call.thisObject ?: return@before
                    val launcher = launcherOf(controller) as? Activity ?: return@before
                    val backTarget = runCatching { Reflect.getObjectField(controller, "mBackTarget") }.getOrNull()
                    val hasValidBackTarget = backTarget != null && extractValidLeash(backTarget) != null
                    if (
                        LauncherBackStartGuardPolicy.shouldAbortStartTransition(
                            launcherDestroyed = launcher.isDestroyed,
                            launcherFinishing = launcher.isFinishing,
                            hasValidBackTarget = hasValidBackTarget,
                        )
                    ) {
                        val hasCallback = runCatching {
                            Reflect.getObjectField(controller, "mAnimationFinishedCallback") != null
                        }.getOrDefault(false)
                        if (hasCallback || !hasValidBackTarget) {
                            cancelTransitionWatchdog(controller)
                            runCatching { Reflect.callMethod(controller, "finishAnimation") }
                            call.result = null
                        }
                    }
                },
                after = after@{ call ->
                    if (!isEnabled(prefs)) return@after
                    val controller = call.thisObject ?: return@after
                    val callback = runCatching {
                        Reflect.getObjectField(controller, "mAnimationFinishedCallback")
                    }.getOrNull() ?: return@after
                    if (call.hasThrowable()) {
                        cancelTransitionWatchdog(controller)
                        runCatching { Reflect.callMethod(controller, "finishAnimation") }
                        return@after
                    }
                    scheduleTransitionWatchdog(controller, callback)
                },
            ))
        }

        if (tryStartBack != null) {
            Hooks.hook(tryStartBack, intercept(accepts = enabledGuard, before = before@{ call ->
                val controller = call.thisObject ?: return@before
                val launcher = launcherOf(controller) ?: return@before
                cancelSmoothScaleRollback(launcher)
                cancelContentAnimSprings(launcher)
                val workspace = workspaceOf(launcher) ?: return@before
                val hotseat = hotseatOf(launcher) ?: return@before
                alignWorkspacePivot(workspace, hotseat)
            }))
        }

        if (onCancelFinished != null) {
            Hooks.hook(onCancelFinished, intercept(
                accepts = { prefEnabled || inCancelFinished.get() == true },
                before = {
                    if (prefEnabled) inCancelFinished.set(true)
                },
                after = {
                    inCancelFinished.set(false)
                },
            ))
        }

        if (setLauncherScale != null) {
            Hooks.hook(setLauncherScale, intercept(accepts = enabledGuard, before = before@{ call ->
                val controller = call.thisObject ?: return@before
                val scale = call.args.firstOrNull() as? Float ?: return@before
                val launcher = launcherOf(controller) ?: return@before
                val workspace = workspaceOf(launcher) ?: return@before
                val hotseat = hotseatOf(launcher) ?: return@before
                if (hasRunningCancelRollback(launcher)) cancelSmoothScaleRollback(launcher)
                if (inCancelFinished.get() == true && scale >= 0.999f) {
                    if (workspace.scaleX < PredictiveRevealScalePolicy.SCALE_EPSILON) {
                        startSmoothScaleRollback(launcher, workspace, hotseat)
                    } else {
                        applyLauncherScale(workspace, hotseat, 1.0f)
                    }
                    call.result = null
                    return@before
                }
                if (scale < 0.999f) {
                    alignWorkspacePivot(workspace, hotseat)
                    applyLauncherScale(workspace, hotseat, scale)
                    call.result = null
                }
            }))
        }

        if (callbackStubClass != null) {
            val invokeLambda = callbackStubClass.declaredMethods.firstOrNull {
                it.name == "lambda\$onBackInvoked\$1" && it.parameterCount == 0
            }
            if (invokeLambda != null) {
                Hooks.hook(invokeLambda, intercept(
                    accepts = enabledGuard,
                    before = before@{ call ->
                        val stub = call.thisObject ?: return@before
                        val controller = controllerFromStub(stub) ?: return@before
                        val hasBackTarget = runCatching {
                            Reflect.getObjectField(controller, "mBackTarget") != null
                        }.getOrDefault(false)
                        synchronized(raceTrackers) {
                            trackerFor(controller).onBackInvoked(hasBackTarget, SystemClock.uptimeMillis())
                        }
                    },
                    after = after@{ call ->
                        if (call.hasThrowable() || !isEnabled(prefs)) return@after
                        val stub = call.thisObject ?: return@after
                        val controller = controllerFromStub(stub) ?: return@after
                        val waitStartTransition = runCatching {
                            Reflect.getBooleanField(controller, "mWaitStartTransition")
                        }.getOrDefault(false)
                        val hasBackTarget = runCatching {
                            Reflect.getObjectField(controller, "mBackTarget") != null
                        }.getOrDefault(false)
                        val hasCallback = runCatching {
                            Reflect.getObjectField(controller, "mAnimationFinishedCallback") != null
                        }.getOrDefault(false)
                        val backInProgress = runCatching {
                            Reflect.getBooleanField(controller, "mBackInProgress")
                        }.getOrDefault(false)
                        val launcherDestroyed = runCatching {
                            val activity = Reflect.getObjectField(controller, "mLauncher") as? Activity
                            activity != null && (activity.isDestroyed || activity.isFinishing)
                        }.getOrDefault(false)

                        val action = synchronized(raceTrackers) {
                            trackerFor(controller).onPostBackInvoked(
                                waitStartTransition = waitStartTransition,
                                hasBackTarget = hasBackTarget,
                                hasFinishedCallback = hasCallback,
                                backInProgress = backInProgress,
                                launcherDestroyed = launcherDestroyed,
                            )
                        }
                        when (action) {
                            PostBackInvokedAction.NONE -> Unit
                            PostBackInvokedAction.TRY_START_AND_TRANSITION -> {
                                runCatching { Reflect.setBooleanField(controller, "mBackInProgress", true) }
                                runCatching { Reflect.callMethod(controller, "tryStartBackAnimation") }
                                runCatching { Reflect.callMethod(controller, "startTransition") }
                            }
                            PostBackInvokedAction.FINISH_IMMEDIATELY -> {
                                runCatching { Reflect.callMethod(controller, "finishAnimation") }
                            }
                        }
                    },
                ))
            }
        }

        if (runnerStubClass != null) {
            val startHelper = runnerStubClass.declaredMethods.firstOrNull { method ->
                Modifier.isStatic(method.modifiers) &&
                    method.parameterCount == 3 &&
                    method.parameterTypes[0].isArray &&
                    method.parameterTypes[1] == controllerClass
            }
            if (startHelper != null) {
                Hooks.hook(startHelper, intercept(accepts = enabledGuard, after = after@{ call ->
                    if (call.hasThrowable() || !isEnabled(prefs)) return@after
                    val controller = call.args.getOrNull(1) ?: return@after
                    val hasBackTarget = runCatching {
                        Reflect.getObjectField(controller, "mBackTarget") != null
                    }.getOrDefault(false)
                    val hasCallback = runCatching {
                        Reflect.getObjectField(controller, "mAnimationFinishedCallback") != null
                    }.getOrDefault(false)
                    val launcherDestroyed = runCatching {
                        val activity = Reflect.getObjectField(controller, "mLauncher") as? Activity
                        activity != null && (activity.isDestroyed || activity.isFinishing)
                    }.getOrDefault(false)
                    val backInProgress = runCatching {
                        Reflect.getBooleanField(controller, "mBackInProgress")
                    }.getOrDefault(false)

                    val action = synchronized(raceTrackers) {
                        trackerFor(controller).onAnimationStart(
                            hasBackTarget = hasBackTarget,
                            hasFinishedCallback = hasCallback,
                            launcherDestroyed = launcherDestroyed,
                            backInProgress = backInProgress,
                            nowMs = SystemClock.uptimeMillis(),
                        )
                    }
                    when (action) {
                        PostAnimationStartAction.NONE -> Unit
                        PostAnimationStartAction.TRY_START_AND_TRANSITION -> {
                            runCatching { Reflect.setBooleanField(controller, "mBackInProgress", true) }
                            runCatching { Reflect.callMethod(controller, "tryStartBackAnimation") }
                            runCatching { Reflect.callMethod(controller, "startTransition") }
                        }
                        PostAnimationStartAction.START_TRANSITION -> {
                            runCatching { Reflect.callMethod(controller, "startTransition") }
                        }
                        PostAnimationStartAction.FINISH_IMMEDIATELY -> {
                            runCatching { Reflect.callMethod(controller, "finishAnimation") }
                        }
                    }
                }))
            }

            val onAnimCancelled = runCatching {
                Reflect.method(runnerStubClass, "onAnimationCancelled")
            }.getOrNull()
            if (onAnimCancelled != null) {
                Hooks.hook(onAnimCancelled, intercept(accepts = enabledGuard, after = after@{ call ->
                    val stub = call.thisObject ?: return@after
                    val controller = controllerFromStub(stub) ?: return@after
                    val handler = runCatching { Reflect.getObjectField(stub, "mHandler") as? Handler }.getOrNull()
                    val cleanup = Runnable {
                        cancelTransitionWatchdog(controller)
                        val needsFinish = runCatching {
                            Reflect.getBooleanField(controller, "mBackInProgress") ||
                                Reflect.getObjectField(controller, "mAnimationFinishedCallback") != null ||
                                Reflect.getObjectField(controller, "mBackTarget") != null
                        }.getOrDefault(false)
                        if (needsFinish) {
                            runCatching { Reflect.callMethod(controller, "finishAnimation") }
                        }
                    }
                    if (handler != null) handler.post(cleanup) else cleanup.run()
                }))
            }
        }
    }

    private fun installWorkspaceRevealHooks(scope: HookScope, prefs: Prefs) {
        val qtmClass = Reflect.findClassIfExists(QUICKSTEP_TRANSITION_MANAGER, scope.classLoader)
        if (qtmClass != null) {
            val createWallpaperOpen = qtmClass.declaredMethods.firstOrNull {
                it.name == "createWallpaperOpenAnimations" && it.parameterCount == 6
            }
            if (createWallpaperOpen != null) {
                Hooks.hook(createWallpaperOpen, intercept(
                    accepts = { prefEnabled || activeReveal.get() != null },
                    before = before@{ call ->
                        activeReveal.set(null)
                        if (!isEnabled(prefs)) return@before
                        val fromBack = call.args.getOrNull(5) as? Boolean ?: false
                        if (!fromBack) return@before
                        val qtm = call.thisObject ?: return@before
                        val launcher = runCatching { Reflect.getObjectField(qtm, "mLauncher") }.getOrNull()
                            ?: return@before
                        val workspace = workspaceOf(launcher) ?: return@before
                        val hotseat = hotseatOf(launcher) ?: return@before
                        val scale = workspace.scaleX
                        if (PredictiveRevealScalePolicy.shouldPreserveScale(fromBack, scale)) {
                            activeReveal.set(
                                ActivePredictiveReveal(
                                    launcher = launcher,
                                    workspace = workspace,
                                    hotseat = hotseat,
                                    savedScale = scale,
                                    savedAlpha = workspace.alpha,
                                )
                            )
                            lastPredictiveRevealAtMs = SystemClock.uptimeMillis()
                        }
                    },
                    after = {
                        activeReveal.set(null)
                    },
                ))
            }
        }

        installContentAnimManagerHooks(scope, prefs)
        installFallbackRevealAnimHooks(scope, prefs)
    }

    private fun installContentAnimManagerHooks(scope: HookScope, prefs: Prefs) {
        val ntLauncherClass = Reflect.findClassIfExists(NT_LAUNCHER, scope.classLoader) ?: return
        val getter = runCatching { Reflect.method(ntLauncherClass, "getLauncherContentAnimManager") }.getOrNull()
            ?: return
        val managerClass = getter.returnType

        val animateMethod = managerClass.declaredMethods.firstOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Boolean::class.javaPrimitiveType &&
                it.returnType == Void.TYPE
        }
        if (animateMethod != null) {
            Hooks.hook(animateMethod, intercept(
                accepts = { activeReveal.get() != null || suppressAlphaDim.get() != null },
                before = before@{ call ->
                    suppressAlphaDim.set(null)
                    if (!isEnabled(prefs)) return@before
                    val isOpeningApp = call.args.firstOrNull() as? Boolean ?: return@before
                    if (isOpeningApp) return@before
                    val reveal = activeReveal.get() ?: return@before
                    alignWorkspacePivot(reveal.workspace, reveal.hotseat)
                    reveal.workspace.scaleX = reveal.savedScale
                    reveal.workspace.scaleY = reveal.savedScale
                    reveal.hotseat.scaleX = reveal.savedScale
                    reveal.hotseat.scaleY = reveal.savedScale
                    suppressAlphaDim.set(reveal)
                },
                after = {
                    suppressAlphaDim.set(null)
                },
            ))
        }

        managerLauncherField = runCatching {
            managerClass.getDeclaredField("a").apply { isAccessible = true }
        }.getOrNull()
        val springFields = managerClass.declaredFields.filter { field ->
            field.type.declaredConstructors.any { ctor ->
                ctor.parameterCount == 1 && ctor.parameterTypes[0] == View::class.java
            }
        }.onEach { it.isAccessible = true }
        managerSpringFields = springFields
        val springHelperClass = springFields.firstOrNull()?.type
        springCancelMethod = springHelperClass?.declaredMethods?.firstOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.name == "f" &&
                it.parameterCount == 0 &&
                it.returnType == Void.TYPE
        }?.apply { isAccessible = true }

        if (springHelperClass != null) {
            val propertyMethods = springHelperClass.declaredMethods.filter { method ->
                !Modifier.isStatic(method.modifiers) &&
                    method.parameterCount == 3 &&
                    method.parameterTypes[0] == Float::class.javaPrimitiveType &&
                    method.parameterTypes[1] == Float::class.javaPrimitiveType &&
                    FloatProperty::class.java.isAssignableFrom(method.parameterTypes[2])
            }
            for (method in propertyMethods) {
                Hooks.hook(method, intercept(
                    accepts = { suppressAlphaDim.get() != null },
                    before = before@{ call ->
                        val reveal = suppressAlphaDim.get() ?: return@before
                    val prop = call.args.getOrNull(2) ?: return@before
                    if (viewAlphaProperty != null && prop !== viewAlphaProperty) return@before
                    val fromAlpha = call.args.getOrNull(0) as? Float ?: return@before
                    val toAlpha = call.args.getOrNull(1) as? Float ?: return@before
                    if (PredictiveRevealScalePolicy.shouldSuppressAlphaDim(
                            fromPredictiveBack = true,
                            fromAlpha = fromAlpha,
                            toAlpha = toAlpha,
                            savedAlpha = reveal.savedAlpha,
                        )
                    ) {
                        call.args[0] = reveal.savedAlpha
                    }
                }))
            }
        }

        // Skip 350ms hard reset in d() while the reveal spring is still settling.
        val resetMethod = managerClass.declaredMethods.firstOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.name == "d" &&
                it.parameterCount == 0 &&
                it.returnType == Void.TYPE
        }
        val isAnimatingMethod = managerClass.declaredMethods.firstOrNull {
            !Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 0 &&
                it.returnType == Boolean::class.javaPrimitiveType
        }?.apply { isAccessible = true }
        managerIsAnimatingMethod = isAnimatingMethod
        if (resetMethod != null && isAnimatingMethod != null) {
            Hooks.hook(resetMethod, intercept(
                accepts = { prefEnabled && lastPredictiveRevealAtMs != 0L },
                before = before@{ call ->
                    val lastAt = lastPredictiveRevealAtMs
                    if (lastAt == 0L) return@before
                val now = SystemClock.uptimeMillis()
                if (now - lastAt > PredictiveRevealScalePolicy.REVEAL_RESET_GUARD_MS) return@before
                if (!isEnabled(prefs)) return@before
                val manager = call.thisObject ?: return@before
                val launcher = runCatching { managerLauncherField?.get(manager) }.getOrNull() ?: return@before
                val isAnimating = runCatching { isAnimatingMethod.invoke(manager) == true }.getOrDefault(false)
                if (!isAnimating) return@before
                val inNormal = normalState != null && runCatching {
                    Reflect.callMethod(launcher, "isInState", normalState) == true
                }.getOrDefault(false)
                if (!inNormal) return@before
                val workspace = workspaceOf(launcher) ?: return@before
                if (PredictiveRevealScalePolicy.shouldSkipHardReset(
                        isAnimating = true,
                        inNormalState = true,
                        workspaceScale = workspace.scaleX,
                        lastRevealAtMs = lastAt,
                        nowMs = now,
                    )
                ) {
                    call.result = null
                }
            }))
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun installFallbackRevealAnimHooks(scope: HookScope, prefs: Prefs) {
        val workspaceRevealClass = Reflect.findClassIfExists(WORKSPACE_REVEAL_ANIM, scope.classLoader)
        if (workspaceRevealClass != null) {
            val revealWsProp = runCatching {
                Reflect.getStaticObjectField(workspaceRevealClass, "WORKSPACE_SCALE_PROPERTY") as? FloatProperty<View>
            }.getOrNull()
            val revealHsProp = runCatching {
                Reflect.getStaticObjectField(workspaceRevealClass, "HOTSEAT_SCALE_PROPERTY") as? FloatProperty<View>
            }.getOrNull()
            Hooks.constructors(workspaceRevealClass, intercept(
                accepts = { prefEnabled && activeReveal.get() != null },
                after = after@{ call ->
                    if (call.hasThrowable() || !isEnabled(prefs)) return@after
                val reveal = activeReveal.get() ?: return@after
                val anim = call.thisObject ?: return@after
                val animatorSet = runCatching {
                    Reflect.getObjectField(anim, "mAnimators") as? AnimatorSet
                }.getOrNull() ?: return@after

                alignWorkspacePivot(reveal.workspace, reveal.hotseat)
                if (revealWsProp != null && revealHsProp != null) {
                    runCatching {
                        revealWsProp.setValue(reveal.workspace, reveal.savedScale)
                        revealHsProp.setValue(reveal.hotseat, reveal.savedScale)
                    }
                }
                rewriteRevealAnimators(animatorSet, reveal)
            }))
        }

        val scalingRevealClass = Reflect.findClassIfExists(SCALING_WORKSPACE_REVEAL_ANIM, scope.classLoader)
        if (scalingRevealClass != null) {
            val getAnimators = runCatching { Reflect.method(scalingRevealClass, "getAnimators") }.getOrNull()
            if (getAnimators != null) {
                Hooks.hook(getAnimators, intercept(
                    accepts = { prefEnabled && activeReveal.get() != null },
                    after = after@{ call ->
                        if (call.hasThrowable() || !isEnabled(prefs)) return@after
                    val reveal = activeReveal.get() ?: return@after
                    val animatorSet = call.result as? AnimatorSet ?: return@after
                    alignWorkspacePivot(reveal.workspace, reveal.hotseat)
                    applyLauncherScale(reveal.workspace, reveal.hotseat, reveal.savedScale)
                    reveal.workspace.alpha = reveal.savedAlpha
                    reveal.hotseat.alpha = reveal.savedAlpha
                    rewriteRevealAnimators(animatorSet, reveal)
                }))
            }
        }
    }

    private fun rewriteRevealAnimators(animatorSet: AnimatorSet, reveal: ActivePredictiveReveal) {
        for (child in animatorSet.childAnimations) {
            if (child is AnimatorSet) {
                rewriteRevealAnimators(child, reveal)
                continue
            }
            val objAnim = child as? ObjectAnimator ?: continue
            val target = objAnim.target
            if (target !== reveal.workspace && target !== reveal.hotseat) continue
            val holders = objAnim.values ?: continue
            for (holder in holders) {
                val propName = holder.propertyName
                if (propName == View.ALPHA.name) {
                    holder.setFloatValues(reveal.savedAlpha, 1.0f)
                } else if (propName != null && propName.contains("scale", ignoreCase = true)) {
                    holder.setFloatValues(reveal.savedScale, 1.0f)
                }
            }
        }
    }

    private fun installAllAppsCancelHook(scope: HookScope, prefs: Prefs) {
        val allAppsStateClass = Reflect.findClassIfExists(ALL_APPS_STATE, scope.classLoader) ?: return
        val onBackCancelled = allAppsStateClass.declaredMethods.firstOrNull {
            it.name == "onBackCancelled" && it.parameterCount == 1
        } ?: return

        Hooks.hook(onBackCancelled, intercept(accepts = enabledGuard, after = after@{ call ->
            if (call.hasThrowable() || !isEnabled(prefs)) return@after
            val launcher = call.args.firstOrNull() ?: return@after
            val controller = runCatching { Reflect.callMethod(launcher, "getAllAppsController") }.getOrNull()
                ?: return@after
            val animatedScale = runCatching { Reflect.getObjectField(controller, "mAllAppScale") }.getOrNull()
                ?: return@after
            val currentScale = runCatching {
                animatedScale.javaClass.getField("value").getFloat(animatedScale)
            }.getOrDefault(1.0f)
            if (currentScale < 0.999f) {
                runCatching { Reflect.callMethod(controller, "animateAllAppsToNoScale") }
            }
        }))
    }

    private fun controllerFromStub(stub: Any): Any? = runCatching {
        (Reflect.getObjectField(stub, "mControllerRef") as? WeakReference<*>)?.get()
    }.getOrNull()

    private fun launcherOf(controller: Any): Any? = runCatching {
        controllerLauncherField?.get(controller) ?: Reflect.getObjectField(controller, "mLauncher")
    }.getOrNull()

    private fun workspaceOf(launcher: Any): View? = runCatching {
        (launcherGetWorkspaceMethod?.invoke(launcher) ?: Reflect.callMethod(launcher, "getWorkspace")) as? View
    }.getOrNull()

    private fun hotseatOf(launcher: Any): View? = runCatching {
        (launcherGetHotseatMethod?.invoke(launcher) ?: Reflect.callMethod(launcher, "getHotseat")) as? View
    }.getOrNull()

    private fun alignWorkspacePivot(workspace: View, hotseat: View) {
        val cached = workspaceSetPivotMethod
        if (cached != null) {
            runCatching { cached.invoke(workspace, hotseat) }
            return
        }
        runCatching { Reflect.callMethod(workspace, "setPivotToScaleWithSelf", hotseat) }
    }

    private fun resolveField(type: Class<*>, fieldName: String): Field? {
        var current: Class<*>? = type
        while (current != null) {
            val found = runCatching { current.getDeclaredField(fieldName) }.getOrNull()
            if (found != null) {
                found.isAccessible = true
                return found
            }
            current = current.superclass
        }
        return null
    }

    private fun applyLauncherScale(workspace: View, hotseat: View, scale: Float) {
        val wsProp = workspaceScaleProperty
        val hsProp = hotseatScaleProperty
        if (wsProp != null && hsProp != null) {
            runCatching {
                wsProp.setValue(workspace, scale)
                hsProp.setValue(hotseat, scale)
                return
            }
        }
        workspace.scaleX = scale
        workspace.scaleY = scale
        hotseat.scaleX = scale
        hotseat.scaleY = scale
    }

    private fun isContentAnimRunning(launcher: Any): Boolean = runCatching {
        val method = managerIsAnimatingMethod ?: return false
        val manager = Reflect.callMethod(launcher, "getLauncherContentAnimManager") ?: return false
        method.invoke(manager) == true
    }.getOrDefault(false)

    private fun cancelContentAnimSprings(launcher: Any) {
        val cancelMethod = springCancelMethod ?: return
        val fields = managerSpringFields
        if (fields.isEmpty()) return
        runCatching {
            val manager = Reflect.callMethod(launcher, "getLauncherContentAnimManager") ?: return
            for (field in fields) {
                val helper = runCatching { field.get(manager) }.getOrNull() ?: continue
                runCatching { cancelMethod.invoke(helper) }
            }
        }
    }

    private fun hasRunningCancelRollback(launcher: Any): Boolean = synchronized(cancelRollbacks) {
        cancelRollbacks[launcher]?.isRunning == true
    }

    private fun cancelSmoothScaleRollback(launcher: Any) {
        val anim = synchronized(cancelRollbacks) { cancelRollbacks.remove(launcher) }
        anim?.cancel()
    }

    private fun startSmoothScaleRollback(launcher: Any, workspace: View, hotseat: View) {
        cancelSmoothScaleRollback(launcher)
        val startScale = workspace.scaleX
        if (startScale >= PredictiveRevealScalePolicy.SCALE_EPSILON) {
            applyLauncherScale(workspace, hotseat, 1.0f)
            return
        }
        alignWorkspacePivot(workspace, hotseat)
        val promotedWsLayer = workspace.layerType == View.LAYER_TYPE_NONE
        val promotedHsLayer = hotseat.layerType == View.LAYER_TYPE_NONE
        if (promotedWsLayer) workspace.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        if (promotedHsLayer) hotseat.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        val restoreLayers = {
            if (promotedWsLayer && workspace.layerType == View.LAYER_TYPE_HARDWARE) {
                workspace.setLayerType(View.LAYER_TYPE_NONE, null)
            }
            if (promotedHsLayer && hotseat.layerType == View.LAYER_TYPE_HARDWARE) {
                hotseat.setLayerType(View.LAYER_TYPE_NONE, null)
            }
        }
        val animator = ValueAnimator.ofFloat(startScale, 1.0f).apply {
            duration = CANCEL_ROLLBACK_DURATION_MS
            interpolator = DecelerateInterpolator(2.0f)
            addUpdateListener { va ->
                val value = va.animatedValue as Float
                applyLauncherScale(workspace, hotseat, value)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var restored = false
                private fun cleanup(animation: Animator) {
                    if (!restored) {
                        restored = true
                        restoreLayers()
                    }
                    synchronized(cancelRollbacks) {
                        if (cancelRollbacks[launcher] === animation) {
                            cancelRollbacks.remove(launcher)
                        }
                    }
                }
                override fun onAnimationCancel(animation: Animator) = cleanup(animation)
                override fun onAnimationEnd(animation: Animator) = cleanup(animation)
            })
        }
        synchronized(cancelRollbacks) { cancelRollbacks[launcher] = animator }
        animator.start()
    }

    private fun cancelTransitionWatchdog(controller: Any) {
        val existing = synchronized(transitionWatchdogs) { transitionWatchdogs.remove(controller) }
        if (existing != null) {
            mainHandler.removeCallbacks(existing)
        }
    }

    private fun scheduleTransitionWatchdog(controller: Any, expectedCallback: Any) {
        cancelTransitionWatchdog(controller)
        val controllerRef = WeakReference(controller)
        val callbackRef = WeakReference(expectedCallback)
        lateinit var watchdog: Runnable
        watchdog = Runnable {
            val ctrl = controllerRef.get() ?: return@Runnable
            synchronized(transitionWatchdogs) {
                if (transitionWatchdogs[ctrl] === watchdog) {
                    transitionWatchdogs.remove(ctrl)
                }
            }
            val expected = callbackRef.get() ?: return@Runnable
            val current = runCatching {
                Reflect.getObjectField(ctrl, "mAnimationFinishedCallback")
            }.getOrNull()
            if (current === expected) {
                runCatching { Reflect.callMethod(ctrl, "finishAnimation") }
            }
        }
        synchronized(transitionWatchdogs) { transitionWatchdogs[controller] = watchdog }
        mainHandler.postDelayed(watchdog, LauncherBackStartGuardPolicy.TRANSITION_WATCHDOG_MS)
    }

    private fun releaseTargetLeashesAsync(backTarget: Any?, launcherTarget: Any?) {
        val backLeash = extractValidLeash(backTarget)
        val launcherLeash = extractValidLeash(launcherTarget)
        if (backLeash == null && launcherLeash == null) return
        leashReleaseExecutor.execute {
            runCatching { if (backLeash != null && backLeash.isValid) backLeash.release() }
            runCatching { if (launcherLeash != null && launcherLeash.isValid) launcherLeash.release() }
        }
    }

    private fun extractValidLeash(target: Any?): SurfaceControl? {
        if (target == null) return null
        val leash = runCatching { Reflect.getObjectField(target, "leash") as? SurfaceControl }.getOrNull()
        return if (leash != null && leash.isValid) leash else null
    }
}
