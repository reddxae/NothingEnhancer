package com.nothing.enhancer.hooks

import android.content.Context
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.OverScroller
import com.nothing.enhancer.MainHook
import java.lang.reflect.Field
import java.util.WeakHashMap

class LauncherHapticHooks : HookModule {
    companion object {
        private const val RECENTS_VIEW = "com.android.quickstep.views.RecentsView"
        private const val TASK_VIEW_TOUCH_CONTROLLER =
            "com.android.launcher3.uioverrides.touchcontrollers.TaskViewTouchControllerDeprecated"
        private const val ANIMATOR_PLAYBACK_CONTROLLER =
            "com.android.launcher3.anim.AnimatorPlaybackController"
        private const val ALL_APPS_TRANSITION_CONTROLLER = "com.android.launcher3.allapps.AllAppsTransitionController"
        private const val LAUNCHER_STATE = "com.android.launcher3.LauncherState"
        private const val STATE_ANIMATION_CONFIG = "com.android.launcher3.states.StateAnimationConfig"
        private const val PENDING_ANIMATION = "com.android.launcher3.anim.PendingAnimation"
        private const val NT_LAUNCHER = "com.nothing.launcher.NTLauncher"
        private const val NT_HIDDEN_APPS_PAGED_VIEW = "com.nothing.launcher.NTHiddenAppsPagedView"
        private const val BASE_HIDDEN_PAGE = "com.nothing.launcher.BaseHiddenPage"
    }

