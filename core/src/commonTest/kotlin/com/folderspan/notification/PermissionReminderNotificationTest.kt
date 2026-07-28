package com.folderspan.notification

import com.folderspan.permission.PermissionAction
import com.folderspan.permission.PlatformPermission
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.state.main.NotificationType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PermissionReminderNotificationTest : ChineseLocalizationTest() {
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
        assertTrue(bundle.notification.shouldShowInBell())
        assertFalse(bundle.notification.shouldShowInBanner())
        assertFalse(bundle.notification.displayOptions.sendSystemNotification)
        assertNull(bundle.systemNotification)
    }

    @Test
    fun buildDeviceConnectNotificationUsesProvidedDisplayOptions() {
        val bundle = RequestNotificationFactory.buildDeviceConnectNotification(
            deviceId = "device-1",
            deviceName = "测试设备",
            timestamp = 2000L,
            config = NotificationFactoryConfig(
                showInBell = true,
                showInBanner = true,
                sendSystemNotification = false
            )
        )

        assertTrue(bundle.notification.shouldShowInBell())
        assertTrue(bundle.notification.shouldShowInBanner())
        assertFalse(bundle.notification.displayOptions.sendSystemNotification)
        assertNull(bundle.systemNotification)
    }

    @Test
    fun buildCustomNotificationHonorsDisplayOverrides() {
        val bundle = RequestNotificationFactory.buildCustomNotification(
            kind = "sync_finished",
            title = "同步完成",
            message = "已完成 3 项同步任务",
            timestamp = 3000L,
            config = NotificationFactoryConfig(
                showInBell = false,
                showInBanner = true,
                sendSystemNotification = false
            )
        )

        assertFalse(bundle.notification.shouldShowInBell())
        assertTrue(bundle.notification.shouldShowInBanner())
        assertFalse(bundle.notification.displayOptions.sendSystemNotification)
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
