package com.nothing.enhancer.ui

import com.nothing.enhancer.R
import com.nothing.enhancer.hooks.SettingKeys
import org.junit.Assert.*
import org.junit.Test

class SettingsCatalogTest {
    @Test fun batteryPercentageAlignmentIsIndependentLiveSwitchAndOldIconAlignmentIsAbsent() {
        val statusBar = settingsSections.single { it.title == R.string.cat_statusbar }.settings
        val alignment = statusBar.single { it.key == SettingKeys.ALIGN_BATTERY_PERCENTAGE }
        assertEquals(R.string.pref_align_battery_percentage, alignment.title)
        assertNull(alignment.summary)
        assertEquals(SettingKind.SWITCH, alignment.kind)
        assertNull(alignment.dependency)
        assertFalse(alignment.restart)
        assertTrue(SettingKeys.ALIGN_BATTERY_PERCENTAGE in SettingKeys.publicKeys)

        val keys = settingsSections.flatMap { it.settings }.map { it.key }.toSet()
        for (removed in setOf(
            "fix_status_bar_battery_size",
            "fix_battery_percent_alignment",
        )) {
            assertFalse(removed in keys)
            assertFalse(removed in SettingKeys.publicKeys)
        }
    }

    @Test fun publicProviderKeysExactlyMatchSettingsAndExcludePrivateCatalog() {
        assertEquals(
            settingsSections.flatMap { it.settings }.filter { it.kind != SettingKind.ACTION }.map { it.key }.toSet(),
            SettingKeys.publicKeys,
        )
        assertFalse("_essential_search_catalog" in SettingKeys.publicKeys)
        assertFalse("last_mode" in SettingKeys.publicKeys)
        assertFalse("action_search_engine_settings" in SettingKeys.publicKeys)
    }

    @Test fun preservesExistingGroupsAndAddsGlyphInterfaceAndLauncherBadgeSwitches() {
        assertEquals(listOf(8, 7, 3, 1, 6, 4, 2, 7, 5, 6, 7), settingsSections.map { it.settings.size })
        val keys = settingsSections.flatMap { it.settings }.map { it.key }
        assertEquals(56, keys.toSet().size)
        assertEquals(listOf(
            "pref_status_bar_double_tap_to_sleep", "pref_bluetooth_battery",
            "pref_swap_wifi_mobile_icons", "pref_stacked_mobile_icons", "pref_align_battery_percentage",
            "pref_align_modes_icon",
            "clock_show_dow", "clock_dow_size",
            "clock_show_seconds_only_qs", "pref_qs_carrier_info", "pref_qs_collapsed_brightness",
            "pref_qs_date_calendar", "pref_qs_battery_settings", "pref_qs_tile_label_fade", "pref_screen_record_preference",
            "pref_lockscreen_double_tap_to_sleep", "pref_lockscreen_fix_wake_sync", "scramble_pin",
            "pref_bluetooth_volume_restore_fix",
            "pref_essential_key_remap", "pref_essential_key_single", "pref_essential_key_double", "pref_essential_key_triple",
            "pref_essential_key_long", "pref_essential_key_haptic",
            "pref_glyph_toy_aod_schedule", "pref_glyph_toy_aod_start", "pref_glyph_toy_aod_end",
            "pref_glyph_progress_all_apps",
            "pref_call_status_haptic", "pref_call_vibration_strength",
            "pref_recents_kill_app",
            "pref_launcher_fix_predictive_back",
            "pref_launcher_fix_work_stutters",
            "pref_launcher_hide_shortcut_badges", "pref_launcher_hide_work_badges",
            "pref_launcher_recents_haptic", "pref_launcher_all_apps_haptic",
            "pref_hidden_search_entries", "action_search_engine_settings",
            "pref_launcher_fix_search_with_launch",
            "pref_launcher_fix_search_results_settings",
            "pref_launcher_dock_search_haptic",
            "pref_clipboard_fix_sensitive_preview", "pref_overlay_hide_a11y_dismiss",
            "pref_screenshot_save_work_to_primary", "pref_screenshot_disable_flash", "pref_screenshot_work_flash",
            "pref_screenshot_three_finger_fix",
            "pref_media_legacy_glow", "pref_media_hide_explicit",
            "pref_media_center_text", "pref_media_disable_artwork_wave",
            "pref_volume_media_control", "pref_volume_media_up", "pref_volume_media_down",
        ), keys)
        for (removed in listOf(
            "clock_show_seconds", "fix_battery_percent_alignment", "pref_launcher_anim_expo",
            "pref_bluetooth_disable_safe_volume", "pref_media_optical_play_pause",
            "pref_hide_nothing_account", "pref_aosp_lockscreen_accessibility",
        )) {
            assertFalse(removed in keys)
            assertFalse(removed in SettingKeys.publicKeys)
        }
    }

