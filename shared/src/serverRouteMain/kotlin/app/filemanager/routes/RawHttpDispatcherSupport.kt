@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class, kotlin.time.ExperimentalTime::class)

package app.filemanager.routes

import app.filemanager.exception.AuthorityException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.service.data.DISCOVERY_PING_HEADER
import app.filemanager.service.data.SerializableResult
import app.filemanager.service.data.WRITE_BYTES_STREAM_REQUEST_HEADER
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_RANGE_BYTES
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_CONCURRENT_FILE_CHUNKS
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.http.crypto.*
import app.filemanager.service.operation.HttpTransferStatusHeaders
import app.filemanager.service.operation.HttpTransferStatusProvider
import app.filemanager.service.operation.HttpTransferRuntimeTuning
import app.filemanager.ui.state.device.DeviceTokenFingerprint
import app.filemanager.ui.state.file.ShareTokenFingerprint
import app.filemanager.utils.ProtoBufCodec


internal fun RawHttpApiDispatcher.requireAuth(request: RawHttpRequest): RawHttpResponse? {
    val token = request.authToken()
    if (token.isNullOrEmpty()) {
        return protobufFailure(401, AuthorityException("缺少认证令牌"))
    }
    val deviceId = deviceCertificateState.getDeviceIdByToken(token)
        ?: return protobufFailure(401, AuthorityException("无效的认证令牌"))
    val fingerprint = request.buildDeviceFingerprint(deviceId)
    if (!deviceCertificateState.isTokenValid(token, fingerprint)) {
        return protobufFailure(401, AuthorityException("无效的认证令牌"))
    }
    return null
}

internal fun requireProtobuf(
    request: RawHttpRequest,
    allowOctetStream: Boolean = false,
): RawHttpResponse? {
    val contentType = request.header("content-type").orEmpty().lowercase()
    val isProtobuf = PROTOBUF_CONTENT_TYPES.any { item -> contentType.contains(item) }
    val isOctet = allowOctetStream && contentType.contains(OCTET_STREAM_CONTENT_TYPE)
    return if (isProtobuf || isOctet) null
    else protobufFailure(415, ParameterErrorException("Content-Type must be application/protobuf"))
}

internal suspend fun withTransferStatus(block: suspend () -> RawHttpResponse): RawHttpResponse {
    return HttpTransferStatusProvider.trackRequest { block() }
}

internal suspend fun deviceTransferStatusHeaders(): Map<String, String> {
    return transferStatusHeaders(
        maxChunkBytes = DEVICE_DIRECT_MAX_LENGTH,
        maxParallelRequests = DEVICE_DIRECT_MAX_PARALLEL_REQUESTS,
    )
}

internal suspend fun deviceStreamTransferStatusHeaders(): Map<String, String> {
    return transferStatusHeaders(
        maxChunkBytes = DEVICE_DIRECT_STREAM_RANGE_BYTES,
        maxParallelRequests = DEVICE_DIRECT_MAX_PARALLEL_REQUESTS,
    )
}

internal suspend fun transferStatusHeaders(
    maxChunkBytes: Int = MAX_LENGTH,
    maxParallelRequests: Int = MAX_CONCURRENT_FILE_CHUNKS,
): Map<String, String> {
    return HttpTransferStatusHeaders.encode(
        HttpTransferStatusProvider.snapshot(
            maxChunkBytes = maxChunkBytes,
            maxParallelRequests = maxParallelRequests,
        )
    )
}

internal fun rawRequestBodyBufferBytes(expectedBytes: Long): Int {
    if (expectedBytes <= 0L) return 1
    val runtimePlan = HttpTransferRuntimeTuning.plan(
        maxChunkBytes = RAW_REQUEST_BODY_STREAM_BUFFER_BYTES,
        maxParallelRequests = 1,
    )
    return minOf(
        expectedBytes,
        RAW_REQUEST_BODY_STREAM_BUFFER_BYTES.toLong(),
        runtimePlan.recommendedChunkBytes.toLong(),
    ).coerceAtLeast(1L).toInt()
}

internal inline fun <reified T> RawHttpRequest.decodeProtobuf(): T = ProtoBufCodec.decode(body)

