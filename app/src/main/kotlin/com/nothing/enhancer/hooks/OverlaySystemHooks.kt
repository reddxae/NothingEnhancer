package com.nothing.enhancer.hooks

import android.os.Binder
import android.os.IBinder
import android.os.IInterface
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// Hides Accessibility state/timeout only for com.android.systemui:screenshot.
class OverlaySystemHooks : HookModule {
    companion object {
        private const val ACCESSIBILITY_MANAGER_SERVICE =
            "com.android.server.accessibility.AccessibilityManagerService"
    }

    private val screenshotClients = ConcurrentHashMap<IBinder, Any>()
    @Volatile private var amsInstance: Any? = null

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != "android") return
        val amsClass = Reflect.findClassIfExists(ACCESSIBILITY_MANAGER_SERVICE, scope.classLoader) ?: return

        val addClient = amsClass.declaredMethods.firstOrNull {
            it.name == "addClient" && it.parameterCount == 2 && it.returnType == Long::class.javaPrimitiveType
        }
        if (addClient != null) {
            Hooks.hook(addClient, intercept(after = after@{ call ->
                if (call.hasThrowable()) return@after
                val pid = Binder.getCallingPid()
                if (!isScreenshotProcess(pid)) return@after

                amsInstance = call.thisObject
                val callback = call.args.firstOrNull()
                trackScreenshotClient(callback)

                if (prefs.getBoolean(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, false)) {
                    val packed = call.result as? Long ?: return@after
                    call.result = OverlayPolicy.clearAddClientStateFlags(packed)
                }
            }))
        }

        val getRecommendedTimeout = amsClass.declaredMethods.firstOrNull {
            it.name == "getRecommendedTimeoutMillis" &&
                it.parameterCount == 0 &&
                it.returnType == Long::class.javaPrimitiveType
        }
        if (getRecommendedTimeout != null) {
            Hooks.hook(getRecommendedTimeout, intercept(before = before@{ call ->
                if (!prefs.getBoolean(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, false)) return@before
                if (isScreenshotProcess(Binder.getCallingPid())) {
                    call.result = 0L
                }
            }))
        }

        for (method in amsClass.declaredMethods) {
            if (method.name.startsWith("lambda$") &&
                method.name.contains("sendStateToClients") &&
                method.parameterCount == 2 &&
                method.parameterTypes[0] == Int::class.javaPrimitiveType &&
                method.parameterTypes[1] == Any::class.java
            ) {
                Hooks.hook(method, intercept(before = before@{ call ->
                    if (!prefs.getBoolean(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, false)) return@before
                    val clientObj = call.args.getOrNull(1) ?: return@before
                    if (isTrackedClientObject(clientObj)) {
                        call.args[0] = 0
                    }
                }))
            } else if (method.name.startsWith("lambda$") &&
                method.name.contains("notifyClientsOfServicesStateChange") &&
                method.parameterCount == 2 &&
                method.parameterTypes[0] == Long::class.javaPrimitiveType &&
                method.parameterTypes[1] == Any::class.java
            ) {
                Hooks.hook(method, intercept(before = before@{ call ->
                    if (!prefs.getBoolean(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, false)) return@before
                    val clientObj = call.args.getOrNull(1) ?: return@before
                    if (isTrackedClientObject(clientObj)) {
                        call.args[0] = 0L
                    }
                }))
            }
        }

        prefs.addListener {
            pushLiveStateToScreenshotClients(prefs.getBoolean(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, false))
        }
    }

    private fun trackScreenshotClient(callback: Any?) {
        val binder = binderOf(callback) ?: return
        pruneDeadClients()
        if (callback != null && binder.isBinderAlive) {
            screenshotClients[binder] = callback
        }
    }

    private fun isTrackedClientObject(clientObj: Any): Boolean {
        if (screenshotClients.isEmpty()) return false
        val callback = runCatching { Reflect.getObjectField(clientObj, "mCallback") }.getOrNull() ?: return false
        val binder = binderOf(callback) ?: return false
        return screenshotClients.containsKey(binder)
    }

    private fun pushLiveStateToScreenshotClients(hide: Boolean) {
        if (screenshotClients.isEmpty()) return
        pruneDeadClients()
        val clients = screenshotClients.values.toList()
        if (clients.isEmpty()) return

        val state: Int
        val uiTimeout: Long
        if (hide) {
            state = 0
            uiTimeout = 0L
        } else {
            val ams = amsInstance ?: return
            val real = readCurrentRealState(ams) ?: return
            state = real.first
            uiTimeout = real.second
        }

        for (client in clients) {
            runCatching { Reflect.callMethod(client, "setState", state) }
            runCatching { Reflect.callMethod(client, "notifyServicesStateChanged", uiTimeout) }
        }
    }

    private fun readCurrentRealState(ams: Any): Pair<Int, Long>? = runCatching {
        val lock = Reflect.getObjectField(ams, "mLock") ?: return null
        synchronized(lock) {
            val userState = Reflect.callMethod(ams, "getCurrentUserStateLocked") ?: return null
            val state = Reflect.callMethod(ams, "getClientStateLocked", userState) as? Int ?: 0
            val packedTimeout = runCatching {
                Reflect.callMethod(ams, "getRecommendedTimeoutMillisLocked", userState) as? Long
            }.getOrNull() ?: 0L
            state to packedTimeout
        }
    }.getOrNull()

    private fun pruneDeadClients() {
        val it = screenshotClients.entries.iterator()
        while (it.hasNext()) {
            if (!it.next().key.isBinderAlive) it.remove()
        }
    }

    private fun binderOf(callback: Any?): IBinder? {
        if (callback == null) return null
        return (callback as? IInterface)?.asBinder()
            ?: runCatching { Reflect.callMethod(callback, "asBinder") as? IBinder }.getOrNull()
    }

    private fun isScreenshotProcess(pid: Int): Boolean {
        if (pid <= 0) return false
        val raw = runCatching { File("/proc/$pid/cmdline").readText() }.getOrNull() ?: return false
        return OverlayPolicy.isScreenshotProcessName(raw)
    }
}
