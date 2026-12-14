package com.folderspan.ui.screen.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberBottomSheetState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.PRO_AVAILABLE
import com.folderspan.pluginToolboxEntries
import com.folderspan.proMarketplaceScreen
import com.folderspan.proWebRtcRoomManageScreen
import com.folderspan.ui.components.filter.FilterOptionChip
import com.folderspan.ui.components.filter.FilterSectionCard
import com.folderspan.ui.components.filter.FilterSheetFrame
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.screen.device.DeviceScreen
import com.folderspan.ui.screen.file.filter.FileFilterScreen
import com.folderspan.ui.screen.file.share.FileShareManageScreen
import com.folderspan.ui.screen.mcp.McpManageScreen
import com.folderspan.ui.screen.network.NetworkManageScreen
import com.folderspan.ui.components.plugin.PluginEmptyState
import com.folderspan.ui.screen.sync.SyncManageScreen
import com.folderspan.utils.SettingsUtils
import strings.AppStrings

internal enum class ToolboxPluginSourceFilter {
    All,
    Installed,
    Development,
}

internal enum class ToolboxPluginSortOption {
    Default,
    PageTitle,
    PluginName,
}

internal class ToolboxScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        ToolboxContent(
            pluginEntries = pluginToolboxEntries(),
            onMarketplace = if (PRO_AVAILABLE) {
                { proMarketplaceScreen()?.let(navigator::push) }
            } else {
                null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ToolboxContent(
    pluginEntries: List<ToolboxEntry> = emptyList(),
    modifier: Modifier = Modifier,
    onMarketplace: (() -> Unit)? = if (PRO_AVAILABLE) {
        LocalAppNavigator.current?.let { nav -> { proMarketplaceScreen()?.let(nav::push) } }
    } else {
        null
    },
) {
    val navigator = LocalAppNavigator.currentOrThrow
    val systemTools = listOfNotNull(
        ToolboxEntry(
            id = "devices",
            title = AppStrings.ui_device_management,
            icon = Icons.Default.Devices,
            onClick = { navigator.push(DeviceScreen()) },
        ),
        proWebRtcRoomManageScreen()?.let { route ->
            ToolboxEntry(
                id = "webrtc",
                title = AppStrings.ui_cross_network_management,
                icon = Icons.Default.Link,
                onClick = { navigator.push(route) },
            )
        },
        ToolboxEntry(
            id = "shares",
            title = AppStrings.ui_share_management,
            icon = Icons.Default.Share,
            onClick = { navigator.push(FileShareManageScreen()) },
        ),
        ToolboxEntry(
            id = "network",
            title = AppStrings.ui_network_management,
            icon = Icons.Default.Language,
            onClick = { navigator.push(NetworkManageScreen()) },
        ),
        ToolboxEntry(
            id = "sync",
            title = AppStrings.ui_synchronization_management,
            icon = Icons.Default.Sync,
            onClick = { navigator.push(SyncManageScreen) },
        ),
        ToolboxEntry(
            id = "filters",
            title = AppStrings.ui_filter_type,
            icon = Icons.Default.GridView,
            onClick = { navigator.push(FileFilterScreen()) },
        ),
        ToolboxEntry(
            id = "mcp",
            title = AppStrings.ui_mcp,
            icon = Icons.Default.SettingsEthernet,
            onClick = { navigator.push(McpManageScreen) },
        ),
        ToolboxEntry(
            id = "downloads",
            title = AppStrings.download_manager_title,
            icon = Icons.Default.FileDownload,
            onClick = {
                if (SettingsUtils.ensureSoftwareConsent()) {
                    navigator.push(UrlDownloadManagerScreen())
                }
            },
        ),
    )

    val pluginManageEntry = pluginEntries.firstOrNull { it.id == "plugins" }
    val pluginPageEntries = remember(pluginEntries) { pluginEntries.filterNot { it.id == "plugins" } }
    val pluginGroups = remember(pluginPageEntries) {
        pluginPageEntries
            .mapNotNull { entry ->
                val groupKey = entry.pluginId ?: entry.subtitle
                val label = entry.subtitle ?: entry.title
                groupKey?.let { it to label }
            }
            .distinctBy { it.first }
    }

    var showFilterSheet by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchDraft by rememberSaveable { mutableStateOf("") }
    var matchByTitle by rememberSaveable { mutableStateOf(true) }
    var matchByPlugin by rememberSaveable { mutableStateOf(true) }
    var selectedPluginIds by remember { mutableStateOf(emptySet<String>()) }
    var sourceFilter by rememberSaveable { mutableStateOf(ToolboxPluginSourceFilter.All) }
    var sortOption by rememberSaveable { mutableStateOf(ToolboxPluginSortOption.Default) }

    fun resetFilters() {
        searchQuery = ""
        searchDraft = ""
        matchByTitle = true
        matchByPlugin = true
        selectedPluginIds = emptySet()
        sourceFilter = ToolboxPluginSourceFilter.All
        sortOption = ToolboxPluginSortOption.Default
    }

    LaunchedEffect(pluginPageEntries) {
        val validIds = pluginGroups.map { it.first }.toSet()
        val retained = selectedPluginIds.intersect(validIds)
        if (retained != selectedPluginIds) {
            selectedPluginIds = retained
        }
        if (pluginPageEntries.isEmpty()) {
            resetFilters()
        }
    }

    val activeFilterCount =
        (if (searchQuery.isNotBlank()) 1 else 0) +
            (if (!matchByTitle || !matchByPlugin) 1 else 0) +
            (if (selectedPluginIds.isNotEmpty()) 1 else 0) +
            (if (sourceFilter != ToolboxPluginSourceFilter.All) 1 else 0) +
            (if (sortOption != ToolboxPluginSortOption.Default) 1 else 0)
    val hasActiveFilter = activeFilterCount > 0
    val sheetActiveFilterCount =
        (if (searchDraft.isNotBlank() || searchQuery.isNotBlank()) 1 else 0) +
            (if (!matchByTitle || !matchByPlugin) 1 else 0) +
            (if (selectedPluginIds.isNotEmpty()) 1 else 0) +
            (if (sourceFilter != ToolboxPluginSourceFilter.All) 1 else 0) +
            (if (sortOption != ToolboxPluginSortOption.Default) 1 else 0)

    val trimmedQuery = searchQuery.trim()
    val filteredPluginPages = remember(
        pluginPageEntries,
        trimmedQuery,
        matchByTitle,
        matchByPlugin,
        selectedPluginIds,
        sourceFilter,
        sortOption,
    ) {
        pluginPageEntries
            .asSequence()
            .filter { entry ->
                when (sourceFilter) {
                    ToolboxPluginSourceFilter.All -> true
                    ToolboxPluginSourceFilter.Installed -> !entry.isDevelopment
                    ToolboxPluginSourceFilter.Development -> entry.isDevelopment
                }
            }
            .filter { entry ->
                if (selectedPluginIds.isEmpty()) {
                    true
                } else {
                    val key = entry.pluginId ?: entry.subtitle
                    key != null && key in selectedPluginIds
                }
            }
            .filter { entry ->
                if (trimmedQuery.isEmpty()) {
                    true
                } else {
                    val titleMatches = matchByTitle && entry.title.contains(trimmedQuery, ignoreCase = true)
                    val pluginMatches = matchByPlugin && (entry.subtitle?.contains(trimmedQuery, ignoreCase = true) == true)
                    titleMatches || pluginMatches
                }
            }
            .toList()
            .let { list ->
                when (sortOption) {
                    ToolboxPluginSortOption.Default -> list
                    ToolboxPluginSortOption.PageTitle -> list.sortedBy { it.title.lowercase() }
                    ToolboxPluginSortOption.PluginName -> list.sortedWith(
                        compareBy<ToolboxEntry> { (it.subtitle ?: it.title).lowercase() }
                            .thenBy { it.title.lowercase() }
                    )
                }
            }
    }

    AppScaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(AppStrings.ui_toolbox) },
                navigationIcon = {
                    IconButton(onClick = { navigator.pop() }) {
                        Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                    }
                },
                actions = {
                    if (pluginPageEntries.isNotEmpty() || hasActiveFilter) {
                        if (hasActiveFilter) {
                            FilledTonalIconButton(
                                onClick = {
                                    searchDraft = searchQuery
                                    showFilterSheet = true
                                },
                                modifier = Modifier.testTag("toolbox-filter-button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = AppStrings.toolbox_filter_action_active.format(
                                        arg0 = activeFilterCount.toString(),
                                    ),
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    searchDraft = searchQuery
                                    showFilterSheet = true
                                },
                                modifier = Modifier.testTag("toolbox-filter-button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = AppStrings.toolbox_filter_action,
                                )
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    if (pluginManageEntry != null) {
                        FilledTonalButton(
                            onClick = pluginManageEntry.onClick,
                            shapes = ButtonDefaults.shapes(),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("toolbox-open-plugins"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Extension,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = pluginManageEntry.title,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                },
            )
        },
    ) { paddingValues ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            val availableWidth = (maxWidth - 32.dp).coerceAtLeast(0.dp)
            val pluginCardWidth = when {
                availableWidth < 340.dp -> availableWidth
                availableWidth < 500.dp -> (availableWidth - 12.dp) / 2
                else -> 224.dp
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "system-tools") {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        systemTools.forEach { entry ->
                            ToolboxSystemTile(
                                item = entry,
                                modifier = Modifier.width(82.dp),
                            )
                        }
                    }
                }

                if (pluginManageEntry != null || pluginPageEntries.isNotEmpty()) {
                    item(key = "plugin-section-divider") {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }

                    if (pluginPageEntries.isEmpty()) {
                        item(key = "plugin-empty-marketplace") {
                            PluginEmptyState(
                                message = if (onMarketplace != null) AppStrings.plugin_empty else AppStrings.toolbox_plugin_entry_hint,
                                busy = false,
                                onMarketplace = onMarketplace,
                                onInstall = { pluginManageEntry?.onClick?.invoke() },
                                scrollable = false,
                                fallbackLabel = AppStrings.plugin_title,
                                fallbackIcon = Icons.Outlined.Extension,
                            )
                        }
                    } else {
                        item(key = "plugin-section-header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = AppStrings.toolbox_plugins_section,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.semantics { heading() },
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text(
                                        text = if (hasActiveFilter) {
                                            "${filteredPluginPages.size}/${pluginPageEntries.size}"
                                        } else {
                                            pluginPageEntries.size.toString()
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                                if (onMarketplace != null) {
                                    Spacer(Modifier.weight(1f))
                                    FilledTonalButton(
                                        onClick = onMarketplace,
                                        shapes = ButtonDefaults.shapes(),
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                        modifier = Modifier.testTag("toolbox-open-marketplace"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Storefront,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = AppStrings.ui_plug_market,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        if (filteredPluginPages.isEmpty()) {
                            item(key = "plugin-search-empty") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 32.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = AppStrings.toolbox_plugin_search_empty,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                    )
                                    OutlinedButton(
                                        onClick = ::resetFilters,
                                        shapes = ButtonDefaults.shapes(),
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(AppStrings.ui_reset)
                                    }
                                }
                            }
                        } else {
                            item(key = "plugin-cards-grid") {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    filteredPluginPages.forEach { entry ->
                                        ToolboxPluginCard(
                                            item = entry,
                                            modifier = Modifier.width(pluginCardWidth),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (showFilterSheet) {
                ToolboxPluginFilterSheet(
                    activeFilterCount = sheetActiveFilterCount,
                    searchDraft = searchDraft,
                    onSearchDraftChange = { searchDraft = it },
                    matchByTitle = matchByTitle,
                    onMatchByTitleChange = { enabled ->
                        if (enabled || matchByPlugin) matchByTitle = enabled
                    },
                    matchByPlugin = matchByPlugin,
                    onMatchByPluginChange = { enabled ->
                        if (enabled || matchByTitle) matchByPlugin = enabled
                    },
                    pluginGroups = pluginGroups,
                    selectedPluginIds = selectedPluginIds,
                    onTogglePluginId = { id ->
                        selectedPluginIds = if (id in selectedPluginIds) {
                            selectedPluginIds - id
                        } else {
                            selectedPluginIds + id
                        }
                    },
                    onClearSelectedPlugins = { selectedPluginIds = emptySet() },
                    sourceFilter = sourceFilter,
                    onSourceFilterChange = { sourceFilter = it },
                    sortOption = sortOption,
                    onSortOptionChange = { sortOption = it },
                    onReset = ::resetFilters,
                    onApply = {
                        searchQuery = searchDraft.trim()
                        showFilterSheet = false
                    },
                    onDismiss = { showFilterSheet = false },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ToolboxPluginFilterSheet(
    activeFilterCount: Int,
    searchDraft: String,
    onSearchDraftChange: (String) -> Unit,
    matchByTitle: Boolean,
    onMatchByTitleChange: (Boolean) -> Unit,
    matchByPlugin: Boolean,
    onMatchByPluginChange: (Boolean) -> Unit,
    pluginGroups: List<Pair<String, String>>,
    selectedPluginIds: Set<String>,
    onTogglePluginId: (String) -> Unit,
    onClearSelectedPlugins: () -> Unit,
    sourceFilter: ToolboxPluginSourceFilter,
    onSourceFilterChange: (ToolboxPluginSourceFilter) -> Unit,
    sortOption: ToolboxPluginSortOption,
    onSortOptionChange: (ToolboxPluginSortOption) -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        modifier = Modifier.testTag("toolbox-filter-sheet"),
    ) {
        FilterSheetFrame(
            activeFilterCount = activeFilterCount,
            searchQuery = searchDraft,
            onSearchQueryChange = onSearchDraftChange,
            searchPlaceholder = AppStrings.toolbox_plugin_search_placeholder,
            onReset = onReset,
            onApply = onApply,
        ) {
            FilterSectionCard(
                title = AppStrings.ui_match_field,
                icon = Icons.Default.Search,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterOptionChip(
                        selected = matchByTitle,
                        label = AppStrings.toolbox_filter_match_tool,
                        onClick = { onMatchByTitleChange(!matchByTitle) },
                    )
                    FilterOptionChip(
                        selected = matchByPlugin,
                        label = AppStrings.toolbox_filter_match_plugin,
                        onClick = { onMatchByPluginChange(!matchByPlugin) },
                    )
                }
            }

            if (pluginGroups.size > 1) {
                FilterSectionCard(
                    title = AppStrings.toolbox_filter_match_plugin,
                    icon = Icons.Outlined.Extension,
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterOptionChip(
                            selected = selectedPluginIds.isEmpty(),
                            label = AppStrings.ui_all,
                            onClick = onClearSelectedPlugins,
                        )
                        pluginGroups.forEach { (pluginId, pluginName) ->
                            FilterOptionChip(
                                selected = pluginId in selectedPluginIds,
                                label = pluginName,
                                onClick = { onTogglePluginId(pluginId) },
                            )
                        }
                    }
                }
            }

            FilterSectionCard(
                title = AppStrings.toolbox_filter_source,
                icon = Icons.Outlined.Code,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        ToolboxPluginSourceFilter.All to AppStrings.ui_all,
                        ToolboxPluginSourceFilter.Installed to AppStrings.toolbox_filter_source_installed,
                        ToolboxPluginSourceFilter.Development to AppStrings.toolbox_filter_source_dev,
                    ).forEach { (option, label) ->
                        FilterOptionChip(
                            selected = sourceFilter == option,
                            label = label,
                            onClick = { onSourceFilterChange(option) },
                        )
                    }
                }
            }

            FilterSectionCard(
                title = AppStrings.ui_sort,
                icon = Icons.AutoMirrored.Filled.Sort,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        ToolboxPluginSortOption.Default to AppStrings.toolbox_sort_default,
                        ToolboxPluginSortOption.PageTitle to AppStrings.toolbox_sort_title,
                        ToolboxPluginSortOption.PluginName to AppStrings.toolbox_sort_plugin,
                    ).forEach { (option, label) ->
                        FilterOptionChip(
                            selected = sortOption == option,
                            label = label,
                            onClick = { onSortOptionChange(option) },
                        )
                    }
                }
            }
        }
    }
}

internal data class ToolboxEntry(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val subtitle: String? = null,
    val pluginId: String? = null,
    val isDevelopment: Boolean = false,
    val fullBleedCustomIcon: Boolean = false,
    val iconContent: (@Composable (Modifier) -> Unit)? = null,
    val onClick: () -> Unit,
)

@Composable
private fun ToolboxSystemTile(
    item: ToolboxEntry,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = item.onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (item.fullBleedCustomIcon && item.iconContent != null) {
                item.iconContent.invoke(
                    Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(percent = 20)),
                )
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.size(52.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (item.iconContent != null) {
                            item.iconContent.invoke(Modifier.size(26.dp))
                        } else {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ToolboxPluginCard(
    item: ToolboxEntry,
    modifier: Modifier = Modifier,
) {
    val distinctSubtitle = item.subtitle?.takeIf { sub ->
        sub.isNotBlank() &&
            !sub.equals(item.title, ignoreCase = true) &&
            !item.title.startsWith("$sub ·")
    }
    Surface(
        onClick = item.onClick,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (item.fullBleedCustomIcon && item.iconContent != null) {
                item.iconContent.invoke(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(percent = 20)),
                )
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (item.iconContent != null) {
                            item.iconContent.invoke(Modifier.size(24.dp))
                        } else {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                distinctSubtitle?.let { subtitle ->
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
}