internal fun RawHttpRequest.authToken(): String? {
    val encryptedAuthorization = header(HTTP_ENCRYPTED_AUTHORIZATION_HEADER)
    if (!encryptedAuthorization.isNullOrBlank()) {
        return runCatching { decryptHttpHeaderValue(encryptedAuthorization) }
            .getOrNull()
            ?.trim()
            ?.takeIf { item -> item.startsWith("Bearer ", ignoreCase = true) }
            ?.substringAfter(' ')
            ?.trim()
            ?.takeIf { item -> item.isNotEmpty() }
    }
    val authorization = header("authorization")?.trim() ?: return null
    if (!authorization.startsWith("Bearer ", ignoreCase = true)) return null
    return authorization.substringAfter(' ').trim().takeIf { item -> item.isNotEmpty() }
}

internal fun RawHttpRequest.writeBytesMetadataHeader(): String? {
    val encryptedMetadata = header(HTTP_ENCRYPTED_WRITE_BYTES_REQUEST_HEADER)
    if (!encryptedMetadata.isNullOrBlank()) {
        return runCatching { decryptHttpHeaderValue(encryptedMetadata) }.getOrNull()
    }
    return header(WRITE_BYTES_STREAM_REQUEST_HEADER)
}

internal fun RawHttpRequest.isEncryptedHttpPayload(): Boolean {
    return header(HTTP_ENCRYPTED_PAYLOAD_HEADER) == HTTP_ENCRYPTED_PAYLOAD_VERSION
}

internal fun RawHttpRequest.isPlainHttpTransport(): Boolean {
    return header(HTTP_PLAINTEXT_TRANSPORT_HEADER) == "true"
}

internal fun RawHttpRequest.withDecryptedHttpPayload(): RawHttpRequest {
    if (!isEncryptedHttpPayload()) return this
    return copy(body = decryptHttpBody(body), bodyReader = null)
}

internal suspend fun RawHttpResponse.withEncryptedHttpPayload(): RawHttpResponse {
    val plainBody = when (val currentBody = body) {
        is RawHttpBody.Bytes -> currentBody.bytes
        is RawHttpBody.Stream -> currentBody.collectBytes()
    }
    return copy(
        headers = headers + (HTTP_ENCRYPTED_PAYLOAD_HEADER to HTTP_ENCRYPTED_PAYLOAD_VERSION),
        body = RawHttpBody.Bytes(encryptHttpBody(plainBody))
    )
}

internal fun RawHttpRequest.buildDeviceFingerprint(deviceId: String): DeviceTokenFingerprint {
    val clientIp = remoteHost
    val userAgent = header("user-agent")
    return DeviceTokenFingerprint(deviceId, clientIp, userAgent)
}

internal fun RawHttpRequest.buildShareTokenFingerprint(): ShareTokenFingerprint {
    val clientIp = remoteHost
    val userAgent = header("user-agent")
    return ShareTokenFingerprint(clientIp, userAgent)
}

internal inline fun <reified T> protobuf(
    value: T,
    statusCode: Int = 200,
    extraHeaders: Map<String, String> = emptyMap(),
): RawHttpResponse {
    return rawBytes(
        ProtoBufCodec.encode(value),
        contentType = PROTOBUF_CONTENT_TYPE,
        headers = commonHeaders() + extraHeaders
    ).copy(statusCode = statusCode, reasonPhrase = reasonPhrase(statusCode))
}

internal fun protobufFailure(
    statusCode: Int,
    error: Throwable,
    extraHeaders: Map<String, String> = emptyMap(),
): RawHttpResponse {
    return rawBytes(
        ProtoBufCodec.encode(SerializableResult.failure<Unit>(error)),
        contentType = PROTOBUF_CONTENT_TYPE,
        headers = commonHeaders() + extraHeaders
    ).copy(statusCode = statusCode, reasonPhrase = reasonPhrase(statusCode))
}

internal fun rawBytes(
    bytes: ByteArray,
    contentType: String,
    headers: Map<String, String> = commonHeaders(),
): RawHttpResponse {
    return RawHttpResponse.bytes(
        200,
        headers = headers + ("Content-Type" to contentType),
        body = bytes
    )
}

