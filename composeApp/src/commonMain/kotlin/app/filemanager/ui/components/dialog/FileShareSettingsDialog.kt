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
    var editedDevice by remember { mutableStateOf(device) }
    val scope = rememberCoroutineScope()
    var fileSimpleInfo by remember { mutableStateOf(FileUtils.getFile(device.path).getOrNull()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑设备") },
        text = {
            Column {
                Text("连接类型:", style = MaterialTheme.typography.labelLarge)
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
                    ) { Text("始终拒绝") }
                }

                Spacer(Modifier.height(16.dp))

                TextField(
                    value = editedDevice.path,
                    enabled = editedDevice.connectionType == DeviceConnectType.AUTO_CONNECT,
                    onValueChange = { value -> editedDevice = editedDevice.copy(path = value) },
                    label = { Text("路径") },
                    modifier = Modifier.fillMaxWidth()
                )

                if (fileSimpleInfo != null && editedDevice.connectionType == DeviceConnectType.AUTO_CONNECT) {
                    FileSelector(
                        deskType = Local(),
                        openPath = editedDevice.path,
                        isSingleSelection = true,
                        defaultCheckedFiles = listOf(fileSimpleInfo!!),
                        fileFilterTypes = arrayOf(FileFilterType.Folder),
                        onFilesSelected = { files ->
                            if (files.isNotEmpty()) {
                                editedDevice = editedDevice.copy(path = files.last().path)
                                fileSimpleInfo = files.last()
                            }
                        }
                    )
                }
            }
        },
        confirmButton = {
            val isEnabled = when (editedDevice.connectionType) {
                DeviceConnectType.AUTO_CONNECT -> editedDevice.path.isNotEmpty()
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
