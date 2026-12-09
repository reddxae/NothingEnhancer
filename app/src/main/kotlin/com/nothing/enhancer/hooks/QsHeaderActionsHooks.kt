package com.nothing.enhancer.hooks

import android.content.ContentUris
import android.content.Intent
import android.provider.CalendarContract
import android.view.View
import com.nothing.enhancer.MainHook
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

class QsHeaderActionsHooks : HookModule {
    companion object {
        const val KEY_CALENDAR = SettingKeys.QS_DATE_CALENDAR
        const val KEY_BATTERY = SettingKeys.QS_BATTERY_SETTINGS
    }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val type = Reflect.findClass("com.android.systemui.shade.ShadeHeaderController", scope.classLoader)
        val launch = Reflect.findClass("com.android.systemui.plugins.ActivityStarter", scope.classLoader)
            .getMethod("postStartActivityDismissingKeyguard", Intent::class.java, Integer.TYPE)
        val headers = Collections.synchronizedMap(WeakHashMap<Any, List<Pair<WeakReference<View>, Boolean>>>())
        fun install(owner: Any) {
            QsHeaderClickGuard.registerHeader(Reflect.getObjectField(owner, "header") as View)
            val date = Reflect.getObjectField(owner, "date") as View
            val battery = Reflect.getObjectField(owner, "batteryIcon") as View
            val originals = headers.getOrPut(owner) {
                listOf(WeakReference(date) to date.isClickable, WeakReference(battery) to battery.isClickable)
            }
            fun link(view: View, key: String, intent: () -> Intent) {
                if (!prefs.getBoolean(key, false)) {
                    view.setOnClickListener(null)
                    view.isClickable = originals.first { it.first.get() === view }.second
                    return
                }
                val ref = WeakReference(owner)
                view.setOnClickListener {
                    val current = ref.get()
                    if (prefs.getBoolean(key, false) && current != null) try {
                        val starter = Reflect.getObjectField(current, "activityStarter")
                        var target = intent()
                        if (key == KEY_CALENDAR && target.resolveActivity(view.context.packageManager) == null)
                            target = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
                        launch.invoke(starter, target, 0)
                    } catch (_: Exception) { Hooks.log("NothingEnhancer: QS shortcut unavailable") }
                }
            }
            link(date, KEY_CALENDAR) {
                Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(
                    CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build(), System.currentTimeMillis()))
            }
            link(battery, KEY_BATTERY) { Intent("android.intent.action.POWER_USAGE_SUMMARY") }
            for (view in listOf(date, battery, Reflect.getObjectField(owner, "clock") as View))
                QsHeaderClickGuard.register(view)
        }
        Hooks.method(type, "onViewAttached", intercept(after = { param -> if (!param.hasThrowable()) install(requireNotNull(param.thisObject)) }))
        Hooks.method(type, "onViewDetached", intercept(before = { param ->
                QsHeaderClickGuard.removeHeader(Reflect.getObjectField(param.thisObject, "header") as View)
                QsHeaderClickGuard.remove(Reflect.getObjectField(param.thisObject, "clock") as View)
                headers.remove(param.thisObject)?.forEach { (reference, clickable) ->
                    reference.get()?.let { view ->
                        QsHeaderClickGuard.remove(view)
                        view.setOnClickListener(null); view.isClickable = clickable
                    }
                }
            }))
        prefs.addListener {
            synchronized(headers) { headers.keys.toList() }.forEach { owner ->
                (Reflect.getObjectField(owner, "header") as View).post {
                    runCatching { if (headers.containsKey(owner)) install(owner) }
                }
            }
        }
    }
}
