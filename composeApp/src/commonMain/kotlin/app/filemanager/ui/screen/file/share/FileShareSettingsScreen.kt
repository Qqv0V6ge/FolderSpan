package app.filemanager.ui.screen.file.share

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.main.DeviceConnectType
import app.filemanager.data.main.Local
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.deviceReceiveShare.SelectAll
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.DeviceIcon
import app.filemanager.ui.components.FileSelector
import app.filemanager.ui.components.GridList
import app.filemanager.ui.components.AppScaffold
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class FileShareSettingsScreen() : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val mainState = koinInject<MainState>()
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
            devices = database.deviceReceiveShareQueries.selectAll().executeAsListAwait()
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
                exception = if (devices.isEmpty()) EmptyDataException() else null
            ) {
                items(devices) { device ->
                    DeviceListItem(device, onDelete = {
                        scope.launch(Dispatchers.Default) {
                            when (snackbarHostState.showSnackbar(
                                "确认删除${device.name}吗？",
                                actionLabel = "删除",
                            )) {
                                SnackbarResult.Dismissed -> {}
                                SnackbarResult.ActionPerformed -> {
                                    database.deviceReceiveShareQueries.deleteById(device.id)
                                        .awaitDatabaseReady()
                                    devices = database.deviceReceiveShareQueries.selectAll().executeAsListAwait()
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
                            devices = database.deviceReceiveShareQueries.selectAll().executeAsListAwait()
                            showEditDialog = false
                        }
                    },
                    database = database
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
                    ) { Text("自动拒绝") }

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

    // 编辑设备信息的对话框
    @Composable
    fun EditDeviceDialog(
        device: SelectAll,
        onDismiss: () -> Unit,
        onConfirm: (SelectAll) -> Unit,
        database: FileManagerDatabase
    ) {
        // 记录编辑后的设备信息
        var editedDevice by remember { mutableStateOf(device) }
        val scope = rememberCoroutineScope()

        var fileSimpleInfo by remember { mutableStateOf(FileUtils.getFile(device.path).getOrNull()) }

        AlertDialog(
            onDismissRequest = onDismiss, // 对话框关闭事件
            title = { Text("编辑设备") },
            text = {
                Column {
                    Text("连接类型:", style = MaterialTheme.typography.labelLarge)
                    // 选择连接类型的按钮组
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = editedDevice.connectionType == DeviceConnectType.AUTO_CONNECT,
                            onClick = {
                                editedDevice = editedDevice.copy(connectionType = DeviceConnectType.AUTO_CONNECT)
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        ) { Text("自动同意") }

                        SegmentedButton(
                            selected = editedDevice.connectionType == DeviceConnectType.PERMANENTLY_BANNED,
                            onClick = {
                                editedDevice = editedDevice.copy(connectionType = DeviceConnectType.PERMANENTLY_BANNED)
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        ) { Text("自动拒绝") }
                    }

                    Spacer(Modifier.height(16.dp))

                    // 编辑路径的文本框
                    TextField(
                        value = editedDevice.path,
                        enabled = editedDevice.connectionType == DeviceConnectType.AUTO_CONNECT,
                        onValueChange = { editedDevice = editedDevice.copy(path = it) },
                        label = { Text("路径") },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (fileSimpleInfo != null && editedDevice.connectionType == DeviceConnectType.AUTO_CONNECT) {
                        FileSelector(
                            deskType = Local(),
                            editedDevice.path,
                            isSingleSelection = true,
                            defaultCheckedFiles = listOf(fileSimpleInfo!!),
                            fileFilterTypes = arrayOf(FileFilterType.Folder),
                            onFilesSelected = {
                                if (it.isNotEmpty()) {
                                    editedDevice = editedDevice.copy(path = it.last().path)
                                    fileSimpleInfo = it.last()
                                }
                            }
                        )
                    }
                }
            },
            confirmButton = {
                var isEnabled = false
                if (editedDevice.connectionType == DeviceConnectType.AUTO_CONNECT) {
                    isEnabled = editedDevice.path.isNotEmpty()
                }
                if (editedDevice.connectionType == DeviceConnectType.PERMANENTLY_BANNED) {
                    isEnabled = true
                }
                TextButton(
                    onClick = {
                        scope.launch {
                            // 更新设备的连接类型和路径信息
                            database.deviceReceiveShareQueries.updateConnectionTypeAndPathById(
                                connectionType = editedDevice.connectionType,
                                path = editedDevice.path,
                                id = editedDevice.id
                            ).awaitDatabaseReady()
                            onConfirm(editedDevice) // 确认操作
                        }
                    },
                    enabled = isEnabled
                ) {
                    Text("确认") // 确认按钮
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismiss // 取消操作
                ) {
                    Text("取消") // 取消按钮
                }
            }
        )
    }
}
