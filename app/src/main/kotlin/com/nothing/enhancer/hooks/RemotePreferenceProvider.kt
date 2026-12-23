package com.nothing.enhancer.hooks

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.LauncherApps
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.os.UserManager
import com.nothing.enhancer.MainHook
import org.json.JSONObject

class RemotePreferenceProvider : ContentProvider(), SharedPreferences.OnSharedPreferenceChangeListener {
    companion object {
        const val AUTHORITY = "com.nothing.enhancer.provider"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY/prefs")
        const val METHOD_GET_ALL = "get_all"
        const val METHOD_SET_SEARCH_CATALOG = "set_search_catalog"
        const val METHOD_CLEAR_ESSENTIAL_APP = "clear_essential_app"
        const val METHOD_DISABLE_GLYPH_TOY_SCHEDULE = "disable_glyph_toy_schedule"
        const val SEARCH_CATALOG_KEY = "_essential_search_catalog"
        private val PUBLIC_KEYS = SettingKeys.publicKeys

        fun getDeviceProtectedPrefs(context: Context): SharedPreferences = SettingsStore.open(context)

        internal fun isEssentialAppAvailable(context: Context, packageName: String, userId: Int): Boolean {
            val launcherApps = runCatching { context.getSystemService(LauncherApps::class.java) }.getOrNull()
            if (userId == 0) {
                if (launcherApps != null) {
                    val mine = runCatching { launcherApps.getActivityList(packageName, Process.myUserHandle()) }.getOrNull()
                    if (!mine.isNullOrEmpty()) return true
                }
                return runCatching { context.packageManager.getLaunchIntentForPackage(packageName) != null }.getOrDefault(false)
            }
            if (launcherApps == null) return true
            val profile = runCatching { launcherApps.profiles.firstOrNull { it.hashCode() == userId } }.getOrNull()
                ?: return false
            val userManager = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()
            if (userManager != null) {
                val quiet = runCatching { userManager.isQuietModeEnabled(profile) }.getOrDefault(false)
                val unlocked = runCatching { userManager.isUserUnlocked(profile) }.getOrDefault(true)
                if (quiet || !unlocked) return true
            }
            return runCatching { launcherApps.getActivityList(packageName, profile).isNotEmpty() }.getOrDefault(true)
        }

        internal fun pruneRemovedEssentialApps(
            context: Context,
            shared: SharedPreferences,
            targetBinding: EssentialBinding? = null,
        ): Boolean {
            val userManager = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()
            if (userManager != null && !runCatching { userManager.isUserUnlocked }.getOrDefault(true)) return false
            val stale = EssentialBindingCleaner.staleGestureKeys(
                stored = shared.all,
                targetAction = targetBinding?.action,
                targetPackage = targetBinding?.packageName,
                targetUserId = targetBinding?.takeIf { it.action == EssentialAction.LAUNCH }?.profileUserId,
                isAssistantAvailable = { EssentialAssistantPolicy.isConfigured(context) },
            ) { pkg, uid -> isEssentialAppAvailable(context, pkg, uid) }
            if (stale.isEmpty()) return false
            val editor = shared.edit()
            for (key in stale) editor.putString(key, EssentialAction.NONE.value)
            editor.apply()
            return true
        }
    }

    private var prefs: SharedPreferences? = null

