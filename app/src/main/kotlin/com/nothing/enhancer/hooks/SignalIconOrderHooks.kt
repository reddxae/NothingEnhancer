package com.nothing.enhancer.hooks

class SignalIconOrderHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.SWAP_WIFI_MOBILE
    }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != "com.android.systemui") return
        val listClass = Reflect.findClassIfExists(
            "com.android.systemui.statusbar.phone.ui.StatusBarIconList", scope.classLoader
        ) ?: Reflect.findClassIfExists(
            "com.android.systemui.statusbar.phone.StatusBarIconList", scope.classLoader
        ) ?: return

        Hooks.constructors(listClass, intercept(before = before@{ param ->
                @Suppress("UNCHECKED_CAST")
                val slots = param.args.firstOrNull() as? Array<String> ?: return@before
                param.args[0] = SignalIconOrder.reorder(slots, prefs.getBoolean(PREF_KEY, false))
            }))
    }
}

internal object SignalIconOrder {
    fun reorder(slots: Array<String>, enabled: Boolean): Array<String> {
        if (!enabled) return slots
        val wifi = slots.indexOf("wifi")
        val mobile = slots.indexOf("mobile")
        if (wifi < 0 || mobile < 0 || wifi > mobile) return slots
        return slots.copyOf().also {
            it[wifi] = slots[mobile]
            it[mobile] = slots[wifi]
        }
    }
}
