package com.nothing.enhancer.hooks

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.VersionedPackage
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import com.nothing.enhancer.MainHook
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.WeakHashMap
import java.util.concurrent.Executors

class GlyphProgressSettingsHooks : HookModule {
    companion object {
        const val PREF_ENABLED = SettingKeys.GLYPH_PROGRESS_ALL_APPS
        private const val CONTROLLER_CLASS = "com.nothing.settings.glyphs.progress.GlyphProgressController"
        private const val PREFERENCE_CLASS = "androidx.preference.Preference"
        private const val PREFERENCE_GROUP_CLASS = "androidx.preference.PreferenceGroup"
        private const val PREFERENCE_CATEGORY_CLASS = "androidx.preference.PreferenceCategory"
        private const val TWO_STATE_PREFERENCE_CLASS = "androidx.preference.TwoStatePreference"
        private const val APP_SWITCH_PREFERENCE_CLASS = "com.android.settingslib.widget.AppSwitchPreference"
        private const val ICON_CACHE_CLASS = "q6.f"
        private const val GLYPH_LISTENER_CLASS = "com.nothing.glyphnotification.GlyphNotificationListenerService"

        const val KEY_OTHER_CATEGORY = "nt_glyphs_progress_other_apps"
        const val KEY_SEE_OTHER = "see_other_glyph_progress_apps"
        const val KEY_OTHER_APP_PREFIX = "ne_glyph_other_"

        private val APP_ENABLE_URI: Uri =
            Uri.parse("content://com.nothing.glyphnotification.app_enable/app_enable")
    }

    private data class AppKey(val userId: Int, val packageName: String)

    private data class DbRow(
        val id: Int,
        val userId: Int,
        val packageName: String,
        val enable: Boolean,
    )

    private data class OtherApp(
        val packageName: String,
        val userId: Int,
        val uid: Int,
        val enabled: Boolean,
        val label: String,
        val icon: Drawable?,
    ) {
        val key: AppKey get() = AppKey(userId, packageName)
    }

    private class ControllerState {
        var screen: Any? = null
        var otherCategory: Any? = null
        var seeOtherPref: Any? = null
        var expanded: Boolean = false
        @Volatile var otherApps: List<OtherApp> = emptyList()
        @Volatile var dbRowsByKey: MutableMap<AppKey, DbRow> = mutableMapOf()
        @Volatile var loadedOtherApps: Boolean = false
    }

