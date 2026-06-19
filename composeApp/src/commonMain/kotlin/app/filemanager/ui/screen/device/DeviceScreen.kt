package app.filemanager.ui.screen.device

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.device.DeviceJoinDeviceRole
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceConnectType.*
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.share.Share
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.DeviceIcon
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.ConnectType.*
import app.filemanager.service.data.SocketDevice
import app.filemanager.ui.components.dialog.*
import app.filemanager.ui.components.drawer.DeviceConnectNewDialog
import app.filemanager.ui.components.drawer.appDrawerSocketDevicesInDisplayOrder
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.model.buildDeviceConnectOptionsUiState
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceSettingsState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import app.filemanager.utils.executeAsOneOrNullAwait
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.compose.koinInject
import kotlin.time.Instant
import app.filemanager.db.Device as DbDevice

private data class AccessStatusUi(
    val icon: ImageVector,
    val label: String,
    val tint: Color,
)

@Immutable
private data class DeviceDisplayItem(
    val id: String,
    val name: String,
    val type: DeviceType,
    val device: DbDevice?,
    val serverAccess: DeviceJoinDeviceRole?,
    val clientAccess: DeviceJoinDeviceRole?,
    val outgoingConnections: List<SocketDevice>,
    val hasIncomingConnection: Boolean,
    val drawerDeviceSortOrder: Int?,
) {
    val isManageable: Boolean
        get() = device != null || serverAccess != null || clientAccess != null
    val hasActiveOutgoingConnection: Boolean
        get() = outgoingConnections.any { connection -> connection.hasActiveConnection() }
    val isConnected: Boolean
        get() = hasIncomingConnection || hasActiveOutgoingConnection
    val appearsInDrawer: Boolean
        get() = drawerDeviceSortOrder != null
}

class DeviceScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val deviceState = koinInject<DeviceState>()
        val fileState = koinInject<FileState>()
        val database = koinInject<FileManagerDatabase>()
        val deviceCertificateState = koinInject<DeviceCertificateState>()
        val deviceSettingsState = koinInject<DeviceSettingsState>()
        val pendingNewDevice by deviceState.pendingConnectNewDevice.collectAsState()

        val deskType by fileState.deskType.collectAsState()

        var showSearchDialog by remember { mutableStateOf(false) }
        var searchQuery by remember { mutableStateOf("") }
        var searchDraft by remember { mutableStateOf("") }

        var devices by remember { mutableStateOf(emptyList<DbDevice>()) }
        var clientAccessDevices by remember { mutableStateOf(emptyList<DeviceJoinDeviceRole>()) }
        var showEditDialog by remember { mutableStateOf(false) }
        var showDeleteDialog by remember { mutableStateOf(false) }
        var selectedDevice by remember { mutableStateOf<DbDevice?>(null) }
        var selectedDeleteItem by remember { mutableStateOf<DeviceDisplayItem?>(null) }
        var selectedManagedItem by remember { mutableStateOf<DeviceDisplayItem?>(null) }
        var editedName by remember { mutableStateOf("") }
        var deviceType by remember { mutableStateOf<DeviceType?>(null) }
        var selectionMode by remember { mutableStateOf(false) }
        var selectedDeviceIds by remember { mutableStateOf<Set<String>>(emptySet()) }
        var showBatchServerAccessDialog by remember { mutableStateOf(false) }
        var showBatchClientAccessDialog by remember { mutableStateOf(false) }
        var showBatchDeleteDialog by remember { mutableStateOf(false) }
        var incomingConnectedDevices by remember { mutableStateOf(emptyList<DbDevice>()) }

        val scope = rememberCoroutineScope()
        val accessDevicesById = deviceSettingsState.devices.associateBy { item -> item.id }
        val displayItems = buildDeviceDisplayItems(
            devices = devices,
            serverAccessById = accessDevicesById,
            clientAccessDevices = clientAccessDevices,
            socketDevices = deviceState.socketDevices,
            incomingConnectedDevices = incomingConnectedDevices,
            searchQuery = searchQuery,
            deviceType = deviceType
        )
        val selectableDeviceIds = displayItems
            .filter { item -> item.isManageable }
            .map { item -> item.id }
            .toSet()
        val selectedDisplayItems = displayItems.filter { item ->
            item.isManageable && item.id in selectedDeviceIds
        }
        val selectedConnectionTargetItems = selectedDisplayItems
        val hasAllVisibleSelected = hasAllVisibleDevicesSelected(selectableDeviceIds, selectedDeviceIds)
        val showBatchActions = selectionMode && selectedDeviceIds.isNotEmpty()

        fun updateSocketDevice(device: SocketDevice, connectType: ConnectType) {
            deviceState.updateSocketDeviceConnectType(device, connectType)
        }

        fun connectDevice(device: SocketDevice) {
            updateSocketDevice(device, Loading)
            scope.launch {
                try {
                    deviceState.connect(device)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    updateSocketDevice(device, Fail)
                    fileState.updateDesk(FileProtocol.Local, Local())
                }
            }
        }

        fun disconnectDiscoveredDevice(device: SocketDevice) {
            if (deviceState.disconnectSocketDevice(device)) {
                updateSocketDevice(device, UnConnect)
                deviceState.devices.remove(
                    deviceState.devices.firstOrNull { item -> item.id == device.id }
                )
            }
        }

        fun openConnectedDevice(device: SocketDevice) {
            deviceState.devices.firstOrNull { item -> item.id == device.id }?.let { item ->
                fileState.updateDesk(FileProtocol.Device, item)
            }
        }

        fun disconnectIncomingDevice(deviceId: String) {
            scope.launch {
                deviceCertificateState.removeDeviceToken(deviceId)
                deviceState.remoteDeviceConnections.remove(deviceId)
                incomingConnectedDevices = incomingConnectedDevices.filterNot { item -> item.id == deviceId }
            }
        }

        suspend fun syncEditedDeviceName(deviceId: String, updatedName: String) {
            val indexSocket = deviceState.socketDevices.indexOfFirst { item -> item.id == deviceId }
            if (indexSocket != -1) {
                deviceState.socketDevices[indexSocket] =
                    deviceState.socketDevices[indexSocket].copy(name = updatedName)
            }

            val indexDevice = deviceState.devices.indexOfFirst { item -> item.id == deviceId }
            if (indexDevice != -1) {
                deviceState.devices[indexDevice] = deviceState.devices[indexDevice].copy(name = updatedName)
            }

            val indexShare = deviceState.shares.indexOfFirst { item -> item.id == deviceId }
            if (indexShare != -1) {
                deviceState.shares[indexShare] = deviceState.shares[indexShare].copy(name = updatedName)
            }

            if (deskType is Device) {
                val currentDevice = deskType as Device
                if (currentDevice.id == deviceId) {
                    fileState.updateDesk(
                        FileProtocol.Device,
                        currentDevice.copy(name = updatedName)
                    )
                }
            }

            if (deskType is Share) {
                val currentShare = deskType as Share
                if (currentShare.id == deviceId) {
                    fileState.updateDesk(
                        FileProtocol.Share,
                        currentShare.copy(name = updatedName)
                    )
                }
            }
        }

        suspend fun refreshDevices() {
            val typesToQuery = if (deviceType == null) {
                listOf(DeviceType.JVM, DeviceType.IOS, DeviceType.Android, DeviceType.JS)
            } else {
                listOf(deviceType!!)
            }

            devices = database.deviceQueries.queryByNameAndDeviceTypePaginated(
                searchQuery,
                typesToQuery,
                100L,
                0L
            ).executeAsListAwait()
        }

        suspend fun refreshClientAccessDevices() {
            clientAccessDevices = queryAccessDevices(
                database = database,
                searchQuery = searchQuery,
                category = DeviceCategory.CLIENT
            )
        }

        fun clearSelection(exitSelectionMode: Boolean = false) {
            selectedDeviceIds = emptySet()
            if (exitSelectionMode) {
                selectionMode = false
            }
        }

        fun removeDeviceFromCaches(deviceId: String) {
            deviceState.socketDevices.removeAll { item -> item.id == deviceId }
            deviceState.remoteDeviceConnections.remove(deviceId)
            deviceState.devices.removeAll { item -> item.id == deviceId }
            deviceState.shares.removeAll { item -> item.id == deviceId }
            deviceCertificateState.removeDeviceToken(deviceId)

            val currentDevice = deskType as? Device
            if (currentDevice?.id == deviceId) {
                fileState.updateDesk(FileProtocol.Local, Local())
            }

            val currentShare = deskType as? Share
            if (currentShare?.id == deviceId) {
                fileState.updateDesk(FileProtocol.Local, Local())
            }
        }

        suspend fun deleteDevices(deviceIds: Collection<String>) {
            deviceIds.distinct().forEach { deviceId ->
                database.deviceQueries.deleteById(deviceId).awaitDatabaseReady()
                database.deviceConnectQueries.deleteById(deviceId).awaitDatabaseReady()
                removeDeviceFromCaches(deviceId)
            }

            refreshDevices()
            refreshClientAccessDevices()
            deviceSettingsState.refresh()
        }

        suspend fun deleteSelectedDevice() {
            selectedDeleteItem?.let { item ->
                deleteDevices(listOf(item.id))
                showDeleteDialog = false
                selectedDeleteItem = null
            }
        }

        LaunchedEffect(Unit) {
            refreshDevices()
        }

        LaunchedEffect(searchQuery) {
            deviceSettingsState.updateCategory(DeviceCategory.SERVER)
            deviceSettingsState.updateDeviceName(searchQuery)
            deviceSettingsState.refresh()
            refreshClientAccessDevices()
        }

        LaunchedEffect(deviceState.remoteDeviceConnections.keys.toList()) {
            incomingConnectedDevices = withContext(Dispatchers.Default) {
                val deviceIds = deviceState.remoteDeviceConnections.keys.toList()
                deviceIds.mapNotNull { deviceId ->
                    database.deviceQueries.queryById(deviceId).executeAsOneOrNullAwait()
                }
            }
        }

        LaunchedEffect(selectableDeviceIds, selectionMode) {
            val retained = retainVisibleDeviceSelection(selectedDeviceIds, selectableDeviceIds)
            if (retained != selectedDeviceIds) {
                selectedDeviceIds = retained
            }
            if (selectionMode && selectableDeviceIds.isEmpty()) {
                clearSelection(exitSelectionMode = true)
            }
        }

        if (showDeleteDialog && selectedDeleteItem != null) {
            DeleteDeviceDialog(
                deviceName = selectedDeleteItem!!.name,
                onConfirm = { scope.launch { deleteSelectedDevice() } },
                onDismiss = {
                    showDeleteDialog = false
                    selectedDeleteItem = null
                }
            )
        }

        if (showEditDialog && selectedDevice != null) {
            DeviceEditDialog(
                selectedDevice = selectedDevice!!,
                editedName = editedName,
                onEditedNameChange = { value -> editedName = value },
                onDismiss = { showEditDialog = false },
                onConfirm = { device ->
                    scope.launch {
                        database.deviceQueries.updateNameAndEnableRemarksById(
                            name = editedName,
                            id = device.id
                        ).awaitDatabaseReady()
                        syncEditedDeviceName(device.id, editedName)
                        refreshDevices()
                        deviceSettingsState.refresh()
                        showEditDialog = false
                    }
                }
            )
        }

        if (showSearchDialog) {
            SearchDialog(
                title = "搜索设备",
                query = searchDraft,
                onQueryChange = { value -> searchDraft = value },
                onConfirm = {
                    clearSelection()
                    searchQuery = searchDraft.trim()
                    scope.launch { refreshDevices() }
                    showSearchDialog = false
                },
                onDismissRequest = { showSearchDialog = false },
                confirmText = "搜索",
                dismissText = "重置",
                onDismissButtonClick = {
                    clearSelection()
                    searchQuery = ""
                    searchDraft = ""
                    scope.launch { refreshDevices() }
                    showSearchDialog = false
                },
                label = "设备名",
                onClear = { searchDraft = "" }
            )
        }

        selectedManagedItem?.let { item ->
            EditCombinedDeviceDialog(
                deviceName = item.name,
                serverDevice = item.serverAccess,
                clientDevice = item.clientAccess,
                onDismissRequest = { selectedManagedItem = null },
                onSaveChange = { result ->
                    scope.launch {
                        deviceSettingsState.upsertDeviceAccess(
                            deviceId = item.id,
                            deviceName = result.deviceName,
                            category = DeviceCategory.SERVER,
                            connectionType = result.serverConnectionType,
                            roleId = result.serverRoleId,
                            refreshAfter = false
                        )

                        deviceSettingsState.upsertDeviceAccess(
                            deviceId = item.id,
                            deviceName = result.deviceName,
                            category = DeviceCategory.CLIENT,
                            connectionType = result.clientConnectionType,
                            refreshAfter = false
                        )

                        when (result.serverRoleId) {
                            null -> deviceCertificateState.removeDevicePermission(item.id)
                            else -> {
                                if (item.serverAccess?.roleId != result.serverRoleId) {
                                    deviceCertificateState.setDevicePermission(item.id, result.serverRoleId)
                                }
                            }
                        }

                        if (item.name != result.deviceName) {
                            syncEditedDeviceName(item.id, result.deviceName)
                        }

                        refreshDevices()
                        refreshClientAccessDevices()
                        deviceSettingsState.refresh()
                    }
                }
            )
        }

        if (showBatchServerAccessDialog) {
            DeviceBatchServerAccessDialog(
                count = selectedDeviceIds.size,
                eligibleCount = selectedConnectionTargetItems.size,
                connectionOptions = buildDeviceConnectOptionsUiState(serverConnectTypeNameMap),
                onDismissRequest = { showBatchServerAccessDialog = false },
                onConfirm = { result ->
                    scope.launch {
                        selectedConnectionTargetItems.forEach { item ->
                            deviceSettingsState.upsertDeviceAccess(
                                deviceId = item.id,
                                deviceName = item.name,
                                category = DeviceCategory.SERVER,
                                connectionType = result.connectionType,
                                roleId = result.roleId
                                    ?: item.serverAccess?.roleId?.takeIf { roleId -> roleId != -1L },
                                refreshAfter = false
                            )
                            result.roleId?.let { roleId ->
                                deviceCertificateState.setDevicePermission(item.id, roleId)
                            }
                        }
                        deviceSettingsState.refresh()
                        refreshDevices()
                        refreshClientAccessDevices()
                        clearSelection()
                        showBatchServerAccessDialog = false
                    }
                }
            )
        }

        if (showBatchClientAccessDialog) {
            DeviceBatchClientAccessDialog(
                count = selectedDeviceIds.size,
                eligibleCount = selectedConnectionTargetItems.size,
                connectionOptions = buildDeviceConnectOptionsUiState(clientConnectTypeNameMap),
                onDismissRequest = { showBatchClientAccessDialog = false },
                onConfirm = { connectionType ->
                    scope.launch {
                        selectedConnectionTargetItems.forEach { item ->
                            deviceSettingsState.upsertDeviceAccess(
                                deviceId = item.id,
                                deviceName = item.name,
                                category = DeviceCategory.CLIENT,
                                connectionType = connectionType,
                                refreshAfter = false
                            )
                        }
                        deviceSettingsState.refresh()
                        refreshDevices()
                        refreshClientAccessDevices()
                        clearSelection()
                        showBatchClientAccessDialog = false
                    }
                }
            )
        }

        if (showBatchDeleteDialog) {
            DeviceBatchDeleteDialog(
                count = selectedDeviceIds.size,
                onDismissRequest = { showBatchDeleteDialog = false },
                onConfirm = {
                    scope.launch {
                        deleteDevices(selectedDisplayItems.map { item -> item.id })
                        clearSelection()
                        showBatchDeleteDialog = false
                    }
                }
            )
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(if (selectionMode) "已选 ${selectedDeviceIds.size} 项" else "设备")
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (selectionMode) {
                                    clearSelection(exitSelectionMode = true)
                                } else {
                                    navigator.pop()
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (selectionMode) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = null
                            )
                        }
                    },
                    actions = {
                        IconToggleButton(
                            checked = searchQuery.isNotBlank(),
                            onCheckedChange = {
                                searchDraft = searchQuery
                                showSearchDialog = true
                            }
                        ) {
                            Icon(Icons.Default.Search, contentDescription = "搜索设备")
                        }

                        if (selectionMode && displayItems.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    selectedDeviceIds = toggleAllVisibleDeviceIds(selectableDeviceIds, selectedDeviceIds)
                                }
                            ) {
                                Icon(
                                    Icons.Default.DoneAll,
                                    contentDescription = if (hasAllVisibleSelected) "取消全选" else "全选"
                                )
                            }
                        }

                        if (!selectionMode && selectableDeviceIds.isNotEmpty()) {
                            IconButton(onClick = { selectionMode = true }) {
                                Icon(Icons.Default.Checklist, contentDescription = "批量操作")
                            }
                        }
                    }
                )
            },
            floatingActionButton = {
                when {
                    showBatchActions -> {
                        DeviceBatchActionsFab(
                            onBatchServerAccess = { showBatchServerAccessDialog = true },
                            onBatchClientAccess = { showBatchClientAccessDialog = true },
                            onBatchDelete = { showBatchDeleteDialog = true }
                        )
                    }

                    !selectionMode -> {
                        ExtendedFloatingActionButton(
                            onClick = { navigator.push(DeviceRoleScreen()) },
                            icon = { Icon(Icons.Default.Person, contentDescription = null) },
                            text = { Text("角色") }
                        )
                    }
                }
            }
        ) { paddingValues ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(horizontal = 16.dp),
                floatingActionButtonPadding = if (showBatchActions || !selectionMode) GridListFabPadding else 0.dp,
                verticalSpacing = 12.dp,
                horizontalSpacing = 12.dp
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        defaultDeviceTypeOptions.forEachIndexed { index, (type, label) ->
                            SegmentedButton(
                                selected = deviceType == type,
                                onClick = {
                                    clearSelection()
                                    deviceType = type
                                    scope.launch { refreshDevices() }
                                },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = defaultDeviceTypeOptions.size
                                ),
                            ) {
                                Text(label)
                            }
                        }
                    }
                }

                if (displayItems.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        DeviceSectionPlaceholder("暂无设备")
                    }
                } else {
                    items(displayItems, key = { item -> item.id }) { item ->
                        DeviceListItem(
                            item = item,
                            selectionMode = selectionMode,
                            isSelected = item.isManageable && item.id in selectedDeviceIds,
                            onSelectionToggle = {
                                if (!item.isManageable) return@DeviceListItem
                                selectedDeviceIds = if (item.id in selectedDeviceIds) {
                                    selectedDeviceIds - item.id
                                } else {
                                    selectedDeviceIds + item.id
                                }
                            },
                            onEditClick = {
                                if (item.serverAccess != null || item.clientAccess != null) {
                                    selectedManagedItem = item
                                } else {
                                    item.device?.let { device ->
                                        selectedDevice = device
                                        editedName = device.name
                                        showEditDialog = true
                                    }
                                }
                            },
                            onDeleteClick = {
                                selectedDeleteItem = item
                                showDeleteDialog = true
                            },
                            onForceCloseIncoming = {
                                disconnectIncomingDevice(item.id)
                            },
                            onForceCloseOutgoing = {
                                item.outgoingConnections
                                    .filter { connection -> connection.hasActiveConnection() }
                                    .forEach { connection -> disconnectDiscoveredDevice(connection) }
                            },
                            onQuickUpdateAccess = { category, connectionType ->
                                scope.launch {
                                    val currentAccess = when (category) {
                                        DeviceCategory.SERVER -> item.serverAccess
                                        DeviceCategory.CLIENT -> item.clientAccess
                                    }
                                    deviceSettingsState.upsertDeviceAccess(
                                        deviceId = item.id,
                                        deviceName = item.name,
                                        category = category,
                                        connectionType = connectionType,
                                        roleId = currentAccess?.roleId?.takeIf { roleId ->
                                            category == DeviceCategory.SERVER && roleId != -1L
                                        },
                                        refreshAfter = false
                                    )
                                    refreshDevices()
                                    refreshClientAccessDevices()
                                    deviceSettingsState.refresh()
                                }
                            },
                            onOutgoingPrimaryAction = { connection ->
                                when (connection.connectType) {
                                    UnConnect, Fail, Rejected -> connectDevice(connection)
                                    New -> deviceState.requestConnectNewDevice(connection)
                                    Connect -> openConnectedDevice(connection)
                                    Loading -> {
                                        deviceState.disconnectSocketDevice(connection)
                                        updateSocketDevice(connection, UnConnect)
                                    }
                                }
                            },
                            onOutgoingDisconnect = { connection ->
                                disconnectDiscoveredDevice(connection)
                            },
                            onIncomingDisconnect = { disconnectIncomingDevice(item.id) }
                        )
                    }
                }
            }
        }

        if (pendingNewDevice != null) {
            DeviceConnectNewDialog(
                socketDevice = pendingNewDevice!!,
                onCancel = { deviceState.consumeConnectNewDevice() }
            )
        }
    }

    @Composable
    private fun DeviceListItem(
        item: DeviceDisplayItem,
        selectionMode: Boolean,
        isSelected: Boolean,
        onSelectionToggle: () -> Unit,
        onEditClick: () -> Unit,
        onDeleteClick: () -> Unit,
        onForceCloseIncoming: () -> Unit,
        onForceCloseOutgoing: () -> Unit,
        onQuickUpdateAccess: (DeviceCategory, DeviceConnectType) -> Unit,
        onOutgoingPrimaryAction: (SocketDevice) -> Unit,
        onOutgoingDisconnect: (SocketDevice) -> Unit,
        onIncomingDisconnect: () -> Unit
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = when {
                    isSelected -> colorScheme.secondaryContainer
                    item.hasIncomingConnection -> colorScheme.tertiaryContainer.copy(alpha = 0.42f)
                    item.isConnected -> colorScheme.primaryContainer.copy(alpha = 0.34f)
                    else -> colorScheme.surface
                }
            ),
            elevation = CardDefaults.cardElevation(
                defaultElevation = 0.dp
            ),
            modifier = if (selectionMode && item.isManageable) {
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSelectionToggle)
            } else {
                Modifier.fillMaxWidth()
            }
        ) {
            Column(
                modifier = Modifier.padding(if(!selectionMode && item.hasIncomingConnection) 16.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Box(
                            modifier = Modifier.padding(10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            item.type.DeviceIcon(modifier = Modifier.size(24.dp))
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = item.name,
                            style = typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.size(4.dp))
                    if (selectionMode && item.isManageable) {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = { onSelectionToggle() }
                        )
                    } else if (item.isManageable) {
                        DeviceListItemMenu(
                            onEditClick = onEditClick,
                            onDeleteClick = onDeleteClick
                        )
                    }
                }

                if (!item.isManageable && (item.outgoingConnections.isNotEmpty() || item.hasIncomingConnection)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item.outgoingConnections.forEach { connection ->
                            DeviceOutgoingConnectionBlock(
                                connection = connection,
                                enabled = !selectionMode,
                                onPrimaryAction = { onOutgoingPrimaryAction(connection) },
                                onDisconnect = { onOutgoingDisconnect(connection) }
                            )
                        }

//                        if (item.hasIncomingConnection) {
//                            DeviceIncomingConnectionBlock(
//                                enabled = !selectionMode,
//                                onDisconnect = onIncomingDisconnect
//                            )
//                        }
                    }
                }

                if (item.isManageable) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DeviceAccessBlock(
                            label = "被访问",
                            category = DeviceCategory.SERVER,
                            device = item.serverAccess,
                            enabled = !selectionMode,
                            showForceClose = item.hasIncomingConnection,
                            onConnectionTypeChange = { connectionType ->
                                onQuickUpdateAccess(DeviceCategory.SERVER, connectionType)
                            },
                            onForceClose = {
                                onForceCloseIncoming()
                            }
                        )

                        DeviceAccessBlock(
                            label = "访问其他设备",
                            category = DeviceCategory.CLIENT,
                            device = item.clientAccess,
                            enabled = !selectionMode,
                            showForceClose = item.hasActiveOutgoingConnection,
                            onConnectionTypeChange = { connectionType ->
                                onQuickUpdateAccess(DeviceCategory.CLIENT, connectionType)
                            },
                            onForceClose = {
                                onForceCloseOutgoing()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceSectionPlaceholder(
    text: String
) {
    Surface(
        color = colorScheme.surfaceVariant.copy(alpha = 0.2f),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            style = typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp)
        )
    }
}

@Composable
private fun rememberSocketConnectionStatus(
    connection: SocketDevice
): AccessStatusUi {
    return when (connection.connectType) {
        Connect -> AccessStatusUi(Icons.Default.CheckCircle, "已连接", colorScheme.primary)
        Fail -> AccessStatusUi(Icons.Default.Cancel, "连接失败", colorScheme.error)
        Rejected -> AccessStatusUi(Icons.Default.Cancel, "拒绝连接", colorScheme.error)
        Loading -> AccessStatusUi(Icons.Default.Schedule, "连接中", colorScheme.tertiary)
        New -> AccessStatusUi(Icons.Default.Schedule, "新设备待处理", colorScheme.secondary)
        UnConnect -> AccessStatusUi(Icons.Default.Schedule, "未连接", colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DeviceOutgoingConnectionBlock(
    connection: SocketDevice,
    enabled: Boolean,
    onPrimaryAction: () -> Unit,
    onDisconnect: () -> Unit
) {
    val status = rememberSocketConnectionStatus(connection)
    val actionLabel = when (connection.connectType) {
        Connect -> null
        Loading -> "取消"
        New -> "处理"
        else -> "连接"
    }

    Surface(
        color = colorScheme.surfaceVariant.copy(alpha = 0.28f),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = connection.transportType.name,
                    style = typography.labelLarge,
                    color = colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                ConnectionStatusIndicator(status)
            }

            actionLabel?.takeIf { label -> label != "连接" }?.let { label ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    androidx.compose.material3.TextButton(
                        onClick = onPrimaryAction,
                        enabled = enabled
                    ) {
                        Text(label)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceIncomingConnectionBlock(
    enabled: Boolean,
    onDisconnect: () -> Unit
) {
    val status = AccessStatusUi(Icons.Default.CheckCircle, "已连接", colorScheme.primary)

    Surface(
        color = colorScheme.surfaceVariant.copy(alpha = 0.28f),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            ConnectionStatusIndicator(status)
        }
    }
}

@Composable
private fun DeviceBatchActionsFab(
    onBatchServerAccess: () -> Unit,
    onBatchClientAccess: () -> Unit,
    onBatchDelete: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(8.dp)
    ) {
        FloatingActionButton(onClick = onBatchServerAccess) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "批量修改被访问")
        }
        FloatingActionButton(onClick = onBatchClientAccess) {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "批量修改访问其他设备")
        }
        ExtendedFloatingActionButton(
            onClick = onBatchDelete,
            containerColor = colorScheme.error,
            icon = { Icon(Icons.Default.Delete, contentDescription = "批量删除设备") },
            text = { Text("删除") }
        )
    }
}

@Composable
private fun DeviceListItemMenu(
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = "更多操作")
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = { Text("编辑") },
                onClick = {
                    expanded = false
                    onEditClick()
                }
            )

            DropdownMenuItem(
                text = { Text("删除设备") },
                onClick = {
                    expanded = false
                    onDeleteClick()
                }
            )
        }
    }
}

