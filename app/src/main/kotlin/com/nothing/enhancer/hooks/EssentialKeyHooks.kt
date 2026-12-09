package com.nothing.enhancer.hooks

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.PowerManager
import android.view.KeyEvent
import com.nothing.enhancer.MainHook
import io.github.libxposed.api.XposedInterface

class EssentialKeyHooks : HookModule {
    @Volatile private var controller: Controller? = null
    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != "android") return
        val policy = Reflect.findClass("com.android.server.policy.PhoneWindowManager", scope.classLoader)
        val method = Reflect.method(policy, "interceptKeyBeforeQueueing", KeyEvent::class.java, Int::class.javaPrimitiveType!!)
        require(method.returnType == Int::class.javaPrimitiveType)
        require(Reflect.method(policy, "handleKeyGesture", KeyEvent::class.java,
            Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!).returnType == Void.TYPE)
        require(Context::class.java.isAssignableFrom(policy.getDeclaredField("mContext").type))
        require(Handler::class.java.isAssignableFrom(policy.getDeclaredField("mHandler").type))
        Hooks.methods(policy, "init", intercept(after = { call ->
            if (!call.hasThrowable() && controller == null) {
                val context = Reflect.getObjectField(call.thisObject, "mContext") as Context
                val handler = Reflect.getObjectField(call.thisObject, "mHandler") as Handler
                controller = Controller(context, handler, prefs)
            }
        }))
        Hooks.hook(method, XposedInterface.Hooker { chain ->
            val event = chain.args.firstOrNull() as? KeyEvent
            val active = controller
            if (event != null && active != null && EssentialKeyPolicy.matches(event.keyCode, event.scanCode) &&
                active.accept(Stroke(event.action, event.downTime, event.eventTime, event.repeatCount, event.isCanceled))) 0
            else chain.proceed()
        })
    }

    private data class Stroke(val action: Int, val downTime: Long, val eventTime: Long,
        val repeat: Int, val canceled: Boolean)
    private data class Configuration(val enabled: Boolean, val bindings: List<EssentialBinding>)

    private class Controller(private val context: Context, private val handler: Handler, private val prefs: Prefs) {
        private val lock = Any()
        private val ownership = EssentialKeyOwnership()
        private var generation = 0L
        @Volatile private var configuration = readConfiguration()
        private val wakeLock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NothingEnhancer:EssentialKey").apply { setReferenceCounted(false) }
        private val detector: EssentialKeyGestureDetector = EssentialKeyGestureDetector(EssentialKeyScheduler { time, action ->
            val version = synchronized(lock) { generation }
            val task = Runnable { guarded {
                if (synchronized(lock) { version == generation }) action()
                else { detector.reset(); release() }
            } }
            check(handler.postAtTime(task, time))
            EssentialKeyCancellation { handler.removeCallbacks(task) }
        }, maxTapCount = {
            when {
                configuration.bindings[2].action != EssentialAction.NONE -> 3
                configuration.bindings[1].action != EssentialAction.NONE -> 2
                else -> 1
            }
        }, onGesture = { gesture ->
            try {
                val snapshot = configuration
                val binding = snapshot.bindings[gesture.ordinal]
                if (snapshot.enabled && binding.action != EssentialAction.NONE)
                    context.sendBroadcast(Intent(EssentialKeyActionsHooks.ACTION).setPackage(MainHook.PKG_SYSTEMUI)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND).putExtra(EssentialKeyActionsHooks.EXTRA_GESTURE, gesture.key)
                        .putExtra(EssentialKeyActionsHooks.EXTRA_BINDING, binding.value()))
            } finally { release() }
        })
        init {
            prefs.addListener {
                val updated = readConfiguration()
                synchronized(lock) {
                    if (updated != configuration) {
                        configuration = updated; generation++
                        handler.post { guarded { detector.reset(); release() } }
                    }
                }
            }
        }
        private fun readConfiguration() = Configuration(prefs.getBoolean(SettingKeys.ESSENTIAL_KEY_REMAP, false),
            EssentialGesture.entries.map { EssentialBinding.parse(prefs.getString(it.key, "none")) })

        fun accept(stroke: Stroke): Boolean {
            val version = synchronized(lock) {
                if (!ownership.capture(stroke.action, stroke.downTime, stroke.repeat, configuration.enabled)) return false
                generation
            }
            guarded {
                if (stroke.action == KeyEvent.ACTION_DOWN && stroke.repeat == 0) wakeLock.acquire(2_000)
                check(handler.post { guarded {
                    if (synchronized(lock) { version != generation || !configuration.enabled }) {
                        detector.reset(); release()
                    } else when (stroke.action) {
                        KeyEvent.ACTION_DOWN -> detector.down(stroke.downTime, stroke.repeat)
                        KeyEvent.ACTION_UP -> { detector.up(stroke.downTime, stroke.eventTime, stroke.canceled)
                             if (!detector.pending) release() }
                    }
                } })
            }
            return true
        }
        private fun release() { if (wakeLock.isHeld) wakeLock.release() }
        private fun guarded(block: () -> Unit) {
            try { block() } catch (error: Throwable) {
                handler.post { detector.reset(); runCatching { release() } }
                Hooks.unavailable("EssentialKeyHooks", "input", error)
            }
        }
    }
}
