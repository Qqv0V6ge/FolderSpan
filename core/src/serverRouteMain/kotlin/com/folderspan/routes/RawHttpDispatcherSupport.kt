package com.folderspan.routes

import com.folderspan.exception.AuthorityException
import com.folderspan.exception.ParameterErrorException
import com.folderspan.service.data.DISCOVERY_PING_HEADER
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.data.WRITE_BYTES_STREAM_REQUEST_HEADER
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_RANGE_BYTES
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.MAX_CONCURRENT_FILE_CHUNKS
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import com.folderspan.service.http.crypto.HTTP_ENCRYPTED_PAYLOAD_HEADER
import com.folderspan.service.http.crypto.HTTP_ENCRYPTED_PAYLOAD_VERSION
import com.folderspan.service.operation.HttpTransferRuntimeTuning
import com.folderspan.service.operation.HttpTransferStatusHeaders
import com.folderspan.service.operation.HttpTransferStatusProvider
import com.folderspan.service.webrtc.signaling.HTTP_WEBRTC_CLIENT_TOKEN_HEADER
import com.folderspan.service.webrtc.signaling.HTTP_WEBRTC_HOST_SECRET_HEADER
import com.folderspan.ui.state.device.DeviceTokenFingerprint
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.utils.ProtoBufCodec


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
    val authorization = header("authorization")?.trim() ?: return null
    if (!authorization.startsWith("Bearer ", ignoreCase = true)) return null
    return authorization.substringAfter(' ').trim().takeIf { item -> item.isNotEmpty() }
}

internal fun RawHttpRequest.writeBytesMetadataHeader(): String? {
    return header(WRITE_BYTES_STREAM_REQUEST_HEADER)
}

internal fun RawHttpRequest.isEncryptedHttpPayload(): Boolean {
    return header(HTTP_ENCRYPTED_PAYLOAD_HEADER) == HTTP_ENCRYPTED_PAYLOAD_VERSION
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
        ProtoBufCodec.encode(SerializableResult.failure(error)),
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
        "Server" to "FolderSpan-RawTLS",
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Headers" to DEVICE_API_CORS_ALLOWED_HEADERS.joinToString(", "),
        "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
        "Access-Control-Expose-Headers" to DEVICE_API_CORS_EXPOSED_HEADERS.joinToString(", "),
        "Access-Control-Allow-Private-Network" to "true",
        "Access-Control-Max-Age" to "86400",
    )
}

internal fun deviceConnectCorsHeaders(request: RawHttpRequest? = null): Map<String, String> {
    val allowedOrigin = request
        ?.header("origin")
        ?.trim()
        ?.takeIf { origin -> isAllowedDeviceConnectCorsOrigin(origin) }
    return buildMap {
        put("Server", "FolderSpan-RawTLS")
        put("Access-Control-Allow-Headers", DEVICE_API_CORS_ALLOWED_HEADERS.joinToString(", "))
        put("Access-Control-Allow-Methods", "POST, OPTIONS")
        put("Access-Control-Expose-Headers", DEVICE_API_CORS_EXPOSED_HEADERS.joinToString(", "))
        put("Access-Control-Max-Age", "600")
        if (allowedOrigin != null) {
            put("Access-Control-Allow-Origin", allowedOrigin)
            if (request.header("access-control-request-private-network").equals("true", ignoreCase = true)) {
                put("Access-Control-Allow-Private-Network", "true")
                put("Vary", "Origin, Access-Control-Request-Private-Network")
            } else {
                put("Vary", "Origin")
            }
        }
    }
}

internal fun isRejectedDeviceConnectCorsOrigin(request: RawHttpRequest): Boolean {
    val origin = request.header("origin")?.trim()?.takeIf { item -> item.isNotEmpty() } ?: return false
    return !isAllowedDeviceConnectCorsOrigin(origin)
}

internal fun RawHttpResponse.withDeviceConnectCorsHeaders(request: RawHttpRequest): RawHttpResponse {
    val nonCorsHeaders = headers.filterKeys { name ->
        !name.startsWith("Access-Control-", ignoreCase = true) && !name.equals("Vary", ignoreCase = true)
    }
    return copy(headers = nonCorsHeaders + deviceConnectCorsHeaders(request))
}