    private val states = WeakHashMap<Any, ControllerState>()
    private val dbExecutor by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "NothingEnhancer-GlyphProgressDb").apply { isDaemon = true }
        }
    }

    private fun stateFor(controller: Any): ControllerState = synchronized(states) {
        states.getOrPut(controller) { ControllerState() }
    }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SETTINGS) return
        val controllerClass = Reflect.findClassIfExists(CONTROLLER_CLASS, scope.classLoader) ?: return
        val api = resolvePreferenceApi(scope.classLoader) ?: return

        Hooks.methodsIfPresent(controllerClass, "displayPreference", intercept(after = after@{ param ->
            if (param.hasThrowable()) return@after
            val controller = param.thisObject ?: return@after
            val screen = param.args.firstOrNull() ?: return@after
            val state = stateFor(controller)
            state.screen = screen
            if (!prefs.getBoolean(PREF_ENABLED, false)) return@after
            ensurePreferencesAttached(controller, state, screen, api)
        }))

        Hooks.methodsIfPresent(controllerClass, "getGlyphProgressData", intercept(after = after@{ param ->
            if (param.hasThrowable()) return@after
            if (!prefs.getBoolean(PREF_ENABLED, false)) return@after
            val controller = param.thisObject ?: return@after
            loadOtherApps(controller, stateFor(controller))
        }))

        Hooks.methodsIfPresent(controllerClass, "updateAppsUI", intercept(after = after@{ param ->
            if (param.hasThrowable()) return@after
            val controller = param.thisObject ?: return@after
            val state = stateFor(controller)
            if (!prefs.getBoolean(PREF_ENABLED, false)) {
                state.seeOtherPref?.let { api.setVisible(it, false) }
                state.otherCategory?.let { api.setVisible(it, false) }
                return@after
            }
            val screen = state.screen ?: return@after
            ensurePreferencesAttached(controller, state, screen, api)
            if (!state.loadedOtherApps) {
                loadOtherApps(controller, state)
            }
            updateOtherAppsUi(controller, state, api)
        }))

        Hooks.methodsIfPresent(controllerClass, "onDestroy", intercept(after = { param ->
            val controller = param.thisObject ?: return@intercept
            synchronized(states) { states.remove(controller) }
        }))
    }

    private fun ensurePreferencesAttached(
        controller: Any,
        state: ControllerState,
        screen: Any,
        api: PreferenceApi,
    ) {
        val context = contextOf(controller) ?: return
        val appListGroup = runCatching { Reflect.getObjectField(controller, "appListPrefGroup") }.getOrNull()
        val footer = runCatching { Reflect.getObjectField(controller, "footerPreference") }.getOrNull()
        val baseOrder = appListGroup?.let { api.getOrder(it) } ?: 2

        val otherCategory = state.otherCategory
            ?: api.findPreference(screen, KEY_OTHER_CATEGORY)
            ?: api.newPreferenceCategory(context).also { category ->
                api.setKey(category, KEY_OTHER_CATEGORY)
                api.setTitle(
                    category,
                    resolveString(context, "app_dual_other_app_title", GlyphProgressPolicy.OTHER_APPS_FALLBACK_TITLE),
                )
                api.setOrder(category, baseOrder + 1)
                api.setVisible(category, false)
                api.addPreference(screen, category)
            }
        state.otherCategory = otherCategory

        val seeOther = state.seeOtherPref
            ?: api.findPreference(screen, KEY_SEE_OTHER)
            ?: api.newPreference(context).also { pref ->
                api.setKey(pref, KEY_SEE_OTHER)
                api.setTitle(
                    pref,
                    resolveString(context, "app_dual_see_other_app_title", GlyphProgressPolicy.SEE_OTHER_FALLBACK_TITLE),
                )
                resolveDrawable(context, "ic_chevron_right_24dp")?.let { api.setIcon(pref, it) }
                api.setOrder(pref, baseOrder + 2)
                api.setVisible(pref, false)
                api.setOnClickListener(pref) {
                    state.expanded = true
                    api.setVisible(pref, false)
                    api.setVisible(otherCategory, true)
                    true
                }
                api.addPreference(screen, pref)
            }
        state.seeOtherPref = seeOther

        if (footer != null) {
            api.setOrder(footer, baseOrder + 3)
        }
    }

    private fun loadOtherApps(controller: Any, state: ControllerState) {
        val context = contextOf(controller) ?: return
        val pm = packageManagerOf(controller, context)
        val currentUserId = myUserId()
        val dbRows = readDbRows(controller)
        val profiles = queryUserProfiles(context, currentUserId)

        val apps = mutableListOf<OtherApp>()
        val seen = HashSet<AppKey>()
        for ((profileUserId, userHandle) in profiles) {
            val installed = queryInstalledPackagesForUser(pm, profileUserId, currentUserId)
            for (pkgInfo in installed) {
                val pkg = pkgInfo.packageName ?: continue
                val appInfo = pkgInfo.applicationInfo ?: continue
                val appKey = AppKey(profileUserId, pkg)
                if (!seen.add(appKey)) continue
                val inDb = dbRows.containsKey(appKey)
                if (!GlyphProgressPolicy.isEligibleOtherApp(
                        packageName = pkg,
                        userId = profileUserId,
                        currentUserId = currentUserId,
                        requestedPermissions = pkgInfo.requestedPermissions,
                        existingInDb = inDb,
                    )
                ) continue
                val label = runCatching { pm.getApplicationLabel(appInfo)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg
                val icon = loadAppIcon(context, pm, appInfo, userHandle)
                apps.add(
                    OtherApp(
                        packageName = pkg,
                        userId = profileUserId,
                        uid = appInfo.uid,
                        enabled = appInfo.enabled,
                        label = label,
                        icon = icon,
                    ),
                )
            }
        }

        apps.sortWith(compareBy<OtherApp>({ it.label.lowercase() }, { it.userId }, { it.packageName }))
        synchronized(state) {
            state.dbRowsByKey = dbRows.toMutableMap()
            state.otherApps = apps
            state.loadedOtherApps = true
        }
    }

    private fun updateOtherAppsUi(controller: Any, state: ControllerState, api: PreferenceApi) {
        val context = contextOf(controller) ?: return
        val otherCategory = state.otherCategory ?: return
        val seeOther = state.seeOtherPref ?: return
        val currentUserId = myUserId()

        removeNonBuiltinFromTopCategory(controller, currentUserId, api)

        val mainSwitch = runCatching { Reflect.getObjectField(controller, "mainProgressSwitch") }.getOrNull()
        val mainChecked = mainSwitch?.let { api.isChecked(it) } ?: false

        val snapshotApps: List<OtherApp>
        val snapshotRows: Map<AppKey, DbRow>
        synchronized(state) {
            snapshotApps = state.otherApps
            snapshotRows = state.dbRowsByKey.toMap()
        }

        if (snapshotApps.isEmpty()) {
            api.setVisible(seeOther, false)
            api.setVisible(otherCategory, false)
            return
        }

        val activeKeys = HashSet<String>(snapshotApps.size)
        for ((index, app) in snapshotApps.withIndex()) {
            val prefKey = "${KEY_OTHER_APP_PREFIX}${app.userId}_${app.packageName}"
            activeKeys.add(prefKey)

            val existing = api.findPreference(otherCategory, prefKey)
            val pref = existing ?: api.newAppSwitchPreference(context).also { created ->
                api.setKey(created, prefKey)
                api.setTitle(created, app.label)
                app.icon?.let { api.setIcon(created, it) }
                api.setOrder(created, index)
                api.setOnChangeListener(created) { newValue ->
                    val checked = (newValue as? Boolean) ?: return@setOnChangeListener false
                    onOtherAppToggled(controller, state, created, app, currentUserId, checked, api)
                    false
                }
                api.addPreference(otherCategory, created)
            }

            val pkgEnabled = isPackageEnabledForUser(controller, app, currentUserId)
            val row = snapshotRows[app.key]
            val pkgAllowed = row != null && row.enable && isPackageAllowedForUser(controller, app, currentUserId)
            val rowInteractive = mainChecked && pkgEnabled

            api.setChecked(pref, rowInteractive && pkgAllowed)
            api.setEnabled(pref, rowInteractive)
        }

        val count = api.getPreferenceCount(otherCategory)
        if (count > activeKeys.size) {
            for (i in count - 1 downTo 0) {
                val child = api.getPreference(otherCategory, i) ?: continue
                val childKey = api.getKey(child)
                if (childKey != null && childKey !in activeKeys) {
                    api.removePreference(otherCategory, child)
                }
            }
        }

        if (state.expanded) {
            api.setVisible(seeOther, false)
            api.setVisible(otherCategory, true)
        } else {
            api.setVisible(seeOther, true)
            api.setVisible(otherCategory, false)
        }
    }

    private fun removeNonBuiltinFromTopCategory(controller: Any, currentUserId: Int, api: PreferenceApi) {
        val topCategory = runCatching { Reflect.getObjectField(controller, "appListPrefGroup") }.getOrNull() ?: return
        val appListMap = runCatching { Reflect.getObjectField(controller, "appListMap") as? Map<*, *> }.getOrNull()
            ?: return
        for ((idObj, entry) in appListMap) {
            if (entry == null) continue
            val pkg = readAppDataPackage(entry) ?: continue
            val uid = readAppDataInt(entry, "d", "getUserId") ?: currentUserId
            if (GlyphProgressPolicy.isBuiltinEntry(pkg, uid, currentUserId)) continue
            val key = idObj?.toString() ?: continue
            val pref = api.findPreference(topCategory, key) ?: continue
            api.removePreference(topCategory, pref)
        }
    }

    private fun onOtherAppToggled(
        controller: Any,
        state: ControllerState,
        pref: Any,
        app: OtherApp,
        currentUserId: Int,
        checked: Boolean,
        api: PreferenceApi,
    ) {
        val context = contextOf(controller) ?: return
        api.setChecked(pref, checked)

        synchronized(state) {
            val prev = state.dbRowsByKey[app.key]
            state.dbRowsByKey[app.key] = DbRow(prev?.id ?: -1, app.userId, app.packageName, checked)
        }

        if (checked) {
            allowPackageForUser(controller, app, currentUserId)
        }

        dbExecutor.execute {
            persistToggle(context, state, app.packageName, app.userId, checked)
        }
    }

    private fun persistToggle(
        context: Context,
        state: ControllerState,
        packageName: String,
        userId: Int,
        enable: Boolean,
    ) {
        runCatching {
            val resolver = context.contentResolver
            val key = AppKey(userId, packageName)
            val cachedId = synchronized(state) { state.dbRowsByKey[key]?.id }
            val existingId = cachedId?.takeIf { it > 0 }
                ?: findExistingRowId(context, userId, packageName)
            val values = ContentValues().apply {
                put("package_name", packageName)
                put("user_id", userId)
                put("enable", enable)
            }
            if (existingId != null && existingId > 0) {
                val targetUri = Uri.withAppendedPath(APP_ENABLE_URI, existingId.toString())
                resolver.update(targetUri, values, null, null)
                synchronized(state) {
                    val latest = state.dbRowsByKey[key]
                    state.dbRowsByKey[key] = DbRow(existingId, userId, packageName, latest?.enable ?: enable)
                }
            } else {
                val inserted = resolver.insert(APP_ENABLE_URI, values)
                val newId = inserted?.lastPathSegment?.toIntOrNull()
                if (newId != null && newId > 0) {
                    synchronized(state) {
                        val latest = state.dbRowsByKey[key]
                        state.dbRowsByKey[key] = DbRow(newId, userId, packageName, latest?.enable ?: enable)
                    }
                }
            }
        }.onFailure { error ->
            Hooks.unavailable("GlyphProgressSettings", "persistToggle", error)
        }
    }

    private fun findExistingRowId(context: Context, userId: Int, packageName: String): Int? = runCatching {
        context.contentResolver.query(APP_ENABLE_URI, null, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex("id")
            val userIdx = cursor.getColumnIndex("user_id")
            val pkgIdx = cursor.getColumnIndex("package_name")
            if (idIdx < 0 || pkgIdx < 0) return@use null
            while (cursor.moveToNext()) {
                val rowUser = if (userIdx >= 0) cursor.getInt(userIdx) else 0
                if (rowUser == userId && cursor.getString(pkgIdx) == packageName) {
                    return@use cursor.getInt(idIdx)
                }
            }
            null
        }
    }.getOrNull()

    private fun readDbRows(controller: Any): Map<AppKey, DbRow> {
        val result = mutableMapOf<AppKey, DbRow>()
        val map = runCatching { Reflect.getObjectField(controller, "appListMap") as? Map<*, *> }.getOrNull()
            ?: return result
        for ((_, entry) in map) {
            if (entry == null) continue
            val pkg = readAppDataPackage(entry) ?: continue
            val id = readAppDataInt(entry, "b", "getId") ?: continue
            val userId = readAppDataInt(entry, "d", "getUserId") ?: 0
            val enableInt = readAppDataInt(entry, "a", "getEnable") ?: 0
            val key = AppKey(userId, pkg)
            result[key] = DbRow(id = id, userId = userId, packageName = pkg, enable = enableInt == 1)
        }
        return result
    }

    private fun readAppDataPackage(entry: Any): String? =
        runCatching { Reflect.callMethod(entry, "c") as? String }.getOrNull()
            ?: runCatching { Reflect.callMethod(entry, "getPackageName") as? String }.getOrNull()

    private fun readAppDataInt(entry: Any, obfuscated: String, fallback: String): Int? =
        runCatching { Reflect.callMethod(entry, obfuscated) as? Int }.getOrNull()
            ?: runCatching { Reflect.callMethod(entry, fallback) as? Int }.getOrNull()

    private fun isPackageEnabledForUser(controller: Any, app: OtherApp, currentUserId: Int): Boolean {
        if (app.userId == currentUserId) {
            return runCatching {
                Reflect.callMethod(controller, "isPackageEnabled", app.packageName) as? Boolean
            }.getOrNull() ?: app.enabled
        }
        return app.enabled
    }

    private fun isPackageAllowedForUser(controller: Any, app: OtherApp, currentUserId: Int): Boolean {
        if (app.userId == currentUserId) {
            return runCatching {
                Reflect.callMethod(controller, "isPackageAllowed", app.packageName) as? Boolean
            }.getOrNull() ?: true
        }
        return runCatching {
            val nmBack = Reflect.getObjectField(controller, "nmBack") ?: return true
            val component = ComponentName(GlyphProgressPolicy.SELF_PACKAGE, GLYPH_LISTENER_CLASS)
            val filter = Reflect.callMethod(nmBack, "C", component, currentUserId) ?: return true
            Reflect.callMethod(filter, "isPackageAllowed", VersionedPackage(app.packageName, app.uid)) as? Boolean
                ?: true
        }.getOrDefault(true)
    }

    private fun allowPackageForUser(controller: Any, app: OtherApp, currentUserId: Int) {
        if (app.userId == currentUserId) {
            runCatching {
                Reflect.callMethod(controller, "allowGlyphProgressReadNotificationPackage", app.packageName)
            }
            return
        }
        runCatching {
            val nmBack = Reflect.getObjectField(controller, "nmBack") ?: return
            val component = ComponentName(GlyphProgressPolicy.SELF_PACKAGE, GLYPH_LISTENER_CLASS)
            val filter = Reflect.callMethod(nmBack, "C", component, currentUserId) ?: return
            Reflect.callMethod(filter, "removePackage", VersionedPackage(app.packageName, app.uid))
            Reflect.callMethod(nmBack, "e0", component, currentUserId, filter)
        }
    }

    private fun contextOf(controller: Any): Context? =
        runCatching { Reflect.getObjectField(controller, "mContext") as? Context }.getOrNull()

    private fun packageManagerOf(controller: Any, context: Context): PackageManager =
        runCatching { Reflect.getObjectField(controller, "pm") as? PackageManager }.getOrNull()
            ?: context.packageManager

    private fun queryUserProfiles(context: Context, currentUserId: Int): List<Pair<Int, UserHandle>> {
        val profiles = runCatching {
            context.getSystemService(UserManager::class.java)?.userProfiles
        }.getOrNull()
        if (!profiles.isNullOrEmpty()) {
            return profiles.map { handle -> userIdOf(handle) to handle }.distinctBy { it.first }
        }
        val selfHandle = runCatching {
            Reflect.callStaticMethod(UserHandle::class.java, "of", currentUserId) as? UserHandle
        }.getOrNull() ?: Process.myUserHandle()
        return listOf(currentUserId to selfHandle)
    }

    @Suppress("DEPRECATION", "UNCHECKED_CAST")
    private fun queryInstalledPackagesForUser(
        pm: PackageManager,
        userId: Int,
        currentUserId: Int,
    ): List<PackageInfo> {
        val asUser = runCatching {
            Reflect.callMethod(pm, "getInstalledPackagesAsUser", PackageManager.GET_PERMISSIONS, userId) as? List<PackageInfo>
        }.getOrNull()
        if (asUser != null) return asUser
        if (userId != currentUserId) return emptyList()
        return runCatching { pm.getInstalledPackages(PackageManager.GET_PERMISSIONS) }.getOrDefault(emptyList())
    }

    private fun loadAppIcon(
        context: Context,
        pm: PackageManager,
        appInfo: ApplicationInfo,
        userHandle: UserHandle,
    ): Drawable? = runCatching {
        val unbadged = appInfo.loadUnbadgedIcon(pm)
        val badged = runCatching { pm.getUserBadgedIcon(unbadged, userHandle) }.getOrDefault(unbadged)
        runCatching {
            val cacheClass = Reflect.findClassIfExists(ICON_CACHE_CLASS, context.classLoader)
            val cache = cacheClass?.let { Reflect.callStaticMethod(it, "h", context) }
            cache?.let { Reflect.callMethod(it, "l", badged) as? Drawable }
        }.getOrNull() ?: badged
    }.getOrNull()

    private fun userIdOf(handle: UserHandle): Int = runCatching {
        Reflect.callMethod(handle, "getIdentifier") as? Int
    }.getOrNull() ?: handle.hashCode()

    private fun myUserId(): Int = runCatching {
        Reflect.callStaticMethod(UserHandle::class.java, "myUserId") as? Int
    }.getOrNull() ?: 0

    private fun resolveString(context: Context, resName: String, fallback: String): String = runCatching {
        val id = context.resources.getIdentifier(resName, "string", context.packageName)
        if (id != 0) context.getString(id) else fallback
    }.getOrDefault(fallback)

    private fun resolveDrawable(context: Context, resName: String): Drawable? = runCatching {
        val id = context.resources.getIdentifier(resName, "drawable", context.packageName)
        if (id != 0) context.getDrawable(id) else null
    }.getOrNull()

    private class PreferenceApi(
        private val prefClass: Class<*>,
        private val categoryClass: Class<*>,
        private val appSwitchClass: Class<*>,
        private val setKeyMethod: Method,
        private val setTitleMethod: Method,
        private val setIconMethod: Method,
        private val setOrderMethod: Method,
        private val getOrderMethod: Method,
        private val setEnabledMethod: Method,
        private val setVisibleMethod: Method,
        private val getKeyMethod: Method,
        private val setClickListenerMethod: Method,
        private val clickListenerInterface: Class<*>,
        private val setChangeListenerMethod: Method,
        private val changeListenerInterface: Class<*>,
        private val setCheckedMethod: Method,
        private val isCheckedMethod: Method,
        private val addPrefMethod: Method,
        private val removePrefMethod: Method,
        private val findPrefMethod: Method,
        private val getPrefCountMethod: Method?,
        private val getPrefAtMethod: Method?,
    ) {
        fun newPreference(context: Context): Any =
            prefClass.getConstructor(Context::class.java).newInstance(context)

        fun newPreferenceCategory(context: Context): Any =
            categoryClass.getConstructor(Context::class.java).newInstance(context)

        fun newAppSwitchPreference(context: Context): Any =
            appSwitchClass.getConstructor(Context::class.java).newInstance(context)

        fun setKey(pref: Any, key: String) { setKeyMethod.invoke(pref, key) }
        fun setTitle(pref: Any, title: CharSequence) { setTitleMethod.invoke(pref, title) }
        fun setIcon(pref: Any, icon: Drawable) { setIconMethod.invoke(pref, icon) }
        fun setOrder(pref: Any, order: Int) { setOrderMethod.invoke(pref, order) }
        fun getOrder(pref: Any): Int = (getOrderMethod.invoke(pref) as? Int) ?: 0
        fun setEnabled(pref: Any, enabled: Boolean) { setEnabledMethod.invoke(pref, enabled) }
        fun setVisible(pref: Any, visible: Boolean) { setVisibleMethod.invoke(pref, visible) }
        fun getKey(pref: Any): String? = getKeyMethod.invoke(pref) as? String
        fun setChecked(pref: Any, checked: Boolean) { setCheckedMethod.invoke(pref, checked) }
        fun isChecked(pref: Any): Boolean = (isCheckedMethod.invoke(pref) as? Boolean) ?: false
        fun addPreference(group: Any, pref: Any) { addPrefMethod.invoke(group, pref) }
        fun removePreference(group: Any, pref: Any) { removePrefMethod.invoke(group, pref) }
        fun findPreference(group: Any, key: CharSequence): Any? = findPrefMethod.invoke(group, key)

        fun getPreferenceCount(group: Any): Int =
            (getPrefCountMethod?.invoke(group) as? Int) ?: 0

        fun getPreference(group: Any, index: Int): Any? =
            getPrefAtMethod?.invoke(group, index)

        fun setOnClickListener(pref: Any, handler: (Any?) -> Boolean) {
            val proxy = Proxy.newProxyInstance(
                clickListenerInterface.classLoader,
                arrayOf(clickListenerInterface),
            ) { _, method, args ->
                if (method.name == "onPreferenceClick") handler(args?.firstOrNull()) else null
            }
            setClickListenerMethod.invoke(pref, proxy)
        }

        fun setOnChangeListener(pref: Any, handler: (Any?) -> Boolean) {
            val proxy = Proxy.newProxyInstance(
                changeListenerInterface.classLoader,
                arrayOf(changeListenerInterface),
            ) { _, method, args ->
                if (method.name == "onPreferenceChange") handler(args?.getOrNull(1)) else null
            }
            setChangeListenerMethod.invoke(pref, proxy)
        }
    }

    private fun resolvePreferenceApi(loader: ClassLoader): PreferenceApi? {
        val prefClass = Reflect.findClassIfExists(PREFERENCE_CLASS, loader) ?: return null
        val groupClass = Reflect.findClassIfExists(PREFERENCE_GROUP_CLASS, loader) ?: return null
        val categoryClass = Reflect.findClassIfExists(PREFERENCE_CATEGORY_CLASS, loader) ?: return null
        val twoStateClass = Reflect.findClassIfExists(TWO_STATE_PREFERENCE_CLASS, loader) ?: return null
        val appSwitchClass = Reflect.findClassIfExists(APP_SWITCH_PREFERENCE_CLASS, loader) ?: return null

        val setKey = findMethod(prefClass, listOf("setKey", "T0"), String::class.java) ?: return null
        val setTitle = findMethod(prefClass, listOf("setTitle", "i1"), CharSequence::class.java) ?: return null
        val setIcon = findMethod(prefClass, listOf("setIcon", "Q0"), Drawable::class.java) ?: return null
        val setOrder = findMethod(prefClass, listOf("setOrder", "Y0"), Int::class.javaPrimitiveType!!) ?: return null
        val getOrder = findMethod(prefClass, listOf("getOrder", "L")) ?: return null
        val setEnabled = findMethod(prefClass, listOf("setEnabled", "M0"), Boolean::class.javaPrimitiveType!!) ?: return null
        val setVisible = findMethod(prefClass, listOf("setVisible"), Boolean::class.javaPrimitiveType!!) ?: return null
        val getKey = findMethod(prefClass, listOf("getKey")) ?: return null

        val setClick = findListenerSetter(prefClass, "onPreferenceClick") ?: return null
        val setChange = findListenerSetter(prefClass, "onPreferenceChange") ?: return null

        val setChecked = findMethod(twoStateClass, listOf("setChecked", "s1"), Boolean::class.javaPrimitiveType!!) ?: return null
        val isChecked = findMethod(twoStateClass, listOf("isChecked")) ?: return null

        val addPref = findMethod(groupClass, listOf("addPreference", "s1"), prefClass) ?: return null
        val removePref = findMethod(groupClass, listOf("removePreference", "C1"), prefClass) ?: return null
        val findPref = findMethod(groupClass, listOf("findPreference", "t1"), CharSequence::class.java) ?: return null
        val getCount = findMethod(groupClass, listOf("getPreferenceCount", "x1"))
        val getAt = findMethod(groupClass, listOf("getPreference", "w1"), Int::class.javaPrimitiveType!!)

        return PreferenceApi(
            prefClass = prefClass,
            categoryClass = categoryClass,
            appSwitchClass = appSwitchClass,
            setKeyMethod = setKey,
            setTitleMethod = setTitle,
            setIconMethod = setIcon,
            setOrderMethod = setOrder,
            getOrderMethod = getOrder,
            setEnabledMethod = setEnabled,
            setVisibleMethod = setVisible,
            getKeyMethod = getKey,
            setClickListenerMethod = setClick,
            clickListenerInterface = setClick.parameterTypes[0],
            setChangeListenerMethod = setChange,
            changeListenerInterface = setChange.parameterTypes[0],
            setCheckedMethod = setChecked,
            isCheckedMethod = isChecked,
            addPrefMethod = addPref,
            removePrefMethod = removePref,
            findPrefMethod = findPref,
            getPrefCountMethod = getCount,
            getPrefAtMethod = getAt,
        )
    }

    private fun findMethod(type: Class<*>, names: List<String>, vararg params: Class<*>): Method? {
        for (name in names) {
            val found = runCatching { Reflect.method(type, name, *params) }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    private fun findListenerSetter(prefClass: Class<*>, callbackMethodName: String): Method? {
        for (method in prefClass.declaredMethods) {
            if (method.parameterCount != 1) continue
            val paramType = method.parameterTypes[0]
            if (!paramType.isInterface) continue
            if (paramType.methods.any { it.name == callbackMethodName }) {
                method.isAccessible = true
                return method
            }
        }
        return null
    }
}