internal fun commonHeaders(): Map<String, String> {
    return mapOf(
        "Server" to "FileManager-RawTLS",
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Headers" to DEVICE_API_CORS_ALLOWED_HEADERS.joinToString(", "),
        "Access-Control-Allow-Methods" to "POST, OPTIONS",
        "Access-Control-Expose-Headers" to DEVICE_API_CORS_EXPOSED_HEADERS.joinToString(", "),
        "Access-Control-Allow-Private-Network" to "true",
        "Access-Control-Max-Age" to "86400",
    )
}

private val DEVICE_API_CORS_ALLOWED_HEADERS = listOf(
    "Accept",
    "Authorization",
    "Content-Type",
    DISCOVERY_PING_HEADER,
    WRITE_BYTES_STREAM_REQUEST_HEADER,
    HTTP_ENCRYPTED_PAYLOAD_HEADER,
    HTTP_ENCRYPTED_AUTHORIZATION_HEADER,
    HTTP_ENCRYPTED_WRITE_BYTES_REQUEST_HEADER,
)

private val DEVICE_API_CORS_EXPOSED_HEADERS = listOf(
    "Content-Length",
    HTTP_ENCRYPTED_PAYLOAD_HEADER,
    HttpTransferStatusHeaders.VERSION,
    HttpTransferStatusHeaders.RECOMMENDED_CHUNK_BYTES,
    HttpTransferStatusHeaders.RECOMMENDED_PARALLEL_REQUESTS,
    HttpTransferStatusHeaders.MAX_CHUNK_BYTES,
    HttpTransferStatusHeaders.MAX_PARALLEL_REQUESTS,
    HttpTransferStatusHeaders.ACTIVE_REQUESTS,
    HttpTransferStatusHeaders.BUSY,
    HttpTransferStatusHeaders.RETRY_AFTER_MILLIS,
    HttpTransferStatusHeaders.SAMPLED_AT_MILLIS,
)

private suspend fun RawHttpBody.Stream.collectBytes(): ByteArray {
    val collector = CollectingRawHttpResponseBodyWriter()
    writer.invoke(collector)
    return collector.toByteArray()
}

private class CollectingRawHttpResponseBodyWriter : RawHttpResponseBodyWriter {
    private val chunks = mutableListOf<ByteArray>()
    private var totalBytes = 0

    override suspend fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        val chunk = bytes.copyOfRange(offset, offset + length)
        chunks += chunk
        totalBytes += chunk.size
    }

    override suspend fun flush() = Unit

    fun toByteArray(): ByteArray {
        val result = ByteArray(totalBytes)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(result, destinationOffset = offset)
            offset += chunk.size
        }
        return result
    }
}

internal fun ByteArray.toIntBytes(): ByteArray {
    val value = size
    return byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte()
    )
}

internal fun Int.toIntBytes(): ByteArray {
    return byteArrayOf(
        (this ushr 24).toByte(),
        (this ushr 16).toByte(),
        (this ushr 8).toByte(),
        this.toByte()
    )
}

internal fun Throwable.asException(): Exception = this as? Exception ?: Exception(message, this)

internal const val PROTOBUF_CONTENT_TYPE = "application/x-protobuf"
internal val PROTOBUF_CONTENT_TYPES = setOf(PROTOBUF_CONTENT_TYPE, "application/protobuf")
internal const val OCTET_STREAM_CONTENT_TYPE = "application/octet-stream"
internal const val RAW_FILE_RESPONSE_CHUNK_BYTES = 1024 * 1024
internal const val RAW_REQUEST_BODY_STREAM_BUFFER_BYTES = 64 * 1024
internal const val SHARE_STREAM_MAX_RANGE_BYTES = 64L * 1024L * 1024L

internal fun reasonPhrase(statusCode: Int): String = when (statusCode) {
    200 -> "OK"
    204 -> "No Content"
    400 -> "Bad Request"
    401 -> "Unauthorized"
    403 -> "Forbidden"
    404 -> "Not Found"
    405 -> "Method Not Allowed"
    415 -> "Unsupported Media Type"
    500 -> "Internal Server Error"
    else -> "Status"
}