internal fun webRtcSignalingHeaders(request: RawHttpRequest? = null): Map<String, String> {
    val allowedOrigin = request
        ?.header("origin")
        ?.trim()
        ?.takeIf { origin -> isAllowedWebRtcSignalingCorsOrigin(origin) }
    return buildMap {
        put("Server", "FolderSpan-RawTLS")
        put("Access-Control-Allow-Headers", WEBRTC_SIGNALING_CORS_ALLOWED_HEADERS.joinToString(", "))
        put("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        put("Access-Control-Max-Age", "600")
        if (allowedOrigin != null) {
            put("Access-Control-Allow-Origin", allowedOrigin)
            if (request.header("access-control-request-private-network").equals("true", ignoreCase = true)) {
                put("Access-Control-Allow-Private-Network", "true")
                put("Vary", "Origin, Access-Control-Request-Private-Network")
            } else {
                put("Vary", "Origin")
            }
        }
    }
}

internal fun isRejectedWebRtcSignalingCorsOrigin(request: RawHttpRequest): Boolean {
    val origin = request.header("origin")?.trim()?.takeIf { item -> item.isNotEmpty() } ?: return false
    return !isAllowedWebRtcSignalingCorsOrigin(origin)
}

private fun isAllowedWebRtcSignalingCorsOrigin(origin: String): Boolean {
    val parsed = RawHttpCorsOrigin.parse(origin) ?: return false
    return parsed.scheme in setOf("http", "https") && parsed.host.isPrivateWebOriginHost()
}

private fun isAllowedDeviceConnectCorsOrigin(origin: String): Boolean {
    val parsed = RawHttpCorsOrigin.parse(origin) ?: return false
    return parsed.scheme in setOf("http", "https") &&
        parsed.host.trim().removeSurrounding("[", "]").lowercase().isLoopbackWebOriginHost()
}

private fun String.isPrivateWebOriginHost(): Boolean {
    val normalized = trim().removeSurrounding("[", "]").lowercase()
    return normalized.isLoopbackWebOriginHost() ||
        normalized.isPrivateIpv4() ||
        normalized.isUniqueLocalIpv6() ||
        normalized.isLinkLocalIpv6()
}

private fun String.isLoopbackWebOriginHost(): Boolean {
    return this == "localhost" ||
        this == "::1" ||
        this == "0:0:0:0:0:0:0:1" ||
        isIpv4Loopback()
}

private fun String.isIpv4Loopback(): Boolean {
    val numbers = toIpv4Numbers() ?: return false
    return numbers.first() == 127
}

private fun String.isPrivateIpv4(): Boolean {
    val numbers = toIpv4Numbers() ?: return false
    val first = numbers[0]
    val second = numbers[1]
    return first == 10 ||
        (first == 172 && second in 16..31) ||
        (first == 192 && second == 168) ||
        (first == 169 && second == 254) ||
        first == 127
}

private fun String.toIpv4Numbers(): List<Int>? {
    val parts = split(".")
    if (parts.size != 4) return null
    val numbers = parts.map { part ->
        if (part.isBlank() || part.length > 3 || part.any { char -> !char.isDigit() }) return null
        part.toIntOrNull() ?: return null
    }
    return numbers.takeIf { values -> values.all { value -> value in 0..255 } }
}

private fun String.isUniqueLocalIpv6(): Boolean {
    val firstGroup = substringBefore(":").toIntOrNull(16) ?: return false
    return firstGroup and 0xfe00 == 0xfc00
}

private fun String.isLinkLocalIpv6(): Boolean {
    val firstGroup = substringBefore(":").toIntOrNull(16) ?: return false
    return firstGroup and 0xffc0 == 0xfe80
}

private data class RawHttpCorsOrigin(
    val scheme: String,
    val host: String,
) {
    companion object {
        fun parse(origin: String): RawHttpCorsOrigin? {
            val trimmed = origin.trim()
            val schemeSeparator = trimmed.indexOf("://")
            if (schemeSeparator <= 0) return null
            val scheme = trimmed.substring(0, schemeSeparator).lowercase()
            val authority = trimmed
                .substring(schemeSeparator + 3)
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
            if (authority.isBlank()) return null

            val host = if (authority.startsWith("[")) {
                val close = authority.indexOf(']')
                if (close <= 1) return null
                authority.substring(1, close)
            } else {
                val separator = authority.lastIndexOf(':')
                if (separator >= 0 && authority.indexOf(':') == separator) {
                    authority.substring(0, separator)
                } else {
                    authority
                }
            }
            if (host.isBlank()) return null
            return RawHttpCorsOrigin(scheme = scheme, host = host)
        }
    }
}

private val DEVICE_API_CORS_ALLOWED_HEADERS = listOf(
    "Accept",
    "Authorization",
    "Content-Type",
    HTTP_WEBRTC_CLIENT_TOKEN_HEADER,
    HTTP_WEBRTC_HOST_SECRET_HEADER,
    DISCOVERY_PING_HEADER,
    WRITE_BYTES_STREAM_REQUEST_HEADER,
)

private val WEBRTC_SIGNALING_CORS_ALLOWED_HEADERS = listOf(
    "Accept",
    "Content-Type",
    HTTP_WEBRTC_CLIENT_TOKEN_HEADER,
    HTTP_WEBRTC_HOST_SECRET_HEADER,
)

private val DEVICE_API_CORS_EXPOSED_HEADERS = listOf(
    "Content-Length",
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
    429 -> "Too Many Requests"
    500 -> "Internal Server Error"
    else -> "Status"
}
