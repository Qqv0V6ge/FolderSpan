@file:OptIn(kotlin.time.ExperimentalTime::class)

package app.filemanager.ui.screen.device

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.device.DeviceJoinDeviceRole
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceConnectType.*
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.DeviceIcon
import app.filemanager.ui.components.dialog.EditDeviceDialog
import app.filemanager.ui.components.dialog.SearchDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceSettingsState
import app.filemanager.ui.state.main.MainState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.time.Instant

class DeviceSettingsScreen() : Screen {
    private val connectTypeNameMap = mapOf(
        AUTO_CONNECT to "自动同意",
        PERMANENTLY_BANNED to "始终拒绝",
        APPROVED to "等待授权",
    )

    private val connectTypeNameClientMap = mapOf(
        AUTO_CONNECT to "自动连接",
        APPROVED to "询问后连接",
    )

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val mainState = koinInject<MainState>()
        val deviceSettingsState = koinInject<DeviceSettingsState>()
        val deviceCertificateState = koinInject<DeviceCertificateState>()
        val scope = rememberCoroutineScope()

        var showSearchDialog by remember { mutableStateOf(false) }
        var searchDraft by remember { mutableStateOf("") }
        val category by deviceSettingsState.category.collectAsState()
        val deviceName by deviceSettingsState.deviceName.collectAsState()
        var updateDevice by remember { mutableStateOf<Pair<Int, DeviceJoinDeviceRole>?>(null) }

