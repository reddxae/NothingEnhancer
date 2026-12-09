package com.nothing.enhancer.hooks

import android.os.VibrationAttributes
import android.os.VibrationEffect
import com.nothing.enhancer.MainHook
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method

class CallVibrationScaleHooks : HookModule {
    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != "android") return
        val loader = scope.classLoader
        val settings = Reflect.findClass("com.android.server.vibrator.VibrationSettings", loader)
        val scaler = Reflect.findClass("com.android.server.vibrator.VibrationScaler", loader)
        val vibration = Reflect.findClass("com.android.server.vibrator.Vibration", loader)
        val hal = Reflect.findClass("com.android.server.vibrator.HalVibration", loader)
        val caller = Reflect.findClass("com.android.server.vibrator.VibrationSession\$CallerInfo", loader)
        require(vibration.getDeclaredField("callerInfo").type == caller)
        require(caller.getDeclaredField("reason").type == String::class.java)
        require(caller.getDeclaredField("opPkg").type == String::class.java)
        require(caller.getDeclaredField("uid").type == Int::class.javaPrimitiveType)
        require(caller.getDeclaredField("attrs").type == VibrationAttributes::class.java)
        val scale = Reflect.method(hal, "scaleEffects", scaler)
        val current = Reflect.method(settings, "getCurrentIntensity", Int::class.javaPrimitiveType!!)
        require(scale.returnType == Void.TYPE && current.returnType == Int::class.javaPrimitiveType)
        val selected = ThreadLocal<CallVibrationStrength?>()
        val settingsField = runCatching {
            scaler.declaredFields.firstOrNull { it.type == settings }?.apply { isAccessible = true }
        }.getOrNull()
        val effectField = runCatching {
            hal.getDeclaredField("mEffectToPlay").apply { isAccessible = true }
        }.getOrNull()
        Hooks.hook(current, XposedInterface.Hooker { chain ->
            val strength = selected.get()
            if (strength?.intensity != null && chain.args.firstOrNull() == VibrationAttributes.USAGE_TOUCH)
                strength.intensity else chain.proceed()
        })
        val feature = Hooks.currentFeature
        Hooks.hook(scale, XposedInterface.Hooker { chain ->
            val strength = readTaggedStrength(chain.thisObject, scale, feature)
            val previous = selected.get()
            selected.set(strength)
            try {
                chain.proceed()
                if (strength != null) {
                    applyWaveformProfile(chain.thisObject, chain.args.firstOrNull(), strength, settingsField, effectField, scale, feature)
                }
            } finally {
                if (previous == null) selected.remove() else selected.set(previous)
            }
        })
        // Prevent ART from inlining getCurrentIntensity into scaler methods.
        val callers = scaler.declaredMethods.filter { it.name in setOf("getScaleLevel", "getEffectStrength", "getScaleFactor", "scale") }
        for (name in listOf("getScaleLevel", "getEffectStrength", "getScaleFactor", "scale"))
            require(callers.any { it.name == name })
        callers.forEach { check(Hooks.api.deoptimize(it)) }
        check(Hooks.api.deoptimize(scale))
        val transform = Reflect.method(Reflect.findClass("com.android.server.vibrator.HalVibration\$\$ExternalSyntheticLambda0", loader),
            "transform", VibrationEffect::class.java, Any::class.java)
        require(transform.returnType == VibrationEffect::class.java)
        check(Hooks.api.deoptimize(transform))
        installRichTapAmplitudeHooks(loader, feature)
    }

    private fun readTaggedStrength(vibration: Any?, site: Method, feature: String?): CallVibrationStrength? = try {
        val info = Reflect.getObjectField(vibration, "callerInfo")
        if (Reflect.getIntField(info, "uid") != 1000 ||
            Reflect.getObjectField(info, "opPkg") != MainHook.PKG_TELECOM ||
            (Reflect.getObjectField(info, "attrs") as VibrationAttributes).usage != VibrationAttributes.USAGE_TOUCH)
            null else CallVibrationStrength.fromReason(Reflect.getObjectField(info, "reason") as? String)
    } catch (error: Throwable) { Hooks.callbackFailed(site, error, feature); null }

    private fun applyWaveformProfile(
        vibration: Any?,
        scaler: Any?,
        strength: CallVibrationStrength,
        settingsField: Field?,
        effectField: Field?,
        site: Method,
        feature: String?
    ) {
        if (vibration == null || effectField == null) return
        try {
            val combined = effectField.get(vibration) ?: return
            if (combined.javaClass.name != "android.os.CombinedVibration\$Mono") return
            val effect = Reflect.callMethod(combined, "getEffect") as? VibrationEffect ?: return
            val pulses = countStepPulses(effect) ?: return
            val effectiveLevel = strength.intensity ?: run {
                val settingsObj = if (scaler != null && settingsField != null) settingsField.get(scaler) else null
                val raw = if (settingsObj != null) Reflect.callMethod(settingsObj, "getCurrentIntensity", VibrationAttributes.USAGE_TOUCH) as? Int else null
                if (raw != null && raw > 0) raw else 2
            }
            val profile = CallVibrationStrength.profileForIntensity(effectiveLevel)
            val shaped = if (pulses == 1) {
                VibrationEffect.createOneShot(profile.durationMs.toLong(), profile.amplitude)
            } else {
                val dur = profile.durationMs.toLong()
                VibrationEffect.createWaveform(
                    longArrayOf(0L, dur, CallVibrationStrength.PULSE_GAP_MS, dur),
                    intArrayOf(0, profile.amplitude, 0, profile.amplitude),
                    -1
                )
            }
            val combinedClass = Reflect.findClass("android.os.CombinedVibration", combined.javaClass.classLoader)
            val wrapped = Reflect.callStaticMethod(combinedClass, "createParallel", shaped)
            effectField.set(vibration, wrapped)
            Reflect.setAdditionalInstanceField(vibration, PROFILE_FIELD, profile)
        } catch (error: Throwable) {
            Hooks.callbackFailed(site, error, feature)
        }
    }

    private fun countStepPulses(effect: VibrationEffect): Int? {
        if (effect.javaClass.name != "android.os.VibrationEffect\$Composed") return null
        val segments = Reflect.callMethod(effect, "getSegments") as? List<*> ?: return null
        if (segments.isEmpty()) return null
        var pulses = 0
        for (segment in segments) {
            if (segment == null || segment.javaClass.name != "android.os.vibrator.StepSegment") return null
            val amp = Reflect.callMethod(segment, "getAmplitude") as? Float ?: return null
            val dur = Reflect.callMethod(segment, "getDuration") as? Long ?: return null
            if (dur > 0L && amp != 0f) pulses++
        }
        return if (pulses in 1..2) pulses else null
    }

    // ntVibrateOn hardcodes scale=100, amplitude=255 above 55ms.
    private fun installRichTapAmplitudeHooks(loader: ClassLoader, feature: String?) {
        val ntClass = Reflect.findClassIfExists("com.nothing.server.vibrator.NtVibratorManagerImpl", loader) ?: return
        val stepClass = Reflect.findClassIfExists("com.android.server.vibrator.SetAmplitudeVibratorStep", loader) ?: return
        val play = runCatching { Reflect.method(stepClass, "play") }.getOrNull() ?: return
        val ntOn = runCatching {
            Reflect.method(ntClass, "ntVibrateOn", Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!)
        }.getOrNull() ?: return
        val envelope = runCatching {
            Reflect.method(ntClass, "richTapVibratorOnEnvelope", IntArray::class.java, IntArray::class.java,
                IntArray::class.java, Boolean::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
        }.getOrNull() ?: return
        val activeProfile = ThreadLocal<CallVibrationStrength.Profile?>()
        Hooks.hook(play, XposedInterface.Hooker { chain ->
            val profile = try {
                val vibration = Reflect.callMethod(chain.thisObject, "getVibration")
                if (vibration != null) Reflect.getAdditionalInstanceField(vibration, PROFILE_FIELD) as? CallVibrationStrength.Profile else null
            } catch (error: Throwable) { Hooks.callbackFailed(play, error, feature); null }
            val previous = activeProfile.get()
            activeProfile.set(profile)
            try { chain.proceed() } finally {
                if (previous == null) activeProfile.remove() else activeProfile.set(previous)
            }
        })
        Hooks.hook(ntOn, XposedInterface.Hooker { chain ->
            val profile = activeProfile.get() ?: return@Hooker chain.proceed()
            val duration = (chain.args.firstOrNull() as? Long) ?: return@Hooker chain.proceed()
            if (duration <= 55L) return@Hooker chain.proceed()
            val dur = duration.toInt()
            val rel = intArrayOf(0, 5, (dur - 5).coerceAtLeast(5), dur)
            val scale = intArrayOf(0, profile.envelopeScale, profile.envelopeScale, 0)
            val freq = intArrayOf(0, 0, 0, 0)
            try {
                Reflect.callMethod(chain.thisObject, envelope.name, rel, scale, freq, true, profile.amplitude)
                duration
            } catch (error: Throwable) {
                Hooks.callbackFailed(ntOn, error, feature)
                chain.proceed()
            }
        })
        Reflect.findClassIfExists("com.android.server.vibrator.VibratorController", loader)?.let { controller ->
            runCatching {
                Reflect.method(controller, "on", Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!)
            }.getOrNull()?.let { check(Hooks.api.deoptimize(it)) }
        }
        check(Hooks.api.deoptimize(play))
    }

    companion object {
        private const val PROFILE_FIELD = "NothingEnhancer:callVibProfile"
    }
}
