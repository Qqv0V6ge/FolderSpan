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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.device.DeviceJoinDeviceRole
import app.filemanager.data.main.DeviceCategory
import app.filemanager.data.main.DeviceConnectType
import app.filemanager.data.main.DeviceConnectType.*
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.DeviceIcon
import app.filemanager.ui.components.SearchDialog
import app.filemanager.ui.components.EditableExposedDropdownMenu
import app.filemanager.ui.components.GridList
import app.filemanager.ui.components.GridListFabPadding
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceRoleState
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
        PERMANENTLY_BANNED to "自动拒绝",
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
        val category by deviceSettingsState.category.collectAsState()
        val deviceName by deviceSettingsState.deviceName.collectAsState()
        var updateDevice by remember { mutableStateOf<Pair<Int, DeviceJoinDeviceRole>?>(null) }
        val isRefreshing = remember { mutableStateOf(false) }
        val state = rememberPullToRefreshState()

        LaunchedEffect(category, deviceName) {
            deviceSettingsState.refresh()
        }

        Scaffold(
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

                PullToRefreshBox(
                    state = state,
                    isRefreshing = isRefreshing.value,
                    onRefresh = {
                        scope.launch {
                            deviceSettingsState.refresh()
                        }
                    }
                ) {
                    GridList(
                        exception = if (deviceSettingsState.devices.isEmpty()) EmptyDataException() else null,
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
            }

            if (showSearchDialog) {
                SearchDialog(
                    title = "搜索设备",
                    query = deviceName,
                    onQueryChange = deviceSettingsState::updateDeviceName,
                    onConfirm = { showSearchDialog = false },
                    onDismissRequest = { showSearchDialog = false },
                    confirmText = "完成",
                    dismissText = "重置",
                    onDismissButtonClick = {
                        deviceSettingsState.updateDeviceName("")
                        showSearchDialog = false
                    },
                    label = "设备名",
                    onClear = { deviceSettingsState.updateDeviceName("") }
                )
            }

            if (updateDevice != null) {
                EditDeviceDialog(
                    device = updateDevice!!.second,
                    onDismissRequest = { updateDevice = null },
                    onSaveChange = {
                        // 获取原来的roleId用于比较
                        val oldRoleId = deviceSettingsState.devices[updateDevice!!.first].roleId
                        val roleIdChanged = oldRoleId != it.roleId
                        scope.launch {
                            deviceSettingsState.updateDevice(updateDevice!!.first, it)
                        }
                        if (roleIdChanged) {
                            deviceCertificateState.setDevicePermission(it.id, it.roleId)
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
                                    text = "自动拒绝",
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
                        connectTypeNameMap.filter { it.key != device.connectionType }.forEach { (type, label) ->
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
                        connectionMap.filter { it.key != device.connectionType }.forEach { (type, label) ->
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
    fun EditDeviceDialog(
        device: DeviceJoinDeviceRole,
        onDismissRequest: () -> Unit,
        onSaveChange: (updatedDevice: DeviceJoinDeviceRole) -> Unit
    ) {
        val connectionMap =
            if (device.category == DeviceCategory.SERVER) connectTypeNameMap else connectTypeNameClientMap

        val roleState = koinInject<DeviceRoleState>()

        // 维护当前可编辑的状态
        var deviceName by remember { mutableStateOf(device.name) }
        var deviceConnectType by remember {
            mutableStateOf(
                connectionMap[device.connectionType] ?: connectionMap.values.last()
            )
        }
        var deviceRole by remember { mutableStateOf(device.roleName) }

        AlertDialog(
            onDismissRequest = onDismissRequest,
            confirmButton = {
                TextButton(
                    enabled = deviceName.isNotEmpty() && deviceConnectType.isNotEmpty(),
                    onClick = {
                        val correspondingKey =
                            connectionMap.entries.find { entry -> entry.value == deviceConnectType }?.key

                        onSaveChange(
                            device.copy(
                                name = deviceName,
                                connectionType = correspondingKey!!,
                                roleId = if (device.category == DeviceCategory.SERVER)
                                    roleState.roles.firstOrNull { it.name == deviceRole }?.id ?: -1L
                                else
                                    -1L,
                            )
                        )
                        onDismissRequest()
                    }
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissRequest) {
                    Text("取消")
                }
            },
            title = { Text(text = "编辑设备") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // 1. 编辑设备名称
                    TextField(
                        value = deviceName,
                        onValueChange = { deviceName = it },
                        label = { Text("设备名称") },
                        isError = deviceName.isEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    // 2. 选择连接状态
                    EditableExposedDropdownMenu(
                        options = connectionMap.values.toList(),
                        value = deviceConnectType,
                        isError = deviceConnectType.isEmpty(),
                        label = { Text("设备连接") },
                        readOnly = true,
                        leadingIcon = {
                            val currentType = connectionMap.entries.find { it.value == deviceConnectType }?.key
                            when (currentType) {
                                AUTO_CONNECT -> Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = colorScheme.primary
                                )
                                PERMANENTLY_BANNED -> Icon(
                                    Icons.Default.Cancel,
                                    contentDescription = null,
                                    tint = colorScheme.error
                                )
                                APPROVED -> Icon(
                                    Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = colorScheme.tertiary
                                )
                                else -> null
                            }
                        },
                        onValueChange = { deviceConnectType = it }
                    )

                    // 3. 选择设备角色
                    if (device.category == DeviceCategory.SERVER) {
                        EditableExposedDropdownMenu(
                            options = roleState.roles.map { it.name },
                            value = deviceRole,
                            label = { Text("设备角色") },
                            readOnly = true,
                            onValueChange = { deviceRole = it }
                        )
                    }
                }
            }
        )
    }
}
