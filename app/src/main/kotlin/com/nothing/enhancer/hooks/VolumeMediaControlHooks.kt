package com.nothing.enhancer.hooks

import android.content.Context
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import io.github.libxposed.api.XposedInterface

class VolumeMediaControlHooks : HookModule {
    companion object {
        private const val PHONE_WINDOW_MANAGER = "com.android.server.policy.PhoneWindowManager"
        private const val AUDIO_SYSTEM = "android.media.AudioSystem"
        private const val USE_DEFAULT_STREAM_TYPE = Integer.MIN_VALUE
        private const val WAKE_LOCK_TIMEOUT_MS = 2_000L
    }

    @Volatile private var controller: Controller? = null

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != "android") return
        val policyClass = Reflect.findClass(PHONE_WINDOW_MANAGER, scope.classLoader)
        val interceptMethod = Reflect.method(
            policyClass,
            "interceptKeyBeforeQueueing",
            KeyEvent::class.java,
            Int::class.javaPrimitiveType!!,
        )
        require(interceptMethod.returnType == Int::class.javaPrimitiveType)
        require(Context::class.java.isAssignableFrom(policyClass.getDeclaredField("mContext").type))
        require(Handler::class.java.isAssignableFrom(policyClass.getDeclaredField("mHandler").type))

        Hooks.methods(policyClass, "init", intercept(after = { call ->
            if (!call.hasThrowable() && controller == null) {
                val owner = requireNotNull(call.thisObject)
                val context = Reflect.getObjectField(owner, "mContext") as Context
                val handler = Reflect.getObjectField(owner, "mHandler") as Handler
                controller = Controller(context, handler, scope.classLoader, prefs)
            }
        }))

        Hooks.hook(interceptMethod, XposedInterface.Hooker { chain ->
            val event = chain.args.firstOrNull() as? KeyEvent
            val flags = chain.args.getOrNull(1) as? Int ?: 0
            val active = controller
            if (event != null && active != null && active.accept(event, flags)) 0 else chain.proceed()
        })
    }

    private class Controller(
        private val context: Context,
        private val handler: Handler,
        classLoader: ClassLoader,
        private val prefs: Prefs,
    ) {
        private val lock = Any()
        private var enabled = false
        private var upAction = VolumeMediaAction.NEXT
        private var downAction = VolumeMediaAction.PREVIOUS

        private var activeKey = 0
        private var activeDownTime = 0L
        private var longPressed = false
        private var canceledByChord = false
        private var pendingLongPress: Runnable? = null

        private val audioSystemClass = Reflect.findClassIfExists(AUDIO_SYSTEM, classLoader)
        private val trackSkipper = MediaTrackSkipper(handler, ::dispatchMediaKey)
        private val wakeLock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NothingEnhancer:VolumeMedia")
            .apply { setReferenceCounted(false) }

        init {
            reloadPrefs()
            prefs.addListener { reloadPrefs() }
        }

        private fun reloadPrefs() {
            val isEnabled = prefs.getBoolean(SettingKeys.VOLUME_MEDIA_CONTROL, false)
            val up = VolumeMediaControlPolicy.actionForSetting(
                SettingKeys.VOLUME_MEDIA_UP,
                prefs.getString(SettingKeys.VOLUME_MEDIA_UP, VolumeMediaAction.NEXT.value),
            )
            val down = VolumeMediaControlPolicy.actionForSetting(
                SettingKeys.VOLUME_MEDIA_DOWN,
                prefs.getString(SettingKeys.VOLUME_MEDIA_DOWN, VolumeMediaAction.PREVIOUS.value),
            )
            synchronized(lock) {
                enabled = isEnabled
                upAction = up
                downAction = down
                if (!isEnabled && activeKey != 0) clearStateLocked()
            }
        }

        fun accept(event: KeyEvent, policyFlags: Int): Boolean {
            val keyCode = event.keyCode
            val action = event.action
            val downTime = event.downTime
            val eventTime = event.eventTime
            val repeat = event.repeatCount
            val canceled = event.isCanceled
            val eventFlags = event.flags
            val interactive = (policyFlags and VolumeMediaControlPolicy.FLAG_INTERACTIVE) != 0

            if (!VolumeMediaControlPolicy.isVolumeKey(keyCode)) {
                if (action == KeyEvent.ACTION_DOWN) {
                    synchronized(lock) {
                        if (activeKey != 0) cancelChordLocked()
                    }
                }
                return false
            }

            return when (action) {
                KeyEvent.ACTION_DOWN -> handleDown(keyCode, downTime, repeat, eventFlags, interactive)
                KeyEvent.ACTION_UP -> handleUp(keyCode, downTime, eventTime, canceled)
                else -> false
            }
        }

        private fun handleDown(
            keyCode: Int,
            downTime: Long,
            repeat: Int,
            eventFlags: Int,
            interactive: Boolean,
        ): Boolean {
            synchronized(lock) {
                if (activeKey != 0) {
                    if (activeKey == keyCode && activeDownTime == downTime) return true
                    cancelChordLocked()
                    return false
                }
                if (!enabled || repeat != 0 || interactive || !VolumeMediaControlPolicy.isEligibleEventFlags(eventFlags)) {
                    return false
                }
            }
            if (!isMediaControllable()) return false

            synchronized(lock) {
                if (!enabled || activeKey != 0) return false
                activeKey = keyCode
                activeDownTime = downTime
                longPressed = false
                canceledByChord = false
                val task = Runnable { onLongPressTimeout(keyCode, downTime) }
                pendingLongPress = task
                try {
                    wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
                    check(handler.postAtTime(task, downTime + VolumeMediaControlPolicy.LONG_PRESS_MS))
                } catch (error: Throwable) {
                    clearStateLocked()
                    Hooks.unavailable("VolumeMediaControlHooks", "schedule", error)
                    return false
                }
                return true
            }
        }

        private fun handleUp(keyCode: Int, downTime: Long, eventTime: Long, canceled: Boolean): Boolean {
            val actionToDispatch: VolumeMediaAction?
            val volumeDirectionToAdjust: Int?
            synchronized(lock) {
                if (activeKey != keyCode || activeDownTime != downTime) return false
                val valid = !longPressed && !canceledByChord && !canceled && eventTime >= downTime
                val heldEnough = valid && eventTime - downTime >= VolumeMediaControlPolicy.LONG_PRESS_MS
                actionToDispatch = if (heldEnough && enabled) actionForKeyLocked(keyCode) else null
                volumeDirectionToAdjust = if (valid && !heldEnough) {
                    if (keyCode == VolumeMediaControlPolicy.KEYCODE_VOLUME_UP) {
                        AudioManager.ADJUST_RAISE
                    } else {
                        AudioManager.ADJUST_LOWER
                    }
                } else {
                    null
                }
                val willDispatch = actionToDispatch != null || volumeDirectionToAdjust != null
                clearStateLocked(releaseWakeLock = !willDispatch)
            }

            if (actionToDispatch != null) {
                postMediaAction(actionToDispatch) {
                    synchronized(lock) { if (activeKey == 0) releaseWakeLockLocked() }
                }
            } else if (volumeDirectionToAdjust != null) {
                postDispatch { adjustVolume(volumeDirectionToAdjust) }
            }
            return true
        }

        private fun onLongPressTimeout(keyCode: Int, downTime: Long) {
            val action: VolumeMediaAction
            synchronized(lock) {
                if (activeKey != keyCode || activeDownTime != downTime || longPressed || canceledByChord || !enabled) {
                    releaseWakeLockLocked()
                    return
                }
                longPressed = true
                pendingLongPress = null
                action = actionForKeyLocked(keyCode)
            }
            val releaseAfter = {
                synchronized(lock) {
                    if (activeKey == 0 || (activeKey == keyCode && activeDownTime == downTime)) {
                        releaseWakeLockLocked()
                    }
                }
            }
            executeMediaAction(action, releaseAfter)
        }

        private fun postMediaAction(action: VolumeMediaAction, onComplete: () -> Unit) {
            val posted = runCatching {
                handler.post { executeMediaAction(action, onComplete) }
            }.getOrDefault(false)
            if (!posted) onComplete()
        }

        private fun executeMediaAction(action: VolumeMediaAction, onComplete: () -> Unit) {
            if (action == VolumeMediaAction.SKIP_PREVIOUS) {
                try {
                    trackSkipper.skipToPrevious(context, onComplete)
                } catch (error: Throwable) {
                    Hooks.unavailable("VolumeMediaControlHooks", "dispatch", error)
                    onComplete()
                }
            } else {
                try {
                    dispatchMediaKey(action.mediaKeyCode)
                } catch (error: Throwable) {
                    Hooks.unavailable("VolumeMediaControlHooks", "dispatch", error)
                } finally {
                    onComplete()
                }
            }
        }

        private fun postDispatch(block: () -> Unit) {
            val posted = runCatching {
                handler.post {
                    try {
                        block()
                    } catch (error: Throwable) {
                        Hooks.unavailable("VolumeMediaControlHooks", "dispatch", error)
                    } finally {
                        synchronized(lock) { if (activeKey == 0) releaseWakeLockLocked() }
                    }
                }
            }.getOrDefault(false)
            if (!posted) {
                synchronized(lock) { if (activeKey == 0) releaseWakeLockLocked() }
            }
        }

        private fun isMediaControllable(): Boolean {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
            val mode = runCatching { audio.mode }.getOrDefault(AudioManager.MODE_NORMAL)
            val musicActive = runCatching { audio.isMusicActive }.getOrDefault(false)
            val musicRemote = runCatching {
                Reflect.callMethod(audio, "isMusicActiveRemotely") == true
            }.getOrDefault(false)
            val alarmActive = audioSystemClass?.let { cls ->
                runCatching {
                    Reflect.callStaticMethod(cls, "isStreamActive", AudioManager.STREAM_ALARM, 0) == true
                }.getOrDefault(false)
            } ?: false
            return VolumeMediaControlPolicy.isMediaControllable(
                interactive = false,
                audioMode = mode,
                musicActive = musicActive,
                musicActiveRemotely = musicRemote,
                alarmActive = alarmActive,
            )
        }

        private fun dispatchMediaKey(mediaKeyCode: Int) {
            val now = SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, mediaKeyCode, 0)
            val up = KeyEvent(now, now, KeyEvent.ACTION_UP, mediaKeyCode, 0)

            val sessionManager = runCatching {
                context.getSystemService(MediaSessionManager::class.java)
            }.getOrNull()
            val sentViaSession = sessionManager != null && runCatching {
                Reflect.callMethod(sessionManager, "dispatchMediaKeyEventAsSystemService", down)
                Reflect.callMethod(sessionManager, "dispatchMediaKeyEventAsSystemService", up)
                true
            }.getOrDefault(false)
            if (sentViaSession) return

            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            audio.dispatchMediaKeyEvent(down)
            audio.dispatchMediaKeyEvent(up)
        }

        private fun adjustVolume(direction: Int) {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            audio.adjustSuggestedStreamVolume(direction, USE_DEFAULT_STREAM_TYPE, 0)
        }

        private fun actionForKeyLocked(keyCode: Int): VolumeMediaAction =
            if (keyCode == VolumeMediaControlPolicy.KEYCODE_VOLUME_UP) upAction else downAction

        private fun cancelChordLocked() {
            pendingLongPress?.let { handler.removeCallbacks(it) }
            pendingLongPress = null
            canceledByChord = true
            releaseWakeLockLocked()
        }

        private fun clearStateLocked(releaseWakeLock: Boolean = true) {
            pendingLongPress?.let { handler.removeCallbacks(it) }
            pendingLongPress = null
            activeKey = 0
            activeDownTime = 0L
            longPressed = false
            canceledByChord = false
            if (releaseWakeLock) releaseWakeLockLocked()
        }

        private fun releaseWakeLockLocked() {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }
}
