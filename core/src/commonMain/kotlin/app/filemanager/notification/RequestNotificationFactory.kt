package app.filemanager.notification

import app.filemanager.permission.PlatformPermission
import app.filemanager.ui.state.main.Notification
import app.filemanager.ui.state.main.NotificationDisplayOptions
import app.filemanager.ui.state.main.NotificationType
import kotlin.math.absoluteValue
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

enum class RequestNotificationKind {
    DeviceConnect,
    DeviceShare,
    LinkShare,
    LinkShareUpload
}

data class NotificationFactoryConfig(
    val showInBell: Boolean = true,
    val showInBanner: Boolean = false,
    val sendSystemNotification: Boolean = true
)

data class SystemNotificationPayload(
    val id: Int,
    val title: String,
    val body: String,
    val payloadData: Map<String, String>
)

data class RequestNotificationBundle(
    val requestId: String,
    val notification: Notification,
    val systemNotification: SystemNotificationPayload?
)

object RequestNotificationFactory {
    const val META_REQUEST_ID = "request_id"
    const val META_REQUEST_KIND = "request_kind"
    const val META_DEVICE_ID = "device_id"
    const val META_DEVICE_NAME = "device_name"
    const val META_NOTIFICATION_KIND = "notification_kind"
    const val META_OPEN_TARGET = "open_target"
    const val META_MISSING_PERMISSION_IDS = "missing_permission_ids"

    const val KIND_PERMISSION_REMINDER = "permission_reminder"
    const val OPEN_TARGET_PERMISSION_SETTINGS = "permission_settings"

    fun requestId(kind: RequestNotificationKind, deviceId: String): String {
        return "${kind.name}:$deviceId"
    }

    fun notificationIdFor(requestId: String): Long {
        return stableIntId(requestId).toLong()
    }

    fun systemNotificationIdFor(requestId: String): Int {
        return stableIntId(requestId)
    }

    fun permissionReminderRequestId(missingPermissionIds: List<String>): String {
        val normalized = missingPermissionIds
            .map { item -> item.trim() }
            .filter { item -> item.isNotEmpty() }
            .distinct()
            .sorted()
        return "permission_reminder:${normalized.joinToString(",")}"
    }

    fun isPermissionReminderMetadata(metadata: Map<String, String>): Boolean {
        return metadata[META_NOTIFICATION_KIND] == KIND_PERMISSION_REMINDER &&
            metadata[META_OPEN_TARGET] == OPEN_TARGET_PERMISSION_SETTINGS
    }

    @OptIn(ExperimentalTime::class)
    fun buildDeviceConnectNotification(
        deviceId: String,
        deviceName: String,
        timestamp: Long = Clock.System.now().toEpochMilliseconds(),
        config: NotificationFactoryConfig = NotificationFactoryConfig()
    ): RequestNotificationBundle {
        return buildRequestNotification(
            kind = RequestNotificationKind.DeviceConnect,
            deviceId = deviceId,
            deviceName = deviceName,
            title = "设备连接请求",
            message = "$deviceName 请求与您建立连接。",
            category = "设备",
            type = NotificationType.Info,
            timestamp = timestamp,
            config = config
        )
    }

    @OptIn(ExperimentalTime::class)
    fun buildDeviceShareNotification(
        deviceId: String,
        deviceName: String,
        timestamp: Long = Clock.System.now().toEpochMilliseconds(),
        config: NotificationFactoryConfig = NotificationFactoryConfig()
    ): RequestNotificationBundle {
        return buildRequestNotification(
            kind = RequestNotificationKind.DeviceShare,
            deviceId = deviceId,
            deviceName = deviceName,
            title = "设备分享请求",
            message = "$deviceName 请求向您发送文件或文件夹。",
            category = "分享",
            type = NotificationType.Info,
            timestamp = timestamp,
            config = config
        )
    }

    @OptIn(ExperimentalTime::class)
    fun buildLinkShareNotification(
        deviceId: String,
        deviceName: String,
        timestamp: Long = Clock.System.now().toEpochMilliseconds(),
        config: NotificationFactoryConfig = NotificationFactoryConfig()
    ): RequestNotificationBundle {
        return buildRequestNotification(
            kind = RequestNotificationKind.LinkShare,
            deviceId = deviceId,
            deviceName = deviceName,
            title = "链接访问请求",
            message = "$deviceName 请求通过链接访问分享内容。",
            category = "分享",
            type = NotificationType.Info,
            timestamp = timestamp,
            config = config
        )
    }

    @OptIn(ExperimentalTime::class)
    fun buildLinkShareUploadNotification(
        deviceId: String,
        deviceName: String,
        timestamp: Long = Clock.System.now().toEpochMilliseconds(),
        config: NotificationFactoryConfig = NotificationFactoryConfig()
    ): RequestNotificationBundle {
        return buildRequestNotification(
            kind = RequestNotificationKind.LinkShareUpload,
            deviceId = deviceId,
            deviceName = deviceName,
            title = "上传权限请求",
            message = "$deviceName 请求上传文件或文件夹。",
            category = "分享",
            type = NotificationType.Info,
            timestamp = timestamp,
            config = config
        )
    }

