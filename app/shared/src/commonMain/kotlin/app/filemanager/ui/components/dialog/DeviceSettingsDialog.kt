package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.filemanager.data.device.DeviceJoinDeviceRole
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceConnectType.*
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu
import app.filemanager.ui.components.model.DeviceConnectOptionsUiState
import app.filemanager.ui.components.model.StringListUiState
import app.filemanager.ui.components.model.buildDeviceConnectOptionsUiState
import app.filemanager.ui.components.model.buildDeviceRoleOptionsUiState
import app.filemanager.ui.state.device.DeviceRoleState
import org.koin.compose.koinInject

private val combinedServerConnectTypeNameMap = mapOf(
    AUTO_CONNECT to "自动同意",
    PERMANENTLY_BANNED to "始终拒绝",
    APPROVED to "等待授权",
)
private val combinedServerConnectOptions = buildDeviceConnectOptionsUiState(combinedServerConnectTypeNameMap)

private val combinedClientConnectTypeNameMap = mapOf(
    AUTO_CONNECT to "自动连接",
    APPROVED to "询问后连接",
)
private val combinedClientConnectOptions = buildDeviceConnectOptionsUiState(combinedClientConnectTypeNameMap)

data class CombinedDeviceEditResult(
    val deviceName: String,
    val serverConnectionType: DeviceConnectType,
    val serverRoleId: Long?,
    val clientConnectionType: DeviceConnectType,
)

private fun resolveCombinedConnectionLabel(device: DeviceJoinDeviceRole): String {
    return when (device.category) {
        DeviceCategory.SERVER -> {
            when (device.connectionType) {
                AUTO_CONNECT -> combinedServerConnectTypeNameMap[AUTO_CONNECT]
                PERMANENTLY_BANNED -> combinedServerConnectTypeNameMap[PERMANENTLY_BANNED]
                else -> combinedServerConnectTypeNameMap[APPROVED]
            }
        }

        DeviceCategory.CLIENT -> {
            when (device.connectionType) {
                AUTO_CONNECT -> combinedClientConnectTypeNameMap[AUTO_CONNECT]
                else -> combinedClientConnectTypeNameMap[APPROVED]
            }
        }
    }.orEmpty()
}

