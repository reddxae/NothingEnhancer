package com.nothing.enhancer.hooks

internal object SettingKeys {
    const val STATUS_BAR_DT2S = "pref_status_bar_double_tap_to_sleep"
    const val BLUETOOTH_BATTERY = "pref_bluetooth_battery"
    const val SWAP_WIFI_MOBILE = "pref_swap_wifi_mobile_icons"
    const val STACKED_MOBILE = "pref_stacked_mobile_icons"
    const val ALIGN_BATTERY_PERCENTAGE = "pref_align_battery_percentage"
    const val ALIGN_MODES_ICON = "pref_align_modes_icon"
    const val SHOW_DAY_OF_WEEK = "clock_show_dow"
    const val DAY_OF_WEEK_SIZE = "clock_dow_size"

    const val QS_SECONDS = "clock_show_seconds_only_qs"
    const val QS_CARRIER_INFO = "pref_qs_carrier_info"
    const val QS_COLLAPSED_BRIGHTNESS = "pref_qs_collapsed_brightness"
    const val QS_DATE_CALENDAR = "pref_qs_date_calendar"
    const val QS_BATTERY_SETTINGS = "pref_qs_battery_settings"
    const val QS_TILE_FADE = "pref_qs_tile_label_fade"
    const val SCREEN_RECORD_PREFERENCE = "pref_screen_record_preference"

    const val LOCKSCREEN_DT2S = "pref_lockscreen_double_tap_to_sleep"
    const val LOCKSCREEN_FIX_WAKE_SYNC = "pref_lockscreen_fix_wake_sync"
    const val SCRAMBLE_PIN = "scramble_pin"

    const val BLUETOOTH_VOLUME_FIX = "pref_bluetooth_volume_restore_fix"

    const val ESSENTIAL_KEY_REMAP = "pref_essential_key_remap"
    const val ESSENTIAL_KEY_SINGLE = "pref_essential_key_single"
    const val ESSENTIAL_KEY_DOUBLE = "pref_essential_key_double"
    const val ESSENTIAL_KEY_TRIPLE = "pref_essential_key_triple"
    const val ESSENTIAL_KEY_LONG = "pref_essential_key_long"
    const val ESSENTIAL_KEY_HAPTIC = "pref_essential_key_haptic"

    const val GLYPH_TOY_AOD_SCHEDULE = "pref_glyph_toy_aod_schedule"
    const val GLYPH_TOY_AOD_START = "pref_glyph_toy_aod_start"
    const val GLYPH_TOY_AOD_END = "pref_glyph_toy_aod_end"
    const val GLYPH_PROGRESS_ALL_APPS = "pref_glyph_progress_all_apps"

    const val CALL_STATUS_HAPTIC = "pref_call_status_haptic"
    const val CALL_VIBRATION_STRENGTH = "pref_call_vibration_strength"

    const val RECENTS_KILL = "pref_recents_kill_app"
    const val HIDDEN_SEARCH_ENTRIES = "pref_hidden_search_entries"
    const val LAUNCHER_FIX_SEARCH_WITH_LAUNCH = "pref_launcher_fix_search_with_launch"
    const val LAUNCHER_FIX_SEARCH_RESULTS_SETTINGS = "pref_launcher_fix_search_results_settings"
    const val LAUNCHER_FIX_PREDICTIVE_BACK = "pref_launcher_fix_predictive_back"
    const val LAUNCHER_FIX_WORK_STUTTERS = "pref_launcher_fix_work_stutters"
    const val LAUNCHER_HIDE_SHORTCUT_BADGES = "pref_launcher_hide_shortcut_badges"
    const val LAUNCHER_HIDE_WORK_BADGES = "pref_launcher_hide_work_badges"
    const val LAUNCHER_RECENTS_HAPTIC = "pref_launcher_recents_haptic"
    const val LAUNCHER_ALL_APPS_HAPTIC = "pref_launcher_all_apps_haptic"
    const val LAUNCHER_DOCK_SEARCH_HAPTIC = "pref_launcher_dock_search_haptic"

