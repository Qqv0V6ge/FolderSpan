package app.filemanager.ui.components.dialog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.deviceReceiveShare.SelectAll
import app.filemanager.ui.components.file.FileSelector
import app.filemanager.utils.FileUtils
import app.filemanager.utils.awaitDatabaseReady
import kotlinx.coroutines.launch

@Composable
fun EditDeviceDialog(
    device: SelectAll,
    onDismiss: () -> Unit,
    onConfirm: (SelectAll) -> Unit,
    database: FileManagerDatabase
) {
    val deviceKey = device.id
    var connectionType by rememberSaveable(deviceKey) { mutableStateOf(device.connectionType) }
    var path by rememberSaveable(deviceKey) { mutableStateOf(device.path) }
    val scope = rememberCoroutineScope()
    var fileSimpleInfo by remember(deviceKey) { mutableStateOf(FileUtils.getFile(device.path).getOrNull()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑设备") },
        text = {
            Column {
                Text("连接类型:", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = connectionType == DeviceConnectType.AUTO_CONNECT,
                        onClick = {
                            connectionType = DeviceConnectType.AUTO_CONNECT
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    ) { Text("自动同意") }

                    SegmentedButton(
                        selected = connectionType == DeviceConnectType.PERMANENTLY_BANNED,
                        onClick = {
                            connectionType = DeviceConnectType.PERMANENTLY_BANNED
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    ) { Text("始终拒绝") }
                }

                Spacer(Modifier.height(16.dp))

                TextField(
                    value = path,
                    enabled = connectionType == DeviceConnectType.AUTO_CONNECT,
                    onValueChange = { value ->
                        path = value
                        fileSimpleInfo = FileUtils.getFile(value).getOrNull()
                    },
                    label = { Text("路径") },
                    modifier = Modifier.fillMaxWidth()
                )

                if (fileSimpleInfo != null && connectionType == DeviceConnectType.AUTO_CONNECT) {
                    FileSelector(
                        deskType = Local(),
                        openPath = path,
                        isSingleSelection = true,
                        defaultCheckedFiles = listOf(fileSimpleInfo!!),
                        fileFilterTypes = arrayOf(FileFilterType.Folder),
                        onFilesSelected = { files ->
                            if (files.isNotEmpty()) {
                                path = files.last().path
                                fileSimpleInfo = files.last()
                            }
                        }
                    )
                }
            }
        },
        confirmButton = {
            val editedDevice = device.copy(connectionType = connectionType, path = path)
            val isEnabled = when (connectionType) {
                DeviceConnectType.AUTO_CONNECT -> path.isNotEmpty()
                DeviceConnectType.PERMANENTLY_BANNED -> true
                else -> false
            }
            TextButton(
                onClick = {
                    scope.launch {
                        database.deviceReceiveShareQueries.updateConnectionTypeAndPathById(
                            connectionType = editedDevice.connectionType,
                            path = editedDevice.path,
                            id = editedDevice.id
                        ).awaitDatabaseReady()
                        onConfirm(editedDevice)
                    }
                },
                enabled = isEnabled
            ) {
                Text("确认")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
