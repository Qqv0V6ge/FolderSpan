@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class, kotlin.io.encoding.ExperimentalEncodingApi::class, kotlin.time.ExperimentalTime::class)

package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType.*
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.extensions.getFileAndFolder
import app.filemanager.extensions.parsePath
import app.filemanager.extensions.randomString
import app.filemanager.getSocketDevice
import app.filemanager.notification.DeviceShareRequestAction
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.*
import app.filemanager.service.http.client.normalizedTlsFingerprint
import app.filemanager.service.http.tls.TrustedDeviceCertificateStore
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_BUFFER_BYTES
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_STREAM_RANGE_BYTES
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.service.http.transfer.HttpFileTransferStatusHeaders
import app.filemanager.service.http.transfer.HttpFileTransferStatusProvider
import app.filemanager.service.http.transfer.HttpTransferRuntimeTuning
import app.filemanager.service.path.DevicePathEntries
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.path.buildProtocolPathEntries
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DeviceTokenFingerprint
import app.filemanager.ui.state.file.*
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.theme.getDefaultColorScheme
import app.filemanager.ui.theme.toSerializable
import app.filemanager.utils.*
import app.filemanager.utils.serializer.SocketDeviceSerializer
import kotlinx.coroutines.*
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime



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
    return HttpFileTransferStatusProvider.trackRequest { block() }
}

internal suspend fun deviceTransferStatusHeaders(): Map<String, String> {
    return transferStatusHeaders(DEVICE_DIRECT_MAX_LENGTH)
}

internal suspend fun deviceStreamTransferStatusHeaders(): Map<String, String> {
    return transferStatusHeaders(DEVICE_DIRECT_STREAM_RANGE_BYTES)
}

internal suspend fun transferStatusHeaders(maxChunkBytes: Int = MAX_LENGTH): Map<String, String> {
    return HttpFileTransferStatusHeaders.encode(
        HttpFileTransferStatusProvider.snapshot(maxChunkBytes = maxChunkBytes)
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
        "Access-Control-Allow-Headers" to "Authorization, Content-Type, $WRITE_BYTES_STREAM_REQUEST_HEADER",
        "Access-Control-Allow-Methods" to "POST, OPTIONS"
    )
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