    @Test fun preservesDependencyAndLiveVersusRestartBehaviour() {
        val settings = settingsSections.flatMap { it.settings }
        assertEquals(43, settings.count { it.kind == SettingKind.SWITCH })
        val qsCarrier = settings.single { it.key == SettingKeys.QS_CARRIER_INFO }
        assertEquals(SettingKind.SWITCH, qsCarrier.kind)
        assertNull(qsCarrier.dependency)
        assertFalse(qsCarrier.restart)
        assertEquals(R.string.pref_qs_carrier_info, qsCarrier.title)
        assertEquals(R.string.pref_qs_carrier_info_desc, qsCarrier.summary)
        val qsBrightness = settings.single { it.key == SettingKeys.QS_COLLAPSED_BRIGHTNESS }
        assertEquals(SettingKind.SWITCH, qsBrightness.kind)
        assertNull(qsBrightness.dependency)
        assertFalse(qsBrightness.restart)
        assertEquals(R.string.pref_qs_collapsed_brightness, qsBrightness.title)
        assertNull(qsBrightness.summary)
        val modesAlign = settings.single { it.key == SettingKeys.ALIGN_MODES_ICON }
        assertEquals(SettingKind.SWITCH, modesAlign.kind)
        assertNull(modesAlign.dependency)
        assertFalse(modesAlign.restart)
        assertEquals(R.string.pref_align_modes_icon, modesAlign.title)
        assertNull(modesAlign.summary)
        assertEquals("clock_show_dow", settings.single { it.key == "clock_dow_size" }.dependency)
        assertEquals(SettingKind.SEARCH, settings.single { it.key == "pref_hidden_search_entries" }.kind)
        val searchLaunchFix = settings.single { it.key == SettingKeys.LAUNCHER_FIX_SEARCH_WITH_LAUNCH }
        assertEquals(SettingKind.SWITCH, searchLaunchFix.kind)
        assertNull(searchLaunchFix.dependency)
        assertFalse(searchLaunchFix.restart)
        assertEquals(R.string.pref_launcher_fix_search_with_launch_desc, searchLaunchFix.summary)
        val searchResultsFix = settings.single { it.key == SettingKeys.LAUNCHER_FIX_SEARCH_RESULTS_SETTINGS }
        assertEquals(SettingKind.SWITCH, searchResultsFix.kind)
        assertNull(searchResultsFix.dependency)
        assertFalse(searchResultsFix.restart)
        assertEquals(R.string.pref_launcher_fix_search_results_settings_desc, searchResultsFix.summary)
        val predictiveBackFix = settings.single { it.key == SettingKeys.LAUNCHER_FIX_PREDICTIVE_BACK }
        assertEquals(SettingKind.SWITCH, predictiveBackFix.kind)
        assertNull(predictiveBackFix.dependency)
        assertFalse(predictiveBackFix.restart)
        assertEquals(R.string.pref_launcher_fix_predictive_back, predictiveBackFix.title)
        assertEquals(R.string.pref_launcher_fix_predictive_back_desc, predictiveBackFix.summary)
        val workStuttersFix = settings.single { it.key == SettingKeys.LAUNCHER_FIX_WORK_STUTTERS }
        assertEquals(SettingKind.SWITCH, workStuttersFix.kind)
        assertNull(workStuttersFix.dependency)
        assertFalse(workStuttersFix.restart)
        assertEquals(R.string.pref_launcher_fix_work_stutters, workStuttersFix.title)
        assertEquals(R.string.pref_launcher_fix_work_stutters_desc, workStuttersFix.summary)
        val lockscreenWakeSync = settings.single { it.key == SettingKeys.LOCKSCREEN_FIX_WAKE_SYNC }
        assertEquals(SettingKind.SWITCH, lockscreenWakeSync.kind)
        assertNull(lockscreenWakeSync.dependency)
        assertFalse(lockscreenWakeSync.restart)
        assertEquals(R.string.pref_lockscreen_fix_wake_sync, lockscreenWakeSync.title)
        assertEquals(R.string.pref_lockscreen_fix_wake_sync_desc, lockscreenWakeSync.summary)
        assertEquals(SettingKind.SCREEN_RECORD, settings.single { it.key == "pref_screen_record_preference" }.kind)
        assertEquals(setOf(
            "pref_swap_wifi_mobile_icons", "pref_stacked_mobile_icons",
            "pref_lockscreen_double_tap_to_sleep",
            "pref_launcher_hide_shortcut_badges", "pref_launcher_hide_work_badges",
            "pref_media_legacy_glow",
        ), settings.filter { it.restart }.map { it.key }.toSet())
        assertEquals(setOf(
            "pref_swap_wifi_mobile_icons", "pref_stacked_mobile_icons",
            "pref_lockscreen_double_tap_to_sleep",
            "pref_media_legacy_glow",
        ), settings.filter { it.restartTarget == RestartTarget.SYSTEM_UI }.map { it.key }.toSet())
        assertEquals(setOf(
            "pref_launcher_hide_shortcut_badges", "pref_launcher_hide_work_badges",
        ), settings.filter { it.restartTarget == RestartTarget.LAUNCHER }.map { it.key }.toSet())
        assertEquals(R.string.restart_systemui_to_apply, RestartTarget.SYSTEM_UI.messageRes)
        assertEquals(R.string.restart_launcher_to_apply, RestartTarget.LAUNCHER.messageRes)
        assertFalse(settings.single { it.key == "pref_media_hide_explicit" }.restart)
        assertNull(settings.single { it.key == "clock_show_dow" }.summary)
    }

