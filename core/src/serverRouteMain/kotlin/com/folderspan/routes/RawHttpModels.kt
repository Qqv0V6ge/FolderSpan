package com.folderspan.routes

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class RawHttpRequest(
    val method: String,
    val path: String,
    val protocolVersion: String = "HTTP/1.1",
    val queryParameters: Map<String, String> = emptyMap(),
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray = byteArrayOf(),
    val bodyReader: RawHttpRequestBodyReader? = null,
    val remoteHost: String? = null,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    suspend fun discardUnreadBody(): Boolean {
        val reader = bodyReader ?: return true
        return runCatching {
            reader.discard()
            true
        }.getOrDefault(false)
    }
}

internal enum class RawHttpRouteClass {
    Control,
    Data,
}

interface RawHttpRequestBodyReader {
    val contentLength: Long
    val remainingBytes: Long
    suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int
    suspend fun discard()
}

internal fun RawHttpRequest.routeClass(): RawHttpRouteClass = classifyRawHttpRoute(path)

internal fun classifyRawHttpRoute(path: String): RawHttpRouteClass {
    return if (path in DATA_ROUTES) RawHttpRouteClass.Data else RawHttpRouteClass.Control
}

internal fun shouldUseLargeRawHttpRequestBodyLimit(path: String): Boolean {
    return path in STREAMING_REQUEST_BODY_ROUTES
}

internal fun rawHttpRequestBodyLimitBytes(path: String): Long {
    val budget = NetworkSecurityDefaults.networkWork
    return when {
        path in STREAMING_REQUEST_BODY_ROUTES -> budget.maxRequestBodyBytes
        path in DATA_ROUTES -> budget.maxBufferedBodyBytes
        else -> budget.maxPreAuthBodyBytes
    }
}

internal fun rawHttpChunkedBodyLimitBytes(path: String): Long {
    val budget = NetworkSecurityDefaults.networkWork
    return minOf(rawHttpRequestBodyLimitBytes(path), budget.maxBufferedBodyBytes)
}

internal fun checkedRawHttpChunkedBodySize(
    totalBytes: Long,
    chunkBytes: Long,
    maxBytes: Long,
): Long {
    if (
        totalBytes < 0L ||
        chunkBytes < 0L ||
        chunkBytes > Int.MAX_VALUE ||
        maxBytes < 0L ||
        totalBytes > maxBytes ||
        chunkBytes > maxBytes - totalBytes
    ) {
        throw SecurityBoundaryException(
            code = "BUFFERED_BODY_BYTES",
            message = "Chunked request body exceeds the configured byte limit",
        )
    }
    return totalBytes + chunkBytes
}

internal fun shouldStreamRawHttpRequestBody(
    path: String,
    contentLength: Long,
    isChunked: Boolean,
): Boolean {
    return path in STREAMING_REQUEST_BODY_ROUTES &&
        contentLength > 0L &&
        !isChunked
}

internal fun RawHttpRequest.shouldKeepAliveConnection(
    dataKeepAliveEnabled: Boolean = true,
): Boolean {
    if (!dataKeepAliveEnabled && routeClass() == RawHttpRouteClass.Data) return false
    val connectionTokens = header("connection")
        ?.split(",")
        ?.map { item -> item.trim().lowercase() }
        .orEmpty()
    return "close" !in connectionTokens && (protocolVersion.equals("HTTP/1.1", ignoreCase = true) || "keep-alive" in connectionTokens)
}

