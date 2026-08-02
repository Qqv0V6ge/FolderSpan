package com.folderspan.service.network

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable

internal data class BoundedResponseText(
    val text: String,
    val byteCount: Long,
)

internal data class BoundedResponseBytes(
    val bytes: ByteArray,
    val byteCount: Long,
)

internal suspend fun HttpResponse.readBoundedBytes(
    maxBytes: Long = NetworkSecurityDefaults.networkWork.maxResponseBytes,
): BoundedResponseBytes {
    require(maxBytes in 1..Int.MAX_VALUE.toLong())
    val declaredLength = responseContentLength()
    declaredLength?.let { declared ->
        if (declared > maxBytes) {
            throw SecurityBoundaryException(
                code = "RESPONSE_BYTES",
                message = "Remote response exceeds the configured byte limit",
            )
        }
    }

    val channel = bodyAsChannel()
    val maximum = maxBytes.toInt()
    var bytes = ByteArray(
        declaredLength
            ?.coerceAtLeast(1L)
            ?.toInt()
            ?: minOf(64 * 1024, maximum)
    )
    val overflowProbe = ByteArray(1)
    var total = 0
    while (!channel.isClosedForRead) {
        if (total == bytes.size) {
            if (total == maximum) {
                val overflowRead = channel.readAvailable(overflowProbe, 0, 1)
                if (overflowRead < 0) break
                if (overflowRead == 0) continue
                throw SecurityBoundaryException(
                    code = "RESPONSE_BYTES",
                    message = "Remote response exceeds the configured byte limit",
                )
            }
            val nextCapacity = minOf(
                maximum.toLong(),
                maxOf(bytes.size.toLong() + 1L, bytes.size.toLong() * 2L),
            ).toInt()
            bytes = bytes.copyOf(nextCapacity)
        }
        val read = channel.readAvailable(bytes, total, bytes.size - total)
        if (read < 0) break
        if (read == 0) continue
        total += read
    }

    return BoundedResponseBytes(
        bytes = if (total == bytes.size) bytes else bytes.copyOf(total),
        byteCount = total.toLong(),
    )
}

internal suspend fun HttpResponse.readBoundedText(
    maxBytes: Long = NetworkSecurityDefaults.networkWork.maxResponseBytes,
): BoundedResponseText {
    val response = readBoundedBytes(maxBytes)
    return BoundedResponseText(
        text = response.bytes.decodeToString(throwOnInvalidSequence = true),
        byteCount = response.byteCount,
    )
}

suspend fun HttpResponse.readSecurityBoundedText(
    maxBytes: Long = NetworkSecurityDefaults.networkWork.maxResponseBytes,
): String = readBoundedText(maxBytes).text

private fun HttpResponse.responseContentLength(): Long? {
    return headers[HttpHeaders.ContentLength]?.trim()?.toLongOrNull()?.takeIf { it >= 0L }
}
