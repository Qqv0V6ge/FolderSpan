package app.filemanager.ui.components.dialog

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.filemanager.service.data.SocketDevice
import app.filemanager.ui.state.main.HttpDeviceConnectionFailure

private const val SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE = "服务端证书指纹不匹配"

data class DeviceConnectionFailureDialogState(
    val title: String,
    val message: String,
    val confirmText: String = "知道了"
)

internal fun buildHttpDeviceConnectionFailureDialogOrNull(
    device: SocketDevice,
    error: Throwable,
): DeviceConnectionFailureDialogState? {
    if (!error.containsMessage(SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE)) return null

    val deviceName = device.name.ifBlank { "未知设备" }
    val endpoint = if (device.host.isBlank()) {
        "未知地址"
    } else {
        "${device.host}:${device.httpsPort}"
    }
    return DeviceConnectionFailureDialogState(
        title = "设备身份验证失败",
        message = "无法连接「$deviceName」（$endpoint）：$SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE。" +
            "请确认对方设备可信后重新扫描或重新添加设备。"
    )
}

private fun Throwable.containsMessage(expected: String): Boolean {
    var current: Throwable? = this
    while (current != null) {
        if (current.message?.contains(expected) == true) return true
        current = current.cause
    }
    return false
}

@Composable
fun HttpDeviceConnectionFailureDialog(
    failure: HttpDeviceConnectionFailure,
    onDismiss: () -> Unit,
) {
    val dialog = buildHttpDeviceConnectionFailureDialogOrNull(failure.device, failure.error)
    if (dialog == null) {
        LaunchedEffect(failure) {
            onDismiss()
        }
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialog.title) },
        text = { Text(dialog.message) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(dialog.confirmText)
            }
        }
    )
}
