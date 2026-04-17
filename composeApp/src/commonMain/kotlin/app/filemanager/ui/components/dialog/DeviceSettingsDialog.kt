package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.device.DeviceJoinDeviceRole
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceConnectType.APPROVED
import app.filemanager.data.main.device.DeviceConnectType.AUTO_CONNECT
import app.filemanager.data.main.device.DeviceConnectType.PERMANENTLY_BANNED
import app.filemanager.ui.components.menu.EditableExposedDropdownMenu
import app.filemanager.ui.state.device.DeviceRoleState
import org.koin.compose.koinInject

private val combinedServerConnectTypeNameMap = mapOf(
    AUTO_CONNECT to "自动同意",
    PERMANENTLY_BANNED to "始终拒绝",
    APPROVED to "等待授权",
)

private val combinedClientConnectTypeNameMap = mapOf(
    AUTO_CONNECT to "自动连接",
    APPROVED to "询问后连接",
)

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
    connectionMap: Map<DeviceConnectType, String>,
    onDismissRequest: () -> Unit,
    onSaveChange: (updatedDevice: DeviceJoinDeviceRole) -> Unit
) {
    val roleState = koinInject<DeviceRoleState>()
    val deviceKey = device.id

    var deviceName by rememberSaveable(deviceKey) { mutableStateOf(device.name) }
    var deviceConnectType by rememberSaveable(deviceKey) {
        mutableStateOf(
            connectionMap[device.connectionType] ?: connectionMap.values.last()
        )
    }
    var deviceRole by rememberSaveable(deviceKey) { mutableStateOf(device.roleName) }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            TextButton(
                enabled = deviceName.isNotEmpty() && deviceConnectType.isNotEmpty(),
                onClick = {
                    val correspondingKey =
                        connectionMap.entries.find { entry -> entry.value == deviceConnectType }?.key
                            ?: return@TextButton

                    onSaveChange(
                        device.copy(
                            name = deviceName,
                            connectionType = correspondingKey,
                            roleId = if (device.category == DeviceCategory.SERVER) {
                                roleState.roles.firstOrNull { role -> role.name == deviceRole }?.id ?: -1L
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
                    options = connectionMap.values.toList(),
                    value = deviceConnectType,
                    isError = deviceConnectType.isEmpty(),
                    onValueChange = { value -> deviceConnectType = value },
                    label = { Text("连接状态") },
                    modifier = Modifier.fillMaxWidth()
                )

                if (device.category == DeviceCategory.SERVER) {
                    EditableExposedDropdownMenu(
                        options = roleState.roles.map { role -> role.name },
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
    val roleNames = roleState.roles.map { role -> role.name }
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
    var deviceRole by rememberSaveable(combinedDeviceKey, roleState.roles.size) {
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
                    val resolvedRoleId = roleState.roles
                        .firstOrNull { role -> role.name == deviceRole }
                        ?.id ?: serverDevice?.roleId?.takeIf { roleId -> roleId != -1L }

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

                EditableExposedDropdownMenu(
                    options = combinedServerConnectTypeNameMap.values.toList(),
                    value = serverConnectType,
                    isError = serverConnectType.isEmpty(),
                    onValueChange = { value -> serverConnectType = value },
                    label = { Text("被访问状态") },
                    modifier = Modifier.fillMaxWidth()
                )

                EditableExposedDropdownMenu(
                    options = roleNames,
                    value = deviceRole,
                    isError = roleNames.isNotEmpty() && deviceRole.isEmpty(),
                    onValueChange = { value -> deviceRole = value },
                    label = { Text("角色") },
                    modifier = Modifier.fillMaxWidth()
                )

                EditableExposedDropdownMenu(
                    options = combinedClientConnectTypeNameMap.values.toList(),
                    value = clientConnectType,
                    isError = clientConnectType.isEmpty(),
                    onValueChange = { value -> clientConnectType = value },
                    label = { Text("访问其他设备") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    )
}