    @OptIn(ExperimentalTime::class)
    fun buildCustomNotification(
        kind: String,
        title: String,
        message: String,
        type: NotificationType = NotificationType.Info,
        category: String = "",
        metadata: Map<String, String> = emptyMap(),
        timestamp: Long = Clock.System.now().toEpochMilliseconds(),
        requestId: String = "custom:$kind:$timestamp",
        config: NotificationFactoryConfig = NotificationFactoryConfig()
    ): RequestNotificationBundle {
        val mergedMetadata = metadata + mapOf(
            META_NOTIFICATION_KIND to kind,
            META_REQUEST_ID to requestId
        )
        val displayOptions = config.toDisplayOptions()
        val notification = Notification(
            id = notificationIdFor(requestId),
            title = title,
            message = message,
            timestamp = timestamp,
            type = type,
            category = category,
            metadata = mergedMetadata,
            displayOptions = displayOptions
        )
        val systemNotification = if (displayOptions.sendSystemNotification) {
            SystemNotificationPayload(
                id = systemNotificationIdFor(requestId),
                title = title,
                body = message,
                payloadData = mergedMetadata + (META_REQUEST_ID to requestId)
            )
        } else null
        return RequestNotificationBundle(requestId, notification, systemNotification)
    }

    @OptIn(ExperimentalTime::class)
    fun buildPermissionReminderNotification(
        missingPermissions: List<PlatformPermission>,
        timestamp: Long = Clock.System.now().toEpochMilliseconds(),
        config: NotificationFactoryConfig = NotificationFactoryConfig()
    ): RequestNotificationBundle {
        val normalizedMissing = missingPermissions
            .distinctBy { item -> item.id }
            .sortedBy { item -> item.id }
        val missingIds = normalizedMissing.map { item -> item.id }
        val requestId = permissionReminderRequestId(missingIds)
        val metadata = mapOf(
            META_REQUEST_ID to requestId,
            META_NOTIFICATION_KIND to KIND_PERMISSION_REMINDER,
            META_OPEN_TARGET to OPEN_TARGET_PERMISSION_SETTINGS,
            META_MISSING_PERMISSION_IDS to missingIds.joinToString(",")
        )
        val displayOptions = config.toDisplayOptions()
        val notification = Notification(
            id = notificationIdFor(requestId),
            title = "权限提醒",
            message = buildPermissionReminderMessage(normalizedMissing),
            timestamp = timestamp,
            type = NotificationType.Warning,
            category = "权限",
            metadata = metadata,
            displayOptions = displayOptions
        )
        val systemNotification = if (displayOptions.sendSystemNotification) {
            SystemNotificationPayload(
                id = systemNotificationIdFor(requestId),
                title = notification.title,
                body = notification.message,
                payloadData = metadata
            )
        } else null
        return RequestNotificationBundle(requestId, notification, systemNotification)
    }

    private fun buildRequestNotification(
        kind: RequestNotificationKind,
        deviceId: String,
        deviceName: String,
        title: String,
        message: String,
        category: String,
        type: NotificationType,
        timestamp: Long,
        config: NotificationFactoryConfig
    ): RequestNotificationBundle {
        val requestId = requestId(kind, deviceId)
        val metadata = mapOf(
            META_REQUEST_ID to requestId,
            META_REQUEST_KIND to kind.name,
            META_DEVICE_ID to deviceId,
            META_DEVICE_NAME to deviceName,
            META_NOTIFICATION_KIND to kind.name
        )
        val displayOptions = config.toDisplayOptions()
        val notification = Notification(
            id = notificationIdFor(requestId),
            title = title,
            message = message,
            timestamp = timestamp,
            type = type,
            category = category,
            metadata = metadata,
            displayOptions = displayOptions
        )
        val systemNotification = if (displayOptions.sendSystemNotification) {
            SystemNotificationPayload(
                id = systemNotificationIdFor(requestId),
                title = title,
                body = message,
                payloadData = metadata
            )
        } else null
        return RequestNotificationBundle(requestId, notification, systemNotification)
    }

    private fun buildPermissionReminderMessage(missingPermissions: List<PlatformPermission>): String {
        val titles = missingPermissions
            .map { item -> item.title.ifBlank { item.id } }
            .filter { item -> item.isNotBlank() }
        if (titles.isEmpty()) {
            return "检测到部分权限未开启，部分功能可能受限。请前往权限设置处理。"
        }
        val preview = titles.take(3).joinToString("、")
        val suffix = if (titles.size > 3) "等 ${titles.size} 项权限" else "权限"
        return "检测到缺少 $preview$suffix，部分功能可能受限。请前往权限设置处理。"
    }

    private fun stableIntId(input: String): Int {
        val hash = input.hashCode()
        return if (hash == Int.MIN_VALUE) 0 else hash.absoluteValue
    }
}

private fun NotificationFactoryConfig.toDisplayOptions(
): NotificationDisplayOptions {
    return NotificationDisplayOptions(
        showInBell = showInBell,
        showInBanner = showInBanner,
        sendSystemNotification = sendSystemNotification
    )
}