    private fun enforceCaller(catalog: Boolean = false) {
        val ctx = context ?: throw SecurityException("Provider unavailable")
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid() || uid == Process.SYSTEM_UID) return
        val allowed = if (catalog) setOf(MainHook.PKG_LAUNCHER)
            else setOf(
                MainHook.PKG_SYSTEMUI,
                MainHook.PKG_LAUNCHER,
                MainHook.PKG_UNIVERSAL_SEARCH,
                MainHook.PKG_BLUETOOTH,
                MainHook.PKG_GLYPH_NOTIFICATION,
            )
        if (ctx.packageManager.getPackagesForUid(uid)?.any { it in allowed } == true) return
        throw SecurityException("Caller not authorized")
    }

    private fun enforceEssentialReset() {
        val ctx = context ?: throw SecurityException("Provider unavailable")
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid() || uid == Process.SYSTEM_UID) return
        if (ctx.packageManager.getPackagesForUid(uid)?.any { it == MainHook.PKG_SYSTEMUI } == true) return
        throw SecurityException("Caller not authorized")
    }

    private fun enforceSystemCaller() {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid() || uid == Process.SYSTEM_UID) return
        throw SecurityException("Caller not authorized")
    }

    private fun settings(): SharedPreferences = getDeviceProtectedPrefs(requireNotNull(context))

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        prefs = getDeviceProtectedPrefs(ctx).also { it.registerOnSharedPreferenceChangeListener(this) }
        return true
    }

    override fun shutdown() {
        prefs?.unregisterOnSharedPreferenceChangeListener(this)
        super.shutdown()
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        if (key != null && key !in PUBLIC_KEYS) return
        context?.contentResolver?.notifyChange(CONTENT_URI, null)
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        when (method) {
            METHOD_GET_ALL -> {
                enforceCaller()
                val shared = settings()
                val ctx = context
                if (ctx != null && runCatching { pruneRemovedEssentialApps(ctx, shared) }.getOrDefault(false)) {
                    if (Binder.getCallingUid() != Process.SYSTEM_UID) {
                        runCatching { ctx.sendBroadcast(Intent("com.nothing.enhancer.PREFERENCES_CHANGED").setPackage("android")) }
                    }
                }
                return Bundle().apply {
                    for ((key, value) in shared.all) {
                        if (key !in PUBLIC_KEYS) continue
                        when (value) {
                            is Boolean -> putBoolean(key, value)
                            is Int -> putInt(key, value)
                            is Long -> putLong(key, value)
                            is Float -> putFloat(key, value)
                            is String -> putString(key, value)
                        }
                    }
                }
            }
            METHOD_CLEAR_ESSENTIAL_APP -> {
                enforceEssentialReset()
                val raw = arg ?: return null
                val target = EssentialBinding.parse(
                    if (raw == EssentialAction.ASSIST.value || raw.startsWith("launch:")) raw else "launch:$raw",
                )
                if (target.action != EssentialAction.LAUNCH && target.action != EssentialAction.ASSIST) return null
                val ctx = context ?: return null
                val cleared = pruneRemovedEssentialApps(ctx, settings(), target)
                if (cleared) {
                    runCatching { ctx.sendBroadcast(Intent("com.nothing.enhancer.PREFERENCES_CHANGED").setPackage("android")) }
                }
                return Bundle().apply { putBoolean("cleared", cleared) }
            }
            METHOD_DISABLE_GLYPH_TOY_SCHEDULE -> {
                enforceSystemCaller()
                val shared = settings()
                val wasEnabled = shared.getBoolean(SettingKeys.GLYPH_TOY_AOD_SCHEDULE, false)
                if (wasEnabled) {
                    shared.edit().putBoolean(SettingKeys.GLYPH_TOY_AOD_SCHEDULE, false).apply()
                }
                return Bundle().apply { putBoolean("disabled", wasEnabled) }
            }
            METHOD_SET_SEARCH_CATALOG -> {
                enforceCaller(catalog = true)
                val text = arg ?: return null
                require(text.length <= 65_536) { "Catalog too large" }
                val catalog = JSONObject(text)
                require(catalog.length() == 2) { "Invalid catalog" }
                for (group in listOf("types", "apps")) {
                    val entries = catalog.getJSONObject(group)
                    require(entries.length() <= 512) { "Too many catalog entries" }
                    for (key in entries.keys()) {
                        require(key.length <= 256 && entries.get(key) is String &&
                            entries.getString(key).length <= 256) { "Invalid catalog entry" }
                    }
                }
                val shared = settings()
                if (shared.all[SEARCH_CATALOG_KEY] != text) shared.edit().putString(SEARCH_CATALOG_KEY, text).apply()
                return Bundle().apply { putBoolean("success", true) }
            }
            else -> {
                enforceCaller()
                return null
            }
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        enforceCaller()
        return null
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")
}