        LaunchedEffect(category, deviceName) {
            deviceSettingsState.refresh()
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("设备管理") },
                    navigationIcon = {
                        IconButton(
                            onClick = navigator::pop
                        ) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        IconButton({
                            searchDraft = deviceName
                            showSearchDialog = true
                        }) {
                            Icon(Icons.Default.Search, null)
                        }
                    }
                )
            },
            floatingActionButton = {
                if (category == DeviceCategory.SERVER) {
                    ExtendedFloatingActionButton(
                        onClick = { navigator.push(DeviceRoleScreen()) },
                        icon = { Icon(Icons.Filled.Person, contentDescription = null) },
                        text = { Text("角色") }
                    )
                }
            }
        ) { paddingValues ->
            Column(Modifier.fillMaxWidth().padding(paddingValues)) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                ) {
                    listOf(
                        DeviceCategory.SERVER to "被访问",
                        DeviceCategory.CLIENT to "访问其他设备"
                    ).forEachIndexed { index, (cat, label) ->
                        SegmentedButton(
                            selected = category == cat,
                            onClick = { deviceSettingsState.updateCategory(cat) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
                        ) { Text(label) }
                    }
                }

                GridList(
                    exception = if (deviceSettingsState.devices.isEmpty()) EmptyDataException() else null,
                    modifier = Modifier.fillMaxWidth(),
                    floatingActionButtonPadding = if (category == DeviceCategory.SERVER) GridListFabPadding else 0.dp
                ) {
                    itemsIndexed(deviceSettingsState.devices) { index, device ->
                        if (device.category == DeviceCategory.SERVER) {
                            DeviceListServerItem(
                                device = device,
                                updateConnectionType = { connectionType, deviceId ->
                                    scope.launch {
                                        deviceSettingsState.updateDeviceCategory(
                                            connectionType,
                                            deviceId,
                                            category
                                        )
                                    }
                                }
                            ) { updateDevice = Pair(index, device) }
                        } else {
                            DeviceListClientItem(
                                device = device,
                                updateConnectionType = { connectionType, deviceId ->
                                    scope.launch {
                                        deviceSettingsState.updateDeviceCategory(
                                            connectionType,
                                            deviceId,
                                            category
                                        )
                                    }
                                }
                            ) {
                                updateDevice = Pair(index, device)
                            }
                        }
                    }
                }
            }

            if (showSearchDialog) {
                SearchDialog(
                    title = "搜索设备",
                    query = searchDraft,
                    onQueryChange = { item -> searchDraft = item },
                    onConfirm = {
                        deviceSettingsState.updateDeviceName(searchDraft.trim())
                        showSearchDialog = false
                    },
                    onDismissRequest = { showSearchDialog = false },
                    confirmText = "搜索",
                    dismissText = "重置",
                    onDismissButtonClick = {
                        deviceSettingsState.updateDeviceName("")
                        searchDraft = ""
                        showSearchDialog = false
                    },
                    label = "设备名",
                    onClear = { searchDraft = "" }
                )
            }

            if (updateDevice != null) {
                val connectionMap = if (updateDevice!!.second.category == DeviceCategory.SERVER) {
                    connectTypeNameMap
                } else {
                    connectTypeNameClientMap
                }
                EditDeviceDialog(
                    device = updateDevice!!.second,
                    connectionMap = connectionMap,
                    onDismissRequest = { updateDevice = null },
                    onSaveChange = { item ->
                        // 获取原来的roleId用于比较
                        val oldRoleId = deviceSettingsState.devices[updateDevice!!.first].roleId
                        val roleIdChanged = oldRoleId != item.roleId
                        scope.launch {
                            deviceSettingsState.updateDevice(updateDevice!!.first, item)
                        }
                        if (roleIdChanged) {
                            deviceCertificateState.setDevicePermission(item.id, item.roleId)
                        }
                        updateDevice = null
                    }
                )
            }
        }
    }

    @Composable
    fun DeviceListServerItem(
        device: DeviceJoinDeviceRole,
        updateConnectionType: (DeviceConnectType, String) -> Unit,
        onClick: () -> Unit = {}
    ) {
        var expanded by remember { mutableStateOf(false) }

        ListItem(
            headlineContent = {
                Text(
                    text = device.name,
                    style = typography.bodyLarge
                )
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // 连接状态
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        when (device.connectionType) {
                            AUTO_CONNECT -> {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = colorScheme.primary
                                )
                                Text(
                                    text = "自动同意",
                                    style = typography.bodySmall,
                                    color = colorScheme.primary
                                )
                            }
                            PERMANENTLY_BANNED -> {
                                Icon(
                                    Icons.Default.Cancel,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = colorScheme.error
                                )
                                Text(
                                    text = "始终拒绝",
                                    style = typography.bodySmall,
                                    color = colorScheme.error
                                )
                            }
                            else -> {
                                Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = colorScheme.tertiary
                                )
                                Text(
                                    text = "等待授权",
                                    style = typography.bodySmall,
                                    color = colorScheme.tertiary
                                )
                            }
                        }
                    }

                    // 角色信息
                    Text(
                        text = "角色: ${device.roleName}",
                        style = typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )

                    // 上次连接时间
                    Text(
                        text = "上次连接: ${
                            Instant.fromEpochSeconds(device.lastConnection)
                                .toLocalDateTime(TimeZone.currentSystemDefault())
                                .run { "$date $time" }
                        }",
                        style = typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            },
            leadingContent = {
                device.type.DeviceIcon(modifier = Modifier.size(40.dp))
            },
            trailingContent = {
                IconButton(onClick = { expanded = true }) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "更多选项"
                    )
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        connectTypeNameMap.filter { item ->  item.key != device.connectionType }.forEach { (type, label) ->
                            DropdownMenuItem(
                                onClick = {
                                    updateConnectionType(type, device.id)
                                    expanded = false
                                },
                                text = { Text(label) }
                            )
                        }
                    }
                }
            },
            modifier = Modifier.clickable(onClick = onClick)
        )
    }

    @Composable
    fun DeviceListClientItem(
        device: DeviceJoinDeviceRole,
        updateConnectionType: (DeviceConnectType, String) -> Unit,
        onClick: () -> Unit = {}
    ) {
        var expanded by remember { mutableStateOf(false) }

        ListItem(
            headlineContent = {
                Text(
                    text = device.name,
                    style = typography.bodyLarge
                )
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // 连接状态
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        when (device.connectionType) {
                            AUTO_CONNECT -> {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = colorScheme.primary
                                )
                                Text(
                                    text = "自动连接",
                                    style = typography.bodySmall,
                                    color = colorScheme.primary
                                )
                            }
                            else -> {
                                Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = colorScheme.tertiary
                                )
                                Text(
                                    text = "询问后连接",
                                    style = typography.bodySmall,
                                    color = colorScheme.tertiary
                                )
                            }
                        }
                    }

                    // 上次连接时间
                    Text(
                        text = "上次连接: ${
                            Instant.fromEpochSeconds(device.lastConnection)
                                .toLocalDateTime(TimeZone.currentSystemDefault())
                                .run { "$date $time" }
                        }",
                        style = typography.bodySmall,
                        color = colorScheme.onSurfaceVariant
                    )
                }
            },
            leadingContent = {
                device.type.DeviceIcon(modifier = Modifier.size(40.dp))
            },
            trailingContent = {
                IconButton(onClick = { expanded = true }) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "更多选项"
                    )
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        val connectionMap =
                            if (device.category == DeviceCategory.SERVER) connectTypeNameMap else connectTypeNameClientMap
                        connectionMap.filter { item ->  item.key != device.connectionType }.forEach { (type, label) ->
                            DropdownMenuItem(
                                onClick = {
                                    updateConnectionType(type, device.id)
                                    expanded = false
                                },
                                text = { Text(label) }
                            )
                        }
                    }
                }
            },
            modifier = Modifier.clickable(onClick = onClick)
        )
    }

}
