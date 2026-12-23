package com.nothing.enhancer.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.LruCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nothing.enhancer.R
import com.nothing.enhancer.hooks.EssentialAction
import com.nothing.enhancer.hooks.EssentialAssistantPolicy
import com.nothing.enhancer.hooks.EssentialBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val EssentialAction.title: Int get() = when (this) {
    EssentialAction.NONE -> R.string.essential_action_none
    EssentialAction.FLASHLIGHT -> R.string.essential_action_flashlight
    EssentialAction.GLYPH -> R.string.essential_action_glyph
    EssentialAction.SCREENSHOT -> R.string.essential_action_screenshot
    EssentialAction.PLAY_PAUSE -> R.string.essential_action_play_pause
    EssentialAction.NEXT -> R.string.essential_action_next
    EssentialAction.PREVIOUS -> R.string.essential_action_previous
    EssentialAction.SKIP_PREVIOUS -> R.string.essential_action_skip_previous
    EssentialAction.RINGER -> R.string.essential_action_ringer
    EssentialAction.ASSIST -> R.string.essential_action_assist
    EssentialAction.LOCKDOWN -> R.string.essential_action_lockdown
    EssentialAction.LAUNCH -> R.string.essential_action_launch
}

private sealed interface ResolvedLaunchApp {
    data object Loading : ResolvedLaunchApp
    data object Missing : ResolvedLaunchApp
    data class Found(val label: String, val profileLabel: String?) : ResolvedLaunchApp
}

private fun resolveProfileLabel(context: Context, launcherApps: LauncherApps?, profile: UserHandle): String? {
    if (profile == Process.myUserHandle()) return null
    val userId = profile.hashCode()
    if (Build.VERSION.SDK_INT >= 35 && launcherApps != null) {
        val type = runCatching { launcherApps.getLauncherUserInfo(profile)?.userType }.getOrNull()
        return when (type) {
            UserManager.USER_TYPE_PROFILE_MANAGED -> context.getString(R.string.essential_profile_work)
            UserManager.USER_TYPE_PROFILE_CLONE -> context.getString(R.string.essential_profile_clone)
            UserManager.USER_TYPE_PROFILE_PRIVATE -> context.getString(R.string.essential_profile_private)
            else -> if (userId == 999) context.getString(R.string.essential_profile_clone)
            else context.getString(R.string.essential_profile_work)
        }
    }
    return if (userId == 999) context.getString(R.string.essential_profile_clone)
    else context.getString(R.string.essential_profile_work)
}

private fun resolveLaunchBinding(context: Context, binding: EssentialBinding): ResolvedLaunchApp {
    val pkg = binding.packageName ?: return ResolvedLaunchApp.Missing
    val launcherApps = runCatching { context.getSystemService(LauncherApps::class.java) }.getOrNull()
    val targetUser = binding.userId
    if (targetUser == null) {
        if (launcherApps != null) {
            val info = runCatching { launcherApps.getActivityList(pkg, Process.myUserHandle()).firstOrNull() }.getOrNull()
            if (info != null) return ResolvedLaunchApp.Found(info.label.toString(), null)
        }
        val launch = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
            ?: return ResolvedLaunchApp.Missing
        val label = runCatching {
            val resolved = launch.component?.let { context.packageManager.getActivityInfo(it, 0).loadLabel(context.packageManager) }
                ?: context.packageManager.getApplicationInfo(pkg, 0).loadLabel(context.packageManager)
            resolved.toString()
        }.getOrDefault(pkg)
        return ResolvedLaunchApp.Found(label, null)
    }
    if (launcherApps == null) return ResolvedLaunchApp.Missing
    val profile = runCatching { launcherApps.profiles.firstOrNull { it.hashCode() == targetUser } }.getOrNull()
        ?: return ResolvedLaunchApp.Missing
    val profileLabel = resolveProfileLabel(context, launcherApps, profile)
    val info = runCatching { launcherApps.getActivityList(pkg, profile).firstOrNull() }.getOrNull()
    if (info != null) return ResolvedLaunchApp.Found(info.label.toString(), profileLabel)
    val um = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()
    val paused = um != null && runCatching { um.isQuietModeEnabled(profile) }.getOrDefault(false)
    return if (paused) ResolvedLaunchApp.Found(pkg, profileLabel) else ResolvedLaunchApp.Missing
}

