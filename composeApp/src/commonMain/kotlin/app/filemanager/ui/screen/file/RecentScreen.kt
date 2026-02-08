package app.filemanager.ui.screen.file

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.service.data.ConnectType
import app.filemanager.service.http.client.HttpShareRouteClientManager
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

class RecentScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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

        LaunchedEffect(Unit) {
            fileRecentState.loadAll()
        }

        LaunchedEffect(recents) {
            val availableIds = recents.map { item ->  item.id }.toSet()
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
                            TextButton(
                                onClick = { confirmDeleteSelected() },
                                enabled = selectedIds.isNotEmpty()
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("删除记录")
                            }
                        } else if (recents.isNotEmpty()) {
                            TextButton(onClick = { confirmClearAll() }) {
                                Icon(Icons.Default.Delete, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("清空记录")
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
                exception = if (recents.isEmpty()) EmptyDataException() else null
            ) {
                if (recents.isEmpty()) return@GridList
                items(recents, key = { item ->  item.id }) { recent ->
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
                            .combinedClickable(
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
