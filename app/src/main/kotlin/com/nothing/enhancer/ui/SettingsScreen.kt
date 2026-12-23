package com.nothing.enhancer.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.nothing.enhancer.R
import com.nothing.enhancer.hooks.EssentialKeyPolicy
import com.nothing.enhancer.hooks.GlyphToyScheduleHooks
import com.nothing.enhancer.hooks.GlyphToySchedulePolicy
import com.nothing.enhancer.hooks.ScreenRecordPreference
import com.nothing.enhancer.hooks.SettingKeys
import com.nothing.enhancer.hooks.CallVibrationStrength
import com.nothing.enhancer.hooks.VolumeMediaAction
import com.nothing.enhancer.hooks.VolumeMediaControlPolicy
import com.nothing.enhancer.hooks.WorkFlashDisableReason
import com.nothing.enhancer.hooks.WorkProfileScreenshotPolicy
import java.util.Calendar
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.Dispatchers

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(preferences: SharedPreferences) {
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current
    var values by remember(preferences) { mutableStateOf(preferences.all) }
    var dialog by remember { mutableStateOf<Setting?>(null) }
    var restarting by remember { mutableStateOf(false) }
    var launchingExternal by remember { mutableStateOf(false) }
    var activeToast by remember { mutableStateOf<Toast?>(null) }
    val scope = rememberCoroutineScope()
    val showToast: (Int) -> Unit = { messageRes ->
        activeToast?.cancel()
        activeToast = Toast.makeText(context, messageRes, Toast.LENGTH_SHORT).also { it.show() }
    }
    val runAction: (SettingAction) -> Unit = { action ->
        when (action) {
            SettingAction.GLYPH_TOY_AOD_SETTINGS -> {
                if (!SystemScreenLauncher.openAlwaysOnGlyphToy(context)) {
                    showToast(R.string.glyph_toy_aod_open_failed)
                }
            }
            SettingAction.GLYPH_PROGRESS_SETTINGS -> {
                if (!launchingExternal) scope.launch {
                    launchingExternal = true
                    try {
                        val opened = runInterruptible(Dispatchers.IO) {
                            SystemScreenLauncher.openGlyphProgressSettings(context)
                        }
                        if (!opened) showToast(R.string.glyph_progress_open_failed)
                    } finally {
                        launchingExternal = false
                    }
                }
            }
            SettingAction.SEARCH_ENGINE_SETTINGS -> {
                if (!launchingExternal) scope.launch {
                    launchingExternal = true
                    try {
                        val opened = runInterruptible(Dispatchers.IO) {
                            SystemScreenLauncher.openSearchEngineSettings(context)
                        }
                        if (!opened) showToast(R.string.search_engine_settings_open_failed)
                    } finally {
                        launchingExternal = false
                    }
                }
            }
            SettingAction.SCREENSHOT_GESTURE_SETTINGS -> {
                if (!launchingExternal) scope.launch {
                    launchingExternal = true
                    try {
                        val opened = runInterruptible(Dispatchers.IO) {
                            SystemScreenLauncher.openScreenshotGestureSettings(context)
                        }
                        if (!opened) showToast(R.string.screenshot_gesture_open_failed)
                    } finally {
                        launchingExternal = false
                    }
                }
            }
        }
    }
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val titleFont = remember { FontFamily(Typeface.create("NType82-Regular", Typeface.NORMAL)) }
    DisposableEffect(preferences, context) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            values = prefs.all
            if (key != null && !key.startsWith("_"))
                context.sendBroadcast(Intent("com.nothing.enhancer.PREFERENCES_CHANGED").setPackage("android"))
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Scaffold(modifier = Modifier.nestedScroll(scroll.nestedScrollConnection), contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.app_name), fontFamily = titleFont) }, scrollBehavior = scroll,
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer),
                actions = {
                    IconButton(enabled = !restarting, onClick = {
                        if (!restarting) scope.launch {
                            restarting = true
                            try {
                                val success = runInterruptible(Dispatchers.IO) { SystemUiRestart.run() }
                                Toast.makeText(context, if (success) R.string.systemui_restarted else R.string.restart_failed,
                                    Toast.LENGTH_LONG).show()
                            } finally { restarting = false }
                        }
                    }) { Icon(painterResource(R.drawable.ic_restart), stringResource(R.string.restart_systemui)) }
                })
        }) { padding ->
        LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(padding), contentPadding = PaddingValues(
            start = padding.calculateStartPadding(layoutDirection), top = padding.calculateTopPadding(),
            end = padding.calculateEndPadding(layoutDirection), bottom = padding.calculateBottomPadding() + 16.dp)) {
            settingsSections.forEach { section ->
                item(key = "section_${section.title}") {
                    Text(stringResource(section.title), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp).semantics { heading() })
                }
                items(
                    section.settings,
                    key = { it.key },
                    contentType = { if (it.kind == SettingKind.SWITCH) it.key else it.kind },
                ) { setting ->
                    val disableFlash = values[SettingKeys.SCREENSHOT_DISABLE_FLASH] == true
                    val saveWorkToPrimary = values[SettingKeys.SCREENSHOT_SAVE_WORK_TO_PRIMARY] == true
                    val workFlashDisableReason = if (setting.key == SettingKeys.SCREENSHOT_WORK_FLASH) {
                        WorkProfileScreenshotPolicy.workFlashDisableReason(disableFlash, saveWorkToPrimary)
                    } else {
                        null
                    }
                    val enabled = when (setting.key) {
                        SettingKeys.SCREENSHOT_WORK_FLASH -> workFlashDisableReason == null
                        else -> setting.dependency == null || values[setting.dependency] == true
                    }
                    val checked = when (setting.key) {
                        SettingKeys.SCREENSHOT_WORK_FLASH -> !disableFlash && values[setting.key] == true
                        else -> values[setting.key] == true
                    }
                    val onToggle: (Boolean) -> Unit = { isChecked ->
                        if (setting.key == SettingKeys.GLYPH_TOY_AOD_SCHEDULE && isChecked) {
                            val systemOn = runCatching {
                                Settings.System.getInt(context.contentResolver, GlyphToyScheduleHooks.SETTING_TOY_AOD_SWITCH, 0) == 1
                            }.getOrDefault(false)
                            val forcedOff = runCatching {
                                Settings.System.getInt(context.contentResolver, GlyphToyScheduleHooks.SETTING_TOY_AOD_FORCED_OFF, 0) == 1
                            }.getOrDefault(false)
                            val start = storedMinuteOfDay(values, SettingKeys.GLYPH_TOY_AOD_START)
                            val end = storedMinuteOfDay(values, SettingKeys.GLYPH_TOY_AOD_END)
                            val nowMinute = GlyphToySchedulePolicy.minuteOfDay(System.currentTimeMillis())
                            if (GlyphToySchedulePolicy.shouldNotifyAutoEnabled(nowMinute, start, end, systemOn, forcedOff)) {
                                showToast(R.string.glyph_toy_aod_auto_enabled)
                            }
                        }
                        preferences.edit().apply {
                            putBoolean(setting.key, isChecked)
                            if (setting.key == SettingKeys.SCREENSHOT_DISABLE_FLASH && isChecked) {
                                putBoolean(SettingKeys.SCREENSHOT_WORK_FLASH, false)
                            }
                        }.apply()
                        setting.restartTarget?.let { target -> showToast(target.messageRes) }
                    }
                    val summary = when {
                        setting.key == SettingKeys.ESSENTIAL_KEY_HAPTIC ->
                            if (EssentialKeyPolicy.shouldShowMediaHapticNotice(values)) {
                                stringResource(R.string.pref_essential_key_haptic_media_note)
                            } else {
                                null
                            }
                        setting.key == SettingKeys.SCREENSHOT_WORK_FLASH -> when (workFlashDisableReason) {
                            WorkFlashDisableReason.GLOBAL_DISABLED ->
                                stringResource(R.string.pref_screenshot_work_flash_disabled_global)
                            WorkFlashDisableReason.PERSONAL_SAVING_ENABLED ->
                                stringResource(R.string.pref_screenshot_work_flash_disabled_personal)
                            null -> null
                        }
                        setting.kind == SettingKind.ESSENTIAL_ACTION -> essentialActionSummary(values[setting.key] as? String)
                        setting.kind == SettingKind.VIBRATION_STRENGTH -> stringResource(when (CallVibrationStrength.normalize(values[setting.key] as? String)) {
                            CallVibrationStrength.SYSTEM_DEFAULT -> R.string.vibration_strength_system_default
                            CallVibrationStrength.LOW -> R.string.vibration_strength_low
                            CallVibrationStrength.MEDIUM -> R.string.vibration_strength_medium
                            CallVibrationStrength.HIGH -> R.string.vibration_strength_high
                        })
                        setting.kind == SettingKind.WEEKDAY_SIZE -> stringResource(if (values[setting.key] == "small") R.string.clock_dow_size_small else R.string.clock_dow_size_normal)
                        setting.kind == SettingKind.SCREEN_RECORD -> stringResource(when (ScreenRecordPreference.normalize(values[setting.key] as? String)) {
                            ScreenRecordPreference.THIS_SCREEN -> R.string.screen_record_this_screen
                            ScreenRecordPreference.REMEMBER -> R.string.screen_record_remember
                            else -> R.string.screen_record_one_app
                        })
                        setting.kind == SettingKind.VOLUME_MEDIA_ACTION -> stringResource(when (VolumeMediaControlPolicy.actionForSetting(setting.key, values[setting.key] as? String)) {
                            VolumeMediaAction.NEXT -> R.string.volume_media_next
                            VolumeMediaAction.PREVIOUS -> R.string.volume_media_previous
                            VolumeMediaAction.SKIP_PREVIOUS -> R.string.volume_media_skip_previous
                        })
                        setting.kind == SettingKind.TIME -> formatTimeSummary(context, storedMinuteOfDay(values, setting.key))
                        setting.kind == SettingKind.SEARCH -> searchEntriesSummary(values)
                        else -> setting.summary?.let { stringResource(it) }
                    }
                    val titleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f)
                    val summaryColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else .38f)
                    val animateSummary = setting.key == SettingKeys.ESSENTIAL_KEY_HAPTIC ||
                        setting.key == SettingKeys.SCREENSHOT_WORK_FLASH
                    val splitAction = setting.action?.takeIf { setting.kind == SettingKind.SWITCH }
                    if (splitAction != null) {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clickable(enabled = enabled) { runAction(splitAction) }
                                    .padding(start = 24.dp, top = 16.dp, bottom = 16.dp, end = 16.dp),
                            ) {
                                Text(stringResource(setting.title), style = MaterialTheme.typography.bodyLarge, color = titleColor)
                                if (summary != null) {
                                    Text(
                                        summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = summaryColor,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                            VerticalDivider(
                                modifier = Modifier.height(28.dp),
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onToggle)
                                    .padding(start = 16.dp, end = 24.dp, top = 16.dp, bottom = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Switch(checked, onCheckedChange = null, enabled = enabled)
                            }
                        }
                    } else {
                        val rowModifier = when {
                            setting.kind == SettingKind.SWITCH -> Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onToggle)
                            setting.kind == SettingKind.ACTION -> Modifier.clickable(enabled = enabled) { setting.action?.let(runAction) }
                            else -> Modifier.clickable(enabled = enabled) { dialog = setting }
                        }
                        Row(Modifier.fillMaxWidth().then(rowModifier).padding(horizontal = 24.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(setting.title), style = MaterialTheme.typography.bodyLarge, color = titleColor)
                                if (animateSummary) {
                                    val shownSummary = rememberOptionValue(summary != null, summary.orEmpty())
                                    AnimatedOptionContent(visible = summary != null) {
                                        Text(
                                            shownSummary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = summaryColor,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                    }
                                } else if (summary != null) {
                                    Text(
                                        summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = summaryColor,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                            if (setting.kind == SettingKind.SWITCH)
                                Switch(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(start = 16.dp))
                        }
                    }
                }
            }
        }
    }
    dialog?.let { setting ->
        if (setting.kind == SettingKind.WEEKDAY_SIZE || setting.kind == SettingKind.SCREEN_RECORD ||
            setting.kind == SettingKind.VIBRATION_STRENGTH || setting.kind == SettingKind.VOLUME_MEDIA_ACTION) {
            SingleChoiceDialog(preferences, setting, values, titleFont, onDismiss = { dialog = null })
        } else if (setting.kind == SettingKind.ESSENTIAL_ACTION)
            EssentialKeyChoicesDialog(preferences, setting, values[setting.key] as? String, titleFont, onDismiss = { dialog = null })
        else if (setting.kind == SettingKind.TIME)
            ScheduleTimePickerDialog(preferences, setting, storedMinuteOfDay(values, setting.key), titleFont, onDismiss = { dialog = null })
        else SearchChoicesDialog(preferences, values, titleFont, onDismiss = { dialog = null })
    }
}

