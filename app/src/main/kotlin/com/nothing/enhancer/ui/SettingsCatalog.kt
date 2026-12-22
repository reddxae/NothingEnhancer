package com.nothing.enhancer.ui

import com.nothing.enhancer.R
import com.nothing.enhancer.hooks.SettingKeys

internal enum class SettingKind {
    SWITCH,
    ACTION,
    WEEKDAY_SIZE,
    SEARCH,
    SCREEN_RECORD,
    ESSENTIAL_ACTION,
    VIBRATION_STRENGTH,
    VOLUME_MEDIA_ACTION,
    TIME,
}

internal enum class SettingAction {
    GLYPH_TOY_AOD_SETTINGS,
    GLYPH_PROGRESS_SETTINGS,
    SEARCH_ENGINE_SETTINGS,
    SCREENSHOT_GESTURE_SETTINGS,
}

internal enum class RestartTarget(val messageRes: Int) {
    SYSTEM_UI(R.string.restart_systemui_to_apply),
    LAUNCHER(R.string.restart_launcher_to_apply),
}

internal data class Setting(
    val key: String,
    val title: Int,
    val summary: Int? = null,
    val kind: SettingKind = SettingKind.SWITCH,
    val dependency: String? = null,
    val restartTarget: RestartTarget? = null,
    val action: SettingAction? = null,
) {
    val restart: Boolean get() = restartTarget != null
}

internal data class SettingsSection(val title: Int, val settings: List<Setting>)

