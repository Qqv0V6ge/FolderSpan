package com.folderspan.service.message

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.time.Clock

const val DEVICE_MESSAGE_MAX_BODY_BYTES = 1_048_576
const val DEVICE_MESSAGE_ID_MIN_LENGTH = 16
const val DEVICE_MESSAGE_ID_MAX_LENGTH = 128
const val DEVICE_MESSAGE_SHA256_HEX_LENGTH = 64
const val DEVICE_MESSAGE_TIMESTAMP_FUTURE_SKEW_MILLIS = 5L * 60L * 1_000L

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceMessageMetadata(
    @ProtoNumber(1) val messageId: String,
    @ProtoNumber(2) val sentAtEpochMillis: Long,
    @ProtoNumber(3) val utf8Length: Int,
    @ProtoNumber(4) val sha256: String,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceMessageReceipt(
    @ProtoNumber(1) val messageId: String,
    @ProtoNumber(2) val receivedAtEpochMillis: Long,
)

enum class DeviceMessageDirection {
    Incoming,
    Outgoing,
}

enum class DeviceMessageStatus {
    Sending,
    Delivered,
    Failed,
    Unconfirmed,
    Received,
}

enum class DeviceAttachmentStatus {
    Waiting,
    Viewed,
    Saving,
    Paused,
    Saved,
    Failed,
    Cancelled,
    Rejected,
    Unconfirmed,
}

enum class DeviceMessageKind { All, Text, Link, Image, File }

enum class DeviceHistoryStatus { All, Waiting, Active, Complete, Failed, Cancelled }

enum class DeviceHistoryPeriod(private val days: Int) {
    All(0), Today(1), Last7Days(7), Last30Days(30);

    fun sinceMillis(
        zone: TimeZone = TimeZone.currentSystemDefault(),
        today: LocalDate = Clock.System.now().toLocalDateTime(zone).date,
    ): Long = if (this == All) Long.MIN_VALUE else
        today.minus(days - 1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
}

data class DeviceHistoryRange(val start: LocalDateTime, val end: LocalDateTime) {
    fun millis(zone: TimeZone = TimeZone.currentSystemDefault()): LongRange? {
        val from = start.toInstant(zone)
        val through = end.toInstant(zone)
        // A clock change can skip a local time. Do not silently move the user's bounds.
        if (from > through || from.toLocalDateTime(zone) != start || through.toLocalDateTime(zone) != end) return null
        return from.toEpochMilliseconds()..(through.toEpochMilliseconds() + 59_999L)
    }
}

data class DeviceMessageFilter(
    val kind: DeviceMessageKind = DeviceMessageKind.All,
    val direction: DeviceMessageDirection? = null,
    val status: DeviceHistoryStatus = DeviceHistoryStatus.All,
    val period: DeviceHistoryPeriod = DeviceHistoryPeriod.All,
    val oldestFirst: Boolean = false,
    val timeRange: DeviceHistoryRange? = null,
)

data class DeviceAttachment(
    val batchId: String,
    val itemId: String,
    val name: String,
    val size: Long,
    val status: DeviceAttachmentStatus = DeviceAttachmentStatus.Waiting,
    val localPath: String? = null,
    val modifiedAtMillis: Long? = null,
    val sha256: String? = null,
    val taskKey: Long? = null,
    val bytesTransferred: Long = 0L,
    val sequence: Long = 0L,
)

data class DeviceStoredMessage(
    val localId: Long,
    val messageId: String,
    val peerDeviceId: String,
    val direction: DeviceMessageDirection,
    val body: String,
    val bodyUtf8Length: Int,
    val bodySha256: String,
    val sentAtMillis: Long,
    val receivedAtMillis: Long?,
    val status: DeviceMessageStatus,
    val isRead: Boolean,
    val createdAtMillis: Long,
    val attachment: DeviceAttachment? = null,
)

data class DeviceConversationSummary(
    val peerDeviceId: String,
    val lastMessageAtMillis: Long,
    val unreadCount: Long,
)

data class ValidatedDeviceMessage(
    val metadata: DeviceMessageMetadata,
    val bodyBytes: ByteArray,
    val body: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ValidatedDeviceMessage) return false
        return metadata == other.metadata && bodyBytes.contentEquals(other.bodyBytes) && body == other.body
    }

    override fun hashCode(): Int {
        var result = metadata.hashCode()
        result = 31 * result + bodyBytes.contentHashCode()
        result = 31 * result + body.hashCode()
        return result
    }
}
