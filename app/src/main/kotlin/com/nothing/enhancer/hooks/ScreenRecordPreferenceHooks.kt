package com.nothing.enhancer.hooks

import android.content.Context
import android.content.SharedPreferences
import android.view.Display
import android.view.View
import com.nothing.enhancer.MainHook

class ScreenRecordPreferenceHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.SCREEN_RECORD_PREFERENCE
        private const val STATE_FILE = "nothing_enhancer_screen_record"
        private const val LAST_MODE = "last_mode"
        private const val ORIGINAL_DEFAULT = "NothingEnhancer:screenRecordOriginalDefault"
    }

    private fun state(context: Context): SharedPreferences =
        (context.applicationContext ?: context).createDeviceProtectedStorageContext()
            .getSharedPreferences(STATE_FILE, Context.MODE_PRIVATE)

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val binder = Reflect.findClass("com.android.systemui.screenrecord.ScreenRecordPermissionViewBinder", scope.classLoader)
        val target = Reflect.findClass("com.android.systemui.mediaprojection.MediaProjectionCaptureTarget", scope.classLoader)
        Hooks.method(binder, "bind", View::class.java, intercept(before = { call ->
            val owner = requireNotNull(call.thisObject)
            val value = prefs.getString(PREF_KEY, ScreenRecordPreference.ONE_APP)
            val last = if (value == ScreenRecordPreference.REMEMBER) {
                val context = (call.args[0] as View).context
                try { state(context).getInt(LAST_MODE, ScreenRecordPreference.MODE_ONE_APP) }
                catch (error: Throwable) {
                    Hooks.unavailable("ScreenRecordPreference", "readLastMode", error)
                    ScreenRecordPreference.MODE_ONE_APP
                }
            } else ScreenRecordPreference.MODE_ONE_APP
            val wanted = ScreenRecordPreference.initialMode(value, last)
            val options = Reflect.getObjectField(owner, "screenShareOptions") as List<*>
            val option = options.firstOrNull { Reflect.callMethod(it, "getMode") == wanted }
                ?: return@intercept
            if (wanted == ScreenRecordPreference.MODE_SCREEN &&
                Reflect.callMethod(option, "getDisplayId") != Display.DEFAULT_DISPLAY) return@intercept
            val original = Reflect.getIntField(owner, "defaultSelectedMode")
            call.setObjectExtra(ORIGINAL_DEFAULT, original)
            Reflect.setIntField(owner, "defaultSelectedMode", wanted)
        }, after = { call ->
            if (call.hasThrowable()) (call.getObjectExtra(ORIGINAL_DEFAULT) as? Int)?.let {
                Reflect.setIntField(call.thisObject, "defaultSelectedMode", it)
            }
        }))
        Hooks.method(binder, "requestScreenCapture", target, Integer.TYPE, intercept(after = { call ->
            if (call.hasThrowable()) return@intercept
            val owner = requireNotNull(call.thisObject)
            val option = Reflect.callMethod(owner, "getSelectedScreenShareOption")
            val mode = Reflect.callMethod(option, "getMode") as Int
            if (mode != ScreenRecordPreference.MODE_ONE_APP && mode != ScreenRecordPreference.MODE_SCREEN) return@intercept
            val context = (Reflect.callMethod(owner, "getContainerView") as View).context
            state(context).edit().putInt(LAST_MODE, mode).apply()
        }))
    }
}
