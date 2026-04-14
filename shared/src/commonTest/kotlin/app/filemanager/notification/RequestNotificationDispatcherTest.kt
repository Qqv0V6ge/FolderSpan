package app.filemanager.notification

import app.filemanager.ui.state.main.NotificationState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RequestNotificationDispatcherTest {
    @Test
    fun postTreatsVisibleInAppNotificationAsDelivered() {
        val notificationState = NotificationState()
        val bundle = RequestNotificationFactory.buildDeviceConnectNotification(
            deviceId = "device-1",
            deviceName = "测试设备",
            timestamp = 1000L,
            config = NotificationFactoryConfig(
                showInBell = true,
                showInBanner = false,
                sendSystemNotification = false
            )
        )

        val result = RequestNotificationDispatcher.post(notificationState, bundle)

        assertTrue(result.inAppStored)
        assertTrue(result.inAppVisible)
        assertFalse(result.systemNotificationRequested)
        assertFalse(result.systemNotificationSuppressed)
        assertFalse(result.systemNotificationPosted)
        assertTrue(result.hasDeliveredNotification())
        assertFalse(result.needsFallbackHandling())
        val stored = notificationState.findByRequestId(bundle.requestId)
        assertNotNull(stored)
        assertEquals(bundle.notification.id, stored.id)
    }

    @Test
    fun postSuppressesSystemNotificationWhenInAppNotificationIsVisible() {
        val notificationState = NotificationState()
        val bundle = RequestNotificationFactory.buildDeviceConnectNotification(
            deviceId = "device-2",
            deviceName = "测试设备 2",
            timestamp = 1500L,
            config = NotificationFactoryConfig(
                showInBell = true,
                showInBanner = true,
                sendSystemNotification = true
            )
        )

        val result = RequestNotificationDispatcher.post(notificationState, bundle)

        assertTrue(result.inAppStored)
        assertTrue(result.inAppVisible)
        assertTrue(result.systemNotificationRequested)
        assertTrue(result.systemNotificationSuppressed)
        assertFalse(result.systemNotificationPosted)
        assertTrue(result.hasDeliveredNotification())
        assertFalse(result.needsFallbackHandling())
    }

    @Test
    fun postTreatsHiddenInAppNotificationWithoutSystemDeliveryAsUndelivered() {
        val notificationState = NotificationState()
        val bundle = RequestNotificationFactory.buildCustomNotification(
            kind = "background_only",
            title = "后台事件",
            message = "这条通知不会显示在应用内，也不会发送系统通知",
            timestamp = 2000L,
            config = NotificationFactoryConfig(
                showInBell = false,
                showInBanner = false,
                sendSystemNotification = false
            )
        )

        val result = RequestNotificationDispatcher.post(notificationState, bundle)

        assertTrue(result.inAppStored)
        assertFalse(result.inAppVisible)
        assertFalse(result.systemNotificationRequested)
        assertFalse(result.systemNotificationSuppressed)
        assertFalse(result.systemNotificationPosted)
        assertFalse(result.hasDeliveredNotification())
        assertTrue(result.needsFallbackHandling())
        val stored = notificationState.findByRequestId(bundle.requestId)
        assertNotNull(stored)
        assertEquals(bundle.notification.id, stored.id)
    }
}
