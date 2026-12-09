package com.nothing.enhancer.hooks

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.animation.Interpolator
import java.lang.ref.WeakReference

object SleepAnimationHooks : HookModule {
    private const val TAG = "NothingEnhancer:SleepAnimation"
    private const val CENTRAL_SURFACES_EX =
        "com.nothing.systemui.statusbar.phone.CentralSurfacesImplEx"

    private val applicationReason by lazy {
        try { Reflect.getStaticIntField(PowerManager::class.java, "GO_TO_SLEEP_REASON_APPLICATION") }
        catch (_: Throwable) { 0 }
    }
    @Volatile private var topRevealRequested = false
    @Volatile private var topRevealScrim: WeakReference<View>? = null
    private val wavePaint = Paint()

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != "com.android.systemui") return
        val centralClass = Reflect.findClassIfExists(CENTRAL_SURFACES_EX, scope.classLoader)
            ?: return
        val scrimClass = Reflect.findClassIfExists(
            "com.android.systemui.statusbar.LightRevealScrim", scope.classLoader
        ) ?: return
        val waveCurve = Reflect.getStaticObjectField(Reflect.findClass(
            "com.android.app.animation.Interpolators", scope.classLoader), "FAST_OUT_SLOW_IN_REVERSE") as Interpolator
        val getRevealAmount = runCatching { Reflect.method(scrimClass, "getRevealAmount") }.getOrNull()
        val getRevealGradientEndColor = runCatching { Reflect.method(scrimClass, "getRevealGradientEndColor") }.getOrNull()
        Hooks.methods(centralClass, "onStartedGoingToSleep", intercept(after = { param ->
                val requested = topRevealRequested
                topRevealRequested = false
                topRevealScrim = null
                if (requested && !param.hasThrowable()) {
                    val lifecycle = Reflect.getObjectField(param.thisObject, "mWakefulnessLifecycle")
                    if (Reflect.callMethod(lifecycle, "getLastSleepReason") == applicationReason) {
                        val scrim = Reflect.getObjectField(param.thisObject, "mLightRevealScrim") as? View
                        if (scrim != null) {
                            topRevealScrim = WeakReference(scrim)
                        }
                    }
                }
            }))
        Hooks.methods(scrimClass, "onDraw", intercept(
            accepts = { it != null && topRevealScrim?.get() === it },
            before = before@{ param ->
                val scrim = topRevealScrim?.get() ?: return@before
                if (param.thisObject !== scrim) return@before
                val canvas = param.args.firstOrNull() as? Canvas ?: return@before
                val height = scrim.height.toFloat()
                if (height <= 0f) return@before
                val rawReveal = (getRevealAmount?.invoke(scrim) ?: Reflect.callMethod(scrim, "getRevealAmount")) as Float
                val reveal = waveCurve.getInterpolation(rawReveal.coerceIn(0f, 1f))
                val color = (getRevealGradientEndColor?.invoke(scrim) ?: Reflect.callMethod(scrim, "getRevealGradientEndColor")) as Int
                val transparent = Color.argb(0, Color.red(color), Color.green(color), Color.blue(color))
                val edge = height * (reveal + reveal - 1f)
                wavePaint.shader = LinearGradient(0f, edge, 0f, edge + height,
                    transparent, color, Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, scrim.width.toFloat(), height, wavePaint)
                param.result = null
            }))
        Hooks.methods(centralClass, "onStartedWakingUp", intercept(before = { param ->
                topRevealRequested = false
                topRevealScrim = null
            }))
    }

    fun sleepAtTap(pm: PowerManager, x: Int, y: Int, classLoader: ClassLoader): Boolean {
        if (!pm.isInteractive) return false
        topRevealRequested = false
        try {
            val centralClass = Reflect.findClass(CENTRAL_SURFACES_EX, classLoader)
            val dependencyClass = Reflect.findClass("com.nothing.systemui.NTDependencyEx", classLoader)
            val central = Reflect.callStaticMethod(dependencyClass, "get", centralClass)
            Reflect.callMethod(central, "setTapPos", x, y)
        } catch (_: Throwable) {
            Hooks.log("$TAG Native tap position API unavailable")
        }
        return sleep(pm, applicationReason)
    }

    fun sleepWithTopReveal(pm: PowerManager): Boolean {
        if (!pm.isInteractive) return false
        topRevealRequested = true
        val success = sleep(pm, applicationReason)
        if (!success) topRevealRequested = false
        return success
    }

    private fun sleep(pm: PowerManager, reason: Int): Boolean {
        return try {
            Reflect.callMethod(pm, "goToSleep", SystemClock.uptimeMillis(), reason, 0)
            true
        } catch (_: Throwable) {
            Hooks.log("$TAG Could not request sleep (reason=$reason)")
            false
        }
    }
}
