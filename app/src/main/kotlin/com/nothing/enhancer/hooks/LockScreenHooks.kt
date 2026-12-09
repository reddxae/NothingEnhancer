package com.nothing.enhancer.hooks

import android.os.PowerManager
import android.view.MotionEvent
import com.nothing.enhancer.MainHook

class LockScreenHooks : HookModule {
    private val event = ThreadLocal<MotionEvent?>()

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val loader = scope.classLoader
        val keyguardListener = Reflect.findClassIfExists(
            NativeSystemUiContract.KEYGUARD_TOUCH_LISTENER, loader)
        val touch = Reflect.findClassIfExists("com.android.systemui.common.ui.view.TouchHandlingView", loader)
        if (touch != null) {
            val callback = Reflect.findClassIfExists(
                NativeSystemUiContract.TOUCH_INTERACTION_CALLBACK, loader)
            if (callback != null && keyguardListener != null) {
                val owner = callback.declaredFields.single { it.type == touch }.apply { isAccessible = true }
                val invoke = callback.declaredMethods.single {
                    it.name == "invoke" && it.returnType == Void.TYPE && it.parameterCount == 0
                }
                Hooks.hook(invoke, intercept(before = before@{ param ->
                        if (!prefs.getBoolean(SettingKeys.LOCKSCREEN_DT2S, false)) return@before
                        val view = owner.get(param.thisObject) ?: return@before
                        val listener = Reflect.getObjectField(view, "listener") ?: return@before
                        if (!keyguardListener.isInstance(listener)) return@before
                        // Bypass second Flags.doubleTapToSleep gate while keeping falsing/state checks.
                        Reflect.callMethod(listener, "onDoubleTapDetected", view)
                        param.result = null
                    }))
            }
            Hooks.methods(touch, "onTouchEvent", intercept(before = { param ->
                    param.setObjectExtra("previous", event.get())
                    event.set(param.args.firstOrNull() as? MotionEvent)
                }, after = { param ->
                    val previous = param.getObjectExtra("previous") as? MotionEvent
                    if (previous == null) event.remove() else event.set(previous)
                }))
        }
        val interactor = Reflect.findClassIfExists(
            "com.android.systemui.keyguard.domain.interactor.KeyguardTouchHandlingInteractor", loader)
        if (interactor != null) {
            val flowOf = Reflect.findClass("kotlinx.coroutines.flow.FlowKt", loader)
                .getMethod("flowOf", Any::class.java)
            Hooks.methods(interactor, "isDoubleTapFeatureEnabled", intercept(after = { param ->
                    if (!param.hasThrowable() && prefs.getBoolean(SettingKeys.LOCKSCREEN_DT2S, false))
                        param.result = true
                }))
            Hooks.methods(interactor, "isDoubleTapSettingEnabled", intercept(after = { param ->
                    if (!param.hasThrowable() && prefs.getBoolean(SettingKeys.LOCKSCREEN_DT2S, false))
                        param.result = flowOf.invoke(null, true)
                }))
            Hooks.methods(interactor, "onDoubleClick", intercept(before = before@{ param ->
                    if (!prefs.getBoolean(SettingKeys.LOCKSCREEN_DT2S, false)) return@before
                    val handling = Reflect.getObjectField(param.thisObject, "isDoubleTapHandlingEnabled") ?: return@before
                    if (Reflect.callMethod(handling, "getValue") != true) return@before
                    val listener = Reflect.getObjectField(param.thisObject, "pulsingGestureListener") ?: return@before
                    val power = Reflect.getObjectField(param.thisObject, "powerManager") as? PowerManager ?: return@before
                    if (maySleep(listener, power) && sleep(power, loader)) param.result = null
                }))
        }
    }

    private fun maySleep(listener: Any, power: PowerManager): Boolean {
        if (!power.isInteractive) return false
        return try {
            val status = Reflect.getObjectField(listener, "statusBarStateController") ?: return false
            if (Reflect.callMethod(status, "getState") != 1 ||
                Reflect.callMethod(status, "isDozing") != false) return false
            val falsing = Reflect.getObjectField(listener, "falsingManager") ?: return false
            Reflect.callMethod(falsing, "isFalseDoubleTap") == false
        } catch (_: Throwable) { false }
    }

    private fun sleep(power: PowerManager, loader: ClassLoader): Boolean {
        val tap = event.get()
        return if (tap != null) SleepAnimationHooks.sleepAtTap(power, tap.rawX.toInt(), tap.rawY.toInt(), loader)
            else SleepAnimationHooks.sleepWithTopReveal(power)
    }
}
