package app.filemanager.ui.screen.file

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.share.Share
import app.filemanager.db.FileFavorite
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.replaceLast
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.service.data.ConnectType
import app.filemanager.service.http.client.HttpShareRouteClientManager
import app.filemanager.ui.components.filter.FilterOptionChip
import app.filemanager.ui.components.filter.FilterSectionCard
import app.filemanager.ui.components.filter.FilterSheetFrame
import app.filemanager.ui.components.file.FileFavoriteCard
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileFavoriteState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.utils.FileUtils
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

class FavoriteScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow

        val scope = rememberCoroutineScope()

        val mainState = koinInject<MainState>()
        val fileFavoriteState = koinInject<FileFavoriteState>()
        LaunchedEffect(Unit) {
            fileFavoriteState.sync()
        }

        val fileState = koinInject<FileState>()
        val deskType by fileState.deskType.collectAsState()
        val currentPath by fileState.path.collectAsState()
        val deviceState = koinInject<DeviceState>()
        val networkState = koinInject<NetworkState>()

        var searchText by rememberSaveable { mutableStateOf("") }
        var showAddDialog by remember { mutableStateOf(false) }
        var showFilterSheet by remember { mutableStateOf(false) }
        var isSelectionMode by remember { mutableStateOf(false) }
        val selectedIds = remember { mutableStateListOf<Long>() }
        val selectedProtocols = remember { mutableStateListOf<FileProtocol>() }
        var entryTypeFilter by rememberSaveable { mutableStateOf(EntryTypeFilter.All) }
        var pinFilter by rememberSaveable { mutableStateOf(FavoritePinFilter.All) }

        val snackbarHostState = remember { SnackbarHostState() }

        fun resetFilter() {
            selectedProtocols.clear()
            entryTypeFilter = EntryTypeFilter.All
            pinFilter = FavoritePinFilter.All
            searchText = ""
        }

        fun matchesEntryType(favorite: FileFavorite): Boolean {
            return when (entryTypeFilter) {
                EntryTypeFilter.All -> true
                EntryTypeFilter.FileOnly -> !favorite.isDirectory
                EntryTypeFilter.FolderOnly -> favorite.isDirectory
            }
        }

        fun matchesPin(favorite: FileFavorite): Boolean {
            return when (pinFilter) {
                FavoritePinFilter.All -> true
                FavoritePinFilter.Pinned -> favorite.isFixed
                FavoritePinFilter.Unpinned -> !favorite.isFixed
            }
        }

        val query = searchText.trim()
        val filteredFavorites = fileFavoriteState.favorites
            .asSequence()
            .filter { favorite -> selectedProtocols.isEmpty() || favorite.protocol in selectedProtocols }
            .filter(::matchesEntryType)
            .filter(::matchesPin)
            .filter { favorite ->
                if (query.isEmpty()) {
                    true
                } else {
                    favorite.name.contains(query, ignoreCase = true) ||
                            favorite.path.contains(query, ignoreCase = true)
                }
            }
            .sortedWith(
                compareByDescending<FileFavorite> { item -> item.isFixed }
                    .thenByDescending { item -> item.isDirectory }
                    .thenBy { item -> item.name.lowercase() }
            )
            .toList()
        val activeFilterCount =
            (if (selectedProtocols.isEmpty()) 0 else 1) +
                    (if (entryTypeFilter == EntryTypeFilter.All) 0 else 1) +
                    (if (pinFilter == FavoritePinFilter.All) 0 else 1) +
                    (if (query.isEmpty()) 0 else 1)
        val hasActiveFilter = activeFilterCount > 0

        fun clearSelection() {
            selectedIds.clear()
            isSelectionMode = false
        }

        fun toggleSelection(favorite: FileFavorite) {
            if (favorite.id in selectedIds) {
                selectedIds.remove(favorite.id)
                if (selectedIds.isEmpty()) {
                    isSelectionMode = false
                }
            } else {
                selectedIds.add(favorite.id)
                if (!isSelectionMode) {
                    isSelectionMode = true
                }
            }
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

        suspend fun openEntry(
            protocol: FileProtocol,
            protocolId: String?,
            path: String,
            name: String,
            isDirectory: Boolean
        ) {
            val targetPath = if (isDirectory) {
                path
            } else {
                path.replaceLast(name, "")
            }

            suspend fun openOnDesk(targetDesk: DiskBase) {
                if (isSameDesk(targetDesk)) {
                    fileState.updatePath(targetPath)
                } else {
                    fileState.updateDesk(protocol, targetDesk, pathOverride = targetPath)
                }

                if (!isDirectory) {
                    withContext(Dispatchers.Default) {
                        FileUtils.openFile(path)
                    }
                }
                navigator.pop()
            }

            when (protocol) {
                FileProtocol.Local, FileProtocol.SystemShare -> {
                    openOnDesk(Local())
                }

                FileProtocol.Device -> {
                    val resolvedId = protocolId.orEmpty()
                    if (resolvedId.isBlank()) {
                        snackbarHostState.showSnackbar("目标不可用")
                        return
                    }
                    val connected = deviceState.devices.firstOrNull { item -> item.id == resolvedId }
                    if (connected != null) {
                        openOnDesk(connected)
                        return
                    }
                    val socketDevice = deviceState.socketDevices.firstOrNull { item -> item.id == resolvedId }
                    if (socketDevice == null) {
                        snackbarHostState.showSnackbar("目标不可用")
                        return
                    }
                    updateDeviceConnectType(socketDevice.id, ConnectType.Loading)
                    val target = try {
                        deviceState.connect(socketDevice)
                        deviceState.devices.firstOrNull { item -> item.id == resolvedId }
                    } catch (_: Exception) {
                        updateDeviceConnectType(socketDevice.id, ConnectType.Fail)
                        snackbarHostState.showSnackbar("目标不可用")
                        return
                    }
                    if (target == null) {
                        snackbarHostState.showSnackbar("目标不可用")
                        return
                    }
                    openOnDesk(target)
                }

                FileProtocol.Share -> {
                    val resolvedId = protocolId.orEmpty()
                    if (resolvedId.isBlank()) {
                        snackbarHostState.showSnackbar("目标不可用")
                        return
                    }
                    val connected = deviceState.shares.firstOrNull { item -> item.id == resolvedId }
                    if (connected != null) {
                        openOnDesk(connected)
                        return
                    }
                    val socketDevice = deviceState.socketDevices.firstOrNull { item -> item.id == resolvedId }
                    if (socketDevice == null) {
                        snackbarHostState.showSnackbar("目标不可用")
                        return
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
                        return
                    }
                    if (share == null) {
                        snackbarHostState.showSnackbar("目标不可用")
                        return
                    }
                    openOnDesk(share)
                }

                FileProtocol.Network -> {
                    val resolvedId = protocolId.orEmpty()
                    if (resolvedId.isBlank()) {
                        snackbarHostState.showSnackbar("目标不可用")
                        return
                    }
                    networkState.loadPersisted()
                    val connectedEntry =
                        networkState.connectedEntries.firstOrNull { item -> item.network.protocolId == resolvedId }
                    val entry = connectedEntry
                        ?: networkState.entries.firstOrNull { item -> item.network.protocolId == resolvedId }
                    if (entry == null) {
                        snackbarHostState.showSnackbar("目标不可用")
                        return
                    }
                    if (connectedEntry == null) {
                        networkState.connectEntry(entry)
                    }
                    openOnDesk(entry.network)
                }
            }
        }

        fun performBatchPin() {
            val selectedSet = selectedIds.toSet()
            val selectedFavorites = fileFavoriteState.favorites.filter { item ->  item.id in selectedSet }
            if (selectedFavorites.isEmpty()) {
                clearSelection()
                return
            }

            scope.launch {
                var updated = 0
                var skipped = 0
                selectedFavorites.forEach { favorite ->
                    if (!favorite.isFixed) {
                        fileFavoriteState.updateFixed(favorite)
                        updated++
                    } else {
                        skipped++
                    }
                }

                clearSelection()

                val message = when {
                    updated > 0 && skipped > 0 -> "已置顶 $updated 项，$skipped 项已固定"
                    updated > 0 -> "已置顶 $updated 项"
                    else -> "所选项目已固定"
                }
                snackbarHostState.showSnackbar(message)
            }
        }

        fun confirmDelete(favorite: FileFavorite) {
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = "删除收藏\"${favorite.name}\"?",
                    actionLabel = "删除",
                    withDismissAction = true
                )
                if (result == SnackbarResult.ActionPerformed) {
                    fileFavoriteState.delete(favorite)
                }
            }
        }

        fun performBatchDelete() {
            val selectedSet = selectedIds.toSet()
            val selectedFavorites = fileFavoriteState.favorites.filter { item ->  item.id in selectedSet }
            if (selectedFavorites.isEmpty()) {
                clearSelection()
                return
            }

            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = "删除选中的 ${selectedFavorites.size} 项?",
                    actionLabel = "删除",
                    withDismissAction = true
                )

                if (result != SnackbarResult.ActionPerformed) {
                    return@launch
                }

                selectedFavorites.forEach { favorite ->
                    fileFavoriteState.delete(favorite)
                }
                clearSelection()
            }
        }

        LaunchedEffect(filteredFavorites) {
            val availableIds = filteredFavorites.map { item -> item.id }.toSet()
            val removed = selectedIds.removeAll { item ->  item !in availableIds }
            if (removed && selectedIds.isEmpty()) {
                clearSelection()
            }
        }
        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        if (isSelectionMode) {
                            Text("已选择 ${selectedIds.size} 项")
                        } else {
                            Text("收藏")
                        }
                    },
                    navigationIcon = {
                        IconButton({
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
                            IconButton(onClick = { performBatchPin() }, enabled = selectedIds.isNotEmpty()) {
                                Icon(Icons.Default.PushPin, contentDescription = "批量置顶")
                            }
                            IconButton(onClick = { performBatchDelete() }, enabled = selectedIds.isNotEmpty()) {
                                Icon(Icons.Default.Delete, contentDescription = "批量删除")
                            }
                        } else {
                            if (hasActiveFilter) {
                                FilledTonalIconButton(onClick = { showFilterSheet = true }) {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = "搜索与筛选收藏，当前${activeFilterCount}个条件"
                                    )
                                }
                            } else {
                                IconButton(onClick = { showFilterSheet = true }) {
                                    Icon(Icons.Default.Search, contentDescription = "搜索与筛选收藏")
                                }
                            }
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                if (!isSelectionMode) {
                    ExtendedFloatingActionButton(
                        onClick = { showAddDialog = true },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        text = { Text("新增") }
                    )
                }
            }
        ) { item ->
            GridList(
                modifier = Modifier.padding(item),
                exception = if (filteredFavorites.isEmpty()) EmptyDataException() else null,
                floatingActionButtonPadding = if (isSelectionMode) 0.dp else GridListFabPadding
            ) {
                items(filteredFavorites) { favorite ->
                    val isSelected = favorite.id in selectedIds
                    FileFavoriteCard(
                        favorite = favorite,
                        onClick = {
                            if (isSelectionMode) {
                                toggleSelection(favorite)
                            } else {
                                scope.launch {
                                    openEntry(
                                        protocol = favorite.protocol,
                                        protocolId = favorite.protocolId,
                                        path = favorite.path,
                                        name = favorite.name,
                                        isDirectory = favorite.isDirectory
                                    )
                                }
                            }
                        },
                        onFixed = { scope.launch { fileFavoriteState.updateFixed(favorite) } },
                        onRemove = { confirmDelete(favorite) },
                        isSelectionMode = isSelectionMode,
                        isSelected = isSelected,
                        onToggleSelect = { toggleSelection(favorite) }
                    )
                }
            }

            if (showFilterSheet) {
                ModalBottomSheet(
                    onDismissRequest = { showFilterSheet = false }
                ) {
                    FilterSheetFrame(
                        activeFilterCount = activeFilterCount,
                        searchQuery = searchText,
                        onSearchQueryChange = { value -> searchText = value },
                        searchPlaceholder = "搜索名称或路径",
                        onReset = { resetFilter() },
                        onApply = { showFilterSheet = false }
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
                            title = "置顶状态",
                            icon = Icons.Default.PushPin
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FavoritePinFilter.entries.forEach { filter ->
                                    FilterOptionChip(
                                        selected = pinFilter == filter,
                                        label = filter.label(),
                                        onClick = { pinFilter = filter }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showAddDialog) {
                FavoritePickerDialog(
                    deskType = deskType,
                    openPath = currentPath,
                    onDismiss = { showAddDialog = false },
                    onConfirm = { selectedFiles ->
                        showAddDialog = false
                        if (selectedFiles.isEmpty()) return@FavoritePickerDialog
                        scope.launch {
                            fun buildFavoriteKey(
                                protocol: FileProtocol,
                                protocolId: String?,
                                path: String
                            ): String {
                                return "${protocol.name}:${protocolId.orEmpty()}:$path"
                            }

                            val existingKeys = fileFavoriteState.favorites.map { item ->
                                buildFavoriteKey(item.protocol, item.protocolId, item.path)
                            }.toSet()
                            val newFiles = selectedFiles.filter { item ->
                                buildFavoriteKey(item.protocol, item.protocolId, item.path) !in existingKeys
                            }
                            val skippedCount = selectedFiles.size - newFiles.size

                            if (newFiles.isEmpty()) {
                                snackbarHostState.showSnackbar("所选项目已存在收藏中")
                                return@launch
                            }

                            newFiles.forEach { item ->  fileFavoriteState.addFavorite(item) }
                            fileFavoriteState.sync()

                            val message = if (skippedCount > 0) {
                                "已添加 ${newFiles.size} 项，${skippedCount} 项已存在"
                            } else {
                                "已添加至收藏"
                            }
                            snackbarHostState.showSnackbar(message)
                        }
                    }
                )
            }
        }
    }

    @Composable
    private fun FavoritePickerDialog(
        deskType: DiskBase,
        openPath: String,
        onDismiss: () -> Unit,
        onConfirm: (List<FileSimpleInfo>) -> Unit
    ) {
        val selectedFiles = remember { mutableStateListOf<FileSimpleInfo>() }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("选择收藏项") },
            text = {
                FileSelector(
                    deskType = deskType,
                    openPath = openPath,
                    defaultCheckedFiles = selectedFiles,
                    onFilesSelected = { files ->
                        selectedFiles.clear()
                        selectedFiles.addAll(files)
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { onConfirm(selectedFiles.toList()) },
                    enabled = selectedFiles.isNotEmpty()
                ) {
                    Text("添加")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        )
    }
}