internal class RawHttpRouteCapacity(
    maxControlRequests: Int,
    maxDataRequests: Int,
    maxIdleDataKeepAliveConnections: Int,
) {
    private val controlSemaphore = Semaphore(maxControlRequests.coerceAtLeast(1))
    private val dataSemaphore = Semaphore(maxDataRequests.coerceAtLeast(1))
    private val maxIdleDataKeepAliveConnections = maxIdleDataKeepAliveConnections.coerceAtLeast(0)
    private val idleDataKeepAliveSemaphore = Semaphore(this.maxIdleDataKeepAliveConnections.coerceAtLeast(1))

    suspend fun <T> withAdmittedRequestOrNull(routeClass: RawHttpRouteClass, block: suspend () -> T): T? {
        if (routeClass == RawHttpRouteClass.Control) {
            return controlSemaphore.withPermit { block() }
        }
        val permit = tryAcquireRequestPermit(routeClass) ?: return null
        return try {
            block()
        } finally {
            permit.release()
        }
    }

    fun tryAcquireRequestPermit(routeClass: RawHttpRouteClass): RawHttpCapacityPermit? {
        val semaphore = when (routeClass) {
            RawHttpRouteClass.Control -> controlSemaphore
            RawHttpRouteClass.Data -> dataSemaphore
        }
        return if (semaphore.tryAcquire()) RawHttpCapacityPermit(semaphore) else null
    }

    fun tryAcquireIdleDataKeepAlive(): RawHttpCapacityPermit? {
        if (maxIdleDataKeepAliveConnections <= 0) return null
        return if (idleDataKeepAliveSemaphore.tryAcquire()) {
            RawHttpCapacityPermit(idleDataKeepAliveSemaphore)
        } else {
            null
        }
    }

    internal fun canAcquireForTests(routeClass: RawHttpRouteClass): Boolean {
        val permit = tryAcquireForTests(routeClass)
        permit?.release()
        return permit != null
    }

    internal fun tryAcquireForTests(routeClass: RawHttpRouteClass): RawHttpCapacityPermit? {
        return tryAcquireRequestPermit(routeClass)
    }

    internal fun canAcquireIdleDataKeepAliveForTests(): Boolean {
        val permit = tryAcquireIdleDataKeepAliveForTests()
        permit?.release()
        return permit != null
    }

    internal fun tryAcquireIdleDataKeepAliveForTests(): RawHttpCapacityPermit? =
        tryAcquireIdleDataKeepAlive()
}

internal class RawHttpCapacityPermit(
    private val semaphore: Semaphore,
) {
    private var released = false

    fun release() {
        if (!released) {
            released = true
            semaphore.release()
        }
    }
}

private val DATA_ROUTES = setOf(
    "/api/paths/list",
    "/api/files/copy",
    "/api/files/read-bytes",
    "/api/files/write-bytes",
    "/api/files/stream-file",
    "/api/files/stream-upload",
    "/api/files/archive-download",
    "/api/files/archive-upload",
    "/api/share/list",
    "/api/share/read-bytes",
    "/api/share/stream-file",
    "/api/share/archive-download",
)

private val STREAMING_REQUEST_BODY_ROUTES = setOf(
    "/api/files/write-bytes",
    "/api/files/stream-upload",
    "/api/files/archive-upload",
)

data class RawHttpResponse(
    val statusCode: Int,
    val reasonPhrase: String,
    val headers: Map<String, String> = emptyMap(),
    val body: RawHttpBody = RawHttpBody.Bytes(byteArrayOf()),
) {
    companion object {
        fun bytes(
            statusCode: Int,
            headers: Map<String, String> = emptyMap(),
            body: ByteArray = byteArrayOf(),
        ): RawHttpResponse = RawHttpResponse(
            statusCode = statusCode,
            reasonPhrase = reasonPhrase(statusCode),
            headers = headers,
            body = RawHttpBody.Bytes(body)
        )

        fun stream(
            statusCode: Int,
            headers: Map<String, String> = emptyMap(),
            contentLength: Long? = null,
            writer: suspend RawHttpResponseBodyWriter.() -> Unit,
        ): RawHttpResponse = RawHttpResponse(
            statusCode = statusCode,
            reasonPhrase = reasonPhrase(statusCode),
            headers = headers,
            body = RawHttpBody.Stream(contentLength, writer)
        )
    }
}

sealed class RawHttpBody {
    data class Bytes(val bytes: ByteArray) : RawHttpBody()
    data class Stream(
        val contentLength: Long?,
        val writer: suspend RawHttpResponseBodyWriter.() -> Unit,
    ) : RawHttpBody()
}

interface RawHttpResponseBodyWriter {
    suspend fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size)
    suspend fun flush()
}
