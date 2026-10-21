package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.pro.domain.model.PluginCardUi
import com.folderspan.pro.domain.model.marketplacePrice
import com.folderspan.ui.components.error.ErrorEmptyData
import com.folderspan.ui.components.pagestate.PageAppendState
import com.folderspan.ui.components.pagestate.PageRefreshState
import com.folderspan.ui.components.pagestate.PageStateLayout
import com.folderspan.ui.components.pagestate.PageViewState
import com.folderspan.ui.components.pagestate.pageAppendFooter
import com.seiko.imageloader.component.fetcher.ByteArrayFetcher
import com.seiko.imageloader.model.ImageAction
import com.seiko.imageloader.model.ImageRequest
import com.seiko.imageloader.rememberImageSuccessPainter
import com.seiko.imageloader.ui.AutoSizeBox
import strings.AppStrings

@Composable
internal fun MarketplaceCatalogContent(
    state: MarketplaceUiState,
    itemCount: Int,
    itemAt: (Int) -> PluginCardUi?,
    itemKey: (Int) -> Any,
    pageState: PageViewState,
    refreshState: PageRefreshState,
    appendState: PageAppendState,
    onEvent: (MarketplaceEvent) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    loadLogo: suspend (String) -> ByteArray? = { null },
    gridState: LazyGridState = rememberLazyGridState(),
) {
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = resolveMarketplaceCatalogColumns(maxWidth)
        val gutter = if (maxWidth < 600.dp) 16.dp else 24.dp
        val statusHeight = (maxHeight - 240.dp).coerceAtLeast(200.dp)
        // 搜索头部固定在同一网格位置，结果状态切换时保留输入焦点与光标。
        PageStateLayout(
            state = PageViewState.Content,
            refreshState = refreshState.takeUnless { it is PageRefreshState.Error } ?: PageRefreshState.Idle,
            modifier = Modifier.fillMaxSize(),
            onRefresh = onRefresh,
            onRetry = onRetry,
            onRetryRefresh = onRefresh,
        ) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize().testTag("catalog-list"),
                contentPadding = PaddingValues(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                item(key = "catalog-header", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                    MarketplaceCatalogHeader(
                        state, onEvent, onRefresh, { filtersOpen = true },
                        Modifier.fillMaxWidth().padding(horizontal = gutter),
                    )
                }
                if (pageState == PageViewState.Content) {
                    items(count = itemCount, key = itemKey, contentType = { "plugin" }) { index ->
                        itemAt(index)?.let { plugin ->
                            MarketplaceCatalogItem(
                                plugin = plugin,
                                compact = maxWidth < 600.dp,
                                loadLogo = loadLogo,
                                onClick = { onEvent(MarketplaceEvent.Open(plugin.pluginId)) },
                                modifier = Modifier.padding(
                                    start = if (index % columns == 0) gutter else 12.dp,
                                    end = if (index % columns == columns - 1) gutter else 12.dp,
                                ),
                            )
                        }
                    }
                    pageAppendFooter(appendState.takeUnless { it is PageAppendState.Error } ?: PageAppendState.Idle, onRetry)
                } else {
                    item(key = "catalog-state", span = { GridItemSpan(maxLineSpan) }) {
                        PageStateLayout(
                            state = pageState,
                            modifier = Modifier.fillMaxWidth().heightIn(min = statusHeight).padding(24.dp),
                            fillMaxSize = false,
                            onRetry = onRetry,
                            empty = { message ->
                                ErrorEmptyData(message = message ?: AppStrings.ui_there_no_plugins_yet,
                                    actionLabel = AppStrings.marketplace_refresh, onAction = onRefresh)
                            },
                            content = {},
                        )
                    }
                }
            }
        }
        MarketplaceSnackbar(
            error = state.error ?: when {
                refreshState is PageRefreshState.Error -> refreshState.message ?: AppStrings.ui_plugin_loading_failed
                appendState is PageAppendState.Error -> appendState.message ?: AppStrings.ui_failed_load_more
                else -> null
            },
            notice = state.notice,
            onRetry = if (refreshState is PageRefreshState.Error) onRefresh else onRetry,
            modifier = Modifier.align(Alignment.BottomCenter).testTag("marketplace-catalog-snackbar"),
        )
    }
    if (filtersOpen) {
        MarketplaceFilters(state, onEvent, onDismiss = { filtersOpen = false })
    }
}