    @Test fun bluetoothOptionsAreIndependentLiveSwitchesWithOnlyVolumeFixDescription() {
        val bluetooth = settingsSections.single { it.title == R.string.cat_bluetooth }.settings
        assertEquals(listOf(SettingKeys.BLUETOOTH_VOLUME_FIX), bluetooth.map { it.key })
        assertEquals(R.string.pref_bluetooth_volume_restore_fix_desc, bluetooth[0].summary)
        for (setting in bluetooth) {
            assertEquals(SettingKind.SWITCH, setting.kind)
            assertNull(setting.dependency)
            assertFalse(setting.restart)
        }
    }

    @Test fun glyphInterfaceHasScheduleSwitchWithDependentFromAndToTimePickers() {
        val glyph = settingsSections.single { it.title == R.string.cat_glyph_interface }.settings
        assertEquals(listOf(
            SettingKeys.GLYPH_TOY_AOD_SCHEDULE,
            SettingKeys.GLYPH_TOY_AOD_START,
            SettingKeys.GLYPH_TOY_AOD_END,
            SettingKeys.GLYPH_PROGRESS_ALL_APPS,
        ), glyph.map { it.key })
        assertEquals(SettingKind.SWITCH, glyph[0].kind)
        assertEquals(SettingAction.GLYPH_TOY_AOD_SETTINGS, glyph[0].action)
        assertNull(glyph[0].dependency)
        assertNull(glyph[0].summary)
        assertFalse(glyph[0].restart)
        for (entry in glyph.subList(1, 3)) {
            assertEquals(SettingKind.TIME, entry.kind)
            assertEquals(SettingKeys.GLYPH_TOY_AOD_SCHEDULE, entry.dependency)
            assertNull(entry.summary)
            assertFalse(entry.restart)
        }
        assertEquals(SettingKind.SWITCH, glyph[3].kind)
        assertEquals(R.string.pref_glyph_progress_all_apps, glyph[3].title)
        assertEquals(SettingAction.GLYPH_PROGRESS_SETTINGS, glyph[3].action)
        assertNull(glyph[3].summary)
        assertNull(glyph[3].dependency)
        assertFalse(glyph[3].restart)
    }

