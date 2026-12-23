package com.nothing.enhancer.hooks

import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.os.Vibrator
import android.view.KeyEvent
import android.widget.Toast
import com.nothing.enhancer.MainHook
import com.nothing.enhancer.R
import java.lang.reflect.Method
import java.util.function.Consumer

class EssentialKeyActionsHooks : HookModule {
    companion object {
        const val ACTION = "com.nothing.enhancer.ESSENTIAL_KEY_ACTION"
        const val EXTRA_GESTURE = "gesture"
        const val EXTRA_BINDING = "binding"
        private const val POWER_MENU_HAPTIC = 10003
        private const val STRONG_AUTH_REQUIRED_AFTER_USER_LOCKDOWN = 0x20
        private const val USER_ALL = -1
        private const val ASSIST_INVOCATION_TYPE_KEY = "invocation_type"
        private const val ASSIST_INVOCATION_TYPE_POWER_BUTTON = 6
        private const val ASSIST_TIME_EXTRA = "android.intent.extra.TIME"
        private const val WAKE_REASON_GESTURE = 4
        private const val UNAVAILABLE_FALLBACK = "Essential Key action unavailable"
    }
    private var flashlight: Any? = null
    private var glyph: Any? = null
    private var activityStarter: Any? = null
    private var startActivityForUser: Method? = null
    private var registered = false
    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val flash = Reflect.findClass("com.android.systemui.statusbar.policy.FlashlightControllerImpl", scope.classLoader)
        val glyphs = Reflect.findClass("com.nothing.systemui.statusbar.policy.GlyphsControllerImpl", scope.classLoader)
        val starter = Reflect.findClass("com.android.systemui.statusbar.phone.ActivityStarterImpl", scope.classLoader)
        val screenshot = Reflect.findClass("com.android.internal.util.ScreenshotHelper", scope.classLoader)
        val lockPatternUtilsClass = Reflect.findClass("com.android.internal.widget.LockPatternUtils", scope.classLoader)
        val wmGlobalClass = Reflect.findClass("android.view.WindowManagerGlobal", scope.classLoader)
        val iWindowManagerClass = Reflect.findClass("android.view.IWindowManager", scope.classLoader)
        val ringerFeedback = EssentialRingerFeedback()
        Reflect.method(flash, "setFlashlight", Boolean::class.javaPrimitiveType!!)
        Reflect.method(flash, "isEnabled"); Reflect.method(flash, "isAvailable")
        Reflect.method(glyphs, "getGlyphsTorchSettingsEnabled")
        Reflect.method(glyphs, "setGlyphTorchSettingsEnable", Boolean::class.javaPrimitiveType!!)
        Reflect.method(starter, "startActivity", Intent::class.java, Boolean::class.javaPrimitiveType!!)
        startActivityForUser = starter.declaredMethods.firstOrNull { method ->
            method.name == "postStartActivityDismissingKeyguard" &&
                method.parameterCount == 5 &&
                method.parameterTypes[0] == Intent::class.java &&
                method.parameterTypes[1] == Int::class.javaPrimitiveType &&
                method.parameterTypes[3] == String::class.java &&
                method.parameterTypes[4] == UserHandle::class.java
        }?.apply { isAccessible = true }
        val screenshotConstructor = screenshot.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
        Reflect.method(screenshot, "takeScreenshot", Int::class.javaPrimitiveType!!, Handler::class.java, Consumer::class.java)
        val lockPatternUtilsConstructor = lockPatternUtilsClass.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
        val requireStrongAuth = Reflect.method(
            lockPatternUtilsClass,
            "requireStrongAuth",
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )
        val getWindowManagerService = Reflect.method(wmGlobalClass, "getWindowManagerService")
        val lockNow = Reflect.method(iWindowManagerClass, "lockNow", Bundle::class.java)
        val launchAssist = Reflect.method(SearchManager::class.java, "launchAssist", Bundle::class.java)
        val wakeUp = Reflect.method(
            PowerManager::class.java,
            "wakeUp",
            Long::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            String::class.java,
        )
        Reflect.method(Vibrator::class.java, "performHapticFeedback", Int::class.javaPrimitiveType!!,
            String::class.java, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
        ringerFeedback.install(scope.classLoader)
        Hooks.constructors(flash, intercept(after = { if (!it.hasThrowable()) flashlight = it.thisObject }))
        Hooks.constructors(glyphs, intercept(after = { if (!it.hasThrowable()) glyph = it.thisObject }))
        Hooks.constructors(starter, intercept(after = { if (!it.hasThrowable()) activityStarter = it.thisObject }))
        val application = Reflect.findClass("com.android.systemui.SystemUIApplication", scope.classLoader)
        Hooks.method(application, "onCreate", intercept(after = { call ->
            if (!call.hasThrowable() && !registered) {
                val context = call.thisObject as Context
                val handler = Handler(Looper.getMainLooper())
                val trackSkipper = MediaTrackSkipper(handler) { key ->
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val time = SystemClock.uptimeMillis()
                    audio.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, key, 0))
                    audio.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, key, 0))
                }
                val screenshotHelper = lazy { screenshotConstructor.newInstance(context) }
                val lockPatternUtils = lazy { lockPatternUtilsConstructor.newInstance(context) }
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, intent: Intent) {
                        if (intent.action != ACTION || !prefs.getBoolean(SettingKeys.ESSENTIAL_KEY_REMAP, false)) return
                        val gesture = EssentialGesture.entries.firstOrNull { it.key == intent.getStringExtra(EXTRA_GESTURE) } ?: return
                        val binding = EssentialBinding.parse(prefs.getString(gesture.key, "none"))
                        if (binding.action == EssentialAction.NONE ||
                            binding != EssentialBinding.parse(intent.getStringExtra(EXTRA_BINDING))) return
                        try {
                            val action: () -> Unit = when (binding.action) {
                                EssentialAction.FLASHLIGHT -> {
                                    val controller = requireNotNull(flashlight)
                                    check(Reflect.callMethod(controller, "isAvailable") == true)
                                    val next = Reflect.callMethod(controller, "isEnabled") != true
                                    fun() { Reflect.callMethod(controller, "setFlashlight", next) }
                                }
                                EssentialAction.GLYPH -> {
                                    val controller = requireNotNull(glyph)
                                    check(Reflect.callMethod(requireNotNull(flashlight), "isAvailable") == true)
                                    val next = Reflect.callMethod(controller, "getGlyphsTorchSettingsEnabled") != true
                                    fun() { Reflect.callMethod(controller, "setGlyphTorchSettingsEnable", next) }
                                }
                                EssentialAction.SCREENSHOT -> {
                                    val helper = screenshotHelper.value
                                    fun() { Reflect.callMethod(helper, "takeScreenshot", 6, handler, null) }
                                }
                                EssentialAction.PLAY_PAUSE, EssentialAction.NEXT, EssentialAction.PREVIOUS -> {
                                    val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                                    val key = when (binding.action) { EssentialAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                                        EssentialAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                                        else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE }
                                    fun() { val time = SystemClock.uptimeMillis()
                                        audio.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, key, 0))
                                        audio.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, key, 0)) }
                                }
                                EssentialAction.SKIP_PREVIOUS -> {
                                    fun() { trackSkipper.skipToPrevious(ctx) }
                                }
                                EssentialAction.RINGER -> {
                                    val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                                    val before = Reflect.callMethod(audio, "getRingerModeInternal") as Int
                                    val next = EssentialKeyPolicy.nextRingerMode(before)
                                    fun() { ringerFeedback.change(audio, before, next) }
                                }
                                EssentialAction.ASSIST -> {
                                    if (!EssentialAssistantPolicy.isConfigured(ctx)) {
                                        clearRemovedBinding(ctx, prefs, binding.value())
                                        return
                                    }
                                    val search = requireNotNull(ctx.getSystemService(SearchManager::class.java))
                                    val pm = ctx.getSystemService(PowerManager::class.java)
                                    fun() {
                                        val now = SystemClock.uptimeMillis()
                                        if (pm != null && !pm.isInteractive) {
                                            wakeUp.invoke(pm, now, WAKE_REASON_GESTURE, "Nothing Enhancer Essential Key")
                                        }
                                        val args = Bundle(2).apply {
                                            putLong(ASSIST_TIME_EXTRA, now)
                                            putInt(ASSIST_INVOCATION_TYPE_KEY, ASSIST_INVOCATION_TYPE_POWER_BUTTON)
                                        }
                                        launchAssist.invoke(search, args)
                                    }
                                }
                                EssentialAction.LOCKDOWN -> {
                                    val lpu = lockPatternUtils.value
                                    val wm = requireNotNull(getWindowManagerService.invoke(null))
                                    fun() {
                                        requireStrongAuth.invoke(lpu, STRONG_AUTH_REQUIRED_AFTER_USER_LOCKDOWN, USER_ALL)
                                        lockNow.invoke(wm, null)
                                        lockProfilesAsync(ctx, scope.classLoader)
                                    }
                                }
                                EssentialAction.LAUNCH -> {
                                    val pkg = requireNotNull(binding.packageName)
                                    val controller = requireNotNull(activityStarter)
                                    val targetUser = binding.userId
                                    if (targetUser == null) {
                                        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
                                        if (launch == null) {
                                            clearRemovedBinding(ctx, prefs, binding.value())
                                            return
                                        }
                                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        fun() { Reflect.callMethod(controller, "startActivity", launch, true) }
                                    } else {
                                        val launcherApps = requireNotNull(ctx.getSystemService(LauncherApps::class.java))
                                        val profile = launcherApps.profiles.firstOrNull { it.hashCode() == targetUser }
                                        if (profile == null) {
                                            clearRemovedBinding(ctx, prefs, binding.value())
                                            return
                                        }
                                        val activity = launcherApps.getActivityList(pkg, profile).firstOrNull()
                                        if (activity == null) {
                                            val um = runCatching { ctx.getSystemService(UserManager::class.java) }.getOrNull()
                                            if (um != null && runCatching { um.isQuietModeEnabled(profile) }.getOrDefault(false)) {
                                                throw IllegalStateException("Profile paused")
                                            }
                                            clearRemovedBinding(ctx, prefs, binding.value())
                                            return
                                        }
                                        val launch = Intent(Intent.ACTION_MAIN)
                                            .addCategory(Intent.CATEGORY_LAUNCHER)
                                            .setComponent(activity.componentName)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                                        val userStarter = startActivityForUser
                                        if (userStarter != null) {
                                            fun() { userStarter.invoke(controller, launch, 0, null, null, profile) }
                                        } else {
                                            fun() { launcherApps.startMainActivity(activity.componentName, profile, null, null) }
                                        }
                                    }
                                }
                                EssentialAction.NONE -> return
                            }
                            if (prefs.getBoolean(SettingKeys.ESSENTIAL_KEY_HAPTIC, false) && !binding.action.isMediaAction) {
                                try { Reflect.callMethod(ctx.getSystemService(Vibrator::class.java),
                                    "performHapticFeedback", POWER_MENU_HAPTIC, "Nothing Enhancer Essential Key", 0, 0) }
                                catch (error: Throwable) { Hooks.unavailable("EssentialKeyActionsHooks", "haptic", error) }
                            }
                            action()
                        } catch (error: Throwable) {
                            Hooks.unavailable("EssentialKeyActionsHooks", "action", error)
                            Toast.makeText(ctx, unavailableMessage(ctx), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                ModuleBroadcasts.register(context, receiver, IntentFilter(ACTION), "android.permission.STATUS_BAR_SERVICE")
                registered = true
            }
        }))
    }

    private fun lockProfilesAsync(context: Context, classLoader: ClassLoader) {
        Thread({
            try {
                val activityManager = Reflect.findClass("android.app.ActivityManager", classLoader)
                val currentUser = Reflect.callStaticMethod(activityManager, "getCurrentUser") as Int
                val userManager = context.getSystemService(UserManager::class.java) ?: return@Thread
                val trustManager = context.getSystemService("trust") ?: return@Thread
                val profileIds = Reflect.callMethod(userManager, "getEnabledProfileIds", currentUser) as? IntArray ?: return@Thread
                for (profileId in profileIds) {
                    if (profileId != currentUser) {
                        Reflect.callMethod(trustManager, "setDeviceLockedForUser", profileId, true)
                    }
                }
            } catch (_: Throwable) {
            }
        }, "NothingEnhancer-LockProfiles").apply { isDaemon = true }.start()
    }

    private fun clearRemovedBinding(context: Context, prefs: Prefs, bindingValue: String) {
        Thread({
            try {
                context.contentResolver.call(
                    RemotePreferenceProvider.CONTENT_URI,
                    RemotePreferenceProvider.METHOD_CLEAR_ESSENTIAL_APP,
                    bindingValue,
                    null,
                )
            } catch (_: Throwable) {
            } finally {
                prefs.forceReload()
            }
        }, "NothingEnhancer-ClearApp").apply { isDaemon = true }.start()
    }

    private fun unavailableMessage(context: Context): String = try {
        context.createPackageContext(MainHook.PKG_SELF, 0).getString(R.string.essential_action_unavailable)
    } catch (_: Throwable) {
        UNAVAILABLE_FALLBACK
    }
}