@Composable
private fun rememberAssistantConfigured(): Boolean {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var configured by remember(context) { mutableStateOf(EssentialAssistantPolicy.isConfigured(context)) }
    DisposableEffect(context, lifecycleOwner) {
        configured = EssentialAssistantPolicy.isConfigured(context)
        val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                configured = EssentialAssistantPolicy.isConfigured(context)
            }
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                configured = EssentialAssistantPolicy.isConfigured(context)
            }
        }
        val registered = runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(EssentialAssistantPolicy.SETTING_ASSISTANT),
                false,
                contentObserver,
            )
            true
        }.getOrDefault(false)
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            if (registered) runCatching { context.contentResolver.unregisterContentObserver(contentObserver) }
        }
    }
    return configured
}

@Composable internal fun essentialActionSummary(stored: String?): String {
    val context = LocalContext.current
    val binding = remember(stored) { EssentialBinding.parse(stored) }
    if (binding.action == EssentialAction.ASSIST) {
        return if (rememberAssistantConfigured()) stringResource(binding.action.title)
        else stringResource(R.string.essential_action_none)
    }
    if (binding.action != EssentialAction.LAUNCH) return stringResource(binding.action.title)
    val resolved by produceState<ResolvedLaunchApp>(ResolvedLaunchApp.Loading, binding, context) {
        value = withContext(Dispatchers.IO) { resolveLaunchBinding(context, binding) }
    }
    return when (val state = resolved) {
        ResolvedLaunchApp.Loading -> stringResource(binding.action.title)
        ResolvedLaunchApp.Missing -> stringResource(R.string.essential_action_none)
        is ResolvedLaunchApp.Found -> {
            val target = if (state.profileLabel != null) "${state.label} (${state.profileLabel})" else state.label
            stringResource(R.string.essential_action_launch_app, target)
        }
    }
}

