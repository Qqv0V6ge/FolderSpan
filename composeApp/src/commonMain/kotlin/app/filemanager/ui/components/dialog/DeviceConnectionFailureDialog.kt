package app.filemanager.ui.components.dialog

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.tls.DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import app.filemanager.service.http.tls.SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import app.filemanager.service.http.tls.containsMessage
import app.filemanager.ui.state.main.HttpDeviceConnectionFailure

enum class DeviceConnectionFailureDialogAction {
    Dismiss,
    TrustNewCertificate,
}

data class DeviceConnectionFailureDialogState(
    val title: String,
    val message: String,
    val confirmText: String = "知道了",
    val dismissText: String? = null,
    val confirmAction: DeviceConnectionFailureDialogAction = DeviceConnectionFailureDialogAction.Dismiss,
)

internal fun buildHttpDeviceConnectionFailureDialogOrNull(
    device: SocketDevice,
    error: Throwable,
): DeviceConnectionFailureDialogState? {
    val deviceName = device.name.ifBlank { "未知设备" }
    val endpoint = if (device.host.isBlank()) {
        "未知地址"
    } else {
        "${device.host}:${device.httpsPort}"
    }
    if (error.containsMessage(DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE)) {
        return DeviceConnectionFailureDialogState(
            title = "设备身份验证失败",
            message = "无法连接「$deviceName」（$endpoint）：设备证书指纹已变更。" +
                "请确认这是同一台可信设备后再信任新证书并重新连接。",
            confirmText = "信任并连接",
            dismissText = "取消",
            confirmAction = DeviceConnectionFailureDialogAction.TrustNewCertificate,
        )
    }

    if (!error.containsMessage(SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE)) return null

    return DeviceConnectionFailureDialogState(
        title = "设备身份验证失败",
        message = "无法连接「$deviceName」（$endpoint）：$SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE。" +
            "请确认对方设备可信后重新扫描或重新添加设备。"
    )
}

@Composable
fun HttpDeviceConnectionFailureDialog(
    failure: HttpDeviceConnectionFailure,
    onDismiss: () -> Unit,
    onTrustNewCertificate: () -> Unit,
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
            val onConfirm = when (dialog.confirmAction) {
                DeviceConnectionFailureDialogAction.Dismiss -> onDismiss
                DeviceConnectionFailureDialogAction.TrustNewCertificate -> onTrustNewCertificate
            }
            TextButton(onClick = onConfirm) {
                Text(dialog.confirmText)
            }
        },
        dismissButton = dialog.dismissText?.let { dismissText ->
            {
                TextButton(onClick = onDismiss) {
                    Text(dismissText)
                }
            }
        },
    )
}
