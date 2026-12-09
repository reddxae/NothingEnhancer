package com.nothing.enhancer.hooks

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Telephony
import com.nothing.enhancer.MainHook
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class UniversalSearchSettingsHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.LAUNCHER_FIX_SEARCH_RESULTS_SETTINGS
        private const val CLASS_SWITCH_ACTIVITY = "com.nothing.universal.search.settings.SearchSwitchActivity"
        private const val CLASS_PREFERENCE = "androidx.preference.Preference"
        private const val CLASS_PREFERENCE_GROUP = "androidx.preference.PreferenceGroup"
        private const val CLASS_PREFERENCE_SCREEN = "androidx.preference.PreferenceScreen"
        private const val CLASS_SWITCH_PREFERENCE = "androidx.preference.SwitchPreference"
        private const val DEFAULT_ICON_DP = 32f
        private val FALLBACK_DOCUMENTS_PACKAGES = listOf(
            "com.google.android.documentsui",
            "com.android.documentsui",
        )
    }

    private data class TrackedPreference(
        val source: SearchSource,
        val decision: SourceDecision,
        var cachedIcon: LayerDrawable? = null,
        var cachedSizePx: Int = 0,
    )

    private data class PreferenceSchema(
        val screenClass: Class<*>,
        val listField: Field,
        val findPrefMethod: Method,
        val iconField: Field,
        val contextField: Field,
    )

    private val fragmentHooked = AtomicBoolean(false)
    private val bindHooked = AtomicBoolean(false)
    private val trackedPreferences: MutableMap<Any, TrackedPreference> =
        Collections.synchronizedMap(WeakHashMap())

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_UNIVERSAL_SEARCH) return
        val loader = scope.classLoader
        UniversalSearchDetailGuard.install(loader, prefs)

        val switchActivityClass = Reflect.findClassIfExists(CLASS_SWITCH_ACTIVITY, loader) ?: return
        val fragmentNameMethod = switchActivityClass.declaredMethods.singleOrNull {
            it.parameterCount == 0 && it.returnType == String::class.java
        }?.apply { isAccessible = true } ?: return
        val onCreateMethod = findOnCreateMethod(switchActivityClass) ?: return

        Hooks.hook(onCreateMethod, intercept(accepts = switchActivityClass::isInstance, before = before@{ param ->
            if (fragmentHooked.get()) return@before
            val activity = param.thisObject ?: return@before
            val fragmentName = runCatching { fragmentNameMethod.invoke(activity) as? String }.getOrNull()
                ?.takeIf { it.isNotEmpty() } ?: return@before
            val fragmentClass = runCatching { loader.loadClass(fragmentName) }.getOrNull() ?: return@before
            installFragmentHooks(fragmentClass, loader, prefs)
        }))
    }

    private fun installFragmentHooks(fragmentClass: Class<*>, loader: ClassLoader, prefs: Prefs) {
        if (!fragmentHooked.compareAndSet(false, true)) return
        try {
            val schema = resolvePreferenceSchema(loader) ?: run {
                fragmentHooked.set(false)
                return
            }
            val (prefFragClass, setPrefsMethod) = findSetPreferencesFromResource(fragmentClass) ?: run {
                fragmentHooked.set(false)
                return
            }
            val (managerField, screenField) = findPreferenceScreenPath(prefFragClass, schema.screenClass) ?: run {
                fragmentHooked.set(false)
                return
            }

            Hooks.hook(setPrefsMethod, intercept(accepts = fragmentClass::isInstance, after = after@{ param ->
                if (param.hasThrowable()) return@after
                if (!prefs.getBoolean(PREF_KEY, false)) return@after
                val fragment = param.thisObject ?: return@after
                val manager = managerField.get(fragment) ?: return@after
                val screen = screenField.get(manager) ?: return@after
                val context = schema.contextField.get(screen) as? Context ?: return@after
                filterAndPrepareScreen(context, screen, schema)
            }))

            installBindIconHook(loader, schema, prefs)
        } catch (error: Throwable) {
            fragmentHooked.set(false)
            Hooks.unavailable("UniversalSearchSettings", "fragmentHooks", error)
        }
    }

    private fun installBindIconHook(loader: ClassLoader, schema: PreferenceSchema, prefs: Prefs) {
        if (!bindHooked.compareAndSet(false, true)) return
        try {
            val switchPrefClass = Reflect.findClassIfExists(CLASS_SWITCH_PREFERENCE, loader) ?: run {
                bindHooked.set(false)
                return
            }
            val bindMethod = switchPrefClass.declaredMethods.singleOrNull { method ->
                method.returnType == Void.TYPE &&
                    method.parameterCount == 1 &&
                    method.parameterTypes[0].name.startsWith("androidx.preference.")
            } ?: run {
                bindHooked.set(false)
                return
            }
            Hooks.hook(bindMethod, intercept(accepts = { trackedPreferences.containsKey(it) }, before = before@{ param ->
                if (!prefs.getBoolean(PREF_KEY, false)) return@before
                val pref = param.thisObject ?: return@before
                val tracked = trackedPreferences[pref] ?: return@before
                val context = schema.contextField.get(pref) as? Context ?: return@before
                applyIconIfNeeded(context, pref, tracked, schema)
            }))
        } catch (error: Throwable) {
            bindHooked.set(false)
            Hooks.unavailable("UniversalSearchSettings", "bindIcon", error)
        }
    }

    private fun filterAndPrepareScreen(context: Context, screen: Any, schema: PreferenceSchema) {
        @Suppress("UNCHECKED_CAST")
        val children = schema.listField.get(screen) as? MutableList<Any?> ?: return
        for (source in SearchSource.entries) {
            val pref = runCatching { schema.findPrefMethod.invoke(screen, source.prefKey) }.getOrNull() ?: continue
            val decision = UniversalSearchSourcePolicy.evaluate(source, probeSource(context, source))
            if (!decision.visible) {
                children.remove(pref)
                trackedPreferences.remove(pref)
            } else {
                val tracked = TrackedPreference(source, decision)
                trackedPreferences[pref] = tracked
                applyIconIfNeeded(context, pref, tracked, schema)
            }
        }
    }

    private fun applyIconIfNeeded(
        context: Context,
        pref: Any,
        tracked: TrackedPreference,
        schema: PreferenceSchema,
    ) {
        val currentIcon = schema.iconField.get(pref) as? Drawable
        if (tracked.cachedIcon != null && currentIcon === tracked.cachedIcon) return
        val blank = isBlankIcon(currentIcon)
        val iconPkg = tracked.decision.iconPackage
        if (!UniversalSearchSourcePolicy.shouldReplaceIcon(blank, iconPkg, tracked.source.stockPackage)) return
        val sizePx = resolveIconSizePx(context, currentIcon)
        val replacement = if (tracked.cachedIcon != null && tracked.cachedSizePx == sizePx) {
            tracked.cachedIcon
        } else {
            val loaded = loadAppIcon(context, iconPkg!!) ?: return
            LayerDrawable(arrayOf(loaded)).apply {
                setLayerSize(0, sizePx, sizePx)
            }.also {
                tracked.cachedIcon = it
                tracked.cachedSizePx = sizePx
            }
        }
        if (replacement != null && currentIcon !== replacement) {
            schema.iconField.set(pref, replacement)
        }
    }

    private fun isBlankIcon(drawable: Drawable?): Boolean {
        if (drawable == null) return true
        if (drawable is ColorDrawable || drawable is GradientDrawable) return true
        if (drawable is LayerDrawable && drawable.numberOfLayers == 1) {
            val layer = runCatching { drawable.getDrawable(0) }.getOrNull()
            return layer == null || layer is ColorDrawable || layer is GradientDrawable
        }
        return false
    }

    private fun resolveIconSizePx(context: Context, currentIcon: Drawable?): Int {
        if (currentIcon is LayerDrawable && currentIcon.numberOfLayers > 0) {
            val width = runCatching { currentIcon.getLayerWidth(0) }.getOrDefault(0)
            if (width > 0) return width
        }
        val resId = runCatching {
            context.resources.getIdentifier("preference_icon_size", "dimen", context.packageName)
        }.getOrDefault(0)
        if (resId != 0) {
            val dimen = runCatching { context.resources.getDimensionPixelSize(resId) }.getOrDefault(0)
            if (dimen > 0) return dimen
        }
        val density = runCatching { context.resources.displayMetrics.density }.getOrDefault(3f)
        return (DEFAULT_ICON_DP * density).roundToInt().coerceAtLeast(1)
    }

    private fun probeSource(context: Context, source: SearchSource): SourceProbe {
        val pm = context.packageManager
        val stockEnabled = isPackageEnabled(pm, source.stockPackage)
        return when (source) {
            SearchSource.GALLERY, SearchSource.RECORDER -> SourceProbe(
                stockPackageEnabled = stockEnabled,
                providerAvailable = isProviderAvailable(pm, source.requiredProvider!!),
            )
            SearchSource.SETTINGS -> SourceProbe(stockPackageEnabled = stockEnabled)
            SearchSource.WIDGETS -> SourceProbe(
                stockPackageEnabled = stockEnabled,
                fallbackPackage = if (isPackageEnabled(pm, SearchSource.LAUNCHER_PACKAGE)) {
                    SearchSource.LAUNCHER_PACKAGE
                } else {
                    null
                },
            )
            SearchSource.CALENDAR -> SourceProbe(
                stockPackageEnabled = stockEnabled,
                fallbackPackage = if (stockEnabled) null else resolveCalendarPackage(pm),
            )
            SearchSource.CONTACTS -> SourceProbe(
                stockPackageEnabled = stockEnabled,
                fallbackPackage = if (stockEnabled) null else resolveContactsPackage(pm),
            )
            SearchSource.FILES -> SourceProbe(
                stockPackageEnabled = stockEnabled,
                fallbackPackage = if (stockEnabled) null else resolveFilesPackage(pm),
            )
            SearchSource.MESSAGES -> {
                val defaultSms = resolveDefaultSmsPackage(context, pm)
                SourceProbe(
                    stockPackageEnabled = stockEnabled,
                    preferredPackage = defaultSms,
                    fallbackPackage = if (defaultSms != null || stockEnabled) null else resolveSmsHandlerPackage(pm),
                )
            }
        }
    }

    private fun resolveCalendarPackage(pm: PackageManager): String? =
        resolveIntentPackage(pm, Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, 1L)))
            ?: resolveIntentPackage(pm, Intent(Intent.ACTION_VIEW).setType("vnd.android.cursor.item/event"))
            ?: resolveIntentPackage(pm, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALENDAR))

    private fun resolveContactsPackage(pm: PackageManager): String? =
        resolveIntentPackage(pm, Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, 1L)))
            ?: resolveIntentPackage(pm, Intent(Intent.ACTION_VIEW).setType("vnd.android.cursor.item/contact"))
            ?: resolveIntentPackage(pm, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS))

    private fun resolveFilesPackage(pm: PackageManager): String? =
        resolveIntentPackage(pm, Intent(Intent.ACTION_VIEW).setType("vnd.android.document/directory"))
            ?: resolveIntentPackage(pm, Intent(Intent.ACTION_VIEW).setType("resource/folder"))
            ?: resolveIntentPackage(pm, Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_FILES"))
            ?: resolveIntentPackage(pm, Intent(Intent.ACTION_VIEW).setType("vnd.android.document/root"))
            ?: FALLBACK_DOCUMENTS_PACKAGES.firstOrNull { isPackageEnabled(pm, it) }

    private fun resolveSmsHandlerPackage(pm: PackageManager): String? =
        resolveIntentPackage(pm, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")))

    private fun resolveIntentPackage(pm: PackageManager, intent: Intent): String? {
        val defaultPkg = runCatching {
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()
        if (UniversalSearchSourcePolicy.isUsableResolvedPackage(defaultPkg) && isPackageEnabled(pm, defaultPkg!!)) {
            return defaultPkg
        }
        val candidates = runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull().orEmpty()
        for (info in candidates) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (UniversalSearchSourcePolicy.isUsableResolvedPackage(pkg) && isPackageEnabled(pm, pkg)) {
                return pkg
            }
        }
        return null
    }

    private fun loadAppIcon(context: Context, packageName: String): Drawable? {
        val pm = context.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        val resolved = runCatching { pm.queryIntentActivities(launchIntent, 0) }.getOrNull()?.firstOrNull()
        if (resolved != null) {
            runCatching { resolved.loadIcon(pm) }.getOrNull()?.let { return it }
        }
        return runCatching { pm.getApplicationInfo(packageName, 0).loadIcon(pm) }.getOrNull()
    }

    private fun findOnCreateMethod(activityClass: Class<*>): Method? {
        var current: Class<*>? = activityClass
        while (current != null && current != Object::class.java) {
            val method = current.declaredMethods.firstOrNull {
                it.name == "onCreate" && it.parameterTypes.contentEquals(arrayOf(Bundle::class.java))
            }
            if (method != null) return method
            current = current.superclass
        }
        return null
    }

    private fun findSetPreferencesFromResource(fragmentClass: Class<*>): Pair<Class<*>, Method>? {
        var current: Class<*>? = fragmentClass
        while (current != null && current != Object::class.java) {
            val method = current.declaredMethods.singleOrNull {
                it.returnType == Void.TYPE &&
                    it.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType, String::class.java))
            }
            if (method != null) return current to method
            current = current.superclass
        }
        return null
    }

    private fun findPreferenceScreenPath(prefFragClass: Class<*>, screenClass: Class<*>): Pair<Field, Field>? {
        for (field in prefFragClass.declaredFields) {
            val managerType = field.type
            if (managerType.isPrimitive || managerType.name.startsWith("android.") || managerType.name.startsWith("java.")) {
                continue
            }
            val screenField = managerType.declaredFields.singleOrNull { it.type == screenClass } ?: continue
            field.isAccessible = true
            screenField.isAccessible = true
            return field to screenField
        }
        return null
    }

    private fun resolvePreferenceSchema(loader: ClassLoader): PreferenceSchema? {
        val preferenceClass = Reflect.findClassIfExists(CLASS_PREFERENCE, loader) ?: return null
        val groupClass = Reflect.findClassIfExists(CLASS_PREFERENCE_GROUP, loader) ?: return null
        val screenClass = Reflect.findClassIfExists(CLASS_PREFERENCE_SCREEN, loader) ?: return null
        val listField = groupClass.declaredFields.singleOrNull { it.type == ArrayList::class.java }
            ?.apply { isAccessible = true } ?: return null
        val findPrefMethod = groupClass.declaredMethods.singleOrNull {
            it.parameterTypes.contentEquals(arrayOf(String::class.java)) && it.returnType == preferenceClass
        }?.apply { isAccessible = true } ?: return null
        val iconField = preferenceClass.declaredFields.singleOrNull { it.type == Drawable::class.java }
            ?.apply { isAccessible = true } ?: return null
        val contextField = preferenceClass.declaredFields.singleOrNull { it.type == Context::class.java }
            ?.apply { isAccessible = true } ?: return null
        return PreferenceSchema(screenClass, listField, findPrefMethod, iconField, contextField)
    }
}