@Composable
private fun MarketplaceCatalogHeader(
    state: MarketplaceUiState,
    onEvent: (MarketplaceEvent) -> Unit,
    onRefresh: () -> Unit,
    onFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val filterCount = listOf(state.category.isNotEmpty(), state.tag.isNotEmpty(), state.onlyFree || state.onlyPaid,
        state.minPriceMinor != null || state.maxPriceMinor != null).count { it }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.authorId != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(AppStrings.marketplace_author_plugins.format(arg0 = state.authorName.ifBlank { AppStrings.ui_plugin_author }),
                    modifier = Modifier.weight(1f).testTag("catalog-author"), style = MaterialTheme.typography.titleMedium)
                TextButton({ onEvent(MarketplaceEvent.AuthorChanged(null)) }, Modifier.testTag("catalog-clear-author")) {
                    Text(AppStrings.marketplace_all_authors)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = state.query,
                onValueChange = { onEvent(MarketplaceEvent.QueryChanged(it)) },
                placeholder = { Text(AppStrings.ui_search_plugin, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f).testTag("catalog-search").semantics {
                    contentDescription = AppStrings.ui_search_plugin
                },
            )
            FilledTonalButton(onClick = onFilters, shape = MaterialTheme.shapes.large,
                modifier = Modifier.heightIn(min = 56.dp).testTag("catalog-filters")) {
                Icon(Icons.Default.FilterAlt, null, Modifier.size(20.dp))
                Text(if (filterCount == 0) AppStrings.marketplace_filters else AppStrings.marketplace_filter_count.format(arg0 = filterCount.toString()),
                    modifier = Modifier.padding(start = 8.dp))
            }
        }
        Column {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth < 500.dp) {
                    Column {
                        MarketplaceSortTabs(state, onEvent, Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            MarketplacePlatformMenu(state.platform, onEvent, onRefresh)
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MarketplaceSortTabs(state, onEvent, Modifier.weight(1f))
                        MarketplacePlatformMenu(state.platform, onEvent, onRefresh)
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MarketplaceSortTabs(
    state: MarketplaceUiState,
    onEvent: (MarketplaceEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fields = listOf("updatedAt", "downloads", "price")
    val labels = listOf(AppStrings.marketplace_latest, AppStrings.marketplace_downloads, AppStrings.marketplace_price)
    PrimaryScrollableTabRow(
        selectedTabIndex = fields.indexOf(state.orderBy).coerceAtLeast(0),
        modifier = modifier,
        edgePadding = 0.dp,
        containerColor = MaterialTheme.colorScheme.surface,
        divider = {},
    ) {
        fields.forEachIndexed { index, field ->
            val isSelected = state.orderBy == field
            val direction = if (state.sort == "asc") AppStrings.marketplace_price_ascending else AppStrings.marketplace_price_descending
            Tab(
                selected = isSelected,
                selectedContentColor = MaterialTheme.colorScheme.primary,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = { onEvent(MarketplaceEvent.SortChanged(field,
                    if (field == "price") { if (isSelected && state.sort == "asc") "desc" else "asc" } else "desc")) },
                modifier = Modifier.heightIn(min = 56.dp).testTag("catalog-sort-$field").semantics {
                    if (isSelected && field == "price") stateDescription = direction
                },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(labels[index], maxLines = 1)
                        if (isSelected && field == "price") Icon(
                            if (state.sort == "asc") Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                            contentDescription = null, modifier = Modifier.size(16.dp),
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun MarketplacePlatformMenu(
    platform: String,
    onEvent: (MarketplaceEvent) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf("" to AppStrings.marketplace_all_platforms, "android" to "Android", "ios" to "iOS",
        "windows" to "Windows", "mac" to "macOS", "linux" to "Linux", "js" to "JavaScript", "wasm" to "WebAssembly")
    Box(modifier) {
        TextButton({ expanded = true }, Modifier.heightIn(min = 48.dp).testTag("catalog-platform")) {
            Text(options.firstOrNull { it.first == platform }?.second ?: AppStrings.marketplace_all_platforms)
            Icon(Icons.Default.ExpandMore, null, Modifier.padding(start = 8.dp).size(20.dp))
        }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { expanded = false; onEvent(MarketplaceEvent.PlatformChanged(value)) },
                    trailingIcon = { if (platform == value) Icon(Icons.Default.Check, null) },
                    modifier = Modifier.semantics { selected = platform == value },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text(AppStrings.marketplace_refresh) }, onClick = { expanded = false; onRefresh() })
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MarketplaceCatalogItem(
    plugin: PluginCardUi,
    compact: Boolean,
    onClick: () -> Unit,
    loadLogo: suspend (String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        ListItem(
            onClick = onClick,
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = { Text(plugin.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis) },
            supportingContent = {
                Text(plugin.summary, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            },
            leadingContent = { MarketplacePluginLogo(plugin, if (compact) 64.dp else 80.dp, loadLogo) },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (plugin.isFree) AppStrings.ui_free else marketplacePrice(plugin.priceMinor, plugin.currency),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.widthIn(max = 92.dp)
                            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Icon(Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("catalog-item-${plugin.pluginId}"),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
internal fun MarketplacePluginLogo(
    plugin: PluginCardUi,
    size: Dp,
    loadLogo: suspend (String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    var bytes by remember(plugin.logo) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(plugin.logo, loadLogo) {
        if (plugin.logo.isNotBlank()) bytes = loadLogo(plugin.logo)
    }
    val imageBytes = bytes
    if (imageBytes == null) {
        MarketplaceCategorySymbol(plugin.category, size, modifier.testTag("catalog-logo-placeholder-${plugin.pluginId}"))
    } else {
        val request = remember(imageBytes) {
            ImageRequest(data = imageBytes) { components { add(ByteArrayFetcher.Factory()) } }
        }
        AutoSizeBox(request, modifier.size(size).clip(MaterialTheme.shapes.large)) { action ->
            if (action is ImageAction.Success) {
                Image(rememberImageSuccessPainter(action), null,
                    Modifier.fillMaxSize().testTag("catalog-logo-${plugin.pluginId}"), contentScale = ContentScale.Fit)
            } else {
                MarketplaceCategorySymbol(plugin.category, size, Modifier.testTag("catalog-logo-placeholder-${plugin.pluginId}"))
            }
        }
    }
}

@Composable
internal fun MarketplaceCategorySymbol(category: String, size: Dp, modifier: Modifier = Modifier) {
    val symbol = when (category.lowercase()) {
        "image", "images", "photo", "photos", "media", "图像", "图片", "影音" -> Icons.Default.Image
        "document", "documents", "text", "markdown", "文档", "文本" -> Icons.Default.Description
        "file", "files", "file-management", "文件", "文件管理" -> Icons.Default.Folder
        "automation", "自动化" -> Icons.Default.AutoFixHigh
        "tools", "utility", "utilities", "工具" -> Icons.Default.Build
        else -> Icons.Default.Extension
    }
    val colors = MaterialTheme.colorScheme
    val (container, content) = when ((category.hashCode() and Int.MAX_VALUE) % 3) {
        0 -> colors.primaryContainer to colors.onPrimaryContainer
        1 -> colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.tertiaryContainer to colors.onTertiaryContainer
    }
    Box(modifier.size(size).background(container, MaterialTheme.shapes.large), contentAlignment = Alignment.Center) {
        Icon(symbol, null, Modifier.size(size / 2), tint = content)
    }
}