@Composable
internal fun DeviceAccessBlock(
    label: String,
    category: DeviceCategory,
    device: DeviceJoinDeviceRole?,
    enabled: Boolean,
    showForceClose: Boolean,
    onConnectionTypeChange: (DeviceConnectType) -> Unit,
    onForceClose: () -> Unit
) {
    val status = rememberAccessStatus(category, device)
    val directionIcon = when (category) {
        DeviceCategory.SERVER -> Icons.AutoMirrored.Filled.ArrowBack
        DeviceCategory.CLIENT -> Icons.AutoMirrored.Filled.ArrowForward
    }
    val connectionTypeOptions = when (category) {
        DeviceCategory.SERVER -> serverConnectTypeNameMap
        DeviceCategory.CLIENT -> clientConnectTypeNameMap
    }
    val currentConnectionType = device?.connectionType ?: APPROVED
    val density = LocalDensity.current
    val labelStyle = typography.labelLarge
    val iconContainerSize = with(density) { labelStyle.lineHeight.toDp() }
    val iconSize = with(density) { labelStyle.fontSize.toDp() }
    var expanded by remember(device?.id, category, currentConnectionType, enabled) { mutableStateOf(false) }

    Surface(
        color = colorScheme.surfaceVariant.copy(alpha = 0.28f),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        modifier = if (enabled) {
            Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
        } else {
            Modifier.fillMaxWidth()
        }
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(iconContainerSize),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = directionIcon,
                                contentDescription = null,
                                modifier = Modifier.size(iconSize),
                                tint = colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    Text(
                        text = label,
                        style = labelStyle,
                        color = colorScheme.onSurface
                    )
                }
                Box {
                    Row(
                        modifier = if (enabled) {
                            Modifier.clickable { expanded = true }
                        } else {
                            Modifier
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = status.icon,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = status.tint
                        )
                        Text(
                            text = status.label,
                            style = typography.bodySmall,
                            color = status.tint
                        )
                        if (enabled) {
                            Icon(
                                imageVector = if (expanded) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                                contentDescription = "修改$label",
                                modifier = Modifier.size(18.dp),
                                tint = colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        connectionTypeOptions
                            .filterKeys { type -> type != currentConnectionType }
                            .forEach { (type, optionLabel) ->
                                DropdownMenuItem(
                                    text = { Text(optionLabel) },
                                    onClick = {
                                        expanded = false
                                        onConnectionTypeChange(type)
                                    }
                                )
                            }
                    }
                }
            }

            if (category == DeviceCategory.SERVER) {
                Text(
                    text = "角色: ${device?.roleName?.takeIf { roleName -> roleName.isNotBlank() } ?: "未设置"}",
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "上次连接: ${formatAccessTime(device?.lastConnection)}",
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )

                if (enabled && showForceClose) {
                    Surface(
                        color = colorScheme.errorContainer.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable(onClick = onForceClose)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "关闭",
                                modifier = Modifier.size(16.dp),
                                tint = colorScheme.onErrorContainer
                            )
                            Text(
                                text = "关闭",
                                style = typography.bodySmall,
                                color = colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionStatusIndicator(
    status: AccessStatusUi
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = status.icon,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = status.tint
        )
        Text(
            text = status.label,
            style = typography.bodySmall,
            color = status.tint
        )
    }
}

@Composable
private fun rememberAccessStatus(
    category: DeviceCategory,
    device: DeviceJoinDeviceRole?
): AccessStatusUi {
    return when (category) {
        DeviceCategory.SERVER -> {
            when (device?.connectionType) {
                AUTO_CONNECT -> AccessStatusUi(Icons.Default.CheckCircle, "自动同意", colorScheme.primary)
                PERMANENTLY_BANNED -> AccessStatusUi(Icons.Default.Cancel, "始终拒绝", colorScheme.error)
                else -> AccessStatusUi(Icons.Default.Schedule, "等待授权", colorScheme.tertiary)
            }
        }

        DeviceCategory.CLIENT -> {
            when (device?.connectionType) {
                AUTO_CONNECT -> AccessStatusUi(Icons.Default.CheckCircle, "自动连接", colorScheme.primary)
                else -> AccessStatusUi(Icons.Default.Schedule, "询问后连接", colorScheme.tertiary)
            }
        }
    }
}

private fun formatAccessTime(epochSeconds: Long?): String {
    if (epochSeconds == null || epochSeconds <= 0L) {
        return "未连接"
    }

    return Instant.fromEpochSeconds(epochSeconds)
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .run { "$date $time" }
}

private suspend fun queryAccessDevices(
    database: FileManagerDatabase,
    searchQuery: String,
    category: DeviceCategory
): List<DeviceJoinDeviceRole> {
    return database.deviceConnectQueries.queryByNameLikeAndCategory(
        "%$searchQuery%",
        category
    ).executeAsListAwait().map { item ->
        DeviceJoinDeviceRole(
            id = item.id,
            name = item.deviceName ?: "",
            type = item.deviceType ?: DeviceType.JVM,
            connectionType = item.connectionType,
            firstConnection = item.firstConnection,
            lastConnection = item.lastConnection,
            category = item.category,
            roleId = item.roleId,
            roleName = item.roleName ?: ""
        )
    }
}

private fun buildDeviceDisplayItems(
    devices: List<DbDevice>,
    serverAccessById: Map<String, DeviceJoinDeviceRole>,
    clientAccessDevices: List<DeviceJoinDeviceRole>,
    socketDevices: List<SocketDevice>,
    incomingConnectedDevices: List<DbDevice>,
    searchQuery: String,
    deviceType: DeviceType?
): List<DeviceDisplayItem> {
    val devicesById = devices.associateBy { device -> device.id }
    val clientAccessById = clientAccessDevices.associateBy { device -> device.id }
    val socketDevicesById = socketDevices.groupBy { device -> device.id }
    val incomingConnectedById = incomingConnectedDevices.associateBy { device -> device.id }
    val drawerDeviceOrderById = buildDrawerDeviceOrderById(socketDevices)
    val orderedIds = linkedSetOf<String>().apply {
        addAll(devices.map { device -> device.id })
    }

    return orderedIds.mapNotNull { deviceId ->
        val device = devicesById[deviceId] ?: return@mapNotNull null
        val serverAccess = serverAccessById[deviceId]
        val clientAccess = clientAccessById[deviceId]
        val outgoingConnections = socketDevicesById[deviceId]
            .orEmpty()
            .sortedWith(
                compareByDescending<SocketDevice> { connection -> connection.hasActiveConnection() }
                    .thenBy { connection -> connection.transportType.name }
            )
        val incomingConnected = incomingConnectedById.containsKey(deviceId)
        val resolvedName = device.name.takeIf { storedName -> storedName.isNotBlank() }
            ?: return@mapNotNull null
        val resolvedType = device.type

        if (deviceType != null && resolvedType != deviceType) {
            return@mapNotNull null
        }

        if (searchQuery.isNotBlank() && !resolvedName.contains(searchQuery, ignoreCase = true)) {
            return@mapNotNull null
        }

        DeviceDisplayItem(
            id = deviceId,
            name = resolvedName,
            type = resolvedType,
            device = device,
            serverAccess = serverAccess,
            clientAccess = clientAccess,
            outgoingConnections = outgoingConnections.toList(),
            hasIncomingConnection = incomingConnected,
            drawerDeviceSortOrder = drawerDeviceOrderById[deviceId]
        )
    }.sortedWith(
        compareByDescending<DeviceDisplayItem> { item -> item.appearsInDrawer }
            .thenBy { item -> item.drawerDeviceSortOrder ?: Int.MAX_VALUE }
            .thenByDescending { item -> item.hasIncomingConnection }
            .thenByDescending { item -> item.isConnected }
            .thenBy { item -> item.name.lowercase() }
    )
}

private fun buildDrawerDeviceOrderById(socketDevices: List<SocketDevice>): Map<String, Int> {
    val orderById = mutableMapOf<String, Int>()

    appDrawerSocketDevicesInDisplayOrder(socketDevices).forEachIndexed { index, socketDevice ->
        if (socketDevice.id !in orderById) {
            orderById[socketDevice.id] = index
        }
    }

    return orderById
}