internal object UniversalSearchDetailGuard {
    private const val PREF_KEY = SettingKeys.LAUNCHER_FIX_SEARCH_RESULTS_SETTINGS
    private const val CLASS_CALENDAR_RESULT = "com.nothing.essential.search.data.model.CalendarSearchResult"
    private const val CLASS_CONTACT_RESULT = "com.nothing.essential.search.data.model.ContactSearchResult"
    private const val CLASS_SMS_RESULT = "com.nothing.essential.search.data.model.SmsSearchResult"

    fun install(loader: ClassLoader, prefs: Prefs) {
        installCalendarGuard(loader, prefs)
        installContactGuard(loader, prefs)
        installSmsGuard(loader, prefs)
    }

    private fun installCalendarGuard(loader: ClassLoader, prefs: Prefs) {
        val clazz = Reflect.findClassIfExists(CLASS_CALENDAR_RESULT, loader) ?: return
        runCatching {
            val method = Reflect.method(clazz, "gotoDetail", Context::class.java)
            Hooks.hook(method, intercept(before = before@{ param ->
                if (!prefs.getBoolean(PREF_KEY, false)) return@before
                val owner = param.thisObject ?: return@before
                val context = param.args.firstOrNull() as? Context ?: return@before
                val action = UniversalSearchSourcePolicy.detailLaunchAction(
                    SearchSource.CALENDAR,
                    isPackageEnabled(context.packageManager, SearchSource.CALENDAR.stockPackage),
                )
                if (action == DetailLaunchAction.Stock) return@before
                val eventId = runCatching { (Reflect.callMethod(owner, "getId") as? String)?.toLong() }.getOrNull()
                    ?: return@before
                val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    val data = runCatching { Reflect.getObjectField(owner, "data") }.getOrNull()
                    if (data != null) {
                        runCatching { Reflect.callMethod(data, "getStartTime") as? Long }.getOrNull()
                            ?.let { putExtra("beginTime", it) }
                        runCatching { Reflect.callMethod(data, "getEndTime") as? Long }.getOrNull()
                            ?.let { putExtra("endTime", it) }
                    }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                if (tryLaunch(context, intent)) {
                    param.result = null
                }
            }))
        }
    }

