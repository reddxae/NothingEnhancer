package com.nothing.enhancer.hooks

import android.media.AudioManager
import android.os.SystemClock
import android.os.VibrationEffect
import io.github.libxposed.api.XposedInterface

// Suppresses VolumeDialog's extra click when switching to vibrate via Essential Key.
internal class EssentialRingerFeedback {
    private data class Request(val from: Int, val time: Long)
    private var pending: Request? = null
    private val quiet = ThreadLocal.withInitial { false }

    fun install(loader: ClassLoader) {
        val dialog = Reflect.findClass("com.android.systemui.volume.VolumeDialogImpl", loader)
        val state = Reflect.findClass("com.android.systemui.plugins.VolumeDialogController\$State", loader)
        val controller = Reflect.findClass("com.android.systemui.volume.VolumeDialogControllerImpl", loader)
        require(state.getDeclaredField("ringerModeInternal").type == Int::class.javaPrimitiveType)
        require(dialog.getDeclaredField("mState").type == state)
        val update = Reflect.method(dialog, "onStateChangedH", state)
        val vibrate = Reflect.method(controller, "vibrate", VibrationEffect::class.java)
        require(update.returnType == Void.TYPE && vibrate.returnType == Void.TYPE)
        Hooks.hook(vibrate, XposedInterface.Hooker { chain ->
            if (quiet.get() == true) { quiet.set(false); null } else chain.proceed()
        })
        val feature = Hooks.currentFeature
        Hooks.hook(update, XposedInterface.Hooker { chain ->
            val previous = quiet.get() == true
            val suppress = try {
                val request = pending
                val before = Reflect.getObjectField(chain.thisObject, "mState")
                val after = chain.args.firstOrNull()
                val oldMode = if (before == null) -1 else Reflect.getIntField(before, "ringerModeInternal")
                val newMode = if (after == null) -1 else Reflect.getIntField(after, "ringerModeInternal")
                val timely = request != null && SystemClock.uptimeMillis() - request.time in 0L..1_000L
                val ours = timely && oldMode == request.from && newMode == 1 && oldMode != 1
                if (ours || !timely || (newMode != request.from && newMode != 1)) pending = null
                ours
            } catch (error: Throwable) { Hooks.callbackFailed(update, error, feature); false }
            if (suppress) quiet.set(true)
            try { chain.proceed() } finally { quiet.set(previous) }
        })
        // Avoid ART inlining controller.vibrate() into onStateChangedH.
        check(Hooks.api.deoptimize(update))
    }

    fun change(audio: AudioManager, from: Int, to: Int) {
        pending = if (to == 1 && from != 1) Request(from, SystemClock.uptimeMillis()) else null
        try {
            Reflect.callMethod(audio, "setRingerModeInternal", to)
            if (Reflect.callMethod(audio, "getRingerModeInternal") != to) pending = null
        } catch (error: Throwable) { pending = null; throw error }
    }
}
