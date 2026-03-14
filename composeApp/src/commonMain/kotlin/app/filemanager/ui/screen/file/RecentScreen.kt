package app.filemanager.ui.screen.file

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.toIcon
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.share.Share
import app.filemanager.db.FileRecent
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.replaceLast
import app.filemanager.extensions.timestampToYearMonthDay
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.service.data.ConnectType
import app.filemanager.service.http.client.HttpShareRouteClientManager
import app.filemanager.ui.components.filter.FilterOptionChip
import app.filemanager.ui.components.filter.FilterSectionCard
import app.filemanager.ui.components.filter.FilterSheetFrame
import app.filemanager.ui.components.combinedClickableWithContextClick
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.components.file.FileIcon
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.state.file.FileRecentState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.utils.FileUtils
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import kotlin.time.Clock

class RecentScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow

        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }

        val fileState = koinInject<FileState>()

        val deviceState = koinInject<DeviceState>()
        val networkState = koinInject<NetworkState>()
        val fileRecentState = koinInject<FileRecentState>()
        val recents by fileRecentState.recents.collectAsState()

        val selectedIds = remember { mutableStateListOf<Long>() }
        var showFilterSheet by remember { mutableStateOf(false) }
        val selectedProtocols = remember { mutableStateListOf<FileProtocol>() }
        var entryTypeFilter by rememberSaveable { mutableStateOf(EntryTypeFilter.All) }
        var timeFilter by rememberSaveable { mutableStateOf(RecentTimeFilter.All) }
        var searchText by rememberSaveable { mutableStateOf("") }
        var searchDraft by rememberSaveable { mutableStateOf("") }

        fun resetFilter() {
            selectedProtocols.clear()
            entryTypeFilter = EntryTypeFilter.All
            timeFilter = RecentTimeFilter.All
            searchText = ""
            searchDraft = ""
        }

        fun matchesEntryType(recent: FileRecent): Boolean {
            return when (entryTypeFilter) {
                EntryTypeFilter.All -> true
                EntryTypeFilter.FileOnly -> !recent.isDirectory
                EntryTypeFilter.FolderOnly -> recent.isDirectory
            }
        }

        fun matchesTimeFilter(recent: FileRecent, nowMs: Long): Boolean {
            return when (timeFilter) {
                RecentTimeFilter.All -> true
                RecentTimeFilter.Today -> {
                    recent.lastAccessed.timestampToYearMonthDay() == nowMs.timestampToYearMonthDay()
                }

                RecentTimeFilter.Last7Days -> {
                    recent.lastAccessed >= nowMs - 7L * 24 * 60 * 60 * 1000
                }

                RecentTimeFilter.Last30Days -> {
                    recent.lastAccessed >= nowMs - 30L * 24 * 60 * 60 * 1000
                }
            }
        }

        val query = searchText.trim()
        val nowMs = Clock.System.now().toEpochMilliseconds()
        val filteredRecents = recents
            .asSequence()
            .filter { recent -> selectedProtocols.isEmpty() || recent.protocol in selectedProtocols }
            .filter(::matchesEntryType)
            .filter { recent -> matchesTimeFilter(recent, nowMs) }
            .filter { recent ->
                if (query.isEmpty()) {
                    true
                } else {
                    recent.name.contains(query, ignoreCase = true) ||
                            recent.path.contains(query, ignoreCase = true)
                }
            }
            .toList()
        val activeFilterCount =
            (if (selectedProtocols.isEmpty()) 0 else 1) +
                    (if (entryTypeFilter == EntryTypeFilter.All) 0 else 1) +
                    (if (timeFilter == RecentTimeFilter.All) 0 else 1) +
                    (if (query.isEmpty()) 0 else 1)
        val hasActiveFilter = activeFilterCount > 0

        LaunchedEffect(Unit) {
            fileRecentState.loadAll()
        }

        LaunchedEffect(filteredRecents) {
            val availableIds = filteredRecents.map { item -> item.id }.toSet()
            selectedIds.removeAll { item ->  item !in availableIds }
        }

        fun isSameDesk(target: DiskBase): Boolean {
            val desk = fileState.deskType.value
            return when {
                desk is Local && target is Local -> true
                desk is Device && target is Device -> desk.id == target.id
                desk is Share && target is Share -> desk.id == target.id
                desk is NetworkAccess && target is NetworkAccess -> desk.protocolId == target.protocolId
                else -> desk == target
            }
        }

        fun updateDeviceConnectType(deviceId: String, newConnectType: ConnectType) {
            deviceState.devices.removeAll { item -> item.id == deviceId }
            val updatedDevices = deviceState.socketDevices.map { item ->
                if (item.id == deviceId) {
                    val keepClient = newConnectType == ConnectType.Connect || newConnectType == ConnectType.Loading
                    item.withCopy(connectType = newConnectType, httpClient = if (keepClient) item.httpClient else null)
                } else {
                    item
                }
            }
            deviceState.socketDevices.clear()
            deviceState.socketDevices.addAll(updatedDevices)
        }

        fun clearSelection() {
            selectedIds.clear()
        }

        fun toggleSelection(recent: FileRecent) {
            if (recent.id in selectedIds) {
                selectedIds.remove(recent.id)
            } else {
                selectedIds.add(recent.id)
            }
        }

        fun confirmClearAll() {
            if (recents.isEmpty()) return
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = "清空所有最近记录？",
                    actionLabel = "清空",
                    withDismissAction = true
                )
                if (result == SnackbarResult.ActionPerformed) {
                    fileRecentState.clear()
                    clearSelection()
                }
            }
        }

        fun confirmDeleteSelected() {
            if (selectedIds.isEmpty()) return
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = "删除选中的 ${selectedIds.size} 条记录？",
                    actionLabel = "删除",
                    withDismissAction = true
                )
                if (result == SnackbarResult.ActionPerformed) {
                    fileRecentState.deleteByIds(selectedIds.toList())
                    clearSelection()
                }
            }
        }

        fun openRecent(recent: FileRecent) {
            scope.launch {
                val targetPath = if (recent.isDirectory) {
                    recent.path
                } else {
                    recent.path.replaceLast(recent.name, "")
                }

                suspend fun openOnDesk(targetDesk: DiskBase) {
                    if (isSameDesk(targetDesk)) {
                        fileState.updatePath(targetPath)
                    } else {
                        fileState.updateDesk(recent.protocol, targetDesk, pathOverride = targetPath)
                    }

                    if (!recent.isDirectory) {
                        withContext(Dispatchers.Default) {
                            FileUtils.openFile(recent.path)
                        }
                    }
                    navigator.pop()
                }

                when (recent.protocol) {
                    FileProtocol.Local, FileProtocol.SystemShare -> {
                        openOnDesk(Local())
                    }

                    FileProtocol.Device -> {
                        val resolvedId = recent.protocolId
                        if (resolvedId.isBlank()) {
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        val connected = deviceState.devices.firstOrNull { item -> item.id == resolvedId }
                        if (connected != null) {
                            openOnDesk(connected)
                            return@launch
                        }
                        val socketDevice = deviceState.socketDevices.firstOrNull { item -> item.id == resolvedId }
                        if (socketDevice == null) {
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        updateDeviceConnectType(socketDevice.id, ConnectType.Loading)
                        val target = try {
                            deviceState.connect(socketDevice)
                            deviceState.devices.firstOrNull { item -> item.id == resolvedId }
                        } catch (_: Exception) {
                            updateDeviceConnectType(socketDevice.id, ConnectType.Fail)
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        if (target == null) {
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        openOnDesk(target)
                    }

                    FileProtocol.Share -> {
                        val resolvedId = recent.protocolId
                        if (resolvedId.isBlank()) {
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        val connected = deviceState.shares.firstOrNull { item -> item.id == resolvedId }
                        if (connected != null) {
                            openOnDesk(connected)
                            return@launch
                        }
                        val socketDevice = deviceState.socketDevices.firstOrNull { item -> item.id == resolvedId }
                        if (socketDevice == null) {
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        val share = try {
                            withContext(Dispatchers.Default) {
                                HttpShareRouteClientManager().share(
                                    socketDevice,
                                    action = DeviceShareRequestAction.View
                                )
                            }
                            deviceState.shares.firstOrNull { item -> item.id == resolvedId }
                        } catch (_: Exception) {
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        if (share == null) {
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        openOnDesk(share)
                    }

                    FileProtocol.Network -> {
                        val resolvedId = recent.protocolId
                        if (resolvedId.isBlank()) {
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        networkState.loadPersisted()
                        val connectedEntry =
                            networkState.connectedEntries.firstOrNull { item -> item.network.protocolId == resolvedId }
                        val entry = connectedEntry
                            ?: networkState.entries.firstOrNull { item -> item.network.protocolId == resolvedId }
                        if (entry == null) {
                            snackbarHostState.showSnackbar("目标不可用")
                            return@launch
                        }
                        if (connectedEntry == null) {
                            networkState.connectEntry(entry)
                        }
                        openOnDesk(entry.network)
                    }
                }
            }
        }

        AppScaffold(
            topBar = {
                val isSelectionMode = selectedIds.isNotEmpty()
                TopAppBar(
                    title = {
                        if (isSelectionMode) {
                            Text("已选择 ${selectedIds.size} 项")
                        } else {
                            Text("最近")
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (isSelectionMode) {
                                clearSelection()
                            } else {
                                navigator.pop()
                            }
                        }) {
                            Icon(
                                if (isSelectionMode) Icons.Default.Close else Icons.AutoMirrored.Default.ArrowBack,
                                null
                            )
                        }
                    },
                    actions = {
                        if (isSelectionMode) {
                            IconButton(
                                onClick = { confirmDeleteSelected() },
                                enabled = selectedIds.isNotEmpty()
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "删除记录")
                            }
                        } else {
                            if (hasActiveFilter) {
                                FilledTonalIconButton(onClick = {
                                    searchDraft = searchText
                                    showFilterSheet = true
                                }) {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = "搜索与筛选，当前${activeFilterCount}个条件"
                                    )
                                }
                            } else {
                                IconButton(onClick = {
                                    searchDraft = searchText
                                    showFilterSheet = true
                                }) {
                                    Icon(Icons.Default.Search, contentDescription = "搜索与筛选")
                                }
                            }
                            if (recents.isNotEmpty()) {
                                IconButton(onClick = { confirmClearAll() }) {
                                    Icon(Icons.Default.Delete, contentDescription = "清空记录")
                                }
                            }
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { paddingValues ->
            val isSelectionMode = selectedIds.isNotEmpty()
            GridList(
                modifier = Modifier.padding(paddingValues),
                exception = if (filteredRecents.isEmpty()) EmptyDataException() else null
            ) {
                if (filteredRecents.isEmpty()) return@GridList
                items(filteredRecents, key = { item ->  item.id }) { recent ->
                    val file = recent.toFileSimpleInfo()
                    val isSelected = recent.id in selectedIds
                    val containerColor =
                        if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
                    val headlineColor =
                        if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                    val supportingColor =
                        if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                        else MaterialTheme.colorScheme.outline

                    ListItem(
                        colors = ListItemDefaults.colors(
                            containerColor = containerColor,
                            headlineColor = headlineColor,
                            supportingColor = supportingColor
                        ),
                        leadingContent = { FileIcon(file) },
                        headlineContent = { Text(file.name) },
                        supportingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                file.protocol.toIcon()
                                Text(
                                    file.path,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    color = supportingColor
                                )
                            }
                        },
                        trailingContent = {
                            IconButton(onClick = { toggleSelection(recent) }) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                    contentDescription = if (isSelected) "取消选择" else "选择最近"
                                )
                            }
                        },
                        modifier = Modifier
                            .combinedClickableWithContextClick(
                                onClick = {
                                    if (isSelectionMode) {
                                        toggleSelection(recent)
                                    } else {
                                        openRecent(recent)
                                    }
                                },
                                onLongClick = { toggleSelection(recent) }
                            )
                    )
                }
            }

            if (showFilterSheet) {
                ModalBottomSheet(
                    onDismissRequest = { showFilterSheet = false }
                ) {
                    FilterSheetFrame(
                        activeFilterCount = activeFilterCount,
                        searchQuery = searchDraft,
                        onSearchQueryChange = { value -> searchDraft = value },
                        searchPlaceholder = "搜索名称或路径",
                        onReset = { resetFilter() },
                        onApply = {
                            searchText = searchDraft.trim()
                            showFilterSheet = false
                        }
                    ) {
                        FilterSectionCard(
                            title = "协议",
                            icon = Icons.Default.Storage
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                supportedFilterProtocols.forEach { protocol ->
                                    FilterOptionChip(
                                        selected = protocol in selectedProtocols,
                                        label = protocol.filterLabel(),
                                        onClick = {
                                            if (protocol in selectedProtocols) {
                                                selectedProtocols.remove(protocol)
                                            } else {
                                                selectedProtocols.add(protocol)
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        FilterSectionCard(
                            title = "文件类型",
                            icon = Icons.Default.Folder
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                EntryTypeFilter.entries.forEach { filter ->
                                    FilterOptionChip(
                                        selected = entryTypeFilter == filter,
                                        label = filter.label(),
                                        onClick = { entryTypeFilter = filter }
                                    )
                                }
                            }
                        }

                        FilterSectionCard(
                            title = "时间范围",
                            icon = Icons.Default.Schedule
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RecentTimeFilter.entries.forEach { filter ->
                                    FilterOptionChip(
                                        selected = timeFilter == filter,
                                        label = filter.label(),
                                        onClick = { timeFilter = filter }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun FileRecent.toFileSimpleInfo(): FileSimpleInfo {
    return FileSimpleInfo(
        name = name,
        description = "",
        isDirectory = isDirectory,
        isHidden = false,
        path = path,
        mineType = mineType,
        size = size,
        createdDate = createdDate,
        updatedDate = updatedDate,
        protocol = protocol,
        protocolId = protocolId,
    )
}