@Composable internal fun EssentialKeyChoicesDialog(
    preferences: SharedPreferences,
    setting: Setting,
    current: String?,
    titleFont: FontFamily,
    onDismiss: () -> Unit,
) {
    var appPicker by remember(setting.key) { mutableStateOf(false) }
    val selected = remember(current) { EssentialBinding.parse(current) }
    val context = LocalContext.current
    val apps by produceState<List<EssentialAppChoice>?>(null, context) {
        value = withContext(Dispatchers.IO) { loadLaunchableApps(context) }
    }
    val iconCache = remember { LruCache<String, ImageBitmap>(160) }
    val actionListState = remember(setting.key) { LazyListState() }
    val assistantConfigured = rememberAssistantConfigured()
    val resolvedLaunch by produceState<ResolvedLaunchApp>(ResolvedLaunchApp.Loading, selected, context) {
        value = if (selected.action == EssentialAction.LAUNCH) {
            withContext(Dispatchers.IO) { resolveLaunchBinding(context, selected) }
        } else {
            ResolvedLaunchApp.Missing
        }
    }
    val launchSubtitle = (resolvedLaunch as? ResolvedLaunchApp.Found)?.let { state ->
        if (state.profileLabel != null) "${state.label} (${state.profileLabel})" else state.label
    }

    fun save(value: String) {
        preferences.edit().putString(setting.key, value).apply()
        onDismiss()
    }

    PredictiveBackDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 460.dp)
                .heightIn(max = 620.dp),
        ) {
            AnimatedContent(
                targetState = appPicker,
                transitionSpec = {
                    val direction = if (targetState) 1 else -1
                    (fadeIn(tween(210, delayMillis = 50, easing = FastOutSlowInEasing)) +
                        slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { it / 8 * direction })
                        .togetherWith(
                            fadeOut(tween(110, easing = FastOutLinearInEasing)) +
                                slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it / 8 * direction },
                        )
                },
                label = "essentialDialogStep",
            ) { pickingApp ->
                if (pickingApp) {
                    EssentialAppChoicesContent(
                        apps = apps,
                        iconCache = iconCache,
                        selected = selected,
                        titleFont = titleFont,
                        onChoose = { pkg, userId -> save(EssentialBinding.launch(pkg, userId)) },
                        onBack = { appPicker = false },
                        onDismiss = onDismiss,
                    )
                } else {
                    DialogListCard(
                        title = stringResource(setting.title),
                        subtitle = stringResource(R.string.essential_action_choose),
                        titleFont = titleFont,
                        listState = actionListState,
                        footer = {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = onDismiss) {
                                Text(stringResource(android.R.string.cancel))
                            }
                        },
                        listContent = {
                            items(EssentialAction.entries, key = { it.value }, contentType = { it.value }) { action ->
                                val enabled = action != EssentialAction.ASSIST || assistantConfigured
                                val isSelected = selected.action == action && enabled
                                val subtitle = when (action) {
                                    EssentialAction.LAUNCH -> launchSubtitle
                                    EssentialAction.ASSIST -> if (!assistantConfigured) {
                                        stringResource(R.string.essential_action_assist_none)
                                    } else {
                                        null
                                    }
                                    else -> null
                                }
                                val textAlpha = if (enabled) 1f else .38f
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .selectable(
                                            selected = isSelected,
                                            enabled = enabled,
                                            role = Role.RadioButton,
                                            onClick = { if (action == EssentialAction.LAUNCH) appPicker = true else save(action.value) },
                                        )
                                        .padding(start = 16.dp, end = 24.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = isSelected, onClick = null, enabled = enabled)
                                    Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                                        Text(
                                            text = stringResource(action.title),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = textAlpha),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (subtitle != null) {
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = textAlpha),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

internal data class EssentialAppChoice(
    val packageName: String,
    val userId: Int?,
    val label: String,
    val profileLabel: String?,
    val activityInfo: LauncherActivityInfo? = null,
) {
    val itemKey: String get() = "$packageName@${userId ?: 0}"
}

internal fun sortAppChoices(apps: List<EssentialAppChoice>): List<EssentialAppChoice> =
    apps.sortedWith(
        compareBy<EssentialAppChoice>({ it.userId != null }, { it.userId ?: 0 }, { it.label.lowercase() }, { it.packageName }),
    )

internal fun filterAppChoices(choices: List<EssentialAppChoice>?, query: String): List<EssentialAppChoice>? {
    if (choices == null) return null
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return choices
    return choices.filter {
        it.label.contains(trimmed, ignoreCase = true) ||
            it.packageName.contains(trimmed, ignoreCase = true)
    }
}

internal fun groupAppChoices(
    choices: List<EssentialAppChoice>?,
): List<Pair<Pair<Int?, String?>?, List<EssentialAppChoice>>> {
    if (choices.isNullOrEmpty()) return emptyList()
    if (choices.none { it.userId != null }) return listOf(null to choices)
    return choices.groupBy { it.userId }.entries.map { (userId, group) ->
        (userId to group.firstNotNullOfOrNull { it.profileLabel }) to group
    }
}

internal fun initialAppScrollIndex(
    groupedChoices: List<Pair<Pair<Int?, String?>?, List<EssentialAppChoice>>>,
    selected: EssentialBinding,
): Int {
    if (groupedChoices.isEmpty() || selected.action != EssentialAction.LAUNCH) return 0
    var itemIndex = 0
    for ((header, group) in groupedChoices) {
        if (header != null) itemIndex++
        val localIndex = group.indexOfFirst {
            it.packageName == selected.packageName && it.userId == selected.userId
        }
        if (localIndex >= 0) {
            val target = itemIndex + localIndex
            return if (target > 1) target - 1 else 0
        }
        itemIndex += group.size
    }
    return 0
}

@Suppress("DEPRECATION")
private fun loadLaunchableApps(context: Context): List<EssentialAppChoice> {
    val launcherApps = runCatching { context.getSystemService(LauncherApps::class.java) }.getOrNull()
    if (launcherApps != null) {
        val myUser = Process.myUserHandle()
        val seen = HashSet<String>()
        val result = ArrayList<EssentialAppChoice>()
        val profiles = runCatching { launcherApps.profiles }.getOrNull().orEmpty()
        for (profile in profiles) {
            val isPersonal = profile == myUser
            val userId = if (isPersonal) null else profile.hashCode().takeIf { it > 0 }
            val profileLabel = if (isPersonal) null else resolveProfileLabel(context, launcherApps, profile)
            val activities = runCatching { launcherApps.getActivityList(null, profile) }.getOrNull().orEmpty()
            for (info in activities) {
                val appInfo = info.applicationInfo ?: continue
                if (!appInfo.enabled) continue
                val pkg = appInfo.packageName ?: continue
                val key = "$pkg@${userId ?: 0}"
                if (!seen.add(key)) continue
                result.add(EssentialAppChoice(pkg, userId, info.label.toString(), profileLabel, info))
            }
        }
        if (result.isNotEmpty()) {
            return sortAppChoices(result)
        }
    }
    return context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .filter { it.activityInfo.enabled && it.activityInfo.exported && it.activityInfo.applicationInfo.enabled }
        .distinctBy { it.activityInfo.packageName }
        .map {
            EssentialAppChoice(
                packageName = it.activityInfo.packageName,
                userId = null,
                label = it.activityInfo.applicationInfo.loadLabel(context.packageManager).toString(),
                profileLabel = null,
            )
        }
        .sortedBy { it.label.lowercase() }
}

internal fun drawableToImageBitmap(drawable: Drawable, sizePx: Int): ImageBitmap? {
    if (sizePx <= 0) return null
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val intrinsicW = drawable.intrinsicWidth
    val intrinsicH = drawable.intrinsicHeight
    val left: Int
    val top: Int
    val right: Int
    val bottom: Int
    if (intrinsicW > 0 && intrinsicH > 0 && intrinsicW != intrinsicH) {
        val scale = sizePx.toFloat() / maxOf(intrinsicW, intrinsicH).toFloat()
        val drawW = (intrinsicW * scale).roundToInt().coerceIn(1, sizePx)
        val drawH = (intrinsicH * scale).roundToInt().coerceIn(1, sizePx)
        left = (sizePx - drawW) / 2
        top = (sizePx - drawH) / 2
        right = left + drawW
        bottom = top + drawH
    } else {
        left = 0
        top = 0
        right = sizePx
        bottom = sizePx
    }
    drawable.setBounds(left, top, right, bottom)
    drawable.draw(canvas)
    return bitmap.asImageBitmap()
}

@Composable
internal fun DialogAppIcon(
    cacheKey: String,
    iconCache: LruCache<String, ImageBitmap>,
    alpha: Float = 1f,
    loadDrawable: (Context, Int) -> Drawable?,
) {
    val context = LocalContext.current
    val iconSizePx = with(LocalDensity.current) { 36.dp.roundToPx() }
    val densityDpi = context.resources.displayMetrics.densityDpi
    val cached = remember(cacheKey) { iconCache.get(cacheKey) }
    val icon by produceState(initialValue = cached, cacheKey, iconSizePx, densityDpi) {
        if (value != null) return@produceState
        val loaded = withContext(Dispatchers.IO) {
            runCatching { loadDrawable(context, densityDpi)?.let { drawableToImageBitmap(it, iconSizePx) } }.getOrNull()
        }
        if (loaded != null) {
            iconCache.put(cacheKey, loaded)
            value = loaded
        }
    }
    val bitmap = icon
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            alpha = alpha,
            modifier = Modifier.size(36.dp),
        )
    } else {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = alpha)),
        )
    }
}