    private data class PendingDismiss(val animation: Any, val recentsView: View)

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_LAUNCHER) return
        installRecentsScrollHaptics(scope, prefs)
        installTaskDismissHaptics(scope, prefs)
        installAllAppsOpenHaptics(scope, prefs)
        installHiddenPageSpuriousHapticGuard(scope, prefs)
    }

    private fun findFieldOrNull(cls: Class<*>, name: String): Field? {
        var cur: Class<*>? = cls
        while (cur != null) {
            runCatching { return cur.getDeclaredField(name).apply { isAccessible = true } }
            cur = cur.superclass
        }
        return null
    }

    private fun installRecentsScrollHaptics(scope: HookScope, prefs: Prefs) {
        val recentsViewClass = Reflect.findClassIfExists(RECENTS_VIEW, scope.classLoader) ?: return
        val onScrollChanged = runCatching {
            Reflect.method(
                recentsViewClass,
                "onScrollChanged",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            )
        }.getOrNull() ?: return

        val fOverviewEnabled = findFieldOrNull(recentsViewClass, "mOverviewStateEnabled")
        val fScroller = findFieldOrNull(recentsViewClass, "mScroller")
        val mGetPageCount = runCatching { Reflect.method(recentsViewClass, "getPageCount") }.getOrNull()
        val mGetCenterPage = runCatching { Reflect.method(recentsViewClass, "getPageNearestToCenterOfScreen") }.getOrNull()
        val mIsHandlingTouch = runCatching { Reflect.method(recentsViewClass, "isHandlingTouch") }.getOrNull()

        val trackers = WeakHashMap<Any, RecentsScrollHapticTracker>()

        Hooks.hook(onScrollChanged, intercept(
            accepts = { prefs.getBoolean(SettingKeys.LAUNCHER_RECENTS_HAPTIC, false) },
            after = after@{ call ->
                if (call.hasThrowable()) return@after
                val recentsView = call.thisObject as? View ?: return@after
                val l = call.args.getOrNull(0) as? Int ?: return@after
                val t = call.args.getOrNull(1) as? Int ?: return@after
                val oldl = call.args.getOrNull(2) as? Int ?: return@after
                val oldt = call.args.getOrNull(3) as? Int ?: return@after
                if (l == oldl && t == oldt) return@after

                val overviewEnabled = runCatching {
                    fOverviewEnabled?.getBoolean(recentsView)
                        ?: Reflect.getBooleanField(recentsView, "mOverviewStateEnabled")
                }.getOrDefault(false)
                val pageCount = runCatching {
                    (mGetPageCount?.invoke(recentsView) ?: Reflect.callMethod(recentsView, "getPageCount")) as? Int ?: 0
                }.getOrDefault(0)
                val centeredPage = runCatching {
                    (mGetCenterPage?.invoke(recentsView)
                        ?: Reflect.callMethod(recentsView, "getPageNearestToCenterOfScreen")) as? Int ?: -1
                }.getOrDefault(-1)
                val handlingTouch = runCatching {
                    (mIsHandlingTouch?.invoke(recentsView) ?: Reflect.callMethod(recentsView, "isHandlingTouch")) == true
                }.getOrDefault(false)
                val scrollerActive = runCatching {
                    val scroller = (fScroller?.get(recentsView)
                        ?: Reflect.getObjectField(recentsView, "mScroller")) as? OverScroller
                    scroller != null && !scroller.isFinished
                }.getOrDefault(false)

                val shouldTick = synchronized(trackers) {
                    trackers.getOrPut(recentsView) { RecentsScrollHapticTracker() }.onScroll(
                        overviewEnabled = overviewEnabled,
                        pageCount = pageCount,
                        centeredPage = centeredPage,
                        activeInteraction = handlingTouch || scrollerActive,
                        nowMs = SystemClock.uptimeMillis(),
                    )
                }
                if (shouldTick) {
                    // PagedView disables view-level haptics in <init>.
                    recentsView.performHapticFeedback(
                        HapticFeedbackConstants.SEGMENT_FREQUENT_TICK,
                        HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                    )
                }
            },
        ))

        runCatching { Reflect.method(recentsViewClass, "reset") }.getOrNull()?.let { resetMethod ->
            Hooks.hook(resetMethod, intercept(after = after@{ call ->
                val instance = call.thisObject ?: return@after
                synchronized(trackers) { trackers[instance]?.reset() }
            }))
        }

        runCatching {
            Reflect.method(recentsViewClass, "setOverviewStateEnabled", Boolean::class.javaPrimitiveType!!)
        }.getOrNull()?.let { setOverviewMethod ->
            Hooks.hook(setOverviewMethod, intercept(after = after@{ call ->
                val instance = call.thisObject ?: return@after
                if (call.args.firstOrNull() == false) {
                    synchronized(trackers) { trackers[instance]?.reset() }
                }
            }))
        }
    }

    private fun installTaskDismissHaptics(scope: HookScope, prefs: Prefs) {
        val controllerClass = Reflect.findClassIfExists(TASK_VIEW_TOUCH_CONTROLLER, scope.classLoader) ?: return
        val animControllerClass = Reflect.findClassIfExists(ANIMATOR_PLAYBACK_CONTROLLER, scope.classLoader) ?: return
        val onDragEnd = runCatching {
            Reflect.method(controllerClass, "onDragEnd", Float::class.javaPrimitiveType!!)
        }.getOrNull() ?: return
        val startWithVelocity = runCatching {
            Reflect.method(
                animControllerClass,
                "startWithVelocity",
                Context::class.java,
                Boolean::class.javaPrimitiveType!!,
                Float::class.javaPrimitiveType!!,
                Float::class.javaPrimitiveType!!,
                Long::class.javaPrimitiveType!!,
            )
        }.getOrNull() ?: return

        val pending = ThreadLocal<PendingDismiss?>()
        val tracker = TaskDismissHapticTracker()

        Hooks.hook(onDragEnd, intercept(
            before = before@{ call ->
                pending.set(null)
                if (!prefs.getBoolean(SettingKeys.LAUNCHER_RECENTS_HAPTIC, false)) return@before
                val controller = call.thisObject ?: return@before
                val goingUp = runCatching {
                    Reflect.getBooleanField(controller, "mCurrentAnimationIsGoingUp")
                }.getOrDefault(false)
                if (!goingUp) return@before
                val animation = runCatching { Reflect.getObjectField(controller, "mCurrentAnimation") }.getOrNull()
                    ?: return@before
                val recentsView = runCatching { Reflect.getObjectField(controller, "mRecentsView") as? View }.getOrNull()
                    ?: return@before
                pending.set(PendingDismiss(animation, recentsView))
            },
            after = { pending.set(null) },
        ))

        Hooks.hook(startWithVelocity, intercept(before = before@{ call ->
            val current = pending.get() ?: return@before
            if (call.thisObject !== current.animation) return@before
            pending.set(null)
            val goingToEnd = call.args.getOrNull(1) as? Boolean ?: return@before
            val shouldClick = synchronized(tracker) {
                tracker.shouldVibrate(goingUp = true, goingToEnd = goingToEnd, nowMs = SystemClock.uptimeMillis())
            }
            if (shouldClick) {
                current.recentsView.performHapticFeedback(
                    HapticFeedbackConstants.GESTURE_START,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING,
                )
            }
        }))
    }

    private fun installAllAppsOpenHaptics(scope: HookScope, prefs: Prefs) {
        val controllerClass = Reflect.findClassIfExists(ALL_APPS_TRANSITION_CONTROLLER, scope.classLoader) ?: return
        val launcherStateClass = Reflect.findClassIfExists(LAUNCHER_STATE, scope.classLoader) ?: return
        val configClass = Reflect.findClassIfExists(STATE_ANIMATION_CONFIG, scope.classLoader) ?: return
        val pendingAnimClass = Reflect.findClassIfExists(PENDING_ANIMATION, scope.classLoader) ?: return

        val normalState = runCatching { Reflect.getStaticObjectField(launcherStateClass, "NORMAL") }.getOrNull() ?: return
        val allAppsState = runCatching { Reflect.getStaticObjectField(launcherStateClass, "ALL_APPS") }.getOrNull() ?: return
        val setStateWithAnimation = runCatching {
            Reflect.method(controllerClass, "setStateWithAnimation", launcherStateClass, configClass, pendingAnimClass)
        }.getOrNull() ?: return

        val dockSearchDepth = ThreadLocal<Int>()
        val ntLauncherClass = Reflect.findClassIfExists(NT_LAUNCHER, scope.classLoader)
        val startUniversalSearch = ntLauncherClass?.let {
            runCatching { Reflect.method(it, "startUniversalSearch", View::class.java) }.getOrNull()
        }
        if (startUniversalSearch != null) {
            Hooks.hook(startUniversalSearch, intercept(
                before = {
                    dockSearchDepth.set((dockSearchDepth.get() ?: 0) + 1)
                },
                after = {
                    val next = (dockSearchDepth.get() ?: 0) - 1
                    if (next <= 0) dockSearchDepth.remove() else dockSearchDepth.set(next)
                },
            ))
        }

        val tracker = AllAppsOpenHapticTracker()
        val setState = runCatching {
            Reflect.method(controllerClass, "setState", launcherStateClass)
        }.getOrNull()
        if (setState != null) {
            Hooks.hook(setState, intercept(after = after@{ call ->
                if (call.hasThrowable()) return@after
                val toState = call.args.firstOrNull() ?: return@after
                if (allAppsState != toState) {
                    synchronized(tracker) { tracker.onLeftAllApps() }
                }
            }))
        }

        Hooks.hook(setStateWithAnimation, intercept(after = after@{ call ->
            if (call.hasThrowable()) return@after
            val toState = call.args.firstOrNull() ?: return@after
            val toAllApps = allAppsState == toState
            if (!toAllApps) {
                synchronized(tracker) { tracker.onLeftAllApps() }
                return@after
            }
            val appDrawerEnabled = prefs.getBoolean(SettingKeys.LAUNCHER_ALL_APPS_HAPTIC, false)
            val dockSearchEnabled = prefs.getBoolean(SettingKeys.LAUNCHER_DOCK_SEARCH_HAPTIC, false)
            if (!appDrawerEnabled && !dockSearchEnabled) return@after
            val controller = call.thisObject ?: return@after

            val source = if ((dockSearchDepth.get() ?: 0) > 0) {
                AllAppsOpenSource.DOCK_UNIVERSAL_SEARCH
            } else {
                AllAppsOpenSource.APP_DRAWER
            }
            val launcher = runCatching { Reflect.getObjectField(controller, "mLauncher") }.getOrNull() ?: return@after
            val fromNormal = runCatching { Reflect.callMethod(launcher, "isInState", normalState) == true }.getOrDefault(false)
            val shouldTick = synchronized(tracker) {
                tracker.shouldVibrate(
                    fromNormal = fromNormal,
                    toAllApps = true,
                    source = source,
                    appDrawerEnabled = appDrawerEnabled,
                    dockSearchEnabled = dockSearchEnabled,
                    nowMs = SystemClock.uptimeMillis(),
                )
            }
            if (!shouldTick) return@after

            val feedbackView = runCatching { Reflect.callMethod(launcher, "getDragLayer") as? View }.getOrNull()
                ?: runCatching { Reflect.callMethod(launcher, "getAppsView") as? View }.getOrNull()
                ?: return@after
            feedbackView.performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
        }))
    }

    // Suppress stock VIRTUAL_KEY buzz fired from NTHiddenAppsPagedView.onScrollChanged during relayout.
    private fun installHiddenPageSpuriousHapticGuard(scope: HookScope, prefs: Prefs) {
        val pagedViewClass = Reflect.findClassIfExists(NT_HIDDEN_APPS_PAGED_VIEW, scope.classLoader) ?: return
        val hiddenPageClass = Reflect.findClassIfExists(BASE_HIDDEN_PAGE, scope.classLoader) ?: return
        val onScrollChanged = runCatching {
            Reflect.method(
                pagedViewClass,
                "onScrollChanged",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            )
        }.getOrNull() ?: return
        val hiddenPageHaptic = runCatching {
            Reflect.method(hiddenPageClass, "performHapticFeedback")
        }.getOrNull() ?: return

        val fScroller = findFieldOrNull(pagedViewClass, "mScroller")
        val mIsHandlingTouch = runCatching { Reflect.method(pagedViewClass, "isHandlingTouch") }.getOrNull()
        val mGetDestinationPage = runCatching { Reflect.method(pagedViewClass, "getDestinationPage") }.getOrNull()

        val allowStack = ThreadLocal<ArrayDeque<Boolean>>()

        Hooks.hook(onScrollChanged, intercept(
            accepts = {
                prefs.getBoolean(SettingKeys.LAUNCHER_ALL_APPS_HAPTIC, false) ||
                    prefs.getBoolean(SettingKeys.LAUNCHER_DOCK_SEARCH_HAPTIC, false)
            },
            before = before@{ call ->
                val pagedView = call.thisObject ?: return@before
                val handlingTouch = runCatching {
                    (mIsHandlingTouch?.invoke(pagedView) ?: Reflect.callMethod(pagedView, "isHandlingTouch")) == true
                }.getOrDefault(false)
                val scrollerActive = runCatching {
                    val scroller = (fScroller?.get(pagedView)
                        ?: Reflect.getObjectField(pagedView, "mScroller")) as? OverScroller
                    scroller != null && !scroller.isFinished
                }.getOrDefault(false)
                val destinationPage = runCatching {
                    (mGetDestinationPage?.invoke(pagedView)
                        ?: Reflect.callMethod(pagedView, "getDestinationPage")) as? Int ?: -1
                }.getOrDefault(-1)
                val allowed = HiddenPageHapticPolicy.shouldAllowHaptic(
                    isHandlingTouch = handlingTouch,
                    scrollerActive = scrollerActive,
                    destinationPage = destinationPage,
                )
                val stack = allowStack.get() ?: ArrayDeque<Boolean>().also { allowStack.set(it) }
                stack.addLast(allowed)
            },
            after = {
                val stack = allowStack.get()
                if (stack != null && stack.isNotEmpty()) {
                    stack.removeLast()
                    if (stack.isEmpty()) allowStack.remove()
                }
            },
        ))

        Hooks.hook(hiddenPageHaptic, intercept(
            accepts = { allowStack.get()?.lastOrNull() == false },
            before = { call -> call.result = null },
        ))
    }
}
