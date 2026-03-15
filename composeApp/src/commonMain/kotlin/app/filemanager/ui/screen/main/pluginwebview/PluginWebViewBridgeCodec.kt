package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.service.data.SerializableColorScheme
import app.filemanager.service.data.SocketDevice
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf

internal const val PLUGIN_BRIDGE_ENVELOPE_PREFIX = "pb:"

@OptIn(ExperimentalSerializationApi::class)
internal fun encodePluginBridgeRequest(request: PluginBridgeRequest): String {
    return encodePluginBridgeEnvelope(ProtoBuf.encodeToByteArray(request))
}

@OptIn(ExperimentalSerializationApi::class)
internal fun decodePluginBridgeRequest(rawParams: String): PluginBridgeRequest {
    return ProtoBuf.decodeFromByteArray(decodePluginBridgeEnvelope(rawParams))
}

@OptIn(ExperimentalSerializationApi::class)
internal fun encodePluginBridgeResponse(response: PluginBridgeResponse): String {
    return encodePluginBridgeEnvelope(ProtoBuf.encodeToByteArray(response))
}

@OptIn(ExperimentalSerializationApi::class)
internal fun decodePluginBridgeResponse(rawResponse: String): PluginBridgeResponse {
    return ProtoBuf.decodeFromByteArray(decodePluginBridgeEnvelope(rawResponse))
}

internal suspend fun resultOf(block: suspend () -> PluginBridgeResponse): PluginBridgeResponse =
    runCatching { block() }.getOrElse { throwable -> errorResponse(throwable.readableMessage()) }

internal fun sideEffectResponse(block: () -> Unit): PluginBridgeResponse =
    runCatching {
        block()
        booleanResponse(true)
    }.getOrElse { throwable ->
        errorResponse(throwable.readableMessage())
    }

internal fun stringResponse(value: String): PluginBridgeResponse =
    PluginBridgeResponse(success = true, stringValue = value)

internal fun nullableStringResponse(value: String?): PluginBridgeResponse =
    PluginBridgeResponse(success = true, stringValue = value)

internal fun booleanResponse(value: Boolean): PluginBridgeResponse =
    PluginBridgeResponse(success = true, boolValue = value)

internal fun longResponse(value: Long): PluginBridgeResponse =
    PluginBridgeResponse(success = true, longValue = value)

internal fun bytesResponse(value: ByteArray): PluginBridgeResponse =
    PluginBridgeResponse(success = true, bytesValue = value)

internal fun fileSimpleInfoResponse(value: FileSimpleInfo): PluginBridgeResponse =
    PluginBridgeResponse(success = true, fileSimpleInfo = value)

internal fun fileSimpleInfoListResponse(value: List<FileSimpleInfo>): PluginBridgeResponse =
    PluginBridgeResponse(success = true, fileSimpleInfoList = value)

internal fun fileInfoResponse(value: FileInfo): PluginBridgeResponse =
    PluginBridgeResponse(success = true, fileInfo = value)

internal fun pathInfoListResponse(value: List<PathInfo>): PluginBridgeResponse =
    PluginBridgeResponse(success = true, pathInfoList = value)

internal fun stringListResponse(value: List<String>): PluginBridgeResponse =
    PluginBridgeResponse(success = true, stringList = value)

internal fun keyPageResponse(
    keys: List<String>,
    nextCursor: String?,
): PluginBridgeResponse = PluginBridgeResponse(
    success = true,
    stringList = keys,
    stringValue = nextCursor,
)

internal fun flowItemsResponse(value: List<PluginBridgeFlowItem>): PluginBridgeResponse =
    PluginBridgeResponse(success = true, flowItems = value)

internal fun colorSchemeResponse(value: SerializableColorScheme): PluginBridgeResponse =
    PluginBridgeResponse(success = true, colorScheme = value)

internal fun socketDeviceResponse(value: SocketDevice): PluginBridgeResponse =
    PluginBridgeResponse(success = true, socketDevice = value.toBridgeSocketDevice())

internal fun errorResponse(message: String): PluginBridgeResponse =
    PluginBridgeResponse(success = false, error = message)

internal fun <T> Result<T>.asResponse(encoder: (T) -> PluginBridgeResponse): PluginBridgeResponse =
    fold(
        onSuccess = { value -> encoder(value) },
        onFailure = { throwable -> errorResponse(throwable.readableMessage()) },
    )

@OptIn(ExperimentalEncodingApi::class)
internal fun encodePluginBridgeEnvelope(bytes: ByteArray): String =
    PLUGIN_BRIDGE_ENVELOPE_PREFIX + bytes.toBase64()

@OptIn(ExperimentalEncodingApi::class)
internal fun decodePluginBridgeEnvelope(raw: String): ByteArray {
    val payload = raw.trim()
    require(payload.isNotEmpty()) { "桥接消息为空" }
    require(payload.startsWith(PLUGIN_BRIDGE_ENVELOPE_PREFIX)) { "桥接消息不是有效的 ProtoBuf 包络" }
    return payload.removePrefix(PLUGIN_BRIDGE_ENVELOPE_PREFIX).fromBase64()
}

@OptIn(ExperimentalEncodingApi::class)
internal fun ByteArray.toBase64(): String = Base64.encode(this)

@OptIn(ExperimentalEncodingApi::class)
internal fun String.fromBase64(): ByteArray = Base64.decode(this)

internal fun Throwable.readableMessage(): String = message?.takeIf { it.isNotBlank() } ?: this::class.simpleName.orEmpty()

internal fun SocketDevice.toBridgeSocketDevice(): PluginBridgeSocketDevice =
    PluginBridgeSocketDevice(
        id = id,
        name = name,
        pathSeparator = pathSeparator,
        host = host,
        port = port,
        type = type.name,
        connectType = connectType.name,
    )

internal fun PluginBridgeRequest.requirePath(): String =
    path?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("缺少参数: path")

internal fun PluginBridgeRequest.requireOldName(): String =
    oldName?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("缺少参数: oldName")

internal fun PluginBridgeRequest.requireNewName(): String =
    newName?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("缺少参数: newName")

internal fun PluginBridgeRequest.requireStart(): Long =
    start ?: throw IllegalArgumentException("缺少参数: start")

internal fun PluginBridgeRequest.requireEnd(): Long =
    end ?: throw IllegalArgumentException("缺少参数: end")

internal fun PluginBridgeRequest.requireChunkSize(): Long =
    chunkSize ?: throw IllegalArgumentException("缺少参数: chunkSize")

internal fun PluginBridgeRequest.requireFileSize(): Long =
    fileSize ?: throw IllegalArgumentException("缺少参数: fileSize")

internal fun PluginBridgeRequest.requireOffset(): Long = offset ?: 0L

internal fun PluginBridgeRequest.requireData(): ByteArray =
    data ?: throw IllegalArgumentException("缺少参数: data")

internal fun PluginBridgeRequest.requireContent(): String = content ?: ""

internal fun PluginBridgeRequest.requireKey(): String =
    key?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("缺少参数: key")

internal fun PluginBridgeRequest.requirePrefix(): String =
    prefix?.takeIf { it.isNotEmpty() } ?: throw IllegalArgumentException("缺少参数: prefix")

internal fun PluginBridgeRequest.requireBooleanValue(): Boolean =
    boolValue ?: throw IllegalArgumentException("缺少参数: boolValue")

internal fun PluginBridgeRequest.requireLongString(): String =
    content?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("缺少参数: long")

internal fun PluginBridgeRequest.requireDoubleString(): String =
    content?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("缺少参数: double")
