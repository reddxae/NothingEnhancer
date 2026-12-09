package com.nothing.enhancer.hooks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.Parcelable
import com.nothing.enhancer.MainHook
import com.nothing.enhancer.R
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class EssentialSearchHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.HIDDEN_SEARCH_ENTRIES
        const val FIX_LAUNCH_PREF_KEY = SettingKeys.LAUNCHER_FIX_SEARCH_WITH_LAUNCH
        const val REQUEST_CATALOG_ACTION = "com.nothing.enhancer.REQUEST_SEARCH_CATALOG"
        private const val KEY_ORIGINAL_DATA = "NothingEnhancer:searchAppOriginalData"
        private const val KEY_TRACKED_GOTO = "NothingEnhancer:searchAppTrackedGoto"
        private val NO_URI = Any()
    }

    private val catalogLock = Any()
    private val types = LinkedHashMap<String, String>()
    private val apps = LinkedHashMap<String, String>()
    private val observedApps = ConcurrentHashMap<String, String>()
    private val publisher = Executors.newSingleThreadExecutor {
        Thread(it, "NothingEnhancer-SearchCatalog").apply { isDaemon = true }
    }
    @Volatile private var context: Context? = null
    @Volatile private var classLoader: ClassLoader? = null
    @Volatile private var searchProxy: Any? = null
    @Volatile private var queryMethod: Method? = null
    @Volatile private var searchResultType: Class<*>? = null
    @Volatile private var selection = "[]" to emptySet<String>()
    private val stateHooked = AtomicBoolean(false)
    private val categories = ConcurrentHashMap<Class<*>, Category>()
    private val publishing = AtomicBoolean(false)
    private val publishRequested = AtomicBoolean(false)
    private val refreshRequested = AtomicBoolean(false)
    private val probingCatalog = ThreadLocal<Boolean>()
    private val inGotoDetail = ThreadLocal<Int>()
    private var catalogReady = false
    private var receiverRegistered = false

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_LAUNCHER) return
        val loader = scope.classLoader
        classLoader = loader
        val searchType = Reflect.findClass("com.nothing.essential.search.data.model.SearchType", loader)
        val resultType = Reflect.findClass("com.nothing.essential.search.data.model.SearchResult", loader)
        searchResultType = resultType
        val launcher = Reflect.findClass("com.nothing.launcher.NTLauncher", loader)

        installIntentGuard(loader, prefs)
        UniversalSearchDetailGuard.install(loader, prefs)

        Hooks.methods(launcher, "onCreate", intercept(after = after@{ param ->
            if (param.hasThrowable()) return@after
            val self = param.thisObject as? Context ?: return@after
            initializeCatalog(self, searchType)
        }))

        try {
            Hooks.install {
                val component = Reflect.findClass("com.android.launcher3.dagger.LauncherAppComponent", loader)
                val proxy = component.getMethod("getSearchUIProxy").returnType
                val query = proxy.declaredMethods.single {
                    it.returnType == Bundle::class.java &&
                        it.parameterTypes.contentEquals(arrayOf(String::class.java, String::class.java))
                }
                queryMethod = query
                Hooks.constructors(proxy, intercept(after = after@{ param ->
                    if (!param.hasThrowable() && param.thisObject != null) {
                        searchProxy = param.thisObject
                    }
                }))
                installServiceConnectedHook(proxy)
                Hooks.hook(query, intercept(before = before@{ param ->
                    param.thisObject?.let { searchProxy = it }
                    if (probingCatalog.get() == true) return@before
                    if ("type:${param.args[1]}" in hidden(prefs)) {
                        param.result = Bundle().apply {
                            Reflect.callMethod(this, "putParcelableList", "search_result", emptyList<Parcelable>())
                        }
                    }
                }, after = after@{ param ->
                    if (param.hasThrowable()) return@after
                    val bundle = param.result as? Bundle ?: return@after
                    bundle.classLoader = loader
                    val results = Reflect.callMethod(bundle, "getParcelable", "search_result", List::class.java) as? List<*>
                        ?: return@after
                    if (probingCatalog.get() == true) return@after
                    val hidden = hidden(prefs)
                    var changed = false
                    val filtered = results.filter { item ->
                        if (!resultType.isInstance(item)) {
                            true
                        } else {
                            val type = Reflect.callMethod(item, "getType") as Enum<*>
                            val appPkg = if (type.name == "SEARCH_WITH") {
                                snapshotAppIntent(item!!)
                                appPackage(item)
                            } else {
                                null
                            }
                            if (appPkg != null && rememberObservedApp(appPkg, resultTitle(item!!))) {
                                changed = true
                            }
                            "type:${type.name}" !in hidden && (appPkg == null || "${EssentialSearchCatalog.APP_PREFIX}$appPkg" !in hidden)
                        }
                    }
                    if (changed) schedulePublish(refreshApps = false)
                    if (filtered.size != results.size) {
                        @Suppress("UNCHECKED_CAST")
                        Reflect.callMethod(bundle, "putParcelableList", "search_result", filtered as List<Parcelable>)
                    }
                }))
            }
        } catch (_: Throwable) {
            Hooks.log("NothingEnhancer:Search source filtering unavailable")
        }

        Hooks.methods(launcher, "getSearchViewModel", intercept(after = after@{ param ->
            if (param.hasThrowable()) return@after
            val self = param.thisObject as? Context ?: return@after
            initializeCatalog(self, searchType)
            if (stateHooked.get()) return@after
            val vm = param.result ?: return@after
            for (field in vm.javaClass.declaredFields) {
                if (field.type.methods.none { it.name == "getValue" && it.parameterCount == 0 }) continue
                field.isAccessible = true
                val stateFlow = field.get(vm) ?: continue
                val value = Reflect.callMethod(stateFlow, "getValue") ?: continue
                val constructor = value.javaClass.declaredConstructors.firstOrNull {
                    val p = it.parameterTypes
                    p.size == 5 && p[0] == String::class.java && p[1] == Boolean::class.javaPrimitiveType &&
                        p[2] == List::class.java && p[3] == List::class.java &&
                        value.javaClass.declaredFields.any { f -> f.type == searchType }
                } ?: continue
                val emptyState = value.javaClass.declaredFields.single { it.type == constructor.parameterTypes[4] }
                    .apply { isAccessible = true }.get(value)
                if (!stateHooked.compareAndSet(false, true)) return@after
                try {
                    Hooks.hook(constructor, intercept(before = before@{ param ->
                        val selected = hidden(prefs)
                        if (selected.isEmpty()) return@before
                        val groups = param.args[3] as? List<*> ?: return@before
                        val filteredGroups = groups.mapNotNull { group ->
                            if (group == null) return@mapNotNull null
                            val access = categories.getOrPut(group.javaClass) { Category(group.javaClass, searchType) }
                            val type = access.type.get(group) as Enum<*>
                            if ("type:${type.name}" in selected) return@mapNotNull null
                            val items = access.items.get(group) as List<*>
                            val filtered = if (type.name == "SEARCH_WITH") {
                                items.filter { item ->
                                    val pkg = if (item != null) appPackage(item) else null
                                    pkg == null || "${EssentialSearchCatalog.APP_PREFIX}$pkg" !in selected
                                }
                            } else {
                                items
                            }
                            when {
                                filtered.isEmpty() -> null
                                filtered.size == items.size -> group
                                else -> access.copy(group, filtered)
                            }
                        }
                        if ("type:APP" in selected) param.args[2] = emptyList<Any>()
                        if ("type:CHECK_ALL_PERMISSION" in selected) param.args[1] = true
                        if ("essential" in selected) param.args[4] = emptyState
                        param.args[3] = filteredGroups
                    }))
                } catch (error: Throwable) {
                    stateHooked.set(false)
                    throw error
                }
                break
            }
        }))
    }

    // Stock click handler overwrites index-0 detailIntent.data with a Google URL when !isSupportES.
    private fun installIntentGuard(loader: ClassLoader, prefs: Prefs) {
        val appResultClass = Reflect.findClassIfExists(
            "com.nothing.essential.search.data.model.SearchableAppResult",
            loader,
        ) ?: return
        try {
            Hooks.install {
                Hooks.constructors(appResultClass, intercept(after = after@{ param ->
                    if (!param.hasThrowable()) param.thisObject?.let { snapshotAppIntent(it) }
                }))
                val creatorClass = Reflect.findClassIfExists(
                    "com.nothing.essential.search.data.model.SearchableAppResult\$Creator",
                    loader,
                )
                creatorClass?.declaredMethods?.filter { it.name == "createFromParcel" }?.forEach {
                    runCatching { Hooks.api.deoptimize(it) }
                }
                val getDetail = Reflect.method(appResultClass, "getDetailIntent")
                Hooks.hook(getDetail, intercept(after = after@{ param ->
                    if (param.hasThrowable()) return@after
                    val owner = param.thisObject ?: return@after
                    val intent = param.result as? Intent ?: return@after
                    snapshotAppIntent(owner, intent)
                    if (!prefs.getBoolean(FIX_LAUNCH_PREF_KEY, false)) return@after
                    if ((inGotoDetail.get() ?: 0) == 0) {
                        param.result = Intent(intent)
                    }
                }))
                val gotoDetail = Reflect.method(appResultClass, "gotoDetail", Context::class.java)
                runCatching { Hooks.api.deoptimize(gotoDetail) }
                Hooks.hook(gotoDetail, intercept(before = before@{ param ->
                    if (!prefs.getBoolean(FIX_LAUNCH_PREF_KEY, false)) return@before
                    inGotoDetail.set((inGotoDetail.get() ?: 0) + 1)
                    param.setObjectExtra(KEY_TRACKED_GOTO, true)
                    val owner = param.thisObject ?: return@before
                    val saved = Reflect.getAdditionalInstanceField(owner, KEY_ORIGINAL_DATA) ?: return@before
                    val intent = runCatching { Reflect.getObjectField(owner, "detailIntent") as? Intent }.getOrNull()
                        ?: return@before
                    val originalUri = saved as? Uri
                    if (intent.data != originalUri) {
                        intent.data = originalUri
                    }
                }, after = after@{ param ->
                    if (param.getObjectExtra(KEY_TRACKED_GOTO) != true) return@after
                    val depth = (inGotoDetail.get() ?: 1) - 1
                    if (depth <= 0) inGotoDetail.remove() else inGotoDetail.set(depth)
                }))
            }
        } catch (_: Throwable) {
            Hooks.log("NothingEnhancer:Search intent guard unavailable")
        }
    }

    private fun installServiceConnectedHook(proxyClass: Class<*>) {
        for (field in proxyClass.declaredFields) {
            val clientClass = field.type
            if (clientClass.isPrimitive || clientClass == Context::class.java || clientClass == String::class.java) continue
            val connected = clientClass.declaredMethods.singleOrNull {
                it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(IBinder::class.java))
            } ?: continue
            Hooks.hook(connected, intercept(after = after@{ param ->
                if (!param.hasThrowable() && catalogReady) {
                    schedulePublish(refreshApps = true)
                }
            }))
            return
        }
    }

    private fun snapshotAppIntent(result: Any, knownIntent: Intent? = null) {
        if (Reflect.getAdditionalInstanceField(result, KEY_ORIGINAL_DATA) != null) return
        val intent = knownIntent ?: runCatching {
            Reflect.getObjectField(result, "detailIntent") as? Intent
        }.getOrNull() ?: return
        Reflect.setAdditionalInstanceField(result, KEY_ORIGINAL_DATA, intent.data ?: NO_URI)
    }

    @Synchronized
    private fun initializeCatalog(self: Context, searchType: Class<*>) {
        if (catalogReady && receiverRegistered) return
        context = self.applicationContext ?: self
        synchronized(catalogLock) {
            if (!catalogReady) {
                for (value in searchType.enumConstants ?: emptyArray()) {
                    val name = (value as Enum<*>).name
                    val resource = Reflect.callMethod(value, "getNameRes") as Int
                    types["${EssentialSearchCatalog.TYPE_PREFIX}$name"] = self.getString(resource)
                }
                types["essential"] = self.createPackageContext(MainHook.PKG_SELF, 0)
                    .getString(R.string.search_essential_answers)
                catalogReady = true
            }
        }
        if (!receiverRegistered) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    schedulePublish(refreshApps = true)
                }
            }
            ModuleBroadcasts.register(
                requireNotNull(context),
                receiver,
                IntentFilter(REQUEST_CATALOG_ACTION),
                ModuleBroadcasts.PREFERENCES_PERMISSION,
            )
            receiverRegistered = true
        }
        schedulePublish(refreshApps = true)
    }

    private fun hidden(prefs: Prefs): Set<String> {
        val raw = prefs.getString(PREF_KEY, "[]")
        selection.takeIf { it.first == raw }?.let { return it.second }
        val selected = EssentialSearchCatalog.parseHidden(raw)
        selection = raw to selected
        return selected
    }

    private fun appPackage(result: Any): String? {
        val intent = runCatching { Reflect.getObjectField(result, "detailIntent") as? Intent }.getOrNull()
            ?: runCatching { Reflect.callMethod(result, "getDetailIntent") as? Intent }.getOrNull()
        return intent?.`package`
            ?: intent?.component?.packageName
            ?: runCatching { Reflect.callMethod(result, "getId") as? String }.getOrNull()
    }

    private fun resultTitle(result: Any): String? =
        runCatching { Reflect.callMethod(result, "getTitle") as? String }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun rememberObservedApp(packageName: String, preferredLabel: String?): Boolean {
        val ctx = context ?: return false
        if (packageName.isEmpty() || packageName.length > EssentialSearchCatalog.MAX_PACKAGE_LENGTH) return false
        val label = resolveLabel(ctx, packageName, preferredLabel) ?: return false
        observedApps[packageName] = label
        synchronized(catalogLock) {
            if (apps.size >= EssentialSearchCatalog.MAX_ENTRIES_PER_GROUP && packageName !in apps) return false
            val previous = apps[packageName]
            if (previous == label) return false
            apps[packageName] = label
            return true
        }
    }

    private fun resolveLabel(ctx: Context, packageName: String, preferredLabel: String?): String? {
        val trimmed = preferredLabel?.trim()?.take(EssentialSearchCatalog.MAX_ENTRY_LENGTH)
        if (!trimmed.isNullOrEmpty()) return trimmed
        return try {
            val info = ctx.packageManager.getApplicationInfo(packageName, 0)
            ctx.packageManager.getApplicationLabel(info).toString().trim()
                .take(EssentialSearchCatalog.MAX_ENTRY_LENGTH)
                .takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun refreshDiscoveredApps(ctx: Context) {
        val liveServiceApps = probeSearchWithService(ctx)
        val merged = LinkedHashMap<String, String>()
        if (liveServiceApps.isNotEmpty()) {
            merged.putAll(liveServiceApps)
            observedApps.clear()
            observedApps.putAll(liveServiceApps)
        } else {
            merged.putAll(discoverLocalSearchWithApps(ctx))
            for ((pkg, label) in observedApps) {
                if (pkg !in merged && isPackageInstalled(ctx, pkg)) {
                    merged[pkg] = label
                }
            }
        }
        synchronized(catalogLock) {
            apps.clear()
            apps.putAll(merged)
        }
    }

    private fun resolveSearchProxy(ctx: Context): Any? {
        searchProxy?.let { return it }
        val loader = classLoader ?: return null
        val provider = Reflect.findClassIfExists("com.android.launcher3.dagger.LauncherComponentProvider", loader)
            ?: return null
        val component = runCatching { Reflect.callStaticMethod(provider, "get", ctx) }.getOrNull() ?: return null
        return runCatching { Reflect.callMethod(component, "getSearchUIProxy") }.getOrNull()?.also {
            searchProxy = it
        }
    }

    private fun probeSearchWithService(ctx: Context): Map<String, String> {
        val method = queryMethod ?: return emptyMap()
        val proxy = resolveSearchProxy(ctx) ?: return emptyMap()
        val resultType = searchResultType ?: return emptyMap()
        val loader = classLoader ?: return emptyMap()
        val bundle = try {
            probingCatalog.set(true)
            Hooks.original(method, proxy, arrayOf("", "SEARCH_WITH")) as? Bundle
        } catch (_: Throwable) {
            null
        } finally {
            probingCatalog.remove()
        } ?: return emptyMap()
        bundle.classLoader = loader
        val results = runCatching {
            Reflect.callMethod(bundle, "getParcelable", "search_result", List::class.java) as? List<*>
        }.getOrNull() ?: return emptyMap()
        val found = LinkedHashMap<String, String>()
        for (item in results) {
            if (item == null || !resultType.isInstance(item)) continue
            val pkg = appPackage(item) ?: continue
            if (pkg.isEmpty() || pkg.length > EssentialSearchCatalog.MAX_PACKAGE_LENGTH) continue
            val label = resolveLabel(ctx, pkg, resultTitle(item)) ?: continue
            found[pkg] = label
        }
        return found
    }

    private fun discoverLocalSearchWithApps(ctx: Context): Map<String, String> {
        val pm = ctx.packageManager
        val found = LinkedHashMap<String, String>()
        for (spec in EssentialSearchCatalog.SEARCH_WITH_SPECS) {
            val intent = if (spec.uri != null) {
                Intent(spec.action, Uri.parse(spec.uri))
            } else {
                Intent(spec.action).putExtra("query", "")
            }
            val resolved = if (spec.packageName != null) {
                intent.setPackage(spec.packageName)
                runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull()
            } else {
                val defaultBrowser = runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull()
                val browserPkg = defaultBrowser?.activityInfo?.packageName
                if (browserPkg != null && browserPkg != "android") {
                    defaultBrowser
                } else {
                    intent.setPackage(EssentialSearchCatalog.FALLBACK_BROWSER_PACKAGE)
                    runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull()
                }
            } ?: continue
            val pkg = resolved.activityInfo?.packageName ?: continue
            if (pkg.isEmpty() || pkg == "android" || pkg.length > EssentialSearchCatalog.MAX_PACKAGE_LENGTH) continue
            val label = runCatching { resolved.loadLabel(pm)?.toString() }.getOrNull()
                ?.trim()
                ?.take(EssentialSearchCatalog.MAX_ENTRY_LENGTH)
                ?.takeIf { it.isNotEmpty() }
                ?: resolveLabel(ctx, pkg, null)
                ?: continue
            found[pkg] = label
        }
        return found
    }

    private fun isPackageInstalled(ctx: Context, packageName: String): Boolean =
        try {
            ctx.packageManager.getApplicationInfo(packageName, 0)
            true
        } catch (_: Exception) {
            false
        }

    private fun schedulePublish(refreshApps: Boolean) {
        val ctx = context ?: return
        if (refreshApps) refreshRequested.set(true)
        publishRequested.set(true)
        if (!publishing.compareAndSet(false, true)) return
        publisher.execute {
            try {
                do {
                    publishRequested.set(false)
                    if (refreshRequested.getAndSet(false)) {
                        refreshDiscoveredApps(ctx)
                    }
                    val snapshot = synchronized(catalogLock) {
                        EssentialSearchCatalog.buildCatalogJson(types, apps)
                    }
                    if (snapshot.length <= EssentialSearchCatalog.MAX_JSON_LENGTH) {
                        ctx.contentResolver.call(
                            RemotePreferenceProvider.CONTENT_URI,
                            RemotePreferenceProvider.METHOD_SET_SEARCH_CATALOG,
                            snapshot,
                            null,
                        )
                    }
                } while (publishRequested.get() || refreshRequested.get())
            } catch (_: Exception) {
                Hooks.log("NothingEnhancer:Search Catalog unavailable")
            } finally {
                publishing.set(false)
                if (publishRequested.get() || refreshRequested.get()) {
                    schedulePublish(refreshApps = false)
                }
            }
        }
    }

    private class Category(private val clazz: Class<*>, searchType: Class<*>) {
        private fun field(type: Class<*>): Field = clazz.declaredFields.single { it.type == type }.apply { isAccessible = true }
        val type = field(searchType)
        val items = field(List::class.java)
        private val name = field(Int::class.javaPrimitiveType!!)
        private val score = field(Float::class.javaPrimitiveType!!)
        private val first = field(Boolean::class.javaPrimitiveType!!)
        private val constructor = clazz.getDeclaredConstructor(
            searchType,
            Int::class.javaPrimitiveType,
            Float::class.javaPrimitiveType,
            List::class.java,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        fun copy(original: Any, values: List<*>): Any = constructor.newInstance(
            type.get(original),
            name.get(original),
            score.get(original),
            values,
            first.get(original),
        )
    }
}
