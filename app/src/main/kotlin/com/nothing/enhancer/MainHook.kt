package com.nothing.enhancer

import android.app.Application
import android.app.Instrumentation
import com.nothing.enhancer.hooks.*
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

class MainHook : XposedModule() {
    companion object {
        const val TAG = "NothingEnhancer:"
        const val MODULE_BUILD = 2
        const val PREFS_NAME = "settings"
        const val PKG_SYSTEMUI = "com.android.systemui"
        const val PKG_LAUNCHER = "com.nothing.launcher"
        const val PKG_UNIVERSAL_SEARCH = "com.nothing.universal.search"
        const val PKG_BLUETOOTH = "com.android.bluetooth"
        const val PKG_TELECOM = "com.android.server.telecom"
        const val PKG_SETTINGS = "com.android.settings"
        const val PKG_GLYPH_NOTIFICATION = "com.nothing.glyphnotification"
        const val PKG_SELF = "com.nothing.enhancer"
    }
    private val installed = ConcurrentHashMap.newKeySet<String>()

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        Hooks.api = this
        Hooks.log("Module build $MODULE_BUILD loaded")
    }
    override fun onPackageReady(param: PackageReadyParam) {
        install(HookScope(param.packageName, param.classLoader))
    }
    override fun onSystemServerStarting(param: SystemServerStartingParam) {
        install(HookScope("android", param.classLoader))
    }

    private fun install(scope: HookScope) {
        val modules: List<() -> HookModule> = when (scope.packageName) {
            PKG_SYSTEMUI -> listOf({ SleepAnimationHooks }, { SignalIconOrderHooks() }, { StackedMobileHooks() },
                { LockScreenHooks() }, { PinScrambleHooks() }, { BluetoothBatteryHooks() },
                { BatteryPercentageHooks() }, { ModesIconAlignHooks() }, { ClockHooks() },
                { StatusBarGestureHooks() }, { MediaPlayerLegacyGlowHooks() }, { MediaPlayerLayoutHooks() },
                { MediaArtworkWaveHooks() }, { QsHeaderActionsHooks() }, { QsCarrierGroupHooks() },
                { QsCollapsedBrightnessHooks() }, { QsTileLabelFadeHooks() }, { ScreenRecordPreferenceHooks() },
                { EssentialKeyActionsHooks() }, { SystemUiPredictiveBackHooks() },
                { LockScreenWakeSyncHooks() }, { OverlayHooks() }, { WorkProfileScreenshotHooks() })
            PKG_LAUNCHER -> listOf({ RecentsKillHooks() }, { EssentialSearchHooks() }, { LauncherBadgeHooks() },
                { LauncherHapticHooks() }, { LauncherPredictiveBackHooks() }, { WorkProfileStutterHooks() })
            PKG_UNIVERSAL_SEARCH -> listOf({ UniversalSearchSettingsHooks() })
            PKG_BLUETOOTH -> listOf({ BluetoothVolumeHooks() })
            PKG_TELECOM -> listOf({ CallStatusHapticHooks() })
            PKG_SETTINGS -> listOf({ GlyphProgressSettingsHooks() })
            PKG_GLYPH_NOTIFICATION -> listOf({ GlyphProgressHooks() })
            "android" -> listOf({ SystemFrameworkHooks() }, { EssentialKeyHooks() },
                { VolumeMediaControlHooks() }, { GlyphToyScheduleHooks() },
                { CallVibrationScaleHooks() }, { OverlaySystemHooks() }, { WorkProfileScreenshotHooks() },
                { WorkProfileStutterHooks() }, { ThreeFingerScreenshotHooks() })
            else -> return
        }
        if (!installed.add(scope.packageName)) return
        val prefs = Prefs(isSystemServer = scope.packageName == "android" || scope.packageName == PKG_TELECOM)
        if (scope.packageName != "android") {
            try {
                Hooks.method(Instrumentation::class.java, "callApplicationOnCreate", Application::class.java,
                    intercept(before = { call ->
                        val app = call.args.firstOrNull() as? Application ?: return@intercept
                        Hooks.application = WeakReference(app)
                        prefs.init(app)
                        if (scope.packageName == PKG_SYSTEMUI) ClockHooks.restoreSystemFont(app)
                    }))
            } catch (_: Throwable) { Hooks.log("Application preference initialization unavailable") }
        }
        for (create in modules) {
            var module: HookModule? = null
            try { val created = create(); module = created; Hooks.install(created.javaClass.simpleName) { created.install(scope, prefs) } }
            catch (error: Throwable) { Hooks.log("${module?.javaClass?.simpleName ?: "Hook initialization"}: ${error.javaClass.simpleName}") }
        }
    }
}
