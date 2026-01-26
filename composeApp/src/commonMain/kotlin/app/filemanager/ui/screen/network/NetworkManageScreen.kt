package app.filemanager.ui.screen.network

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.data.main.Network
import app.filemanager.data.main.NetworkEntry
import app.filemanager.data.main.ShareNetwork
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.exception.EmptyDataException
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

        var pendingConnect by remember { mutableStateOf<NetworkEntry?>(null) }
        var pendingDelete by remember { mutableStateOf<NetworkEntry?>(null) }
        val entries = networkState.entries
        LaunchedEffect(Unit) {
            networkState.loadPersisted()
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("网络管理") },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    }
                )
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                exception = if (entries.isEmpty()) EmptyDataException() else null
            ) {
                items(entries) { entry ->
                    val network = entry.network
                    val protocolLabel = formatProtocolLabel(network)
                    val typeLabel = "网络设备"
                    val statusLabel = if (entry.isPersisted) "已保存" else "未保存"
                    ListItem(
                        headlineContent = { Text(network.name) },
                        supportingContent = {
                            Text(
                                "协议类型: $protocolLabel  类型: $typeLabel  " +
                                    "主机: ${network.host}  用户: ${network.username}  $statusLabel"
                            )
                        },
                        trailingContent = {
                            Row {
                                Switch(
                                    checked = entry.isPersisted,
                                    onCheckedChange = { checked ->
                                        scope.launch {
                                            networkState.updatePersisted(entry, checked)
                                        }
                                    }
                                )
                                IconButton(onClick = {
                                    navigator.push(NetworkEditScreen(entry))
                                }) {
                                    Icon(Icons.Default.Edit, contentDescription = "编辑")
                                }
                                IconButton(onClick = { pendingDelete = entry }) {
                                    Icon(Icons.Default.Delete, contentDescription = "删除")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable {
                                pendingConnect = entry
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
    }
}

private fun formatProtocolLabel(network: Network): String {
    return if (network is ShareNetwork) "链接分享" else network.protocol
}
