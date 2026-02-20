package app.filemanager.notification

import app.filemanager.permission.PermissionAction
import app.filemanager.permission.PlatformPermission
import app.filemanager.ui.state.main.NotificationType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PermissionReminderNotificationTest {
    @Test
    fun buildPermissionReminderNotificationBuildsStableMetadata() {
        val missingPermissions = listOf(
            PlatformPermission(
                id = "notifications",
                action = PermissionAction.Request,
                title = "通知权限",
                description = ""
            ),
            PlatformPermission(
                id = "all_files_access",
                action = PermissionAction.OpenSettings,
                title = "所有文件访问",
                description = ""
            ),
            PlatformPermission(
                id = "notifications",
                action = PermissionAction.Request,
                title = "通知权限",
                description = ""
            )
        )

        val bundle = RequestNotificationFactory.buildPermissionReminderNotification(
            missingPermissions = missingPermissions,
            timestamp = 1000L,
            config = NotificationFactoryConfig(sendSystemNotification = false)
        )

        assertEquals("permission_reminder:all_files_access,notifications", bundle.requestId)
        assertEquals(NotificationType.Warning, bundle.notification.type)
        assertEquals("权限", bundle.notification.category)
        assertEquals(
            RequestNotificationFactory.KIND_PERMISSION_REMINDER,
            bundle.notification.metadata[RequestNotificationFactory.META_NOTIFICATION_KIND]
        )
        assertEquals(
            RequestNotificationFactory.OPEN_TARGET_PERMISSION_SETTINGS,
            bundle.notification.metadata[RequestNotificationFactory.META_OPEN_TARGET]
        )
        assertEquals(
            "all_files_access,notifications",
            bundle.notification.metadata[RequestNotificationFactory.META_MISSING_PERMISSION_IDS]
        )
        assertTrue(RequestNotificationFactory.isPermissionReminderMetadata(bundle.notification.metadata))
        assertTrue(bundle.notification.message.contains("所有文件访问"))
        assertNull(bundle.systemNotification)
    }

    @Test
    fun missingPermissionSignatureNormalizesAndSorts() {
        val signature = StartupPermissionReminderCoordinator.missingPermissionSignature(
            listOf(" notifications ", "all_files_access", "notifications", "")
        )

        assertEquals("all_files_access,notifications", signature)
    }

    @Test
    fun shouldPostReminderOnlyWhenSignatureChanges() {
        assertTrue(StartupPermissionReminderCoordinator.shouldPostReminder(previousSignature = null, currentSignature = "a"))
        assertFalse(StartupPermissionReminderCoordinator.shouldPostReminder(previousSignature = "a", currentSignature = "a"))
        assertFalse(StartupPermissionReminderCoordinator.shouldPostReminder(previousSignature = "a", currentSignature = " "))
    }
}
