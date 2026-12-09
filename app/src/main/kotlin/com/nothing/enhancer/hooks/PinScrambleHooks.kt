package com.nothing.enhancer.hooks

import android.view.View
import android.widget.TextView
import com.nothing.enhancer.MainHook
import java.lang.ref.WeakReference
import java.security.SecureRandom

internal class PinScrambleHooks : HookModule {
    private class Key(view: View, val digit: Int, text: TextView,
        letters: TextView, val description: CharSequence?, val lettersVisibility: Int,
        val lettersText: CharSequence?) {
        val view = WeakReference(view)
        val text = WeakReference(text)
        val letters = WeakReference(letters)
    }
    private val originalField = "NothingEnhancer:originalPinKeys"

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val controller = Reflect.findClassIfExists("com.android.keyguard.KeyguardPinViewController", scope.classLoader)
            ?: return
        Hooks.methods(controller, "onViewAttached", intercept(after = after@{ param ->
                if (param.hasThrowable()) return@after
                val root = Reflect.getObjectField(param.thisObject, "mView") as? View ?: return@after
                @Suppress("UNCHECKED_CAST")
                val saved = Reflect.getAdditionalInstanceField(root, originalField) as? List<Key>
                if (saved == null && !prefs.getBoolean(SettingKeys.SCRAMBLE_PIN, false)) return@after
                val keys = saved ?: (0..9).map { digit ->
                    val id = root.resources.getIdentifier("key$digit", "id", MainHook.PKG_SYSTEMUI)
                    if (id == 0) return@after
                    val key = root.findViewById<View>(id) ?: return@after
                    val text = Reflect.getObjectField(key, "mDigitText") as? TextView ?: return@after
                    val letters = Reflect.getObjectField(key, "mKlondikeText") as? TextView ?: return@after
                    Key(key, Reflect.getIntField(key, "mDigit"), text, letters,
                        key.contentDescription, letters.visibility, letters.text)
                }
                if (keys.map { it.digit }.toSet() != (0..9).toSet()) return@after
                if (saved == null) Reflect.setAdditionalInstanceField(root, originalField, keys)
                if (!prefs.getBoolean(SettingKeys.SCRAMBLE_PIN, false)) {
                    for (key in keys) assign(key, key)
                    return@after
                }
                val shuffled = keys.toMutableList()
                java.util.Collections.shuffle(shuffled, SecureRandom())
                try {
                    for ((index, key) in keys.withIndex()) assign(key, shuffled[index])
                } catch (_: Throwable) {
                    for (key in keys) {
                        try { assign(key, key) } catch (_: Throwable) {}
                    }
                    Hooks.log("NothingEnhancer:PIN Native keypad remapping unavailable")
                }
            }))
    }

    private fun assign(key: Key, source: Key) {
        val view = key.view.get() ?: return
        val text = key.text.get() ?: return
        val letters = key.letters.get() ?: return
        Reflect.setIntField(view, "mDigit", source.digit)
        text.text = source.digit.toString()
        letters.text = source.lettersText
        letters.visibility = source.lettersVisibility
        view.contentDescription = source.description
    }
}
