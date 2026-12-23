package com.nothing.enhancer.ui

import android.content.Intent
import android.content.SharedPreferences
import android.util.LruCache
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nothing.enhancer.MainHook
import com.nothing.enhancer.R
import com.nothing.enhancer.hooks.EssentialSearchCatalog
import com.nothing.enhancer.hooks.EssentialSearchHooks
import com.nothing.enhancer.hooks.RemotePreferenceProvider
import com.nothing.enhancer.hooks.SettingKeys

@Composable
internal fun searchEntriesSummary(values: Map<String, *>): String {
    val hiddenCount = remember(values[SettingKeys.HIDDEN_SEARCH_ENTRIES]) {
        EssentialSearchCatalog.parseHidden(values[SettingKeys.HIDDEN_SEARCH_ENTRIES] as? String).size
    }
    return if (hiddenCount == 0) {
        stringResource(R.string.pref_hidden_search_entries_desc)
    } else {
        pluralStringResource(R.plurals.search_entries_hidden_summary, hiddenCount, hiddenCount)
    }
}

@Composable
internal fun SearchChoicesDialog(
    preferences: SharedPreferences,
    values: Map<String, *>,
    titleFont: FontFamily,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(context) {
        context.sendBroadcast(
            Intent(EssentialSearchHooks.REQUEST_CATALOG_ACTION).setPackage(MainHook.PKG_LAUNCHER),
        )
    }
    val catalog = remember(values[RemotePreferenceProvider.SEARCH_CATALOG_KEY]) {
        EssentialSearchCatalog.parseCatalog(values[RemotePreferenceProvider.SEARCH_CATALOG_KEY] as? String)
    }
    var selected by remember {
        mutableStateOf(EssentialSearchCatalog.parseHidden(values[SettingKeys.HIDDEN_SEARCH_ENTRIES] as? String))
    }
    val hasChoices = !catalog.isEmpty
    val searchWithAllHidden = EssentialSearchCatalog.SEARCH_WITH_TYPE_KEY in selected
    val listState = remember { LazyListState() }
    val iconCache = remember { LruCache<String, ImageBitmap>(64) }

    fun save(keys: Set<String>) {
        preferences.edit()
            .putString(SettingKeys.HIDDEN_SEARCH_ENTRIES, EssentialSearchCatalog.encodeHidden(keys))
            .apply()
        onDismiss()
    }

    val subtitle = if (hasChoices) {
        if (selected.isEmpty()) {
            pluralStringResource(R.plurals.search_dialog_count_none, catalog.totalCount, catalog.totalCount)
        } else {
            pluralStringResource(R.plurals.search_dialog_count_selected, selected.size, selected.size, catalog.totalCount)
        }
    } else {
        null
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
            DialogListCard(
                title = stringResource(R.string.search_hide_entries),
                subtitle = subtitle,
                titleFont = titleFont,
                listState = listState,
                showDividers = hasChoices,
                emptyContent = if (!hasChoices) {
                    {
                        Text(
                            text = stringResource(R.string.search_catalog_pending),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        )
                    }
                } else {
                    null
                },
                footer = {
                    TextButton(
                        enabled = hasChoices || selected.isNotEmpty(),
                        onClick = { save(emptySet()) },
                    ) {
                        Text(stringResource(R.string.search_reset))
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    TextButton(
                        enabled = hasChoices,
                        onClick = { save(selected) },
                    ) {
                        Text(stringResource(android.R.string.ok))
                    }
                },
                listContent = {
                    if (catalog.apps.isNotEmpty()) {
                        item(key = "header_apps", contentType = "section") {
                            DialogSectionHeader(
                                title = stringResource(R.string.search_section_apps),
                                hint = if (searchWithAllHidden) {
                                    stringResource(R.string.search_section_apps_hidden_all)
                                } else {
                                    null
                                },
                                animateHint = true,
                            )
                        }
                        items(catalog.apps, key = { it.key }, contentType = { it.key }) { entry ->
                            SearchEntryRow(
                                title = stringResource(R.string.search_with_app, entry.label),
                                subtitle = entry.packageName,
                                packageName = entry.packageName,
                                iconCache = iconCache,
                                checked = entry.key in selected,
                                dimmed = searchWithAllHidden,
                                onToggle = { hide ->
                                    selected = if (hide) selected + entry.key else selected - entry.key
                                },
                            )
                        }
                    }
                    if (catalog.categories.isNotEmpty()) {
                        item(key = "header_categories", contentType = "section") {
                            DialogSectionHeader(
                                title = stringResource(R.string.search_section_categories),
                            )
                        }
                        items(catalog.categories, key = { it.key }, contentType = { it.key }) { entry ->
                            SearchEntryRow(
                                title = entry.label,
                                subtitle = null,
                                packageName = null,
                                iconCache = iconCache,
                                checked = entry.key in selected,
                                dimmed = false,
                                onToggle = { hide ->
                                    selected = if (hide) selected + entry.key else selected - entry.key
                                },
                            )
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun SearchEntryRow(
    title: String,
    subtitle: String?,
    packageName: String?,
    iconCache: LruCache<String, ImageBitmap>,
    checked: Boolean,
    dimmed: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val textAlpha = if (dimmed) 0.45f else 1f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = onToggle,
            )
            .padding(start = 16.dp, end = 24.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
        )
        if (packageName != null) {
            Spacer(Modifier.width(12.dp))
            DialogAppIcon(
                cacheKey = packageName,
                iconCache = iconCache,
                alpha = textAlpha,
                loadDrawable = { ctx, _ -> ctx.packageManager.getApplicationIcon(packageName) },
            )
        }
        Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
            Text(
                text = title,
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

internal fun Modifier.verticalScrollbar(
    state: LazyListState,
    visible: Boolean,
    trackColor: Color,
    thumbColor: Color,
): Modifier = drawWithContent {
    drawContent()
    if (!visible) return@drawWithContent
    val layoutInfo = state.layoutInfo
    val totalItems = layoutInfo.totalItemsCount
    val visibleItems = layoutInfo.visibleItemsInfo
    if (totalItems <= 0 || visibleItems.isEmpty()) return@drawWithContent

    val barWidth = 4.dp.toPx()
    val horizontalInset = 6.dp.toPx()
    val verticalInset = 8.dp.toPx()
    val trackHeight = (size.height - verticalInset * 2f).coerceAtLeast(1f)
    val barLeft = size.width - barWidth - horizontalInset
    val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

    drawRoundRect(
        color = trackColor,
        topLeft = Offset(barLeft, verticalInset),
        size = Size(barWidth, trackHeight),
        cornerRadius = corner,
    )

    val averageItemHeight = visibleItems.sumOf { it.size }.toFloat() / visibleItems.size
    if (averageItemHeight <= 0f) return@drawWithContent
    val estimatedTotalHeight = (averageItemHeight * totalItems).coerceAtLeast(size.height)
    val viewportFraction = (size.height / estimatedTotalHeight).coerceIn(0.12f, 1f)
    val thumbHeight = (trackHeight * viewportFraction).coerceAtLeast(28.dp.toPx()).coerceAtMost(trackHeight)

    val scrollOffset = state.firstVisibleItemIndex * averageItemHeight + state.firstVisibleItemScrollOffset
    val maxScroll = (estimatedTotalHeight - size.height).coerceAtLeast(1f)
    val progress = (scrollOffset / maxScroll).coerceIn(0f, 1f)
    val thumbTop = verticalInset + (trackHeight - thumbHeight) * progress

    drawRoundRect(
        color = thumbColor,
        topLeft = Offset(barLeft, thumbTop),
        size = Size(barWidth, thumbHeight),
        cornerRadius = corner,
    )
}