internal val settingsSections = listOf(
    SettingsSection(R.string.cat_statusbar, listOf(
        Setting(SettingKeys.STATUS_BAR_DT2S, R.string.pref_status_bar_double_tap_to_sleep_title),
        Setting(SettingKeys.BLUETOOTH_BATTERY, R.string.pref_bluetooth_battery),
        Setting(SettingKeys.SWAP_WIFI_MOBILE, R.string.pref_swap_wifi_mobile_icons_title, restartTarget = RestartTarget.SYSTEM_UI),
        Setting(SettingKeys.STACKED_MOBILE, R.string.pref_stacked_mobile_icons, restartTarget = RestartTarget.SYSTEM_UI),
        Setting(SettingKeys.ALIGN_BATTERY_PERCENTAGE, R.string.pref_align_battery_percentage),
        Setting(SettingKeys.ALIGN_MODES_ICON, R.string.pref_align_modes_icon),
        Setting(SettingKeys.SHOW_DAY_OF_WEEK, R.string.pref_clock_dow),
        Setting(SettingKeys.DAY_OF_WEEK_SIZE, R.string.pref_clock_dow_size, kind = SettingKind.WEEKDAY_SIZE, dependency = SettingKeys.SHOW_DAY_OF_WEEK),
    )),
    SettingsSection(R.string.cat_qs, listOf(
        Setting(SettingKeys.QS_SECONDS, R.string.pref_clock_seconds_only_qs),
        Setting(SettingKeys.QS_CARRIER_INFO, R.string.pref_qs_carrier_info, R.string.pref_qs_carrier_info_desc),
        Setting(SettingKeys.QS_COLLAPSED_BRIGHTNESS, R.string.pref_qs_collapsed_brightness),
        Setting(SettingKeys.QS_DATE_CALENDAR, R.string.pref_qs_date_calendar),
        Setting(SettingKeys.QS_BATTERY_SETTINGS, R.string.pref_qs_battery_settings),
        Setting(SettingKeys.QS_TILE_FADE, R.string.pref_qs_tile_label_fade, R.string.pref_qs_tile_label_fade_desc),
        Setting(SettingKeys.SCREEN_RECORD_PREFERENCE, R.string.pref_screen_record_preference, kind = SettingKind.SCREEN_RECORD),
    )),
    SettingsSection(R.string.cat_lockscreen, listOf(
        Setting(SettingKeys.LOCKSCREEN_DT2S, R.string.pref_lockscreen_double_tap_to_sleep_title, restartTarget = RestartTarget.SYSTEM_UI),
        Setting(SettingKeys.LOCKSCREEN_FIX_WAKE_SYNC, R.string.pref_lockscreen_fix_wake_sync, R.string.pref_lockscreen_fix_wake_sync_desc),
        Setting(SettingKeys.SCRAMBLE_PIN, R.string.title_scramble_pin),
    )),
    SettingsSection(R.string.cat_bluetooth, listOf(
        Setting(SettingKeys.BLUETOOTH_VOLUME_FIX, R.string.pref_bluetooth_volume_restore_fix, R.string.pref_bluetooth_volume_restore_fix_desc),
    )),
    SettingsSection(R.string.cat_essential_key, listOf(
        Setting(SettingKeys.ESSENTIAL_KEY_REMAP, R.string.pref_essential_key_remap),
        Setting(SettingKeys.ESSENTIAL_KEY_SINGLE, R.string.essential_single_press, kind = SettingKind.ESSENTIAL_ACTION, dependency = SettingKeys.ESSENTIAL_KEY_REMAP),
        Setting(SettingKeys.ESSENTIAL_KEY_DOUBLE, R.string.essential_double_press, kind = SettingKind.ESSENTIAL_ACTION, dependency = SettingKeys.ESSENTIAL_KEY_REMAP),
        Setting(SettingKeys.ESSENTIAL_KEY_TRIPLE, R.string.essential_triple_press, kind = SettingKind.ESSENTIAL_ACTION, dependency = SettingKeys.ESSENTIAL_KEY_REMAP),
        Setting(SettingKeys.ESSENTIAL_KEY_LONG, R.string.essential_long_press, kind = SettingKind.ESSENTIAL_ACTION, dependency = SettingKeys.ESSENTIAL_KEY_REMAP),
        Setting(SettingKeys.ESSENTIAL_KEY_HAPTIC, R.string.pref_essential_key_haptic, dependency = SettingKeys.ESSENTIAL_KEY_REMAP),
    )),
    SettingsSection(R.string.cat_glyph_interface, listOf(
        Setting(SettingKeys.GLYPH_TOY_AOD_SCHEDULE, R.string.pref_glyph_toy_aod_schedule, action = SettingAction.GLYPH_TOY_AOD_SETTINGS),
        Setting(SettingKeys.GLYPH_TOY_AOD_START, R.string.pref_glyph_toy_aod_from, kind = SettingKind.TIME, dependency = SettingKeys.GLYPH_TOY_AOD_SCHEDULE),
        Setting(SettingKeys.GLYPH_TOY_AOD_END, R.string.pref_glyph_toy_aod_to, kind = SettingKind.TIME, dependency = SettingKeys.GLYPH_TOY_AOD_SCHEDULE),
        Setting(SettingKeys.GLYPH_PROGRESS_ALL_APPS, R.string.pref_glyph_progress_all_apps, action = SettingAction.GLYPH_PROGRESS_SETTINGS),
    )),
    SettingsSection(R.string.cat_calls, listOf(
        Setting(SettingKeys.CALL_STATUS_HAPTIC, R.string.pref_call_status_haptic),
        Setting(SettingKeys.CALL_VIBRATION_STRENGTH, R.string.pref_call_vibration_strength, kind = SettingKind.VIBRATION_STRENGTH, dependency = SettingKeys.CALL_STATUS_HAPTIC),
    )),
    SettingsSection(R.string.cat_launcher, listOf(
        Setting(SettingKeys.RECENTS_KILL, R.string.pref_recents_kill_app, R.string.pref_recents_kill_app_desc),
        Setting(SettingKeys.LAUNCHER_FIX_PREDICTIVE_BACK, R.string.pref_launcher_fix_predictive_back, R.string.pref_launcher_fix_predictive_back_desc),
        Setting(SettingKeys.LAUNCHER_FIX_WORK_STUTTERS, R.string.pref_launcher_fix_work_stutters, R.string.pref_launcher_fix_work_stutters_desc),
        Setting(SettingKeys.LAUNCHER_HIDE_SHORTCUT_BADGES, R.string.pref_launcher_hide_shortcut_badges, restartTarget = RestartTarget.LAUNCHER),
        Setting(SettingKeys.LAUNCHER_HIDE_WORK_BADGES, R.string.pref_launcher_hide_work_badges, restartTarget = RestartTarget.LAUNCHER),
        Setting(SettingKeys.LAUNCHER_RECENTS_HAPTIC, R.string.pref_launcher_recents_haptic),
        Setting(SettingKeys.LAUNCHER_ALL_APPS_HAPTIC, R.string.pref_launcher_all_apps_haptic),
    )),
    SettingsSection(R.string.cat_universal_search, listOf(
        Setting(SettingKeys.HIDDEN_SEARCH_ENTRIES, R.string.pref_hidden_search_entries, R.string.pref_hidden_search_entries_desc, kind = SettingKind.SEARCH),
        Setting("action_search_engine_settings", R.string.pref_search_engine_settings, R.string.pref_search_engine_settings_desc, kind = SettingKind.ACTION, action = SettingAction.SEARCH_ENGINE_SETTINGS),
        Setting(SettingKeys.LAUNCHER_FIX_SEARCH_WITH_LAUNCH, R.string.pref_launcher_fix_search_with_launch, R.string.pref_launcher_fix_search_with_launch_desc),
        Setting(SettingKeys.LAUNCHER_FIX_SEARCH_RESULTS_SETTINGS, R.string.pref_launcher_fix_search_results_settings, R.string.pref_launcher_fix_search_results_settings_desc),
        Setting(SettingKeys.LAUNCHER_DOCK_SEARCH_HAPTIC, R.string.pref_launcher_dock_search_haptic),
    )),
    SettingsSection(R.string.cat_overlays, listOf(
        Setting(SettingKeys.CLIPBOARD_FIX_SENSITIVE_PREVIEW, R.string.pref_clipboard_fix_sensitive_preview, R.string.pref_clipboard_fix_sensitive_preview_desc),
        Setting(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, R.string.pref_overlay_hide_a11y_dismiss, R.string.pref_overlay_hide_a11y_dismiss_desc),
        Setting(SettingKeys.SCREENSHOT_SAVE_WORK_TO_PRIMARY, R.string.pref_screenshot_save_work_to_primary, R.string.pref_screenshot_save_work_to_primary_desc),
        Setting(SettingKeys.SCREENSHOT_DISABLE_FLASH, R.string.pref_screenshot_disable_flash),
        Setting(SettingKeys.SCREENSHOT_WORK_FLASH, R.string.pref_screenshot_work_flash),
        Setting(SettingKeys.SCREENSHOT_THREE_FINGER_FIX, R.string.pref_screenshot_three_finger_fix, action = SettingAction.SCREENSHOT_GESTURE_SETTINGS),
    )),
    SettingsSection(R.string.cat_media, listOf(
        Setting(SettingKeys.MEDIA_LEGACY_GLOW, R.string.pref_media_legacy_glow, restartTarget = RestartTarget.SYSTEM_UI),
        Setting(SettingKeys.MEDIA_HIDE_EXPLICIT, R.string.pref_media_hide_explicit),
        Setting(SettingKeys.MEDIA_CENTER_TEXT, R.string.pref_media_center_text),
        Setting(SettingKeys.MEDIA_NO_WAVE, R.string.pref_media_disable_artwork_wave, R.string.pref_media_disable_artwork_wave_desc),
        Setting(SettingKeys.VOLUME_MEDIA_CONTROL, R.string.pref_volume_media_control, R.string.pref_volume_media_control_desc),
        Setting(SettingKeys.VOLUME_MEDIA_UP, R.string.pref_volume_media_up, kind = SettingKind.VOLUME_MEDIA_ACTION, dependency = SettingKeys.VOLUME_MEDIA_CONTROL),
        Setting(SettingKeys.VOLUME_MEDIA_DOWN, R.string.pref_volume_media_down, kind = SettingKind.VOLUME_MEDIA_ACTION, dependency = SettingKeys.VOLUME_MEDIA_CONTROL),
    )),
)
