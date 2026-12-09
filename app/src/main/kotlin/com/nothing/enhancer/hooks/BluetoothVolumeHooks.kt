package com.nothing.enhancer.hooks

import com.nothing.enhancer.MainHook
import io.github.libxposed.api.XposedInterface

class BluetoothVolumeHooks : HookModule {
    companion object { const val PREF_KEY = SettingKeys.BLUETOOTH_VOLUME_FIX }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_BLUETOOTH) return
        val features = Reflect.findClass("com.nothing.NtFeaturesUtils", scope.classLoader)
        if (Reflect.callStaticMethod(features, "isSupport", intArrayOf(148)) != true) return
        val properties = Reflect.findClass("android.os.SystemProperties", scope.classLoader)
        val service = Reflect.findClass("com.android.bluetooth.avrcp.AvrcpTargetService", scope.classLoader)
        val manager = Reflect.findClass("com.android.bluetooth.avrcp.AvrcpVolumeManager", scope.classLoader)
        val device = Reflect.findClass("android.bluetooth.BluetoothDevice", scope.classLoader)
        require(service.getDeclaredField("mVolumeManager").type == manager)
        require(manager.getDeclaredField("mDeviceMaxVolume").type == Int::class.javaPrimitiveType)
        require(manager.getDeclaredField("mNewDeviceVolume").type == Int::class.javaPrimitiveType)
        require(Map::class.java.isAssignableFrom(manager.getDeclaredField("mVolumeMap").type))
        val method = Reflect.method(service, "getRememberedVolumeForDevice", device)
        require(method.returnType == Int::class.javaPrimitiveType)
        val a2dp = Reflect.findClass("com.android.bluetooth.a2dp.A2dpService", scope.classLoader)
        val connection = Reflect.method(a2dp, "setActiveDevice", device)
        require(connection.returnType == Boolean::class.javaPrimitiveType)
        val correction = intercept(after = after@{ call ->
            if (call.hasThrowable()) return@after
            val opaqueDevice = call.args[0] ?: return@after
            val volumeManager = Reflect.getObjectField(call.thisObject, "mVolumeManager") ?: return@after
            val index = call.result as? Int ?: return@after
            val cache = Reflect.getObjectField(volumeManager, "mVolumeMap") as? Map<*, *> ?: return@after
            if (cache.containsKey(opaqueDevice)) {
                call.result = BluetoothVolumePolicy.rememberedVolume(index,
                    Reflect.getIntField(volumeManager, "mNewDeviceVolume"))
            }
        })
        val feature = Hooks.currentFeature
        Hooks.hook(method, XposedInterface.Hooker { chain ->
            val volumeManager = try {
                if (!prefs.getBoolean(PREF_KEY, false) ||
                    Reflect.callStaticMethod(properties, "getBoolean", "persist.bluetooth.disableabsvol", false) != true) null
                else Reflect.getObjectField(chain.thisObject, "mVolumeManager")?.takeIf {
                    Reflect.getIntField(it, "mDeviceMaxVolume") == BluetoothVolumePolicy.COARSE_MAX
                }
            } catch (error: Throwable) {
                Hooks.callbackFailed(method, error, feature)
                null
            }
            if (volumeManager == null) return@Hooker chain.proceed()
            // Hold native monitor across lookup and cache membership check.
            synchronized(volumeManager) { correction.intercept(chain) }
        })
        check(Hooks.api.deoptimize(connection)) { "A2DP connection deoptimization unavailable" }
    }
}