    @Test fun launcherBadgeSwitchesAreSeparateWithoutDescriptions() {
        val launcher = settingsSections.single { it.title == R.string.cat_launcher }.settings
        val shortcut = launcher.single { it.key == SettingKeys.LAUNCHER_HIDE_SHORTCUT_BADGES }
        val work = launcher.single { it.key == SettingKeys.LAUNCHER_HIDE_WORK_BADGES }
        for (setting in listOf(shortcut, work)) {
            assertEquals(SettingKind.SWITCH, setting.kind)
            assertNull(setting.summary)
            assertNull(setting.dependency)
            assertTrue(setting.restart)
            assertEquals(RestartTarget.LAUNCHER, setting.restartTarget)
        }
        val recentsHaptic = launcher.single { it.key == SettingKeys.LAUNCHER_RECENTS_HAPTIC }
        val allAppsHaptic = launcher.single { it.key == SettingKeys.LAUNCHER_ALL_APPS_HAPTIC }
        for (setting in listOf(recentsHaptic, allAppsHaptic)) {
            assertEquals(SettingKind.SWITCH, setting.kind)
            assertNull(setting.summary)
            assertNull(setting.dependency)
            assertFalse(setting.restart)
        }
    }

    @Test fun universalSearchHasDedicatedCategoryWithOrderedEntries() {
        val search = settingsSections.single { it.title == R.string.cat_universal_search }.settings
        assertEquals(
            listOf(
                SettingKeys.HIDDEN_SEARCH_ENTRIES,
                "action_search_engine_settings",
                SettingKeys.LAUNCHER_FIX_SEARCH_WITH_LAUNCH,
                SettingKeys.LAUNCHER_FIX_SEARCH_RESULTS_SETTINGS,
                SettingKeys.LAUNCHER_DOCK_SEARCH_HAPTIC,
            ),
            search.map { it.key },
        )
        assertEquals(SettingKind.SEARCH, search[0].kind)
        assertEquals(SettingKind.ACTION, search[1].kind)
        assertEquals(SettingAction.SEARCH_ENGINE_SETTINGS, search[1].action)
        assertEquals(R.string.pref_search_engine_settings, search[1].title)
        assertEquals(R.string.pref_search_engine_settings_desc, search[1].summary)
        for (entry in search.subList(2, 5)) {
            assertEquals(SettingKind.SWITCH, entry.kind)
            assertNull(entry.dependency)
            assertFalse(entry.restart)
        }
        assertNull(search[4].summary)
    }

    @Test fun essentialKeyHasFiveDependentControlsAndCallsAreSeparate() {
        val settings = settingsSections.single { it.title == R.string.cat_essential_key }.settings
        assertEquals(6, settings.size)
        assertEquals(SettingKeys.ESSENTIAL_KEY_REMAP, settings.first().key)
        assertNull(settings.first().dependency)
        for (setting in settings.subList(1, 6)) {
            assertEquals(SettingKeys.ESSENTIAL_KEY_REMAP, setting.dependency)
            assertFalse(setting.restart)
        }
        assertEquals(4, settings.count { it.kind == SettingKind.ESSENTIAL_ACTION })
        assertEquals(SettingKind.SWITCH, settings[5].kind)
        assertNull(settings[5].summary)
        val calls = settingsSections.single { it.title == R.string.cat_calls }.settings
        assertEquals(listOf(SettingKeys.CALL_STATUS_HAPTIC, SettingKeys.CALL_VIBRATION_STRENGTH), calls.map { it.key })
        assertEquals(R.string.pref_call_status_haptic, calls[0].title)
        assertNull(calls[0].dependency)
        assertNull(calls[0].summary)
        assertEquals(SettingKind.VIBRATION_STRENGTH, calls[1].kind)
        assertEquals(SettingKeys.CALL_STATUS_HAPTIC, calls[1].dependency)
        assertTrue(calls.none { it.restart })
    }

