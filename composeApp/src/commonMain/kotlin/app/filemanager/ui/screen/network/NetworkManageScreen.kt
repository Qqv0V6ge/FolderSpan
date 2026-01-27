package app.filemanager.ui.screen.network

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.data.main.Network
import app.filemanager.data.main.NetworkEntry
import app.filemanager.data.main.ShareNetwork
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.exception.EmptyDataException
import app.filemanager.ui.screen.network.NetworkAddEntryScreen
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import androidx.compose.runtime.rememberCoroutineScope

class NetworkManageScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val networkState = koinInject<NetworkState>()
        val fileState = koinInject<FileState>()
        val scope = rememberCoroutineScope()
        val colorScheme = MaterialTheme.colorScheme
        val snackbarHostState = remember { SnackbarHostState() }

        var selectionMode by remember { mutableStateOf(false) }
        var selectedEntryIds by remember { mutableStateOf(setOf<Long>()) }
        var pendingConnect by remember { mutableStateOf<NetworkEntry?>(null) }
        var pendingDelete by remember { mutableStateOf<NetworkEntry?>(null) }
        var pendingBatchConnect by remember { mutableStateOf(false) }
        var pendingBatchDelete by remember { mutableStateOf(false) }
        val entries = networkState.entries
        LaunchedEffect(Unit) {
            networkState.loadPersisted()
        }
        LaunchedEffect(entries.size, selectionMode) {
            if (selectionMode && entries.isEmpty()) {
                selectionMode = false
                selectedEntryIds = emptySet()
            }
        }
        val showBatchActions = selectionMode && selectedEntryIds.isNotEmpty()
        val showAddAction = !selectionMode

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        if (selectionMode) {
                            Text("已选 ${selectedEntryIds.size} 项")
                        } else {
                            Text("网络管理")
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (selectionMode) {
                                selectionMode = false
                                selectedEntryIds = emptySet()
                            } else {
                                navigator.pop()
                            }
                        }) {
                            Icon(
                                if (selectionMode) Icons.Default.Close else Icons.AutoMirrored.Default.ArrowBack,
                                contentDescription = null
                            )
                        }
                    },
                    actions = {
                        if (!selectionMode && entries.isNotEmpty()) {
                            IconButton(onClick = { selectionMode = true }) {
                                Icon(Icons.Default.Checklist, contentDescription = "批量操作")
                            }
                        }
                        if (selectionMode && entries.isNotEmpty()) {
                            TextButton(onClick = {
                                selectedEntryIds = if (selectedEntryIds.size == entries.size) {
                                    emptySet()
                                } else {
                                    entries.map { item ->  item.id }.toSet()
                                }
                            }) {
                                Text(if (selectedEntryIds.size == entries.size) "取消全选" else "全选")
                            }
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = when {
                showBatchActions -> {
                    {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(8.dp)
                        ) {
                            FloatingActionButton(
                                onClick = { pendingBatchConnect = true },
                                containerColor = colorScheme.primary
                            ) {
                                Icon(Icons.Default.Link, "批量连接")
                            }
                            FloatingActionButton(
                                onClick = { pendingBatchDelete = true },
                                containerColor = colorScheme.error
                            ) {
                                Icon(Icons.Default.Delete, "批量删除")
                            }
                        }
                    }
                }

                showAddAction -> {
                    {
                        ExtendedFloatingActionButton(
                            onClick = { navigator.push(NetworkAddEntryScreen()) },
                            icon = { Icon(Icons.Default.Add, contentDescription = null) },
                            text = { Text("新增") }
                        )
                    }
                }

                else -> null
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                exception = if (entries.isEmpty()) EmptyDataException() else null,
                floatingActionButtonPadding = if (showBatchActions || showAddAction) GridListFabPadding else 0.dp
            ) {
                items(entries) { entry ->
                    val network = entry.network
                    val protocolLabel = formatProtocolLabel(network)
                    val statusLabel = if (entry.isPersisted) "已保存" else "未保存"
                    val metaLine = "$protocolLabel · $statusLabel"
                    val hostLine = if (network.username.isBlank()) {
                        network.host
                    } else {
                        "${network.username}@${network.host}"
                    }
                    val isSelected = entry.id in selectedEntryIds
                    ListItem(
                        colors = ListItemDefaults.colors(
                            containerColor = if (isSelected) {
                                colorScheme.secondaryContainer
                            } else {
                                colorScheme.surface
                            },
                            headlineColor = if (isSelected) {
                                colorScheme.onSecondaryContainer
                            } else {
                                colorScheme.onSurface
                            },
                            supportingColor = if (isSelected) {
                                colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                            } else {
                                colorScheme.outline
                            }
                        ),
                        leadingContent = if (selectionMode) {
                            {
                                IconButton(onClick = {
                                    selectedEntryIds = if (isSelected) {
                                        selectedEntryIds - entry.id
                                    } else {
                                        selectedEntryIds + entry.id
                                    }
                                }) {
                                    Icon(
                                        imageVector = if (isSelected) {
                                            Icons.Default.CheckCircle
                                        } else {
                                            Icons.Default.RadioButtonUnchecked
                                        },
                                        contentDescription = if (isSelected) "取消选择" else "选择网络设备"
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        overlineContent = {
                            Text(
                                text = metaLine,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        headlineContent = { Text(network.name) },
                        supportingContent = {
                            Text(
                                text = hostLine,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        trailingContent = if (!selectionMode) {
                            {
                                var menuExpanded by remember(entry.id) { mutableStateOf(false) }
                                Row {
                                    IconButton(onClick = {
                                        navigator.push(NetworkEditScreen(entry))
                                    }) {
                                        Icon(Icons.Default.Edit, contentDescription = "编辑")
                                    }
                                    Box {
                                        IconButton(onClick = { menuExpanded = true }) {
                                            Icon(Icons.Default.MoreVert, contentDescription = "更多")
                                        }
                                        DropdownMenu(
                                            expanded = menuExpanded,
                                            onDismissRequest = { menuExpanded = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("复制") },
                                                onClick = {
                                                    menuExpanded = false
                                                    scope.launch {
                                                        val copied = duplicateNetwork(entry.network)
                                                        networkState.addNetwork(copied, entry.isPersisted)
                                                        snackbarHostState.showSnackbar("已复制 \"${copied.name}\"")
                                                    }
                                                },
                                                leadingIcon = {
                                                    Icon(Icons.Outlined.FileCopy, contentDescription = null)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("删除") },
                                                onClick = {
                                                    menuExpanded = false
                                                    pendingDelete = entry
                                                },
                                                leadingIcon = {
                                                    Icon(Icons.Outlined.Delete, contentDescription = null)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (selectionMode) {
                                    selectedEntryIds = if (isSelected) {
                                        selectedEntryIds - entry.id
                                    } else {
                                        selectedEntryIds + entry.id
                                    }
                                } else {
                                    pendingConnect = entry
                                }
                            }
                    )
                }
            }
        }

        if (pendingConnect != null) {
            val entry = pendingConnect!!
            AlertDialog(
                onDismissRequest = { pendingConnect = null },
                title = { Text("连接网络设备") },
                text = { Text("是否连接 \"${entry.network.name}\"？") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingConnect = null
                        networkState.connectEntry(entry)
                        navigator.pop()
                    }) {
                        Text("连接")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingConnect = null }) {
                        Text("取消")
                    }
                }
            )
        }

        if (pendingDelete != null) {
            val entry = pendingDelete!!
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text("确认删除") },
                text = { Text("确定要删除 \"${entry.network.name}\" 吗？") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingDelete = null
                        scope.launch {
                            networkState.removeEntry(entry)
                            val currentDesk = fileState.deskType.value
                            if (currentDesk is Network && currentDesk == entry.network) {
                                fileState.updateDesk(FileProtocol.Local, Local())
                            }
                            snackbarHostState.showSnackbar("已删除 \"${entry.network.name}\"")
                        }
                    }) {
                        Text("删除")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDelete = null }) {
                        Text("取消")
                    }
                }
            )
        }

        if (pendingBatchConnect) {
            val selectedEntries = entries.filter { item ->  item.id in selectedEntryIds }
            AlertDialog(
                onDismissRequest = { pendingBatchConnect = false },
                title = { Text("批量连接") },
                text = { Text("是否连接已选 ${selectedEntries.size} 项网络设备？") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingBatchConnect = false
                        selectedEntries.forEach { entry ->
                            networkState.connectEntry(entry)
                        }
                        selectedEntryIds = emptySet()
                        selectionMode = false
                        navigator.pop()
                    }) {
                        Text("连接")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingBatchConnect = false }) {
                        Text("取消")
                    }
                }
            )
        }

        if (pendingBatchDelete) {
            val selectedEntries = entries.filter { item ->  item.id in selectedEntryIds }
            AlertDialog(
                onDismissRequest = { pendingBatchDelete = false },
                title = { Text("批量删除") },
                text = { Text("确定要删除已选 ${selectedEntries.size} 项网络设备吗？") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingBatchDelete = false
                        scope.launch {
                            selectedEntries.forEach { entry ->
                                networkState.removeEntry(entry)
                            }
                            val currentDesk = fileState.deskType.value
                            if (currentDesk is Network) {
                                val isCurrentRemoved = selectedEntries.any { entry ->  entry.network == currentDesk }
                                if (isCurrentRemoved) {
                                    fileState.updateDesk(FileProtocol.Local, Local())
                                }
                            }
                            selectedEntryIds = emptySet()
                            selectionMode = false
                            snackbarHostState.showSnackbar("已删除 ${selectedEntries.size} 项")
                        }
                    }) {
                        Text("删除")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingBatchDelete = false }) {
                        Text("取消")
                    }
                }
            )
        }
    }
}

private fun formatProtocolLabel(network: Network): String {
    return if (network is ShareNetwork) "链接分享" else network.protocol
}

private fun duplicateNetwork(network: Network): Network {
    val newName = "${network.name} - 复制"
    return if (network is ShareNetwork) {
        ShareNetwork(
            name = newName,
            baseUrl = network.host,
            password = network.password,
            pathSeparator = network.pathSeparator.ifBlank { "/" },
            username = network.username
        )
    } else {
        Network(
            name = newName,
            pathSeparator = network.pathSeparator.ifBlank { "/" },
            protocol = network.protocol,
            host = network.host,
            username = network.username,
            password = network.password
        )
    }
}
