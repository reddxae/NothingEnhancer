package com.nothing.enhancer.hooks

import android.content.Context
import android.provider.Settings

internal enum class EssentialAction(val value: String) {
    NONE("none"), FLASHLIGHT("flashlight"), GLYPH("glyph"), SCREENSHOT("screenshot"),
    PLAY_PAUSE("play_pause"), NEXT("next"), PREVIOUS("previous"), SKIP_PREVIOUS("skip_previous"),
    RINGER("ringer"), ASSIST("assist"), LOCKDOWN("lockdown"), LAUNCH("launch");

    val isMediaAction: Boolean
        get() = this == PLAY_PAUSE || this == NEXT || this == PREVIOUS || this == SKIP_PREVIOUS
}

internal data class EssentialBinding(
    val action: EssentialAction,
    val packageName: String? = null,
    val userId: Int? = null,
) {
    val profileUserId: Int get() = userId ?: 0
    fun value(): String = if (action == EssentialAction.LAUNCH) launch(requireNotNull(packageName), userId) else action.value
    fun matchesApp(targetPackage: String, targetUserId: Int): Boolean =
        action == EssentialAction.LAUNCH && packageName == targetPackage && profileUserId == targetUserId

    companion object {
        private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*")
        private const val MAX_USER_ID = 999_999
        fun parse(value: String?): EssentialBinding {
            if (value != null && value.startsWith("launch:")) {
                val raw = value.removePrefix("launch:")
                val at = raw.indexOf('@')
                if (at < 0) {
                    if (raw.length in 1..255 && packagePattern.matches(raw))
                        return EssentialBinding(EssentialAction.LAUNCH, raw, null)
                } else if (raw.indexOf('@', at + 1) < 0) {
                    val name = raw.substring(0, at)
                    val uid = raw.substring(at + 1).toIntOrNull()
                    if (name.length in 1..255 && packagePattern.matches(name) && uid != null && uid in 1..MAX_USER_ID)
                        return EssentialBinding(EssentialAction.LAUNCH, name, uid)
                }
            }
            return EssentialBinding(EssentialAction.entries.firstOrNull {
                it != EssentialAction.LAUNCH && it.value == value
            } ?: EssentialAction.NONE)
        }
        fun launch(packageName: String, userId: Int? = null): String {
            val normalizedUser = userId?.takeIf { it != 0 }
            val value = if (normalizedUser != null) "launch:$packageName@$normalizedUser" else "launch:$packageName"
            require(parse(value).action == EssentialAction.LAUNCH)
            return value
        }
    }
}

internal object EssentialAssistantPolicy {
    const val SETTING_ASSISTANT = "assistant"

    fun hasConfiguredComponent(rawSetting: String?): Boolean {
        val trimmed = rawSetting?.trim() ?: return false
        if (trimmed.isEmpty()) return false
        val slash = trimmed.indexOf('/')
        return slash > 0 && slash < trimmed.lastIndex && trimmed.indexOf('/', slash + 1) < 0
    }

    fun isConfigured(context: Context): Boolean {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, SETTING_ASSISTANT)
        }.getOrNull()
        return hasConfiguredComponent(raw)
    }
}

internal object EssentialBindingCleaner {
    fun staleGestureKeys(
        stored: Map<String, *>,
        targetPackage: String? = null,
        targetUserId: Int? = null,
        targetAction: EssentialAction? = null,
        isAssistantAvailable: () -> Boolean = { true },
        isAvailable: (packageName: String, userId: Int) -> Boolean,
    ): List<String> = EssentialGesture.entries.mapNotNull { gesture ->
        val binding = EssentialBinding.parse(stored[gesture.key] as? String)
        if (targetAction != null && binding.action != targetAction) return@mapNotNull null
        when (binding.action) {
            EssentialAction.ASSIST -> if (!isAssistantAvailable()) gesture.key else null
            EssentialAction.LAUNCH -> {
                val pkg = binding.packageName ?: return@mapNotNull null
                if (targetPackage != null && pkg != targetPackage) return@mapNotNull null
                if (targetUserId != null && binding.profileUserId != targetUserId) return@mapNotNull null
                if (!isAvailable(pkg, binding.profileUserId)) gesture.key else null
            }
            else -> null
        }
    }
}

internal enum class EssentialGesture(val key: String) {
    SINGLE(SettingKeys.ESSENTIAL_KEY_SINGLE), DOUBLE(SettingKeys.ESSENTIAL_KEY_DOUBLE),
    TRIPLE(SettingKeys.ESSENTIAL_KEY_TRIPLE), LONG(SettingKeys.ESSENTIAL_KEY_LONG)
}

// scanCode 250 reports KEYCODE_UNKNOWN on stock and KEYCODE_STEM_1 on debloated ROM.
internal object EssentialKeyPolicy {
    fun matches(keyCode: Int, scanCode: Int) =
        scanCode == 250 && (keyCode == 0 || keyCode == 265)
    fun nextRingerMode(mode: Int): Int = when (mode) { 2 -> 1; 1 -> 0; else -> 2 }
    fun shouldShowMediaHapticNotice(stored: Map<String, *>): Boolean {
        if (stored[SettingKeys.ESSENTIAL_KEY_HAPTIC] != true) return false
        return EssentialGesture.entries.any { gesture ->
            EssentialBinding.parse(stored[gesture.key] as? String).action.isMediaAction
        }
    }
}

internal class EssentialKeyOwnership {
    private var owned: Long? = null
    private var started: Long? = null
    @Synchronized fun capture(action: Int, downTime: Long, repeat: Int, enabled: Boolean): Boolean = when (action) {
        0 -> when {
            owned == downTime -> true
            repeat != 0 || started == downTime -> false
            else -> { started = downTime; owned = if (enabled) downTime else null; enabled }
        }
        1 -> if (owned == downTime) { owned = null; true } else false
        else -> false
    }
}

internal class CallHapticSession(initialState: Int) {
    private var connected = initialState == 5 || initialState == 6
    private var finished = initialState == 7 || initialState == 8
    fun update(state: Int): Int {
        if (finished) return 0
        if (state == 5 && !connected) { connected = true; return 1 }
        if (state == 6) connected = true
        if (state == 7 || state == 8) { finished = true; return if (connected) 2 else 0 }
        return 0
    }
}