    @Test fun overlayFixesAreIndependentLiveSwitchesWithDescriptions() {
        val overlays = settingsSections.single { it.title == R.string.cat_overlays }.settings
        assertEquals(
            listOf(
                SettingKeys.CLIPBOARD_FIX_SENSITIVE_PREVIEW,
                SettingKeys.OVERLAY_HIDE_A11Y_DISMISS,
                SettingKeys.SCREENSHOT_SAVE_WORK_TO_PRIMARY,
                SettingKeys.SCREENSHOT_DISABLE_FLASH,
                SettingKeys.SCREENSHOT_WORK_FLASH,
                SettingKeys.SCREENSHOT_THREE_FINGER_FIX,
            ),
            overlays.map { it.key },
        )
        assertEquals(R.string.pref_clipboard_fix_sensitive_preview, overlays[0].title)
        assertEquals(R.string.pref_clipboard_fix_sensitive_preview_desc, overlays[0].summary)
        assertEquals(R.string.pref_overlay_hide_a11y_dismiss, overlays[1].title)
        assertEquals(R.string.pref_overlay_hide_a11y_dismiss_desc, overlays[1].summary)
        assertEquals(R.string.pref_screenshot_save_work_to_primary, overlays[2].title)
        assertEquals(R.string.pref_screenshot_save_work_to_primary_desc, overlays[2].summary)
        assertEquals(R.string.pref_screenshot_disable_flash, overlays[3].title)
        assertNull(overlays[3].summary)
        assertEquals(R.string.pref_screenshot_work_flash, overlays[4].title)
        assertNull(overlays[4].summary)
        assertEquals(R.string.pref_screenshot_three_finger_fix, overlays[5].title)
        assertNull(overlays[5].summary)
        assertEquals(SettingAction.SCREENSHOT_GESTURE_SETTINGS, overlays[5].action)
        for (setting in overlays) {
            assertEquals(SettingKind.SWITCH, setting.kind)
            assertNull(setting.dependency)
            assertFalse(setting.restart)
        }
    }

    @Test fun volumeMediaControlHasDependentUpAndDownPickersInMediaSection() {
        val media = settingsSections.single { it.title == R.string.cat_media }.settings
        val toggle = media.single { it.key == SettingKeys.VOLUME_MEDIA_CONTROL }
        val up = media.single { it.key == SettingKeys.VOLUME_MEDIA_UP }
        val down = media.single { it.key == SettingKeys.VOLUME_MEDIA_DOWN }

        assertEquals(SettingKind.SWITCH, toggle.kind)
        assertEquals(R.string.pref_volume_media_control, toggle.title)
        assertEquals(R.string.pref_volume_media_control_desc, toggle.summary)
        assertNull(toggle.dependency)
        assertFalse(toggle.restart)

        assertEquals(SettingKind.VOLUME_MEDIA_ACTION, up.kind)
        assertEquals(R.string.pref_volume_media_up, up.title)
        assertNull(up.summary)
        assertEquals(SettingKeys.VOLUME_MEDIA_CONTROL, up.dependency)
        assertFalse(up.restart)

        assertEquals(SettingKind.VOLUME_MEDIA_ACTION, down.kind)
        assertEquals(R.string.pref_volume_media_down, down.title)
        assertNull(down.summary)
        assertEquals(SettingKeys.VOLUME_MEDIA_CONTROL, down.dependency)
        assertFalse(down.restart)
    }
}
