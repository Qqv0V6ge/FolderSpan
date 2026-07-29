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

internal suspend fun HttpResponse.readBoundedText(
    maxBytes: Long = NetworkSecurityDefaults.networkWork.maxResponseBytes,
): BoundedResponseText {
    require(maxBytes in 1..Int.MAX_VALUE.toLong())
    responseContentLength()?.let { declared ->
        if (declared > maxBytes) {
            throw SecurityBoundaryException(
                code = "RESPONSE_BYTES",
                message = "Remote response exceeds the configured byte limit",
            )
        }
    }

    val channel = bodyAsChannel()
    val buffer = ByteArray(64 * 1024)
    val chunks = mutableListOf<ByteArray>()
    var total = 0L
    while (!channel.isClosedForRead) {
        val read = channel.readAvailable(buffer, 0, buffer.size)
        if (read < 0) break
        if (read == 0) continue
        if (read.toLong() > maxBytes - total) {
            throw SecurityBoundaryException(
                code = "RESPONSE_BYTES",
                message = "Remote response exceeds the configured byte limit",
            )
        }
        chunks += buffer.copyOf(read)
        total += read
    }

    val bytes = ByteArray(total.toInt())
    var offset = 0
    chunks.forEach { chunk ->
        chunk.copyInto(bytes, offset)
        offset += chunk.size
    }
    return BoundedResponseText(
        text = bytes.decodeToString(throwOnInvalidSequence = true),
        byteCount = total,
    )
}

private fun HttpResponse.responseContentLength(): Long? {
    return headers[HttpHeaders.ContentLength]?.trim()?.toLongOrNull()?.takeIf { it >= 0L }
}
