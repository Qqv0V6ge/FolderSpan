package app.filemanager.ui.notification

import app.filemanager.notification.RequestNotificationFactory
import app.filemanager.notification.RequestNotificationKind
import app.filemanager.ui.state.main.Notification

data class RequestNotificationInfo(
    val requestId: String,
    val kind: RequestNotificationKind,
    val deviceId: String,
    val deviceName: String
)

fun Notification.toRequestInfo(): RequestNotificationInfo? {
    val requestId = metadata[RequestNotificationFactory.META_REQUEST_ID] ?: return null
    val kindName = metadata[RequestNotificationFactory.META_REQUEST_KIND] ?: return null
    val kind = runCatching { RequestNotificationKind.valueOf(kindName) }.getOrNull() ?: return null
    val deviceId = metadata[RequestNotificationFactory.META_DEVICE_ID] ?: return null
    val deviceName = metadata[RequestNotificationFactory.META_DEVICE_NAME] ?: deviceId
    return RequestNotificationInfo(requestId, kind, deviceId, deviceName)
}

fun Notification.isRequestNotification(): Boolean = toRequestInfo() != null
