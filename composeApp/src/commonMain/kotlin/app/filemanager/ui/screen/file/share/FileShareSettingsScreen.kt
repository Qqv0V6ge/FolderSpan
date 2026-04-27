package app.filemanager.ui.screen.file.share

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.deviceReceiveShare.SelectAll
import app.filemanager.extensions.DeviceIcon
import app.filemanager.ui.components.dialog.EditDeviceDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

class FileShareSettingsScreen() : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        // 获取导航器实例
        val navigator = LocalNavigator.currentOrThrow

        // 注入数据库实例
        val database = koinInject<FileManagerDatabase>()

        // 设备列表状态
        var devices by remember { mutableStateOf(emptyList<SelectAll>()) }
        // 是否显示编辑对话框
        var showEditDialog by remember { mutableStateOf(false) }
        // 当前选择编辑的设备
        var selectedDevice by remember { mutableStateOf<SelectAll?>(null) }

        val snackbarHostState = remember { SnackbarHostState() }

        val scope = rememberCoroutineScope()

        // 加载所有设备数据
        LaunchedEffect(Unit) {
            devices = withContext(Dispatchers.Default) {
                database.deviceReceiveShareQueries.selectAll().executeAsListAwait()
            }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("分享管理") },
                    navigationIcon = {
                        IconButton({
                            navigator.pop()
                        }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { padding ->
            // 列表展示所有设备
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                errorState = if (devices.isEmpty()) {
                    GridListErrorState.EmptyData()
                } else {
                    null
                }
            ) {
                items(
                    items = devices,
                    key = { device -> device.id }
                ) { device ->
                    DeviceListItem(device, onDelete = {
                        scope.launch {
                            when (snackbarHostState.showSnackbar(
                                "确认删除${device.name}吗？",
                                actionLabel = "删除",
                            )) {
                                SnackbarResult.Dismissed -> {}
                                SnackbarResult.ActionPerformed -> {
                                    devices = withContext(Dispatchers.Default) {
                                        database.deviceReceiveShareQueries.deleteById(device.id)
                                            .awaitDatabaseReady()
                                        database.deviceReceiveShareQueries.selectAll().executeAsListAwait()
                                    }
                                }
                            }
                        }
                    }) { // 点击某个设备，显示编辑对话框
                        selectedDevice = device
                        showEditDialog = true
                    }
                }
            }

            // 显示编辑对话框
            if (showEditDialog && selectedDevice != null) {
                EditDeviceDialog(
                    device = selectedDevice!!,
                    onDismiss = { showEditDialog = false }, // 关闭对话框
                    onConfirm = { updatedDevice ->
                        scope.launch {
                            devices = withContext(Dispatchers.Default) {
                                database.deviceReceiveShareQueries.updateConnectionTypeAndPathById(
                                    connectionType = updatedDevice.connectionType,
                                    path = updatedDevice.path,
                                    id = updatedDevice.id
                                ).awaitDatabaseReady()
                                database.deviceReceiveShareQueries.selectAll().executeAsListAwait()
                            }
                            showEditDialog = false
                        }
                    }
                )
            }
        }
    }

    // 设备列表中的单条设备项
    @Composable
    private fun DeviceListItem(
        device: SelectAll,
        onDelete: () -> Unit,
        onClick: () -> Unit = {}
    ) {
        ListItem(
            modifier = Modifier.clickable(onClick = onClick),
            overlineContent = {
                when (device.connectionType) {
                    DeviceConnectType.AUTO_CONNECT -> Badge(
                        containerColor = MaterialTheme.colorScheme.secondary
                    ) { Text("自动连接") }

                    DeviceConnectType.PERMANENTLY_BANNED -> Badge(
                        containerColor = MaterialTheme.colorScheme.error
                    ) { Text("始终拒绝") }

                    else -> {}
                }
            },
            headlineContent = { Text(device.name) },
            supportingContent = {
                if (device.path.isNotEmpty()) {
                    Text(device.path)
                }
            },
            leadingContent = {
                device.type.DeviceIcon()
            },
            trailingContent = {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.padding(start = 8.dp)
                ) {
                    Icon(Icons.Default.Delete, "删除设备")
                }
            }
        )
    }

}
