@file:OptIn(ExperimentalTime::class)

package app.filemanager.extensions

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

fun Long.timestampToMonthDay(): String {
    val instant = Instant.fromEpochMilliseconds(this)
    val localDateTime = instant.toLocalDateTime(TimeZone.currentSystemDefault())
    val month = localDateTime.month.ordinal + 1
    val day = localDateTime.day
    return "${month}月${day}号"
}

fun Long.timestampToYearMonthDay(): String {
    val instant = Instant.fromEpochMilliseconds(this)
    val localDateTime = instant.toLocalDateTime(TimeZone.currentSystemDefault())
    return "${localDateTime.year}-${localDateTime.month.ordinal + 1}-${localDateTime.day}"
}

fun Long.timestampToHourMinute(): String {
    val instant = Instant.fromEpochMilliseconds(this)
    val localDateTime = instant.toLocalDateTime(TimeZone.currentSystemDefault())
    return "${localDateTime.hour}:${localDateTime.minute}"
}

fun Long.timestampToYMDHM(): String {
    val instant = Instant.fromEpochMilliseconds(this)
    val localDateTime = instant.toLocalDateTime(TimeZone.currentSystemDefault())
    return "${localDateTime.year.toString().padStart(2, '0')}-${
        (localDateTime.month.ordinal + 1).toString().padStart(2, '0')
    }-${localDateTime.day.toString().padStart(2, '0')} ${
        localDateTime.hour.toString().padStart(2, '0')
    }:${localDateTime.minute.toString().padStart(2, '0')}"
}

expect fun Long.timestampToSyncDate(): String

internal fun Long.timestampToSyncDateCommon(): String {
    val instant = Instant.fromEpochMilliseconds(this)
    val localDateTime = instant.toLocalDateTime(TimeZone.currentSystemDefault())
    return "${localDateTime.year.toString().padStart(2, '0')}-${
        (localDateTime.month.ordinal + 1).toString().padStart(2, '0')
    }-${localDateTime.day.toString().padStart(2, '0')} ${
        localDateTime.hour.toString().padStart(2, '0')
    }:${localDateTime.minute.toString().padStart(2, '0')}:${localDateTime.second.toString().padStart(2, '0')}"
}

fun Long.timestampToLocalDateTime(): LocalDateTime =
    Instant.fromEpochMilliseconds(this).toLocalDateTime(TimeZone.currentSystemDefault())

fun Long.formatFileSize(): String {
    return if (this < 1024) {
        "$this B"
    } else if (this < 1024 * 1024) {
        val kilobytes = this / 1024
        "$kilobytes KB"
    } else if (this < 1024 * 1024 * 1024) {
        val megabytes = this / (1024 * 1024)
        "$megabytes MB"
    } else {
        val gigabytes = this / (1024 * 1024 * 1024)
        "$gigabytes GB"
    }
}

fun Long.toBoolean(): Boolean = this != 0L

/**
 * 格式化连接时长
 * 将毫秒时间戳转换为可读的时长格式
 */
fun Long.formatConnectionDuration(): String {
    val duration = Clock.System.now().toEpochMilliseconds() - this
    val seconds = (duration / 1000) % 60
    val minutes = (duration / (1000 * 60)) % 60
    val hours = (duration / (1000 * 60 * 60)) % 24
    val days = duration / (1000 * 60 * 60 * 24)

    return when {
        days > 0 -> "${days}天${hours}小时"
        hours > 0 -> "${hours}小时${minutes}分钟"
        minutes > 0 -> "${minutes}分钟${seconds}秒"
        else -> "${seconds}秒"
    }
}

// Long → 百分比（已完成字节/总字节）
fun Long.formatPercent(totalBytes: Long): String {
    if (totalBytes <= 0L) return "100%"
    val p = (this.toDouble() / totalBytes.toDouble()) * 100.0
    return p.coerceIn(0.0, 100.0).toOneDecimal() + "%"
}

fun Long.formatBytes(): String = this.toDouble().formatBytes()

// Long(ms) → 时长 mm:ss 或 h:mm:ss
fun Long.formatDuration(): String {
    if (this < 0) return "--:--"
    var seconds = (this + 500) / 1000 // 四舍五入
    val h = seconds / 3600
    seconds %= 3600
    val m = seconds / 60
    val s = seconds % 60
    val mm = m.toString().padStart(2, '0')
    val ss = s.toString().padStart(2, '0')
    return if (h > 0) "$h:$mm:$ss" else "$mm:$ss"
}
