package app.filemanager.ui.state.main

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.graphics.vector.ImageVector
import app.filemanager.notification.RequestNotificationFactory
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@Serializable
enum class NotificationType {
    Info,
    Warning,
    Error,
    Success,
    Promotion
}

@OptIn(ExperimentalSerializationApi::class, ExperimentalTime::class)
@Serializable
data class Notification(
    @ProtoNumber(1) val id: Long,
    @ProtoNumber(2) val title: String,
    @ProtoNumber(3) val message: String,
    @ProtoNumber(4) val isRead: Boolean = false,
    @ProtoNumber(5) val timestamp: Long = Clock.System.now().toEpochMilliseconds(),
    @ProtoNumber(6) val type: NotificationType = NotificationType.Info,
    @ProtoNumber(7) val category: String = "",
    @ProtoNumber(8) val metadata: Map<String, String> = emptyMap()
) {
    fun getIcon(): ImageVector = when (type) {
        NotificationType.Info -> Icons.Default.Info
        NotificationType.Warning -> Icons.Default.Warning
        NotificationType.Error -> Icons.Default.Error
        NotificationType.Success -> Icons.Default.CheckCircle
        NotificationType.Promotion -> Icons.Default.Campaign
    }
}

class NotificationState {
    private val notificationList = mutableStateListOf<Notification>()
//        .apply {
//        addAll(initialNotifications())
//    }

    var ignoredBannerIds by mutableStateOf(setOf<Long>())
        private set

    val notifications: SnapshotStateList<Notification>
        get() = notificationList

    var revision by mutableStateOf(0L)
        private set

    var pendingOpenRequestId by mutableStateOf<String?>(null)
        private set

    fun requestOpenRequestId(requestId: String) {
        pendingOpenRequestId = requestId
    }

    fun consumePendingOpenRequestId(requestId: String) {
        if (pendingOpenRequestId == requestId) {
            pendingOpenRequestId = null
        }
    }

    fun markAllAsRead() {
        var changed = false
        for (index in notificationList.indices) {
            val item = notificationList[index]
            if (!item.isRead) {
                notificationList[index] = item.copy(isRead = true)
                changed = true
            }
        }
        if (changed) incrementRevision()
    }

    fun markMultipleAsRead(ids: Set<Long>) {
        updateReadState(ids, true)
    }

    fun markMultipleAsUnread(ids: Set<Long>) {
        updateReadState(ids, false)
    }

    fun deleteMultiple(ids: Set<Long>) {
        if (ids.isEmpty()) return
        if (notificationList.removeAll { item ->  item.id in ids }) {
            incrementRevision()
        }
    }

    fun markAsRead(id: Long) {
        updateSingle(id) { current ->
            if (current.isRead) current else current.copy(isRead = true)
        }
    }

    fun markAsUnread(id: Long) {
        updateSingle(id) { current ->
            if (!current.isRead) current else current.copy(isRead = false)
        }
    }

    fun delete(id: Long) {
        if (notificationList.removeAll { item ->  item.id == id }) {
            incrementRevision()
        }
    }

    private fun updateReadState(ids: Set<Long>, isRead: Boolean) {
        if (ids.isEmpty()) return
        var changed = false
        for (index in notificationList.indices) {
            val item = notificationList[index]
            if (item.id in ids && item.isRead != isRead) {
                notificationList[index] = item.copy(isRead = isRead)
                changed = true
            }
        }
        if (changed) incrementRevision()
    }

    private inline fun updateSingle(id: Long, transform: (Notification) -> Notification) {
        val index = notificationList.indexOfFirst { item ->  item.id == id }
        if (index < 0) return
        val current = notificationList[index]
        val updated = transform(current)
        if (updated != current) {
            notificationList[index] = updated
            incrementRevision()
        }
    }

    private fun incrementRevision() {
        revision += 1
    }

    fun upsert(notification: Notification) {
        val index = notificationList.indexOfFirst { item ->  item.id == notification.id }
        if (index >= 0) {
            if (notificationList[index] != notification) {
                notificationList[index] = notification
                incrementRevision()
            }
            return
        }
        notificationList.add(0, notification)
        incrementRevision()
    }

    fun removeByRequestId(requestId: String) {
        val targetId = RequestNotificationFactory.notificationIdFor(requestId)
        delete(targetId)
    }

    fun findByRequestId(requestId: String): Notification? {
        val targetId = RequestNotificationFactory.notificationIdFor(requestId)
        return notificationList.firstOrNull { item ->  item.id == targetId }
    }

    fun ignoreBanner(id: Long) {
        ignoredBannerIds = ignoredBannerIds + id
    }

    fun pruneIgnoredBanners(validIds: Set<Long>) {
        ignoredBannerIds = ignoredBannerIds.intersect(validIds)
    }
}

@OptIn(ExperimentalTime::class)
private fun initialNotifications(): List<Notification> {
    val now = Clock.System.now().toEpochMilliseconds()
    return listOf(
        Notification(
            id = Random.nextLong(),
            title = "系统扫描完成",
            message = "云端同步目录扫描完成，共发现 3 个新文件。",
            isRead = false,
            timestamp = now - 5 * 60_000,
            type = NotificationType.Success,
            category = "系统"
        ),
        Notification(
            id = Random.nextLong(),
            title = "存储空间不足",
            message = "设备主存储仅剩余 2.1 GB，请及时清理不必要的文件。",
            isRead = false,
            timestamp = now - 35 * 60_000,
            type = NotificationType.Warning,
            category = "存储",
            metadata = mapOf("可用空间" to "2.1 GB", "总空间" to "128 GB")
        ),
        Notification(
            id = Random.nextLong(),
            title = "删除失败",
            message = "无法删除受保护的系统文件，请检查权限后重试。",
            isRead = true,
            timestamp = now - 2 * 3_600_000,
            type = NotificationType.Error,
            category = "任务"
        ),
        Notification(
            id = Random.nextLong(),
            title = "新分享邀请",
            message = "Alice 邀请你访问共享目录 /team/design。",
            isRead = false,
            timestamp = now - 6 * 3_600_000,
            type = NotificationType.Promotion,
            category = "分享",
            metadata = mapOf("邀请人" to "Alice", "目录" to "/team/design")
        ),
        Notification(
            id = Random.nextLong(),
            title = "同步完成",
            message = "《会议纪要.pdf》已成功同步至所有设备。",
            isRead = true,
            timestamp = now - 24 * 3_600_000,
            type = NotificationType.Success,
            category = "同步"
        ),
        Notification(
            id = Random.nextLong(),
            title = "账户安全提醒",
            message = "检测到新的登录地点：上海，中国。如果不是你本人操作，请立即修改密码。",
            isRead = false,
            timestamp = now - 3 * 86_400_000,
            type = NotificationType.Info,
            category = "安全",
            metadata = mapOf("IP" to "203.0.113.42", "位置" to "上海，中国")
        )
    )
}
