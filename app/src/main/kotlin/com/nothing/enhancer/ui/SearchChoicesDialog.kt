package com.nothing.enhancer.ui

import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nothing.enhancer.MainHook
import com.nothing.enhancer.R
import com.nothing.enhancer.hooks.EssentialSearchCatalog
import com.nothing.enhancer.hooks.EssentialSearchHooks
import com.nothing.enhancer.hooks.RemotePreferenceProvider
import com.nothing.enhancer.hooks.SearchEntry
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
    val listState = rememberLazyListState()
    val canScrollUp by remember { derivedStateOf { listState.canScrollBackward } }
    val canScrollDown by remember { derivedStateOf { listState.canScrollForward } }
    val isScrollable = canScrollUp || canScrollDown
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)

    fun save(keys: Set<String>) {
        preferences.edit()
            .putString(SettingKeys.HIDDEN_SEARCH_ENTRIES, EssentialSearchCatalog.encodeHidden(keys))
            .apply()
        onDismiss()
    }

    Dialog(
        onDismissRequest = onDismiss,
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
                        text = stringResource(R.string.search_hide_entries),
                        style = MaterialTheme.typography.headlineSmall,
                        fontFamily = titleFont,
                    )
                    if (hasChoices) {
                        val subtitle = if (selected.isEmpty()) {
                            pluralStringResource(R.plurals.search_dialog_count_none, catalog.totalCount, catalog.totalCount)
                        } else {
                            pluralStringResource(R.plurals.search_dialog_count_selected, selected.size, selected.size, catalog.totalCount)
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }

                if (!hasChoices) {
                    Text(
                        text = stringResource(R.string.search_catalog_pending),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    )
                } else {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
                        ) {
                            if (catalog.apps.isNotEmpty()) {
                                item(key = "header_apps") {
                                    SearchSectionHeader(
                                        title = stringResource(R.string.search_section_apps),
                                        hint = if (searchWithAllHidden) {
                                            stringResource(R.string.search_section_apps_hidden_all)
                                        } else {
                                            null
                                        },
                                    )
                                }
                                items(catalog.apps, key = { it.key }) { entry ->
                                    SearchEntryRow(
                                        entry = entry,
                                        title = stringResource(R.string.search_with_app, entry.label),
                                        subtitle = entry.packageName,
                                        checked = entry.key in selected,
                                        dimmed = searchWithAllHidden,
                                        onToggle = { hide ->
                                            selected = if (hide) selected + entry.key else selected - entry.key
                                        },
                                    )
                                }
                            }
                            if (catalog.categories.isNotEmpty()) {
                                if (catalog.apps.isNotEmpty()) {
                                    item(key = "divider_categories") {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                                item(key = "header_categories") {
                                    SearchSectionHeader(
                                        title = stringResource(R.string.search_section_categories),
                                    )
                                }
                                items(catalog.categories, key = { it.key }) { entry ->
                                    SearchEntryRow(
                                        entry = entry,
                                        title = entry.label,
                                        subtitle = null,
                                        checked = entry.key in selected,
                                        dimmed = false,
                                        onToggle = { hide ->
                                            selected = if (hide) selected + entry.key else selected - entry.key
                                        },
                                    )
                                }
                            }
                        }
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
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
                }
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(
    title: String,
    hint: String? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp)
            .semantics { heading() },
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        if (hint != null) {
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun SearchEntryRow(
    entry: SearchEntry,
    title: String,
    subtitle: String?,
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
