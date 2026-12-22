package com.nothing.enhancer.hooks

import android.app.Notification
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.UserHandle
import android.os.UserManager
import android.service.notification.StatusBarNotification
import com.nothing.enhancer.MainHook
import java.util.concurrent.ConcurrentHashMap

class GlyphProgressHooks : HookModule {
    companion object {
        const val PREF_ENABLED = SettingKeys.GLYPH_PROGRESS_ALL_APPS
        private const val NOTIFICATION_V1_CLASS = "com.nothing.glyphnotification.GlyphNotification"
        private const val NOTIFICATION_V2_CLASS = "com.nothing.glyphnotification.GlyphNotificationV2"
        private const val MANAGER_V2_CLASS = "com.nothing.glyphnotification.GlyphNotificationManagerV2"
        private const val ENABLE_MANAGER_CLASS = "com.nothing.glyphnotification.NotificationControllerEnableManager"
        private const val APP_ENABLE_DB_CLASS = "com.nothing.glyphnotification.db.AppEnableDatabase"
    }

    private data class AppKey(val userId: Int, val packageName: String)

    private val userPackageEnableMap = ConcurrentHashMap<AppKey, Boolean>()
    @Volatile private var dbSynced = false
    private val activeNotifUserId = ThreadLocal<Int?>()

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_GLYPH_NOTIFICATION) return
        val notifV1Class = Reflect.findClassIfExists(NOTIFICATION_V1_CLASS, scope.classLoader)
        val notifV2Class = Reflect.findClassIfExists(NOTIFICATION_V2_CLASS, scope.classLoader) ?: return
        if (notifV1Class != null) hookNotificationV1(notifV1Class, prefs)
        hookNotificationV2(notifV2Class, prefs)
        hookEnableManager(scope.classLoader, notifV2Class, prefs)
        hookManagerV2(scope.classLoader, prefs)
    }

    private fun hookNotificationV1(notifV1Class: Class<*>, prefs: Prefs) {
        val ctor = runCatching {
            notifV1Class.getDeclaredConstructor(StatusBarNotification::class.java)
        }.getOrNull() ?: return

        Hooks.hook(ctor, intercept(after = after@{ param ->
            if (param.hasThrowable()) return@after
            if (!prefs.getBoolean(PREF_ENABLED, false)) return@after
            val self = param.thisObject ?: return@after
            if (Reflect.getBooleanField(self, "isCurrentUser")) return@after
            val sbn = param.args.firstOrNull() as? StatusBarNotification ?: return@after
            if (isSameUserGroup(sbn)) {
                Reflect.setBooleanField(self, "isCurrentUser", true)
            }
        }))
    }

    private fun hookNotificationV2(notifV2Class: Class<*>, prefs: Prefs) {
        val ctor = runCatching {
            notifV2Class.getDeclaredConstructor(StatusBarNotification::class.java)
        }.getOrNull() ?: return

        Hooks.hook(ctor, intercept(after = after@{ param ->
            if (param.hasThrowable()) return@after
            if (!prefs.getBoolean(PREF_ENABLED, false)) return@after

            val self = param.thisObject ?: return@after
            val sbn = param.args.firstOrNull() as? StatusBarNotification ?: return@after
            if (!Reflect.getBooleanField(self, "isCurrentUser") && isSameUserGroup(sbn)) {
                Reflect.setBooleanField(self, "isCurrentUser", true)
            }

            val notification = sbn.notification ?: return@after
            val extras = notification.extras ?: return@after

            val rawProgress = readIntExtra(extras, Notification.EXTRA_PROGRESS)
            val rawMax = readIntExtra(extras, Notification.EXTRA_PROGRESS_MAX)
            val alreadyProgress = Reflect.getBooleanField(self, "isProgressNotification")
            if (alreadyProgress) {
                val current = Reflect.getObjectField(self, "progress") as? Int
                if (rawProgress != null && rawMax != null && rawMax > 0 && rawProgress >= 0 &&
                    (current == null || current !in 0..100)
                ) {
                    Reflect.setObjectField(
                        self,
                        "progress",
                        Integer.valueOf(GlyphProgressPolicy.computePercent(rawProgress, rawMax)),
                    )
                }
                return@after
            }

            val percent = GlyphProgressPolicy.evaluateClassicProgress(
                packageName = sbn.packageName,
                templateName = extras.getString(Notification.EXTRA_TEMPLATE),
                category = notification.category,
                hasMediaSession = extras.containsKey(Notification.EXTRA_MEDIA_SESSION),
                rawProgress = rawProgress,
                rawMax = rawMax,
                indeterminate = readBooleanExtra(extras, Notification.EXTRA_PROGRESS_INDETERMINATE),
            ) ?: return@after

            Reflect.setBooleanField(self, "isProgressNotification", true)
            Reflect.setObjectField(self, "progress", Integer.valueOf(percent))
            Reflect.setBooleanField(self, "hasProgress", true)
        }))
    }

    private fun hookEnableManager(classLoader: ClassLoader, notifV2Class: Class<*>, prefs: Prefs) {
        val managerClass = Reflect.findClassIfExists(ENABLE_MANAGER_CLASS, classLoader) ?: return

        Hooks.methodsIfPresent(managerClass, "readPackageEnabled", intercept(after = after@{ param ->
            if (param.hasThrowable()) return@after
            if (!prefs.getBoolean(PREF_ENABLED, false)) {
                dbSynced = false
                return@after
            }
            val manager = param.thisObject ?: return@after
            syncUserPackageMapFromDb(manager, classLoader)
            @Suppress("UNCHECKED_CAST")
            val resultMap = param.result as? MutableMap<String, Boolean> ?: return@after
            // Keep package enabled in the package-only map if any profile enabled it;
            // exact (userId, packageName) filtering is enforced in isControllerEnable.
            for ((key, enabled) in userPackageEnableMap) {
                if (enabled) resultMap[key.packageName] = true
            }
        }))

        val isEnableV2 = runCatching {
            managerClass.getDeclaredMethod("isControllerEnable", notifV2Class)
        }.getOrNull()
        if (isEnableV2 != null) {
            Hooks.hook(isEnableV2, intercept(before = before@{ param ->
                if (!prefs.getBoolean(PREF_ENABLED, false)) return@before
                val manager = param.thisObject ?: return@before
                val notif = param.args.firstOrNull() ?: return@before
                val pkg = runCatching { Reflect.getObjectField(notif, "packageName") as? String }.getOrNull()
                    ?: return@before
                val userId = runCatching { Reflect.getIntField(notif, "userId") }.getOrDefault(0)
                if (!dbSynced) syncUserPackageMapFromDb(manager, classLoader)
                param.result = isExplicitlyEnabled(manager, userId, pkg)
            }))
        }

        val isEnablePkg = runCatching {
            managerClass.getDeclaredMethod("isControllerEnable", String::class.java, Boolean::class.javaPrimitiveType)
        }.getOrNull()
        if (isEnablePkg != null) {
            Hooks.hook(isEnablePkg, intercept(before = before@{ param ->
                if (!prefs.getBoolean(PREF_ENABLED, false)) return@before
                val legacy = (param.args.getOrNull(1) as? Boolean) == true
                if (legacy) return@before
                val manager = param.thisObject ?: return@before
                val pkg = param.args.firstOrNull() as? String ?: return@before
                if (!dbSynced) syncUserPackageMapFromDb(manager, classLoader)
                val targetUser = activeNotifUserId.get()
                param.result = if (targetUser != null) {
                    isExplicitlyEnabled(manager, targetUser, pkg)
                } else if (userPackageEnableMap.isNotEmpty()) {
                    userPackageEnableMap.entries.any { it.key.packageName == pkg && it.value }
                } else {
                    val map = Reflect.getObjectField(manager, "mPackageEnableMap") as? Map<*, *>
                    map?.get(pkg) == true
                }
            }))
        }
    }

    private fun hookManagerV2(classLoader: ClassLoader, prefs: Prefs) {
        val managerV2Class = Reflect.findClassIfExists(MANAGER_V2_CLASS, classLoader) ?: return

        Hooks.methodsIfPresent(managerV2Class, "onNotificationPosted", intercept(
            before = { param ->
                if (!prefs.getBoolean(PREF_ENABLED, false)) return@intercept
                val notif = param.args.firstOrNull() ?: return@intercept
                val userId = runCatching { Reflect.getIntField(notif, "userId") }.getOrNull()
                if (userId != null) activeNotifUserId.set(userId)
            },
            after = {
                activeNotifUserId.remove()
            },
        ))

        Hooks.methodsIfPresent(managerV2Class, "loadCurrentControllerAppName", intercept(after = after@{ param ->
            if (param.hasThrowable() || param.result != null) return@after
            if (!prefs.getBoolean(PREF_ENABLED, false)) return@after
            val manager = param.thisObject ?: return@after
            val context = runCatching { Reflect.getObjectField(manager, "context") as? Context }.getOrNull()
                ?: return@after
            val activeController = runCatching { Reflect.getObjectField(manager, "mActiveController") }.getOrNull()
                ?: return@after
            val result = runCatching { Reflect.callMethod(activeController, "getCurrentGlyphResult") }.getOrNull()
                ?: return@after
            val pkg = runCatching { Reflect.callMethod(result, "getPackageName") as? String }.getOrNull()
                ?: return@after
            val userId = runCatching { Reflect.callMethod(result, "getUserId") as? Int }.getOrNull()
                ?: return@after
            val appInfo = runCatching {
                Reflect.callMethod(context.packageManager, "getApplicationInfoAsUser", pkg, 0, userId) as? ApplicationInfo
            }.getOrNull() ?: return@after
            val label = runCatching { context.packageManager.getApplicationLabel(appInfo)?.toString() }.getOrNull()
            if (!label.isNullOrBlank()) param.result = label
        }))
    }

    private fun isExplicitlyEnabled(manager: Any, userId: Int, packageName: String): Boolean {
        if (userPackageEnableMap.isNotEmpty()) {
            return userPackageEnableMap[AppKey(userId, packageName)] == true
        }
        val map = runCatching { Reflect.getObjectField(manager, "mPackageEnableMap") as? Map<*, *> }.getOrNull()
        return map?.get(packageName) == true
    }

    private fun syncUserPackageMapFromDb(manager: Any, classLoader: ClassLoader) {
        val context = runCatching { Reflect.getObjectField(manager, "context") as? Context }.getOrNull() ?: return
        val dbClass = Reflect.findClassIfExists(APP_ENABLE_DB_CLASS, classLoader) ?: return
        runCatching {
            val companion = Reflect.getStaticObjectField(dbClass, "Companion") ?: return
            val db = Reflect.callMethod(companion, "getInstance", context) ?: return
            val dao = Reflect.callMethod(db, "appEnableDao") ?: return
            val list = Reflect.callMethod(dao, "getAppEnableList") as? Iterable<*> ?: return
            val fresh = HashMap<AppKey, Boolean>()
            for (entity in list) {
                if (entity == null) continue
                val pkg = Reflect.callMethod(entity, "getPackageName") as? String ?: continue
                val uid = Reflect.callMethod(entity, "getUserId") as? Int ?: 0
                val enabled = Reflect.callMethod(entity, "getEnable") as? Boolean ?: false
                fresh[AppKey(uid, pkg)] = enabled
            }
            userPackageEnableMap.clear()
            userPackageEnableMap.putAll(fresh)
            dbSynced = true
        }
    }

    private fun isSameUserGroup(sbn: StatusBarNotification): Boolean {
        val notifUser = runCatching { sbn.user }.getOrNull()
        val app = Hooks.application?.get()
        if (notifUser != null && app != null) {
            val profiles = runCatching {
                app.getSystemService(UserManager::class.java)?.userProfiles
            }.getOrNull()
            if (!profiles.isNullOrEmpty()) {
                return notifUser in profiles
            }
        }
        val uid = runCatching { Reflect.callMethod(sbn, "getUserId") as? Int }.getOrNull() ?: return false
        return uid >= 0
    }

    @Suppress("DEPRECATION")
    private fun readIntExtra(extras: Bundle, key: String): Int? = when (val value = extras.get(key)) {
        is Int -> value
        is Number -> value.toInt()
        else -> null
    }

    @Suppress("DEPRECATION")
    private fun readBooleanExtra(extras: Bundle, key: String): Boolean = when (val value = extras.get(key)) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        else -> false
    }
}
