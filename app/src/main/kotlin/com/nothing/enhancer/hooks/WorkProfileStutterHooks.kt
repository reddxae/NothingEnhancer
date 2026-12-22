package com.nothing.enhancer.hooks

import android.os.IBinder
import android.os.IInterface
import android.util.SparseArray
import com.nothing.enhancer.MainHook
import java.lang.ref.WeakReference

class WorkProfileStutterHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.LAUNCHER_FIX_WORK_STUTTERS

        private const val KEYBOARD_LAYOUT_MANAGER = "com.android.server.input.KeyboardLayoutManager"
        private const val NATIVE_INPUT_MANAGER_IMPL =
            "com.android.server.input.NativeInputManagerService\$NativeImpl"
        private const val NOTHING_OS_CORE = "com.nothing.launcher.ossupport.core.NothingOSCore"
    }

    @Volatile private var keyboardLayoutManager: WeakReference<Any>? = null
    @Volatile private var cachedPrivateSpaceSupport: Boolean? = null

    override fun install(scope: HookScope, prefs: Prefs) {
        when (scope.packageName) {
            "android" -> installKeyboardLayoutHook(scope, prefs)
            MainHook.PKG_LAUNCHER -> installPrivateSpaceCacheHook(scope, prefs)
        }
    }

    // KeyboardLayoutManager.reloadKeyboardLayouts() is AOT-inlined into handleMessage() in
    // services.odex, so intercept the native interface method directly instead.
    private fun installKeyboardLayoutHook(scope: HookScope, prefs: Prefs) {
        val managerClass = Reflect.findClassIfExists(KEYBOARD_LAYOUT_MANAGER, scope.classLoader) ?: return
        val nativeImplClass = Reflect.findClassIfExists(NATIVE_INPUT_MANAGER_IMPL, scope.classLoader) ?: return
        val nativeReload = runCatching {
            Reflect.method(nativeImplClass, "reloadKeyboardLayouts")
        }.getOrNull() ?: return

        Hooks.constructors(managerClass, intercept(after = after@{ call ->
            if (!call.hasThrowable()) {
                call.thisObject?.let { keyboardLayoutManager = WeakReference(it) }
            }
        }))

        Hooks.hook(nativeReload, intercept(before = before@{ call ->
            if (!prefs.getBoolean(PREF_KEY, false)) return@before
            val manager = keyboardLayoutManager?.get() ?: return@before
            val configured = runCatching {
                Reflect.getObjectField(manager, "mConfiguredKeyboards") as? SparseArray<*>
            }.getOrNull()
            if (configured != null && configured.size() == 0) {
                call.result = null
            }
        }))
    }

    // NothingLauncher calls isSupportPrivateSpace() synchronously through NothingProxy and
    // UserManager on every app drawer tab swipe, though isMainUser() is constant per process.
    private fun installPrivateSpaceCacheHook(scope: HookScope, prefs: Prefs) {
        val coreClass = Reflect.findClassIfExists(NOTHING_OS_CORE, scope.classLoader) ?: return
        val method = runCatching { Reflect.method(coreClass, "isSupportPrivateSpace") }.getOrNull() ?: return

        Hooks.hook(method, intercept(
            before = before@{ call ->
                if (!prefs.getBoolean(PREF_KEY, false)) return@before
                cachedPrivateSpaceSupport?.let { call.result = it }
            },
            after = after@{ call ->
                if (call.hasThrowable() || !prefs.getBoolean(PREF_KEY, false)) return@after
                val result = call.result as? Boolean ?: return@after
                if (result || isCoreServiceConnected(call.thisObject)) {
                    cachedPrivateSpaceSupport = result
                }
            },
        ))
    }

    private fun isCoreServiceConnected(core: Any?): Boolean {
        val serviceWrapper = runCatching { Reflect.getObjectField(core, "nothingCoreService") }.getOrNull()
            ?: return false
        var type: Class<*>? = serviceWrapper.javaClass
        while (type != null && type != Any::class.java) {
            for (field in type.declaredFields) {
                val value = runCatching {
                    field.isAccessible = true
                    field.get(serviceWrapper)
                }.getOrNull() ?: continue
                when (value) {
                    is IInterface -> if (runCatching { value.asBinder()?.isBinderAlive == true }.getOrDefault(false)) {
                        return true
                    }
                    is IBinder -> if (runCatching { value.isBinderAlive }.getOrDefault(false)) {
                        return true
                    }
                }
            }
            type = type.superclass
        }
        return false
    }
}
