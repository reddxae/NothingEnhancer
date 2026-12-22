package com.nothing.enhancer.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nothing.enhancer.R
import com.nothing.enhancer.hooks.EssentialAction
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

@Composable internal fun essentialActionSummary(stored: String?): String {
    val context = LocalContext.current
    val binding = remember(stored) { EssentialBinding.parse(stored) }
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

    if (appPicker) {
        EssentialAppChoicesDialog(
            selected = selected,
            titleFont = titleFont,
            onChoose = { pkg, userId -> save(EssentialBinding.launch(pkg, userId)) },
            onBack = { appPicker = false },
            onDismiss = onDismiss,
        )
        return
    }

    val listState = rememberLazyListState()
    EssentialStyledDialog(
        title = stringResource(setting.title),
        subtitle = stringResource(R.string.essential_action_choose),
        titleFont = titleFont,
        onDismissRequest = onDismiss,
        listState = listState,
        footer = {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
        listContent = {
            items(EssentialAction.entries, key = { it.value }) { action ->
                val isSelected = selected.action == action
                val subtitle = if (action == EssentialAction.LAUNCH) launchSubtitle else null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = { if (action == EssentialAction.LAUNCH) appPicker = true else save(action.value) },
                        )
                        .padding(start = 16.dp, end = 24.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = isSelected, onClick = null)
                    Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(
                            text = stringResource(action.title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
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

private data class EssentialAppChoice(
    val packageName: String,
    val userId: Int?,
    val label: String,
    val profileLabel: String?,
    val activityInfo: LauncherActivityInfo? = null,
) {
    val itemKey: String get() = "$packageName@${userId ?: 0}"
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
            return result.sortedWith(compareBy<EssentialAppChoice>({ it.label.lowercase() }, { it.userId ?: 0 }, { it.packageName }))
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

private fun drawableToImageBitmap(drawable: Drawable, sizePx: Int): ImageBitmap? {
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

private fun loadAppIcon(
    context: Context,
    app: EssentialAppChoice,
    densityDpi: Int,
    sizePx: Int,
): ImageBitmap? = runCatching {
    val drawable = app.activityInfo?.getBadgedIcon(densityDpi)
        ?: context.packageManager.getApplicationIcon(app.packageName)
    drawableToImageBitmap(drawable, sizePx)
}.getOrNull()

@Composable
private fun EssentialAppIcon(
    app: EssentialAppChoice,
    iconCache: LruCache<String, ImageBitmap>,
    iconSizePx: Int,
    densityDpi: Int,
) {
    val context = LocalContext.current
    val cached = remember(app.itemKey) { iconCache.get(app.itemKey) }
    val icon by produceState(initialValue = cached, app.itemKey, iconSizePx, densityDpi) {
        if (value != null) return@produceState
        val loaded = withContext(Dispatchers.IO) {
            loadAppIcon(context, app, densityDpi, iconSizePx)
        }
        if (loaded != null) {
            iconCache.put(app.itemKey, loaded)
            value = loaded
        }
    }
    val bitmap = icon
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.size(36.dp),
        )
    } else {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
    }
}

@Composable
private fun EssentialAppChoicesDialog(
    selected: EssentialBinding,
    titleFont: FontFamily,
    onChoose: (packageName: String, userId: Int?) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val apps by produceState<List<EssentialAppChoice>?>(null, context) {
        value = withContext(Dispatchers.IO) { loadLaunchableApps(context) }
    }
    val listState = rememberLazyListState()
    val iconCache = remember { LruCache<String, ImageBitmap>(160) }
    val iconSizePx = with(LocalDensity.current) { 36.dp.roundToPx() }
    val densityDpi = context.resources.displayMetrics.densityDpi

    LaunchedEffect(apps) {
        val choices = apps ?: return@LaunchedEffect
        if (selected.action != EssentialAction.LAUNCH) return@LaunchedEffect
        val index = choices.indexOfFirst {
            it.packageName == selected.packageName && it.userId == selected.userId
        }
        if (index > 1) listState.scrollToItem(index - 1)
    }

    val choices = apps
    val subtitle = choices?.takeIf { it.isNotEmpty() }?.let {
        pluralStringResource(R.plurals.essential_app_count, it.size, it.size)
    }

    EssentialStyledDialog(
        title = stringResource(R.string.essential_action_launch),
        subtitle = subtitle,
        titleFont = titleFont,
        onDismissRequest = onBack,
        listState = listState,
        showDividers = !choices.isNullOrEmpty(),
        emptyContent = when {
            choices == null -> {
                {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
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
            TextButton(onClick = onBack) {
                Text(stringResource(R.string.essential_back))
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
        listContent = {
            if (!choices.isNullOrEmpty()) {
                items(choices, key = { it.itemKey }) { app ->
                    val isSelected = selected.action == EssentialAction.LAUNCH &&
                        selected.packageName == app.packageName &&
                        selected.userId == app.userId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onChoose(app.packageName, app.userId) },
                            )
                            .padding(start = 16.dp, end = 24.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = isSelected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        EssentialAppIcon(
                            app = app,
                            iconCache = iconCache,
                            iconSizePx = iconSizePx,
                            densityDpi = densityDpi,
                        )
                        Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (app.profileLabel != null) {
                                    Spacer(Modifier.width(8.dp))
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = MaterialTheme.shapes.small,
                                    ) {
                                        Text(
                                            text = app.profileLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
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
private fun EssentialStyledDialog(
    title: String,
    subtitle: String?,
    titleFont: FontFamily,
    onDismissRequest: () -> Unit,
    listState: LazyListState,
    showDividers: Boolean = true,
    emptyContent: (@Composable () -> Unit)? = null,
    footer: @Composable RowScope.() -> Unit,
    listContent: LazyListScope.() -> Unit,
) {
    val canScrollUp by remember { derivedStateOf { listState.canScrollBackward } }
    val canScrollDown by remember { derivedStateOf { listState.canScrollForward } }
    val isScrollable = canScrollUp || canScrollDown
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            color = surfaceColor,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 460.dp)
                .heightIn(max = 620.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp),
                ) {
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

                if (emptyContent != null) {
                    emptyContent()
                } else {
                    if (showDividers) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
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
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(surfaceColor, Color.Transparent),
                                        ),
                                    ),
                            )
                        }
                        if (canScrollDown) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(28.dp)
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(Color.Transparent, surfaceColor),
                                        ),
                                    ),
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
    }
}