@Composable
private fun SingleChoiceDialog(
    preferences: SharedPreferences,
    setting: Setting,
    values: Map<String, *>,
    titleFont: FontFamily,
    onDismiss: () -> Unit,
) {
    val recording = setting.kind == SettingKind.SCREEN_RECORD
    val vibration = setting.kind == SettingKind.VIBRATION_STRENGTH
    val volumeMedia = setting.kind == SettingKind.VOLUME_MEDIA_ACTION
    val current = when {
        vibration -> CallVibrationStrength.normalize(values[setting.key] as? String).value
        recording -> ScreenRecordPreference.normalize(values[setting.key] as? String)
        volumeMedia -> VolumeMediaControlPolicy.actionForSetting(setting.key, values[setting.key] as? String).value
        else -> values[setting.key] as? String ?: "normal"
    }
    val choices = when {
        vibration -> listOf(
            "system" to R.string.vibration_strength_system_default,
            "low" to R.string.vibration_strength_low,
            "medium" to R.string.vibration_strength_medium,
            "high" to R.string.vibration_strength_high,
        )
        recording -> listOf(
            ScreenRecordPreference.ONE_APP to R.string.screen_record_one_app,
            ScreenRecordPreference.THIS_SCREEN to R.string.screen_record_this_screen,
            ScreenRecordPreference.REMEMBER to R.string.screen_record_remember,
        )
        volumeMedia -> listOf(
            VolumeMediaAction.NEXT.value to R.string.volume_media_next,
            VolumeMediaAction.PREVIOUS.value to R.string.volume_media_previous,
            VolumeMediaAction.SKIP_PREVIOUS.value to R.string.volume_media_skip_previous,
        )
        else -> listOf("normal" to R.string.clock_dow_size_normal, "small" to R.string.clock_dow_size_small)
    }

    PredictiveBackAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(setting.title), fontFamily = titleFont) },
        text = {
            Column {
                choices.forEach { (value, title) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(current == value, role = Role.RadioButton, onClick = {
                                preferences.edit().putString(setting.key, value).apply()
                                onDismiss()
                            })
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(current == value, onClick = null)
                        Text(stringResource(title), Modifier.padding(start = 16.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

private fun defaultMinuteForKey(key: String): Int =
    if (key == SettingKeys.GLYPH_TOY_AOD_END) GlyphToySchedulePolicy.DEFAULT_END_MINUTE
    else GlyphToySchedulePolicy.DEFAULT_START_MINUTE

private fun storedMinuteOfDay(values: Map<String, *>, key: String): Int {
    val fallback = defaultMinuteForKey(key)
    val raw = when (val value = values[key]) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull() ?: fallback
        else -> fallback
    }
    return GlyphToySchedulePolicy.normalizeMinute(raw, fallback)
}

private fun formatTimeSummary(context: Context, minuteOfDay: Int): String {
    val calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minuteOfDay / 60)
        set(Calendar.MINUTE, minuteOfDay % 60)
    }
    return DateFormat.getTimeFormat(context).format(calendar.time)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleTimePickerDialog(
    preferences: SharedPreferences,
    setting: Setting,
    initialMinuteOfDay: Int,
    titleFont: FontFamily,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val is24Hour = remember(context) { DateFormat.is24HourFormat(context) }
    val state = rememberTimePickerState(
        initialHour = initialMinuteOfDay / 60,
        initialMinute = initialMinuteOfDay % 60,
        is24Hour = is24Hour,
    )
    var keyboardInput by remember { mutableStateOf(false) }

    PredictiveBackDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .width(IntrinsicSize.Min)
                .height(IntrinsicSize.Min),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(setting.title),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = titleFont,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp),
                )
                if (keyboardInput) {
                    TimeInput(state = state)
                } else {
                    TimePicker(state = state)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { keyboardInput = !keyboardInput }) {
                        Icon(
                            painter = painterResource(if (keyboardInput) R.drawable.ic_clock else R.drawable.ic_keyboard),
                            contentDescription = stringResource(
                                if (keyboardInput) R.string.time_picker_switch_to_clock
                                else R.string.time_picker_switch_to_keyboard,
                            ),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    TextButton(onClick = {
                        preferences.edit().putInt(setting.key, state.hour * 60 + state.minute).apply()
                        onDismiss()
                    }) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            }
        }
    }
}
