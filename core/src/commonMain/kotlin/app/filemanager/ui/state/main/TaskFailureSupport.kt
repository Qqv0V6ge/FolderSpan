package app.filemanager.ui.state.main

import app.filemanager.exception.AuthorityException
import app.filemanager.exception.TimeoutException
import io.ktor.client.plugins.*
import kotlinx.coroutines.CancellationException

internal open class TaskEndpointUnavailableException(
    message: String,
) : IllegalStateException(message)

internal class DeviceEndpointUnavailableException(
    message: String,
) : TaskEndpointUnavailableException(message)

internal class ShareSessionUnavailableException(
    message: String = "共享会话已失效",
) : TaskEndpointUnavailableException(message)

internal fun Throwable?.isTaskLevelTransferFailure(): Boolean {
    var current = this
    while (current != null) {
        if (current is TaskEndpointUnavailableException) return true
        current = current.cause
    }
    return false
}

internal fun buildBatchTaskFailureMessage(
    operation: String,
    failureCount: Int,
    firstFailedPath: String?,
    firstError: String?,
): String {
    val normalizedCount = failureCount.coerceAtLeast(1)
    val normalizedPath = firstFailedPath?.trim().orEmpty()
    val normalizedError = firstError?.toExplicitPermissionFailureMessage()?.trim().orEmpty()
    return buildString {
        append("批量")
        append(operation)
        append("部分失败：")
        append(normalizedCount)
        append(" 个条目失败")
        if (normalizedPath.isNotEmpty()) {
            append("；首个失败项：")
            append(normalizedPath)
        }
        if (normalizedError.isNotEmpty()) {
            append("；错误：")
            append(normalizedError)
        }
    }
}

internal fun Throwable?.toTaskFailureMessage(fallback: String): String {
    val defaultMessage = fallback.ifBlank { "操作失败" }
    return when (this) {
        is CancellationException -> message?.takeIf { it.isNotBlank() } ?: "任务已取消"
        is DeviceEndpointUnavailableException -> "设备离线"
        is TaskEndpointUnavailableException -> message?.takeIf { it.isNotBlank() } ?: defaultMessage
        is HttpRequestTimeoutException -> "请求超时，请检查连接状态"
        is TimeoutException -> message.takeIf { !it.isNullOrBlank() } ?: "请求超时，请检查连接状态"
        is AuthorityException -> (message?.takeIf { it.isNotBlank() } ?: "没有权限")
            .toExplicitPermissionFailureMessage()
        else -> (this?.message?.takeIf { it.isNotBlank() } ?: defaultMessage)
            .toExplicitPermissionFailureMessage()
    }
}

internal fun String?.toExplicitPermissionFailureMessage(): String {
    val normalized = this?.trim().orEmpty()
    if (normalized.isBlank()) return normalized
    if (!normalized.isPermissionFailureMessage()) return normalized
    if (normalized.startsWith("权限不足")) return normalized

    val reason = normalized.trimEnd('。', '.', '；', ';')
    return "权限不足：$reason。请检查远端设备授权或系统文件权限。"
}

private fun String.isPermissionFailureMessage(): Boolean {
    return contains("没有权限") ||
        contains("权限不足") ||
        contains("AccessDeniedException") ||
        contains("Permission denied", ignoreCase = true) ||
        contains("Operation not permitted", ignoreCase = true) ||
        contains("Read-only file system", ignoreCase = true)
}

internal fun TaskState.resolveTaskFailureMessage(
    task: Task,
    preferredPath: String? = null,
    error: Throwable? = null,
    fallback: String,
): String {
    val meaningful = preferredPath?.let { path -> getMeaningfulResult(task, path) } ?: getMeaningfulResult(task)
    return error.toTaskFailureMessage(meaningful ?: fallback)
}

fun shouldHideTaskResultPath(message: String): Boolean {
    val normalized = message.trim()
    return normalized.isNotEmpty() && (normalized == "设备离线" ||
            normalized == "任务已取消" ||
            normalized.startsWith("请求超时") ||
            normalized.endsWith("已断开连接") ||
            normalized.endsWith("共享会话已失效"))
}

fun normalizeTaskResultDisplay(path: String, message: String): Pair<String, String> {
    val normalizedPath = path.trim()
    val normalizedMessage = normalizeRepeatedTaskResultMessage(normalizedPath, message.trim())
    return if (normalizedPath.isNotEmpty() && shouldHideTaskResultPath(normalizedMessage)) {
        "" to normalizedMessage
    } else {
        normalizedPath to normalizedMessage
    }
}

private fun normalizeRepeatedTaskResultMessage(path: String, message: String): String {
    val packingPrefix = "正在打包"
    if (!message.startsWith(packingPrefix)) return message
    val packedPath = message.removePrefix(packingPrefix).trim()
    return if (packedPath.isNotEmpty()) packingPrefix else message
}

fun formatTaskResultDisplay(path: String, message: String): String {
    val (displayPath, displayMessage) = normalizeTaskResultDisplay(path, message)
    return if (displayPath.isNotEmpty()) {
        "$displayPath: $displayMessage"
    } else {
        displayMessage
    }
}

internal fun String.isTransientTaskResultMessage(): Boolean {
    val message = trim()
    if (message.isEmpty()) return true
    val transientPrefixes = listOf(
        "开始",
        "正在",
        "复制进度",
        "上传进度",
        "下载进度",
        "传输进度",
        "长流下载降级",
        "暂停请求",
        "已暂停",
        "正在请求远端",
        "正在设备内复制",
        "已恢复",
        "远端暂停请求失败",
        "远端继续请求失败",
        "正在替换",
        "重试中",
        "复制完成",
        "同步完成",
    )
    return transientPrefixes.any { prefix -> message.startsWith(prefix) }
}
