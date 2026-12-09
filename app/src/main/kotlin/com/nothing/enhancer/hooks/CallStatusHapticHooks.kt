package com.nothing.enhancer.hooks

import android.annotation.SuppressLint
import android.content.Context
import android.os.Binder
import android.os.VibrationEffect
import android.os.VibrationAttributes
import android.os.Vibrator
import com.nothing.enhancer.MainHook
import java.util.WeakHashMap

class CallStatusHapticHooks : HookModule {
    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_TELECOM) return
        val call = Reflect.findClass("com.android.server.telecom.Call", scope.classLoader)
        val method = Reflect.method(call, "setState", Int::class.javaPrimitiveType!!, String::class.java)
        require(method.returnType == Boolean::class.javaPrimitiveType)
        require(call.getDeclaredField("mState").type == Int::class.javaPrimitiveType)
        require(Context::class.java.isAssignableFrom(call.getDeclaredField("mContext").type))
        require(Reflect.method(call, "isConference").returnType == Boolean::class.javaPrimitiveType)
        Reflect.method(Vibrator::class.java, "vibrate", Int::class.javaPrimitiveType!!, String::class.java,
            VibrationEffect::class.java, String::class.java, VibrationAttributes::class.java)
        val sessions = WeakHashMap<Any, CallHapticSession>()
        var initialized = false
        Hooks.hook(method, intercept(before = { param ->
            val instance = requireNotNull(param.thisObject)
            if (Reflect.callMethod(instance, "isConference") == true) return@intercept
            if (!initialized) {
                prefs.init(Reflect.getObjectField(instance, "mContext") as Context)
                initialized = true
            }
            val session = synchronized(sessions) {
                sessions.getOrPut(instance) { CallHapticSession(Reflect.getIntField(instance, "mState")) }
            }
            param.setObjectExtra("session", session)
        }, after = { param ->
            if (param.hasThrowable() || param.result != true) return@intercept
            val session = param.getObjectExtra("session") as? CallHapticSession ?: return@intercept
            val pulses = synchronized(sessions) { session.update(Reflect.getIntField(param.thisObject, "mState")) }
            if (pulses == 0 || !prefs.getBoolean(SettingKeys.CALL_STATUS_HAPTIC, false)) return@intercept
            val context = Reflect.getObjectField(param.thisObject, "mContext") as Context
            val strength = CallVibrationStrength.normalize(prefs.getString(SettingKeys.CALL_VIBRATION_STRENGTH, "system"))
            val identity = Binder.clearCallingIdentity()
            try { vibrate(context, pulses, strength) } finally { Binder.restoreCallingIdentity(identity) }
        }))
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun vibrate(context: Context, pulses: Int, strength: CallVibrationStrength) {
        val vibrator = requireNotNull(context.getSystemService(Vibrator::class.java))
        val effect = if (vibrator.arePrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK).firstOrNull() == true) {
            val composition = VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, .7f)
            if (pulses == 2) composition.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, .7f, CallVibrationStrength.PULSE_GAP_MS.toInt())
            composition.compose()
        } else if (pulses == 1) {
            VibrationEffect.createOneShot(CallVibrationStrength.FALLBACK_DURATION_MS, CallVibrationStrength.FALLBACK_AMPLITUDE)
        } else {
            val pulse = CallVibrationStrength.FALLBACK_DURATION_MS
            val amp = CallVibrationStrength.FALLBACK_AMPLITUDE
            VibrationEffect.createWaveform(
                longArrayOf(0, pulse, CallVibrationStrength.PULSE_GAP_MS, pulse),
                intArrayOf(0, amp, 0, amp),
                -1
            )
        }
        Reflect.callMethod(vibrator, "vibrate", 1000, MainHook.PKG_TELECOM, effect, strength.reason,
            VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build())
    }
}