    private fun installContactGuard(loader: ClassLoader, prefs: Prefs) {
        val clazz = Reflect.findClassIfExists(CLASS_CONTACT_RESULT, loader) ?: return
        runCatching {
            val method = Reflect.method(clazz, "gotoDetail", Context::class.java)
            Hooks.hook(method, intercept(before = before@{ param ->
                if (!prefs.getBoolean(PREF_KEY, false)) return@before
                val owner = param.thisObject ?: return@before
                val context = param.args.firstOrNull() as? Context ?: return@before
                val action = UniversalSearchSourcePolicy.detailLaunchAction(
                    SearchSource.CONTACTS,
                    isPackageEnabled(context.packageManager, SearchSource.CONTACTS.stockPackage),
                )
                if (action == DetailLaunchAction.Stock) return@before
                val contactId = runCatching { (Reflect.callMethod(owner, "getId") as? String)?.toLong() }.getOrNull()
                    ?: return@before
                val uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
                val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (tryLaunch(context, intent)) {
                    param.result = null
                }
            }))
        }
    }

    private fun installSmsGuard(loader: ClassLoader, prefs: Prefs) {
        val clazz = Reflect.findClassIfExists(CLASS_SMS_RESULT, loader) ?: return
        runCatching {
            val method = Reflect.method(clazz, "gotoDetail", Context::class.java)
            Hooks.hook(method, intercept(before = before@{ param ->
                if (!prefs.getBoolean(PREF_KEY, false)) return@before
                val owner = param.thisObject ?: return@before
                val context = param.args.firstOrNull() as? Context ?: return@before
                val pm = context.packageManager
                val action = UniversalSearchSourcePolicy.detailLaunchAction(
                    SearchSource.MESSAGES,
                    isPackageEnabled(pm, SearchSource.MESSAGES.stockPackage),
                    resolveDefaultSmsPackage(context, pm),
                )
                if (action == DetailLaunchAction.Stock) return@before
                val address = runCatching { Reflect.getObjectField(owner, "address") as? String }.getOrNull()
                    ?: return@before
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$address")).apply {
                    if (action is DetailLaunchAction.ExplicitPackage) {
                        setPackage(action.packageName)
                    }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (tryLaunch(context, intent)) {
                    param.result = null
                }
            }))
        }
    }

    private fun tryLaunch(context: Context, intent: Intent): Boolean {
        if (runCatching { context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull() == null) {
            return false
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}

internal fun isPackageEnabled(pm: PackageManager, packageName: String): Boolean =
    runCatching { pm.getApplicationInfo(packageName, 0).enabled }.getOrDefault(false)

internal fun isProviderAvailable(pm: PackageManager, authority: String): Boolean =
    runCatching {
        val info = pm.resolveContentProvider(authority, 0) ?: return@runCatching false
        info.enabled && (info.applicationInfo?.enabled != false)
    }.getOrDefault(false)

internal fun resolveDefaultSmsPackage(context: Context, pm: PackageManager): String? {
    val pkg = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
    return pkg?.takeIf { UniversalSearchSourcePolicy.isUsableResolvedPackage(it) && isPackageEnabled(pm, it) }
}