@Composable
fun EditDeviceDialog(
    device: DeviceJoinDeviceRole,
    connectionOptions: DeviceConnectOptionsUiState,
    onDismissRequest: () -> Unit,
    onSaveChange: (updatedDevice: DeviceJoinDeviceRole) -> Unit
) {
    val roleState = koinInject<DeviceRoleState>()
    LaunchedEffect(roleState) {
        roleState.refresh()
    }
    val roleOptions = buildDeviceRoleOptionsUiState(roleState.roles)
    val deviceKey = device.id

    var deviceName by rememberSaveable(deviceKey) { mutableStateOf(device.name) }
    var deviceConnectType by rememberSaveable(deviceKey) {
        mutableStateOf(
            connectionOptions.labelFor(device.connectionType) ?: connectionOptions.labels.last()
        )
    }
    var deviceRole by rememberSaveable(deviceKey) { mutableStateOf(device.roleName) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = deviceName.isNotEmpty() && deviceConnectType.isNotEmpty(),
                onClick = {
                    val correspondingKey = connectionOptions.typeFor(deviceConnectType)
                        ?: return@TextButton

                    onSaveChange(
                        device.copy(
                            name = deviceName,
                            connectionType = correspondingKey,
                            roleId = if (device.category == DeviceCategory.SERVER) {
                                roleOptions.idForName(deviceRole) ?: -1L
                            } else {
                                -1L
                            },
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
                TextField(
                    value = deviceName,
                    onValueChange = { value -> deviceName = value },
                    label = { Text("设备名称") },
                    isError = deviceName.isEmpty(),
                    modifier = Modifier.fillMaxWidth()
                )

                EditableExposedDropdownMenu(
                    optionsUiState = StringListUiState(connectionOptions.labels),
                    value = deviceConnectType,
                    isError = deviceConnectType.isEmpty(),
                    onValueChange = { value -> deviceConnectType = value },
                    label = { Text("连接状态") },
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (device.category == DeviceCategory.SERVER) {
                    EditableExposedDropdownMenu(
                        optionsUiState = StringListUiState(roleOptions.names),
                        value = deviceRole,
                        onValueChange = { value -> deviceRole = value },
                        label = { Text("角色") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    )
}

@Composable
fun EditCombinedDeviceDialog(
    deviceName: String,
    serverDevice: DeviceJoinDeviceRole?,
    clientDevice: DeviceJoinDeviceRole?,
    onDismissRequest: () -> Unit,
    onSaveChange: (CombinedDeviceEditResult) -> Unit
) {
    val roleState = koinInject<DeviceRoleState>()
    LaunchedEffect(roleState) {
        roleState.refresh()
    }
    val roleOptions = buildDeviceRoleOptionsUiState(roleState.roles)
    val roleNames = roleOptions.names
    val defaultServerConnectType = combinedServerConnectTypeNameMap[APPROVED].orEmpty()
    val defaultClientConnectType = combinedClientConnectTypeNameMap[APPROVED].orEmpty()
    val combinedDeviceKey = serverDevice?.id ?: clientDevice?.id ?: deviceName

    var editedDeviceName by rememberSaveable(combinedDeviceKey) { mutableStateOf(deviceName) }
    var serverConnectType by rememberSaveable(combinedDeviceKey) {
        mutableStateOf(
            serverDevice?.let(::resolveCombinedConnectionLabel) ?: defaultServerConnectType
        )
    }
    var clientConnectType by rememberSaveable(combinedDeviceKey) {
        mutableStateOf(
            clientDevice?.let(::resolveCombinedConnectionLabel) ?: defaultClientConnectType
        )
    }
    var deviceRole by rememberSaveable(combinedDeviceKey, roleNames) {
        mutableStateOf(
            serverDevice?.roleName?.takeIf { roleName -> roleName.isNotBlank() }
                ?: roleState.roles.firstOrNull()?.name.orEmpty()
        )
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = editedDeviceName.isNotEmpty()
                    && serverConnectType.isNotEmpty()
                    && clientConnectType.isNotEmpty()
                    && (roleNames.isEmpty() || deviceRole.isNotEmpty()),
                onClick = {
                    val resolvedServerConnectionType = combinedServerConnectTypeNameMap.entries
                        .firstOrNull { entry -> entry.value == serverConnectType }
                        ?.key ?: serverDevice?.connectionType ?: APPROVED
                    val resolvedClientConnectionType = combinedClientConnectTypeNameMap.entries
                        .firstOrNull { entry -> entry.value == clientConnectType }
                        ?.key ?: clientDevice?.connectionType ?: APPROVED
                    val resolvedRoleId = roleOptions.idForName(deviceRole)
                        ?: serverDevice?.roleId?.takeIf { roleId -> roleId != -1L }

                    onSaveChange(
                        CombinedDeviceEditResult(
                            deviceName = editedDeviceName,
                            serverConnectionType = resolvedServerConnectionType,
                            serverRoleId = resolvedRoleId,
                            clientConnectionType = resolvedClientConnectionType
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
        title = { Text("编辑设备") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    value = editedDeviceName,
                    onValueChange = { value -> editedDeviceName = value },
                    label = { Text("设备名称") },
                    isError = editedDeviceName.isEmpty(),
                    modifier = Modifier.fillMaxWidth()
                )

                DeviceAccessDirectionSection(
                    icon = Icons.AutoMirrored.Filled.CallReceived,
                    title = "被访问",
                    subtitle = "其他设备连接这台设备时",
                    iconTint = MaterialTheme.colorScheme.primary
                ) {
                    EditableExposedDropdownMenu(
                        optionsUiState = StringListUiState(combinedServerConnectOptions.labels),
                        value = serverConnectType,
                        isError = serverConnectType.isEmpty(),
                        onValueChange = { value -> serverConnectType = value },
                        label = { Text("授权方式") },
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    EditableExposedDropdownMenu(
                        optionsUiState = StringListUiState(roleNames),
                        value = deviceRole,
                        isError = roleNames.isNotEmpty() && deviceRole.isEmpty(),
                        onValueChange = { value -> deviceRole = value },
                        label = { Text("访问角色") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                DeviceAccessDirectionSection(
                    icon = Icons.AutoMirrored.Filled.CallMade,
                    title = "访问其他设备",
                    subtitle = "这台设备主动连接其他设备时",
                    iconTint = MaterialTheme.colorScheme.tertiary
                ) {
                    EditableExposedDropdownMenu(
                        optionsUiState = StringListUiState(combinedClientConnectOptions.labels),
                        value = clientConnectType,
                        isError = clientConnectType.isEmpty(),
                        onValueChange = { value -> clientConnectType = value },
                        label = { Text("连接方式") },
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    )
}

@Composable
private fun DeviceAccessDirectionSection(
    icon: ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}
