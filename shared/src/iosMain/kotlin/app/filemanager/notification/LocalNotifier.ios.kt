package app.filemanager.notification

import app.filemanager.notification.NotificationActionKeys
import app.filemanager.notification.RequestNotificationFactory.META_REQUEST_KIND
import app.filemanager.notification.RequestNotificationKind
import app.filemanager.utils.LogKit
import platform.Foundation.NSError
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionDestructive
import platform.UserNotifications.UNNotificationActionOptionForeground
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter

actual object LocalNotifier {
    private val center = UNUserNotificationCenter.currentNotificationCenter()
    private val clickListeners = mutableSetOf<NotificationClickListener>()
    private val pendingClicks = mutableListOf<NotificationPayload>()

    actual fun initialize(askPermissionOnStart: Boolean) {
        registerCategories()
        if (!askPermissionOnStart) return
        val options = UNAuthorizationOptionAlert or
            UNAuthorizationOptionSound or
            UNAuthorizationOptionBadge
        center.requestAuthorizationWithOptions(options) { _, error ->
            error?.let { item ->  logError("请求通知权限失败", item) }
        }
    }

    actual fun notify(
        id: Int,
        title: String,
        body: String,
        payloadData: NotificationPayload
    ): Boolean {
        val content = UNMutableNotificationContent().apply {
            setTitle(title)
            setBody(body)
            resolveCategory(payloadData)?.let { item ->  setCategoryIdentifier(item) }
            if (payloadData.isNotEmpty()) {
                @Suppress("UNCHECKED_CAST")
                setUserInfo(payloadData as Map<Any?, *>)
            }
        }
        val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(1.0, repeats = false)
        val request = UNNotificationRequest.requestWithIdentifier(id.toString(), content, trigger)
        center.addNotificationRequest(request) { error ->
            error?.let { item ->  logError("添加本地通知失败", item) }
        }
        return true
    }

    actual fun remove(id: Int) {
        val identifier = id.toString()
        center.removeDeliveredNotificationsWithIdentifiers(listOf(identifier))
        center.removePendingNotificationRequestsWithIdentifiers(listOf(identifier))
    }

    actual fun addClickListener(listener: NotificationClickListener) {
        clickListeners.add(listener)
        if (pendingClicks.isNotEmpty()) {
            val pending = pendingClicks.toList()
            pendingClicks.clear()
            pending.forEach { payload ->
                runCatching { listener(payload) }
            }
        }
    }

    private fun logError(message: String, error: NSError) {
        val details = error.localizedDescription
        LogKit.w("$message: $details")
    }

    fun dispatchClick(payload: NotificationPayload) {
        if (clickListeners.isEmpty()) {
            LogKit.d("iOS 通知点击未注册监听器")
            pendingClicks.add(payload)
            return
        }
        clickListeners.forEach { listener ->
            runCatching { listener(payload) }
        }
    }

    private fun registerCategories() {
        val approveAction = UNNotificationAction.actionWithIdentifier(
            NotificationActionKeys.ACTION_APPROVE,
            "同意",
            UNNotificationActionOptionForeground
        )
        val saveAction = UNNotificationAction.actionWithIdentifier(
            NotificationActionKeys.ACTION_SAVE,
            "保存",
            UNNotificationActionOptionForeground
        )
        val viewAction = UNNotificationAction.actionWithIdentifier(
            NotificationActionKeys.ACTION_VIEW,
            "查看",
            UNNotificationActionOptionForeground
        )
        val rejectAction = UNNotificationAction.actionWithIdentifier(
            NotificationActionKeys.ACTION_REJECT,
            "拒绝",
            UNNotificationActionOptionForeground or UNNotificationActionOptionDestructive
        )
        val deviceConnect = UNNotificationCategory.categoryWithIdentifier(
            CATEGORY_DEVICE_CONNECT,
            listOf(approveAction, rejectAction),
            emptyList<String>(),
            0u
        )
        val deviceShare = UNNotificationCategory.categoryWithIdentifier(
            CATEGORY_DEVICE_SHARE,
            listOf(saveAction, viewAction, rejectAction),
            emptyList<String>(),
            0u
        )
        val linkShare = UNNotificationCategory.categoryWithIdentifier(
            CATEGORY_LINK_SHARE,
            listOf(approveAction, rejectAction),
            emptyList<String>(),
            0u
        )
        val linkShareUpload = UNNotificationCategory.categoryWithIdentifier(
            CATEGORY_LINK_SHARE_UPLOAD,
            listOf(approveAction, rejectAction),
            emptyList<String>(),
            0u
        )
        center.setNotificationCategories(setOf(deviceConnect, deviceShare, linkShare, linkShareUpload))
    }

    private fun resolveCategory(payload: NotificationPayload): String? {
        val kind = payload[META_REQUEST_KIND]?.trim()?.let { kindValue ->
            runCatching { RequestNotificationKind.valueOf(kindValue) }.getOrNull()
        } ?: return null
        return when (kind) {
            RequestNotificationKind.DeviceConnect -> CATEGORY_DEVICE_CONNECT
            RequestNotificationKind.DeviceShare -> CATEGORY_DEVICE_SHARE
            RequestNotificationKind.LinkShare -> CATEGORY_LINK_SHARE
            RequestNotificationKind.LinkShareUpload -> CATEGORY_LINK_SHARE_UPLOAD
        }
    }
}

private const val CATEGORY_DEVICE_CONNECT = "device_connect_request"
private const val CATEGORY_DEVICE_SHARE = "device_share_request"
private const val CATEGORY_LINK_SHARE = "link_share_request"
private const val CATEGORY_LINK_SHARE_UPLOAD = "link_share_upload_request"