@Composable
private fun EssentialAppChoicesContent(
    apps: List<EssentialAppChoice>?,
    iconCache: LruCache<String, ImageBitmap>,
    selected: EssentialBinding,
    titleFont: FontFamily,
    onChoose: (packageName: String, userId: Int?) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val choices = apps
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val query = remember { TextFieldState() }
    val trimmedQuery by remember { derivedStateOf { query.text.toString().trim() } }
    val filteredChoices = remember(choices, trimmedQuery) { filterAppChoices(choices, trimmedQuery) }
    val groupedChoices = remember(filteredChoices) { groupAppChoices(filteredChoices) }
    val initialIndex = remember(choices, selected) { initialAppScrollIndex(groupAppChoices(choices), selected) }
    val listState = remember { LazyListState(firstVisibleItemIndex = initialIndex, firstVisibleItemScrollOffset = 0) }

    LaunchedEffect(choices, initialIndex) {
        if (!choices.isNullOrEmpty() && trimmedQuery.isEmpty() && initialIndex > 0) {
            listState.scrollToItem(initialIndex, 0)
        }
    }

    LaunchedEffect(trimmedQuery) {
        if (trimmedQuery.isNotEmpty()) {
            listState.scrollToItem(0, 0)
        }
    }

    val subtitle = filteredChoices?.takeIf { !choices.isNullOrEmpty() }?.let {
        pluralStringResource(R.plurals.essential_app_count, it.size, it.size)
    }

    DialogListCard(
        title = stringResource(R.string.essential_action_launch),
        subtitle = subtitle,
        titleFont = titleFont,
        listState = listState,
        onNavigateBack = {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
            onBack()
        },
        showDividers = !choices.isNullOrEmpty(),
        fillList = !choices.isNullOrEmpty(),
        headerContent = if (!choices.isNullOrEmpty()) {
            {
                OutlinedTextField(
                    state = query,
                    label = { Text(stringResource(R.string.essential_search_apps)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = null,
                        )
                    },
                    trailingIcon = if (query.text.isNotEmpty()) {
                        {
                            IconButton(onClick = { query.edit { replace(0, length, "") } }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = stringResource(R.string.essential_search_clear),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = {
                        focusManager.clearFocus(force = true)
                        keyboard?.hide()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
                )
            }
        } else {
            null
        },
        emptyContent = when {
            choices == null -> {
                {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(360.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(strokeWidth = 3.dp)
                    }
                }
            }
            choices.isEmpty() -> {
                {
                    Text(
                        text = stringResource(R.string.essential_no_apps),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    )
                }
            }
            else -> null
        },
        footer = {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
        listContent = {
            if (groupedChoices.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    Text(
                        text = stringResource(R.string.essential_no_matching_apps),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(180))
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
            groupedChoices.forEach { (header, group) ->
                if (header != null) {
                    val (userId, profileLabel) = header
                    item(key = "profile_${userId ?: 0}", contentType = "section") {
                        DialogSectionHeader(
                            title = profileLabel ?: stringResource(R.string.essential_profile_personal),
                            modifier = Modifier.animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(180)),
                        )
                    }
                }
                items(
                    group,
                    key = { it.itemKey },
                    contentType = { "app" },
                ) { app ->
                    val isSelected = selected.action == EssentialAction.LAUNCH &&
                        selected.packageName == app.packageName &&
                        selected.userId == app.userId
                    Row(
                        modifier = Modifier
                            .animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(180))
                            .fillMaxWidth()
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    keyboard?.hide()
                                    onChoose(app.packageName, app.userId)
                                },
                            )
                            .padding(start = 16.dp, end = 24.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = isSelected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        DialogAppIcon(
                            cacheKey = app.itemKey,
                            iconCache = iconCache,
                            loadDrawable = { ctx, dpi ->
                                app.activityInfo?.getBadgedIcon(dpi)
                                    ?: ctx.packageManager.getApplicationIcon(app.packageName)
                            },
                        )
                        Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = app.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
internal fun DialogSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    animateHint: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp)
            .semantics { heading() },
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        if (animateHint) {
            val shownHint = rememberOptionValue(hint != null, hint.orEmpty())
            AnimatedOptionContent(visible = hint != null) {
                Text(
                    text = shownHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
internal fun DialogListCard(
    title: String,
    subtitle: String?,
    titleFont: FontFamily,
    listState: LazyListState,
    onNavigateBack: (() -> Unit)? = null,
    showDividers: Boolean = true,
    fillList: Boolean = false,
    headerContent: (@Composable () -> Unit)? = null,
    emptyContent: (@Composable () -> Unit)? = null,
    footer: @Composable RowScope.() -> Unit,
    listContent: LazyListScope.() -> Unit,
) {
    val canScrollUp by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val canScrollDown by remember(listState) { derivedStateOf { listState.canScrollForward } }
    val isScrollable = canScrollUp || canScrollDown
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (onNavigateBack != null) 12.dp else 24.dp,
                    end = 24.dp,
                    top = 20.dp,
                    bottom = 12.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onNavigateBack != null) {
                IconButton(onClick = onNavigateBack) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.essential_back),
                    )
                }
                Spacer(Modifier.width(4.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = titleFont,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        headerContent?.invoke()

        if (emptyContent != null) {
            emptyContent()
        } else {
            if (showDividers) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = fillList),
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScrollbar(
                            state = listState,
                            visible = isScrollable,
                            trackColor = trackColor,
                            thumbColor = thumbColor,
                        ),
                    content = listContent,
                )
                if (canScrollUp) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(20.dp)
                            .background(Brush.verticalGradient(listOf(surfaceColor, Color.Transparent))),
                    )
                }
                if (canScrollDown) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(28.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, surfaceColor))),
                    )
                }
            }
            if (showDividers) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = footer,
        )
    }
}
