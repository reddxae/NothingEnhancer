package com.nothing.enhancer.hooks

import android.content.Context
import android.os.Handler
import android.os.PowerManager
import android.view.MotionEvent
import java.lang.reflect.Field
import java.lang.reflect.Method

class ThreeFingerScreenshotHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.SCREENSHOT_THREE_FINGER_FIX

        private const val NT_THREE_FINGER_GESTURE =
            "com.nothing.server.gesture.threefinger.NtThreeFingerGesture"
        private const val SWIPE_DOWN_GESTURE =
            "com.nothing.server.gesture.threefinger.SwipeDownGesture"
        private const val TOUCH_HOLD_GESTURE =
            "com.nothing.server.gesture.threefinger.TouchHoldGesture"
        private const val THREE_FINGER_IMPL =
            "com.nothing.server.gesture.threefinger.ThreeFingerGestureImpl"
        private const val NT_SERVICE_INJECTOR = "com.nothing.server.NtServiceInjector"
        private const val WINDOW_MANAGER_SERVICE = "com.android.server.wm.WindowManagerService"
        private const val TAKE_SCREENSHOT_FULLSCREEN = 1
        private const val SCREENSHOT_SOURCE_THREE_FINGER = 6
    }

    private val detector = ThreeFingerSwipeDetector()
    private var pointerIds = IntArray(4)
    private var xs = FloatArray(4)
    private var ys = FloatArray(4)

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != "android") return

        val gestureClass = Reflect.findClassIfExists(NT_THREE_FINGER_GESTURE, scope.classLoader) ?: return
        val swipeDownClass = Reflect.findClassIfExists(SWIPE_DOWN_GESTURE, scope.classLoader) ?: return
        val touchHoldClass = Reflect.findClassIfExists(TOUCH_HOLD_GESTURE, scope.classLoader) ?: return
        val implClass = Reflect.findClassIfExists(THREE_FINGER_IMPL, scope.classLoader) ?: return
        val injectorClass = Reflect.findClassIfExists(NT_SERVICE_INJECTOR, scope.classLoader) ?: return
        val wmsClass = Reflect.findClassIfExists(WINDOW_MANAGER_SERVICE, scope.classLoader) ?: return

        val onPointerEvent = runCatching {
            Reflect.method(gestureClass, "onPointerEvent", MotionEvent::class.java)
        }.getOrNull() ?: return

        val swipeTrigger = swipeDownClass.declaredMethods.singleOrNull {
            it.parameterCount == 1 &&
                it.parameterTypes[0] == MotionEvent::class.java &&
                it.returnType == Boolean::class.javaPrimitiveType
        }?.apply { isAccessible = true } ?: return

        val injectorField = findFieldByType(gestureClass, injectorClass) ?: return
        val touchHoldField = findFieldByType(gestureClass, touchHoldClass) ?: return
        val activeField = findFieldByType(implClass, Boolean::class.javaPrimitiveType!!) ?: return
        val handlerField = findFieldByType(implClass, Handler::class.java) ?: return
        val longPressRunnableField = findFieldByType(touchHoldClass, Runnable::class.java) ?: return
        val getContextMethod = findZeroArgMethodByReturn(injectorClass, Context::class.java) ?: return
        val getWmsMethod = findZeroArgMethodByReturn(injectorClass, wmsClass) ?: return

        Hooks.hook(swipeTrigger, intercept(before = before@{ call ->
            if (prefs.getBoolean(PREF_KEY, false)) {
                call.result = false
            }
        }))

        Hooks.hook(onPointerEvent, intercept(
            before = before@{ call ->
                if (!prefs.getBoolean(PREF_KEY, false)) return@before
                val gesture = call.thisObject ?: return@before
                val touchHold = runCatching { touchHoldField.get(gesture) }.getOrNull() ?: return@before
                if (isPartialScreenshotActive(touchHold, activeField, handlerField, longPressRunnableField)) {
                    detector.suppressCurrentGesture()
                }
            },
            after = after@{ call ->
                if (call.hasThrowable()) return@after
                if (!prefs.getBoolean(PREF_KEY, false)) {
                    detector.reset()
                    return@after
                }
                val gesture = call.thisObject ?: return@after
                val event = call.args.firstOrNull() as? MotionEvent ?: return@after
                val injector = runCatching { injectorField.get(gesture) }.getOrNull() ?: return@after
                val context = runCatching { getContextMethod.invoke(injector) as? Context }.getOrNull()
                    ?: return@after
                val dm = context.resources.displayMetrics
                val count = event.pointerCount
                if (count > pointerIds.size) {
                    pointerIds = IntArray(count)
                    xs = FloatArray(count)
                    ys = FloatArray(count)
                }
                for (i in 0 until count) {
                    pointerIds[i] = event.getPointerId(i)
                    xs[i] = event.getX(i)
                    ys[i] = event.getY(i)
                }

                val fired = detector.onEvent(
                    actionMasked = event.actionMasked,
                    actionIndex = event.actionIndex,
                    eventTime = event.eventTime,
                    pointerCount = count,
                    pointerIds = pointerIds,
                    xs = xs,
                    ys = ys,
                    screenWidth = dm.widthPixels,
                    screenHeight = dm.heightPixels,
                    density = dm.density,
                )
                if (!fired) return@after

                val powerManager = context.getSystemService(PowerManager::class.java)
                if (powerManager != null && !powerManager.isInteractive) return@after

                runCatching { touchHoldField.get(gesture) }.getOrNull()?.let { touchHold ->
                    cancelTouchHold(touchHold, activeField, handlerField, longPressRunnableField)
                }

                val wms = runCatching { getWmsMethod.invoke(injector) }.getOrNull() ?: return@after
                val displayContent = runCatching {
                    Reflect.callMethod(wms, "getDefaultDisplayContentLocked")
                }.getOrNull() ?: return@after
                val displayPolicy = runCatching {
                    Reflect.callMethod(displayContent, "getDisplayPolicy")
                }.getOrNull() ?: return@after
                runCatching {
                    Reflect.callMethod(
                        displayPolicy,
                        "takeScreenshot",
                        TAKE_SCREENSHOT_FULLSCREEN,
                        SCREENSHOT_SOURCE_THREE_FINGER,
                    )
                }
            },
        ))
    }

    private fun isPartialScreenshotActive(
        touchHold: Any,
        activeField: Field,
        handlerField: Field,
        runnableField: Field,
    ): Boolean {
        val active = runCatching { activeField.getBoolean(touchHold) }.getOrDefault(false)
        if (!active) return false
        val handler = runCatching { handlerField.get(touchHold) as? Handler }.getOrNull() ?: return false
        val runnable = runCatching { runnableField.get(touchHold) as? Runnable }.getOrNull() ?: return false
        return !handler.hasCallbacks(runnable)
    }

    private fun cancelTouchHold(
        touchHold: Any,
        activeField: Field,
        handlerField: Field,
        runnableField: Field,
    ) {
        runCatching { activeField.setBoolean(touchHold, false) }
        val handler = runCatching { handlerField.get(touchHold) as? Handler }.getOrNull() ?: return
        val runnable = runCatching { runnableField.get(touchHold) as? Runnable }.getOrNull() ?: return
        runCatching { handler.removeCallbacks(runnable) }
    }

    private fun findFieldByType(owner: Class<*>, fieldType: Class<*>): Field? =
        owner.declaredFields.singleOrNull { it.type == fieldType }?.apply { isAccessible = true }

    private fun findZeroArgMethodByReturn(owner: Class<*>, returnType: Class<*>): Method? =
        owner.declaredMethods.singleOrNull { it.parameterCount == 0 && it.returnType == returnType }
            ?.apply { isAccessible = true }
}
