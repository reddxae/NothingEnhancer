package com.nothing.enhancer.hooks

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.database.ContentObserver
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import com.nothing.enhancer.MainHook

class SystemFrameworkHooks : HookModule {
    companion object {
        const val ACTION_OPEN_SEARCH_ENGINE_SETTINGS = "com.nothing.enhancer.OPEN_SEARCH_ENGINE_SETTINGS"
        const val SEARCH_ENGINE_SETTINGS_ACTIVITY = "com.nothing.universal.search.settings.SearchEngineSettingsActivity"
        const val ACTION_OPEN_GLYPH_PROGRESS_SETTINGS = "com.nothing.enhancer.OPEN_GLYPH_PROGRESS_SETTINGS"
        const val GLYPH_PROGRESS_SETTINGS_ACTION = "com.nothing.settings.glyph.progress.ACTION_MAIN_SETTINGS"
        const val ACTION_OPEN_SCREENSHOT_GESTURE_SETTINGS = "com.nothing.enhancer.OPEN_SCREENSHOT_GESTURE_SETTINGS"
        const val SCREENSHOT_GESTURE_SETTINGS_ACTION = "com.nothing.settings.gestures.ACTION_GESTURE_SCREENSHOT"
    }
    private var registered = false
    private var activityManager: Any? = null
    @Volatile private var visibleToAppIds: Set<Int> = setOf(1000)

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != "android") return
        hookVisibility(scope.classLoader)
        val ams = Reflect.findClassIfExists("com.android.server.am.ActivityManagerService", scope.classLoader)
            ?: return
        Hooks.methods(ams, "systemReady", intercept(after = after@{ param ->
                if (param.hasThrowable() || registered) return@after
                val context = Reflect.getObjectField(param.thisObject, "mContext") as? Context ?: return@after
                activityManager = param.thisObject
                val launcherId = try { context.packageManager.getApplicationInfo(MainHook.PKG_LAUNCHER, 0).uid % 100_000 }
                    catch (_: Exception) { null }
                val bluetoothId = try { context.packageManager.getApplicationInfo(MainHook.PKG_BLUETOOTH, 0).uid % 100_000 }
                    catch (_: Exception) { null }
                val glyphNotificationId = try { context.packageManager.getApplicationInfo(MainHook.PKG_GLYPH_NOTIFICATION, 0).uid % 100_000 }
                    catch (_: Exception) { null }
                visibleToAppIds = setOfNotNull(1000, launcherId, bluetoothId, glyphNotificationId)
                prefs.init(context)
                register(context, prefs)
                registered = true
            }))
    }

    private fun hookVisibility(loader: ClassLoader) {
        val filter = Reflect.findClassIfExists("com.android.server.pm.AppsFilterBase", loader)
            ?: Reflect.findClassIfExists("com.android.server.pm.AppsFilterImpl", loader) ?: return
        for (method in filter.declaredMethods.filter { it.name == "shouldFilterApplication" &&
            it.returnType == Boolean::class.javaPrimitiveType && it.parameterCount == 5 &&
            it.parameterTypes[1] == Int::class.javaPrimitiveType }) {
            Hooks.hook(method, intercept(after = after@{ param ->
                    if (param.hasThrowable() || param.result != true) return@after
                    val uid = param.args[1] as? Int ?: return@after
                    if (uid < 0 || uid % 100_000 !in visibleToAppIds) return@after
                    val target = param.args[3] ?: return@after
                    val name = try { Reflect.callMethod(target, "getPackageName") }
                        catch (_: Throwable) { null }
                    if (name == MainHook.PKG_SELF) param.result = false
                }))
        }
    }

    private fun register(context: Context, prefs: Prefs) {
        val commands = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                try {
                    when (intent.action) {
                        RecentsKillHooks.ACTION -> {
                            val pending = goAsync()
                            try { prefs.refresh { loaded ->
                                try {
                                    if (loaded && prefs.getBoolean(RecentsKillHooks.PREF_KEY, false) && forceStop(ctx, intent)) {
                                        pending.setResultCode(Activity.RESULT_OK)
                                    }
                                } catch (_: Throwable) {
                                    Hooks.log("NothingEnhancer:Framework Force-stop failed")
                                } finally { pending.finish() }
                            } } catch (error: Throwable) {
                                pending.finish()
                                throw error
                            }
                        }
                    }
                } catch (_: Throwable) { Hooks.log("NothingEnhancer:Framework Command rejected") }
            }
        }
        ModuleBroadcasts.register(context, commands, IntentFilter(RecentsKillHooks.ACTION),
            ModuleBroadcasts.SYSTEM_UI_PERMISSION)
        val changes = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    ACTION_OPEN_SEARCH_ENGINE_SETTINGS -> {
                        if (openSearchEngineSettings(ctx)) resultCode = Activity.RESULT_OK
                    }
                    ACTION_OPEN_GLYPH_PROGRESS_SETTINGS -> {
                        if (openGlyphProgressSettings(ctx)) resultCode = Activity.RESULT_OK
                    }
                    ACTION_OPEN_SCREENSHOT_GESTURE_SETTINGS -> {
                        if (openScreenshotGestureSettings(ctx)) resultCode = Activity.RESULT_OK
                    }
                    else -> prefs.forceReload()
                }
            }
        }
        ModuleBroadcasts.register(context, changes, IntentFilter().apply {
            addAction("com.nothing.enhancer.PREFERENCES_CHANGED")
            addAction(ACTION_OPEN_SEARCH_ENGINE_SETTINGS)
            addAction(ACTION_OPEN_GLYPH_PROGRESS_SETTINGS)
            addAction(ACTION_OPEN_SCREENSHOT_GESTURE_SETTINGS)
        }, ModuleBroadcasts.PREFERENCES_PERMISSION)
        context.registerReceiver(changes, IntentFilter().apply {
            addAction(Intent.ACTION_USER_UNLOCKED)
            addAction(Intent.ACTION_BOOT_COMPLETED)
            addAction(Intent.ACTION_MY_PACKAGE_REPLACED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
        })
        val packageRemoved = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_PACKAGE_FULLY_REMOVED ||
                    intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                val removedPkg = intent.data?.schemeSpecificPart ?: return
                val uid = intent.getIntExtra(Intent.EXTRA_UID, -1)
                val removedUser = if (uid >= 0) uid / 100_000 else 0
                val bound = EssentialGesture.entries.any { gesture ->
                    EssentialBinding.parse(prefs.getString(gesture.key, EssentialAction.NONE.value))
                        .matchesApp(removedPkg, removedUser)
                }
                if (!bound) return
                val arg = try { EssentialBinding.launch(removedPkg, removedUser) } catch (_: Throwable) { return }
                val pending = goAsync()
                clearEssentialBindingAsync(ctx, prefs, arg, "NothingEnhancer-PkgClean") { pending?.finish() }
            }
        }
        context.registerReceiver(packageRemoved, IntentFilter(Intent.ACTION_PACKAGE_FULLY_REMOVED).apply {
            addDataScheme("package")
        })
        runCatching {
            val assistantObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    if (EssentialAssistantPolicy.isConfigured(context)) return
                    val bound = EssentialGesture.entries.any { gesture ->
                        EssentialBinding.parse(prefs.getString(gesture.key, EssentialAction.NONE.value))
                            .action == EssentialAction.ASSIST
                    }
                    if (!bound) return
                    clearEssentialBindingAsync(context, prefs, EssentialAction.ASSIST.value, "NothingEnhancer-AssistClean")
                }
            }
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(EssentialAssistantPolicy.SETTING_ASSISTANT),
                false,
                assistantObserver,
            )
        }
    }

    private fun clearEssentialBindingAsync(
        context: Context,
        prefs: Prefs,
        arg: String,
        threadName: String,
        onComplete: () -> Unit = {},
    ) {
        Thread({
            try {
                val identity = Binder.clearCallingIdentity()
                try {
                    context.contentResolver.call(
                        RemotePreferenceProvider.CONTENT_URI,
                        RemotePreferenceProvider.METHOD_CLEAR_ESSENTIAL_APP,
                        arg,
                        null,
                    )
                } finally {
                    Binder.restoreCallingIdentity(identity)
                }
            } catch (_: Throwable) {
            } finally {
                prefs.forceReload()
                onComplete()
            }
        }, threadName).apply { isDaemon = true }.start()
    }

    private fun forceStop(context: Context, intent: Intent): Boolean {
        val name = intent.getStringExtra("package_name") ?: return false
        val user = intent.getIntExtra("user_id", -1)
        if (user < 0 || name.length > 255) return false
        val info = Reflect.callMethod(context.packageManager, "getApplicationInfoAsUser", name, 0, user)
            as? ApplicationInfo ?: return false
        if (!PrivilegedTargets.mayForceStop(name, user, info.uid % 100_000)) return false
        val manager = activityManager ?: return false
        val identity = Binder.clearCallingIdentity()
        try {
            Reflect.callMethod(manager, "forceStopPackage", name, user)
            return true
        } finally { Binder.restoreCallingIdentity(identity) }
    }

    private fun openSearchEngineSettings(context: Context): Boolean = openPrivilegedActivity(
        context,
        Intent()
            .setComponent(ComponentName(MainHook.PKG_UNIVERSAL_SEARCH, SEARCH_ENGINE_SETTINGS_ACTIVITY))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        "Search engine settings",
    )

    private fun openGlyphProgressSettings(context: Context): Boolean = openPrivilegedActivity(
        context,
        Intent(GLYPH_PROGRESS_SETTINGS_ACTION)
            .setPackage(MainHook.PKG_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        "Glyph Progress settings",
    )

    private fun openScreenshotGestureSettings(context: Context): Boolean = openPrivilegedActivity(
        context,
        Intent(SCREENSHOT_GESTURE_SETTINGS_ACTION)
            .setPackage(MainHook.PKG_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        "Screenshot gesture settings",
    )

    private fun openPrivilegedActivity(context: Context, target: Intent, label: String): Boolean {
        val identity = Binder.clearCallingIdentity()
        return try {
            val userId = runCatching {
                Reflect.callStaticMethod(ActivityManager::class.java, "getCurrentUser") as Int
            }.getOrDefault(0)
            val launchedAsUser = runCatching {
                val user = Reflect.callStaticMethod(UserHandle::class.java, "of", userId) as UserHandle
                Reflect.callMethod(context, "startActivityAsUser", target, user)
                true
            }.getOrDefault(false)
            if (launchedAsUser) true else runCatching {
                context.startActivity(target)
                true
            }.getOrDefault(false)
        } catch (_: Throwable) {
            Hooks.log("NothingEnhancer:Framework $label launch failed")
            false
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }
}
