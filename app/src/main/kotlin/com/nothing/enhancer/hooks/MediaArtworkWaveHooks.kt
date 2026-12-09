package com.nothing.enhancer.hooks

import com.nothing.enhancer.MainHook

class MediaArtworkWaveHooks : HookModule {
    companion object { const val PREF_KEY = SettingKeys.MEDIA_NO_WAVE }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val prefix = "com.android.systemui.media.controls.ui.controller."
        val classic = Reflect.findClass(prefix + "MediaControlPanel", scope.classLoader)
            .getDeclaredMethod("shouldPlayTurbulenceNoise")
        val modern = Reflect.findClass(prefix + "MediaViewController", scope.classLoader)
            .getDeclaredMethod("setUpTurbulenceNoise")
        require(classic.returnType == java.lang.Boolean.TYPE && modern.returnType == Void.TYPE)
        val suppress = intercept(before = before@{ param ->
                if (prefs.getBoolean(PREF_KEY, false)) {
                    param.result = if (param.method == classic) false else null
                }
            })
        Hooks.hook(classic, suppress)
        Hooks.hook(modern, suppress)
    }
}
