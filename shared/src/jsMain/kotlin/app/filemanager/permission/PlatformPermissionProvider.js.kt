package app.filemanager.permission

import app.filemanager.notification.JsNotification

actual object PlatformPermissionProvider {
    actual fun permissions(): List<PlatformPermission> =
        if (isNotificationSupported()) {
            listOf(PlatformPermission(PermissionIds.Notifications, PermissionAction.Request))
        } else {
            emptyList()
        }

    actual suspend fun status(permission: PlatformPermission): PermissionStatus {
        return when (permission.id) {
            PermissionIds.Notifications -> {
                if (isNotificationSupported()) notificationStatus() else PermissionStatus.Unsupported
            }
            else -> PermissionStatus.Unsupported
        }
    }

    actual fun request(permission: PlatformPermission, onResult: (PermissionStatus) -> Unit) {
        if (permission.id != PermissionIds.Notifications || !isNotificationSupported()) {
            onResult(PermissionStatus.Unsupported)
            return
        }
        val currentStatus = notificationStatus()
        if (currentStatus != PermissionStatus.NotDetermined) {
            onResult(currentStatus)
            return
        }
        JsNotification.requestPermission().then(
            onFulfilled = { result ->
                onResult(result.toPermissionStatus())
            },
            onRejected = {
                onResult(PermissionStatus.Denied)
            }
        )
    }
}

private fun isNotificationSupported(): Boolean =
    js("typeof Notification !== 'undefined'") as Boolean

private fun notificationStatus(): PermissionStatus =
    JsNotification.permission.toPermissionStatus()

private fun String.toPermissionStatus(): PermissionStatus = when (this) {
    "granted" -> PermissionStatus.Granted
    "denied" -> PermissionStatus.Denied
    "default" -> PermissionStatus.NotDetermined
    else -> PermissionStatus.Unsupported
}
