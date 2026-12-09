package com.nothing.enhancer.hooks

import android.content.Context
import android.content.Intent
import android.content.BroadcastReceiver
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.nothing.enhancer.MainHook

class RecentsKillHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.RECENTS_KILL
        const val ACTION = "com.nothing.enhancer.KILL_RECENT_APP"
    }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_LAUNCHER) return
        val close = Reflect.findClass("com.android.quickstep.TaskShortcutFactory\$CloseSystemShortcut", scope.classLoader)
        val shortcut = Reflect.findClass("com.android.launcher3.popup.SystemShortcut", scope.classLoader)
        // Resolve by name so cross-version string IDs can't collide.
        fun moduleText(context: Context, name: String, fallback: String): String = try {
            val module = context.createPackageContext(MainHook.PKG_SELF, 0)
            val id = module.resources.getIdentifier(name, "string", MainHook.PKG_SELF)
            if (id == 0) fallback else module.getString(id)
        } catch (_: Exception) { fallback }
        fun label(context: Context) = moduleText(context, "recents_kill", "Force stop")
        fun enabled(self: Any?) = close.isInstance(self) && prefs.getBoolean(PREF_KEY, false)

        Hooks.methods(shortcut, "setIconAndLabelFor", intercept(after = after@{ param ->
                if (param.hasThrowable() || !enabled(param.thisObject)) return@after
                val text = param.args.getOrNull(1) as? TextView ?: return@after
                text.text = label(text.context)
            }))
        Hooks.methods(shortcut, "setIconAndContentDescriptionFor", intercept(after = after@{ param ->
                if (param.hasThrowable() || !enabled(param.thisObject)) return@after
                val view = param.args.firstOrNull() as? ImageView ?: return@after
                view.contentDescription = label(view.context)
            }))
        Hooks.methods(shortcut, "createAccessibilityAction", intercept(after = after@{ param ->
                if (param.hasThrowable() || !enabled(param.thisObject)) return@after
                val context = param.args.firstOrNull() as? Context ?: return@after
                val original = param.result as? AccessibilityNodeInfo.AccessibilityAction ?: return@after
                param.result = AccessibilityNodeInfo.AccessibilityAction(original.id, label(context))
            }))
        Hooks.methods(close, "onClick", intercept(before = before@{ param ->
                if (!prefs.getBoolean(PREF_KEY, false)) return@before
                val view = param.args.firstOrNull() as? View ?: return@before
                val container = Reflect.getObjectField(param.thisObject, "mTaskContainer")
                val task = Reflect.callMethod(container, "getTask")
                val key = Reflect.callMethod(task, "getKey")
                val packageName = Reflect.callMethod(key, "getPackageName") as? String ?: return@before
                val intent = Intent(ACTION).setPackage("android").apply {
                    putExtra("package_name", packageName)
                    putExtra("user_id", Reflect.getIntField(key, "userId"))
                }
                val context = view.context
                context.sendOrderedBroadcast(intent, null, object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, result: Intent) {
                        if (resultCode != Activity.RESULT_OK) {
                            val message = moduleText(context, "recents_kill_failed",
                                "Force-stop failed. Check System Framework scope and module logs in LSPosed")
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }, Handler(Looper.getMainLooper()), Activity.RESULT_CANCELED, null, null)
            }))
    }
}
