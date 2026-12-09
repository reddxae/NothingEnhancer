package com.nothing.enhancer.hooks

import android.content.Context
import android.content.res.Configuration
import android.os.PowerManager
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.nothing.enhancer.MainHook

class StatusBarGestureHooks : HookModule {
    companion object { const val PREF_DT2S_KEY = SettingKeys.STATUS_BAR_DT2S }
    private val gesture = DoubleTapSleepGesture()

    private var cachedPowerManager: PowerManager? = null
    private var cachedConfigDpi: Int = -1
    private var cachedTouchSlop: Float = 0f
    private var cachedDoubleTapSlop: Float = 0f
    private var cachedDoubleTapTimeout: Long = 0L
    private var cachedBarHeightOrientation: Int = -1
    private var cachedBarHeightDpi: Int = -1
    private var cachedBarHeightPx: Int = 0

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        prefs.addListener {
            if (!prefs.getBoolean(PREF_DT2S_KEY, false)) gesture.reset()
        }
        fun hook(name: String, method: String, checkBounds: Boolean) {
            val type = Reflect.findClassIfExists(name, scope.classLoader) ?: return
            Hooks.methodsIfPresent(type, method, intercept(
                accepts = { prefs.getBoolean(PREF_DT2S_KEY, false) },
                before = before@{ param ->
                    val view = param.thisObject as? View ?: return@before
                    val event = param.args.firstOrNull() as? MotionEvent ?: return@before
                    val masked = event.actionMasked
                    // Fast exit on 120-240Hz MOVE events when no status-bar tap is being tracked.
                    if (masked == MotionEvent.ACTION_MOVE && !gesture.isActive()) return@before
                    val power = powerManager(view.context) ?: return@before
                    ensureViewConfig(view.context)
                    val action = when (masked) {
                        MotionEvent.ACTION_DOWN -> DoubleTapSleepGesture.Action.DOWN
                        MotionEvent.ACTION_MOVE -> DoubleTapSleepGesture.Action.MOVE
                        MotionEvent.ACTION_UP -> DoubleTapSleepGesture.Action.UP
                        MotionEvent.ACTION_CANCEL -> DoubleTapSleepGesture.Action.CANCEL
                        else -> DoubleTapSleepGesture.Action.OTHER
                    }
                    val x = event.rawX
                    val y = event.rawY
                    val inBounds = (!checkBounds || (y >= 0f && y <= statusBarHeight(view)) ||
                        QsHeaderClickGuard.inHeader(x, y)) &&
                        !QsHeaderClickGuard.contains(x, y)
                    val eligible = inBounds && power.isInteractive
                    val result = gesture.onEvent(
                        DoubleTapSleepGesture.Event(action, event.downTime, event.eventTime, x, y, event.pointerCount),
                        eligible,
                        cachedTouchSlop,
                        cachedDoubleTapSlop,
                        cachedDoubleTapTimeout,
                    )
                    when (result) {
                        DoubleTapSleepGesture.Result.PASS -> Unit
                        DoubleTapSleepGesture.Result.CONSUME -> param.result = true
                        DoubleTapSleepGesture.Result.SLEEP -> {
                            if (SleepAnimationHooks.sleepWithTopReveal(power)) {
                                param.result = true
                            } else gesture.reset()
                        }
                    }
                },
            ))
        }
        hook("com.android.systemui.shade.NotificationShadeWindowView", "dispatchTouchEvent", true)
        hook("com.android.systemui.statusbar.phone.NotificationShadeWindowView", "dispatchTouchEvent", true)
        hook("com.android.systemui.statusbar.phone.PhoneStatusBarView", "onInterceptTouchEvent", false)
        hook("com.android.systemui.statusbar.phone.PhoneStatusBarView", "onTouchEvent", false)
    }

    private fun powerManager(context: Context): PowerManager? =
        cachedPowerManager ?: context.applicationContext?.getSystemService(PowerManager::class.java)
            ?.also { cachedPowerManager = it }
            ?: context.getSystemService(PowerManager::class.java)?.also { cachedPowerManager = it }

    private fun ensureViewConfig(context: Context) {
        val dpi = context.resources.displayMetrics.densityDpi
        if (dpi == cachedConfigDpi) return
        val config = ViewConfiguration.get(context)
        cachedTouchSlop = config.scaledTouchSlop.toFloat()
        cachedDoubleTapSlop = config.scaledDoubleTapSlop.toFloat()
        cachedDoubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
        cachedConfigDpi = dpi
    }

    private fun statusBarHeight(view: View): Int {
        val resources = view.resources
        val orientation = resources.configuration.orientation
        val dpi = resources.displayMetrics.densityDpi
        if (orientation == cachedBarHeightOrientation && dpi == cachedBarHeightDpi) {
            return cachedBarHeightPx
        }
        val landscape = orientation == Configuration.ORIENTATION_LANDSCAPE
        val name = if (landscape) "status_bar_height_landscape" else "status_bar_height"
        val id = resources.getIdentifier(name, "dimen", "android")
        val height = if (id != 0) resources.getDimensionPixelSize(id) else (32 * resources.displayMetrics.density).toInt()
        cachedBarHeightOrientation = orientation
        cachedBarHeightDpi = dpi
        cachedBarHeightPx = height
        return height
    }
}
