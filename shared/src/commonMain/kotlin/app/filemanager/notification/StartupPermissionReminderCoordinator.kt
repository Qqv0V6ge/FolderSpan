package app.filemanager.notification

import app.filemanager.permission.PermissionAction
import app.filemanager.permission.PermissionIds
import app.filemanager.permission.PermissionStatus
import app.filemanager.permission.PlatformPermission
import app.filemanager.permission.PlatformPermissionProvider
import app.filemanager.ui.state.main.NotificationState

object StartupPermissionReminderCoordinator {
    private var lastMissingSignature: String? = null

    suspend fun evaluateAndNotify(notificationState: NotificationState) {
        val missingPermissions = resolveMissingPermissions()
        val currentSignature = missingPermissionSignature(missingPermissions.map { item -> item.id })

        if (currentSignature.isEmpty()) {
            lastMissingSignature = null
            return
        }
        if (!shouldPostReminder(lastMissingSignature, currentSignature)) {
            return
        }
        lastMissingSignature = currentSignature

        val sendSystemNotification = missingPermissions.none { item -> item.id == PermissionIds.Notifications }
        val bundle = RequestNotificationFactory.buildPermissionReminderNotification(
            missingPermissions = missingPermissions,
            config = NotificationFactoryConfig(sendSystemNotification = sendSystemNotification)
        )
        RequestNotificationDispatcher.post(notificationState, bundle)
    }

    internal fun shouldPostReminder(previousSignature: String?, currentSignature: String): Boolean {
        if (currentSignature.isBlank()) return false
        return previousSignature != currentSignature
    }

    internal fun missingPermissionSignature(permissionIds: List<String>): String {
        return permissionIds
            .map { item -> item.trim() }
            .filter { item -> item.isNotEmpty() }
            .distinct()
            .sorted()
            .joinToString(",")
    }

    private suspend fun resolveMissingPermissions(): List<PlatformPermission> {
        val permissions = PlatformPermissionProvider.permissions()
        if (permissions.isEmpty()) {
            return emptyList()
        }

        return permissions.filter { permission ->
            if (permission.action == PermissionAction.None) {
                return@filter false
            }
            val status = runCatching { PlatformPermissionProvider.status(permission) }
                .getOrElse { PermissionStatus.Unsupported }
            status == PermissionStatus.Denied || status == PermissionStatus.NotDetermined
        }
    }
}