    const val CLIPBOARD_FIX_SENSITIVE_PREVIEW = "pref_clipboard_fix_sensitive_preview"
    const val OVERLAY_HIDE_A11Y_DISMISS = "pref_overlay_hide_a11y_dismiss"
    const val SCREENSHOT_SAVE_WORK_TO_PRIMARY = "pref_screenshot_save_work_to_primary"
    const val SCREENSHOT_DISABLE_FLASH = "pref_screenshot_disable_flash"
    const val SCREENSHOT_WORK_FLASH = "pref_screenshot_work_flash"
    const val SCREENSHOT_THREE_FINGER_FIX = "pref_screenshot_three_finger_fix"

    const val MEDIA_LEGACY_GLOW = "pref_media_legacy_glow"
    const val MEDIA_HIDE_EXPLICIT = "pref_media_hide_explicit"
    const val MEDIA_CENTER_TEXT = "pref_media_center_text"
    const val MEDIA_NO_WAVE = "pref_media_disable_artwork_wave"
    const val VOLUME_MEDIA_CONTROL = "pref_volume_media_control"
    const val VOLUME_MEDIA_UP = "pref_volume_media_up"
    const val VOLUME_MEDIA_DOWN = "pref_volume_media_down"

    val publicKeys = setOf(
        STATUS_BAR_DT2S, BLUETOOTH_BATTERY, SWAP_WIFI_MOBILE, STACKED_MOBILE,
        ALIGN_BATTERY_PERCENTAGE, ALIGN_MODES_ICON, SHOW_DAY_OF_WEEK, DAY_OF_WEEK_SIZE,
        QS_SECONDS, QS_CARRIER_INFO, QS_COLLAPSED_BRIGHTNESS, QS_DATE_CALENDAR, QS_BATTERY_SETTINGS, QS_TILE_FADE, SCREEN_RECORD_PREFERENCE,
        LOCKSCREEN_DT2S, LOCKSCREEN_FIX_WAKE_SYNC, SCRAMBLE_PIN,
        BLUETOOTH_VOLUME_FIX,
        ESSENTIAL_KEY_REMAP, ESSENTIAL_KEY_SINGLE, ESSENTIAL_KEY_DOUBLE, ESSENTIAL_KEY_TRIPLE, ESSENTIAL_KEY_LONG, ESSENTIAL_KEY_HAPTIC,
        GLYPH_TOY_AOD_SCHEDULE, GLYPH_TOY_AOD_START, GLYPH_TOY_AOD_END, GLYPH_PROGRESS_ALL_APPS,
        CALL_STATUS_HAPTIC, CALL_VIBRATION_STRENGTH,
        RECENTS_KILL, HIDDEN_SEARCH_ENTRIES, LAUNCHER_FIX_SEARCH_WITH_LAUNCH,
        LAUNCHER_FIX_SEARCH_RESULTS_SETTINGS, LAUNCHER_FIX_PREDICTIVE_BACK,
        LAUNCHER_FIX_WORK_STUTTERS,
        LAUNCHER_HIDE_SHORTCUT_BADGES, LAUNCHER_HIDE_WORK_BADGES,
        LAUNCHER_RECENTS_HAPTIC, LAUNCHER_ALL_APPS_HAPTIC, LAUNCHER_DOCK_SEARCH_HAPTIC,
        CLIPBOARD_FIX_SENSITIVE_PREVIEW, OVERLAY_HIDE_A11Y_DISMISS, SCREENSHOT_SAVE_WORK_TO_PRIMARY,
        SCREENSHOT_DISABLE_FLASH, SCREENSHOT_WORK_FLASH, SCREENSHOT_THREE_FINGER_FIX,
        MEDIA_LEGACY_GLOW, MEDIA_HIDE_EXPLICIT, MEDIA_CENTER_TEXT, MEDIA_NO_WAVE,
        VOLUME_MEDIA_CONTROL, VOLUME_MEDIA_UP, VOLUME_MEDIA_DOWN,
    )
}
