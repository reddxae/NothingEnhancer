package com.nothing.enhancer.hooks

import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import com.nothing.enhancer.MainHook
import java.lang.ref.WeakReference
import java.lang.reflect.Method

// Holds wake-to-lockscreen and LightReveal animators until setIsDozing(false).
class LockScreenWakeSyncHooks : HookModule {
    companion object {
        private const val STATUS_BAR_STATE_CONTROLLER =
            "com.android.systemui.statusbar.StatusBarStateControllerImpl"
        private const val KEYGUARD_START_TRANSITION =
            "com.android.systemui.keyguard.data.repository.KeyguardTransitionRepositoryImpl\$startTransition\$2"
        private const val LIGHT_REVEAL_REPO =
            "com.android.systemui.keyguard.data.repository.LightRevealScrimRepositoryImpl"
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var isDozing = false
    private var pendingWakeAnimator: WeakReference<ValueAnimator>? = null
    private var pendingRevealRepo: WeakReference<Any>? = null
    private var pendingRevealMethod: Method? = null
    private var pendingRevealDurationMs: Long = 500L

    private val safetyReleaseRunnable = Runnable { releaseHeldAnimations() }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val stateClass = Reflect.findClassIfExists(STATUS_BAR_STATE_CONTROLLER, scope.classLoader) ?: return
        val transitionClass = Reflect.findClassIfExists(KEYGUARD_START_TRANSITION, scope.classLoader) ?: return
        val revealClass = Reflect.findClassIfExists(LIGHT_REVEAL_REPO, scope.classLoader) ?: return

        val setIsDozing = Reflect.method(stateClass, "setIsDozing", Boolean::class.javaPrimitiveType!!)
        val invokeSuspend = Reflect.method(transitionClass, "invokeSuspend", Any::class.java)
        val startReveal = Reflect.method(
            revealClass,
            "startRevealAmountAnimator",
            Boolean::class.javaPrimitiveType!!,
            Long::class.javaPrimitiveType!!,
        )
        pendingRevealMethod = startReveal

        Hooks.hook(setIsDozing, intercept(after = after@{ call ->
            if (call.hasThrowable()) return@after
            val newDozing = call.args.firstOrNull() as? Boolean ?: return@after
            isDozing = newDozing
            if (newDozing) {
                runOnMain { clearAllHeld() }
            } else {
                runOnMain { releaseHeldAnimations() }
            }
        }))

        Hooks.hook(invokeSuspend, intercept(after = after@{ call ->
            if (call.hasThrowable()) return@after
            val lambda = call.thisObject ?: return@after
            val info = runCatching { Reflect.getObjectField(lambda, "\$info") }.getOrNull() ?: return@after
            val fromName = runCatching { (Reflect.callMethod(info, "getFrom") as? Enum<*>)?.name }.getOrNull()
            val toName = runCatching { (Reflect.callMethod(info, "getTo") as? Enum<*>)?.name }.getOrNull()

            when (LockScreenWakeSyncPolicy.decideKeyguardTransition(fromName, toName, isDozing)) {
                KeyguardTransitionWakeAction.NONE -> Unit
                KeyguardTransitionWakeAction.CLEAR_HELD -> {
                    runOnMain {
                        pendingWakeAnimator = null
                        if (LockScreenWakeSyncPolicy.isSleepState(toName)) {
                            pendingRevealRepo = null
                        }
                        if (pendingWakeAnimator == null && pendingRevealRepo == null) {
                            mainHandler.removeCallbacks(safetyReleaseRunnable)
                        }
                    }
                }
                KeyguardTransitionWakeAction.HOLD -> {
                    if (!isEnabled(prefs)) return@after
                    val animator = runCatching { Reflect.callMethod(info, "getAnimator") as? ValueAnimator }
                        .getOrNull() ?: return@after
                    val repo = runCatching { Reflect.getObjectField(lambda, "this\$0") }.getOrNull() ?: return@after
                    val lastAnimator = runCatching { Reflect.getObjectField(repo, "lastAnimator") as? ValueAnimator }
                        .getOrNull()
                    if (animator !== lastAnimator || !animator.isRunning || animator.isPaused) return@after
                    runOnMain {
                        if (!isDozing) return@runOnMain
                        if (animator.isRunning && !animator.isPaused) {
                            runCatching { animator.pause() }
                            pendingWakeAnimator = WeakReference(animator)
                            armSafetyRelease()
                        }
                    }
                }
            }
        }))

        Hooks.hook(startReveal, intercept(before = before@{ call ->
            val reveal = call.args.getOrNull(0) as? Boolean ?: return@before
            val durationMs = call.args.getOrNull(1) as? Long ?: 500L
            when (LockScreenWakeSyncPolicy.decideLightReveal(reveal, isDozing)) {
                LightRevealWakeAction.NONE -> Unit
                LightRevealWakeAction.CLEAR_HELD -> {
                    runOnMain {
                        pendingRevealRepo = null
                        if (pendingWakeAnimator == null) {
                            mainHandler.removeCallbacks(safetyReleaseRunnable)
                        }
                    }
                }
                LightRevealWakeAction.HOLD -> {
                    if (!isEnabled(prefs)) return@before
                    val repo = call.thisObject ?: return@before
                    pendingRevealRepo = WeakReference(repo)
                    pendingRevealDurationMs = durationMs
                    call.result = null
                    runOnMain { armSafetyRelease() }
                }
            }
        }))
    }

    private fun isEnabled(prefs: Prefs): Boolean =
        prefs.getBoolean(SettingKeys.LOCKSCREEN_FIX_WAKE_SYNC, false)

    private fun armSafetyRelease() {
        mainHandler.removeCallbacks(safetyReleaseRunnable)
        mainHandler.postDelayed(safetyReleaseRunnable, LockScreenWakeSyncPolicy.SAFETY_RELEASE_MS)
    }

    private fun clearAllHeld() {
        mainHandler.removeCallbacks(safetyReleaseRunnable)
        pendingWakeAnimator = null
        pendingRevealRepo = null
    }

    private fun releaseHeldAnimations() {
        mainHandler.removeCallbacks(safetyReleaseRunnable)

        val animator = pendingWakeAnimator?.get()
        pendingWakeAnimator = null
        if (animator != null && animator.isRunning && animator.isPaused) {
            runCatching { animator.resume() }
        }

        val revealRepo = pendingRevealRepo?.get()
        val revealMethod = pendingRevealMethod
        val durationMs = pendingRevealDurationMs
        pendingRevealRepo = null
        if (revealRepo != null && revealMethod != null) {
            runCatching {
                Hooks.original(revealMethod, revealRepo, arrayOf(true, durationMs))
            }
        }
    }

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }
}
