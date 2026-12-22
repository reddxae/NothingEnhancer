package com.nothing.enhancer.hooks

internal enum class VolumeMediaAction(val value: String, val mediaKeyCode: Int) {
    NEXT("next", 87),                  // KeyEvent.KEYCODE_MEDIA_NEXT (Forward track)
    PREVIOUS("previous", 88),          // KeyEvent.KEYCODE_MEDIA_PREVIOUS (Rewind track)
    SKIP_PREVIOUS("skip_previous", 88), // Immediate previous track in queue
}

internal object VolumeMediaControlPolicy {
    const val KEYCODE_VOLUME_UP = 24
    const val KEYCODE_VOLUME_DOWN = 25
    const val FLAG_INTERACTIVE = 0x20000000
    const val FLAG_FALLBACK = 0x00000400
    const val FLAG_VIRTUAL_HARD_KEY = 0x00000040
    const val LONG_PRESS_MS = 400L

    fun isVolumeKey(keyCode: Int): Boolean =
        keyCode == KEYCODE_VOLUME_UP || keyCode == KEYCODE_VOLUME_DOWN

    fun actionForSetting(settingKey: String, rawValue: String?): VolumeMediaAction {
        val default = if (settingKey == SettingKeys.VOLUME_MEDIA_DOWN) VolumeMediaAction.PREVIOUS else VolumeMediaAction.NEXT
        return VolumeMediaAction.entries.firstOrNull { it.value == rawValue } ?: default
    }

    fun isEligibleEventFlags(flags: Int): Boolean =
        (flags and (FLAG_FALLBACK or FLAG_VIRTUAL_HARD_KEY)) == 0

    fun isMediaControllable(
        interactive: Boolean,
        audioMode: Int,
        musicActive: Boolean,
        musicActiveRemotely: Boolean,
        alarmActive: Boolean,
    ): Boolean = !interactive && audioMode == 0 && !alarmActive && (musicActive || musicActiveRemotely)
}
