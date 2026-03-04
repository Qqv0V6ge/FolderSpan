package app.filemanager.ui.components.dialog

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import app.filemanager.db.Device as DatabaseDevice

@Composable
fun DisconnectDeviceDialog(
    selectedDevice: DatabaseDevice,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认断开连接") },
        text = { Text("确定要断开与设备 \"${selectedDevice.name}\" 的连接吗？") },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("断开连接")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
fun DisconnectAllDevicesDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("确认断开所有连接") },
        text = { Text("确定要断开与所有设备的连接吗？") },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("断开所有连接")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
