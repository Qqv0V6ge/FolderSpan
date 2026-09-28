package com.folderspan.service.webui

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.mcp.http.McpHttpServiceStatus
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

enum class WebUiMode {
    Native,
    Attached,
}

@Serializable
data class WebUiLoginRequest(
    val secret: String = "",
)

@Serializable
data class WebUiLoginResponse(
    val ok: Boolean = true,
    val sessionToken: String = "",
)

@Serializable
data class WebUiJsonError(
    val error: String,
    val code: String = "unauthorized",
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebUiEnvelope(
    @ProtoNumber(1) val version: Int = WEB_UI_PROTOCOL_VERSION,
    @ProtoNumber(2) val kind: String = WebUiEnvelopeKind.Snapshot,
    @ProtoNumber(3) val requestId: String = "",
    @ProtoNumber(4) val intent: WebUiIntent = WebUiIntent(),
    @ProtoNumber(5) val snapshot: WebUiSnapshot = WebUiSnapshot(),
    @ProtoNumber(6) val error: WebUiProtocolError = WebUiProtocolError(),
    @ProtoNumber(7) val sessionToken: String = "",
    @ProtoNumber(8) val uiSessionId: String = "",
    @ProtoNumber(9) val connectionId: String = "",
    @ProtoNumber(10) val sequence: Long = 0,
    @ProtoNumber(11) val acknowledgedSequence: Long = 0,
    @ProtoNumber(12) val taskKey: Long = 0,
    @ProtoNumber(13) val domains: List<String> = emptyList(),
    @ProtoNumber(14) val resultJson: String = "",
    @ProtoNumber(15) val cursor: String = "",
    @ProtoNumber(16) val runId: Long = 0,
    @ProtoNumber(17) val snapshotIncluded: Boolean = true,
)

object WebUiEnvelopeKind {
    const val Progress: String = "progress"
    const val Cancel: String = "cancel"
    const val Authenticate: String = "authenticate"
    const val Result: String = "result"
    const val Update: String = "update"
    const val Invalidate: String = "invalidate"
    const val Acknowledge: String = "acknowledge"
    const val Ping: String = "heartbeat"
    const val Pong: String = "heartbeatAck"
    const val Intent: String = "intent"
    const val Snapshot: String = "snapshot"
    const val Error: String = "error"
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebUiIntent(
    @ProtoNumber(1) val type: String = WebUiIntentType.Ping,
    @ProtoNumber(2) val path: String = "",
    @ProtoNumber(3) val name: String = "",
    @ProtoNumber(4) val protocol: String = "Local",
    @ProtoNumber(5) val sourceId: String = "",
    @ProtoNumber(6) val sources: List<String> = emptyList(),
    @ProtoNumber(7) val targetPath: String = "",
    @ProtoNumber(8) val settingKey: String = "",
    @ProtoNumber(9) val settingValue: String = "",
    @ProtoNumber(10) val taskKey: Long = 0L,
    @ProtoNumber(11) val selectedPaths: List<String> = emptyList(),
    @ProtoNumber(12) val mcpEnabled: Boolean = false,
    @ProtoNumber(13) val mcpPort: Int = 0,
    @ProtoNumber(14) val mcpLanAccess: Boolean = false,
    @ProtoNumber(15) val networkId: Long = 0L,
    @ProtoNumber(16) val deviceId: String = "",
    @ProtoNumber(17) val deviceHost: String = "",
    @ProtoNumber(18) val devicePort: Int = 0,
    @ProtoNumber(19) val deviceTransport: DeviceTransportType = DeviceTransportType.Session,
    @ProtoNumber(20) val autoConnect: Boolean = false,
    @ProtoNumber(21) val deviceDecision: String = "",
    @ProtoNumber(22) val roleId: Long = -1L,
    @ProtoNumber(23) val requestedAt: Long = 0L,
    @ProtoNumber(24) val deviceFingerprint: String = "",
    @ProtoNumber(25) val targetProtocol: String = "",
    @ProtoNumber(26) val targetSourceId: String = "",
    @ProtoNumber(27) val domains: List<String> = emptyList(),
    @ProtoNumber(28) val cursor: String = "",
    @ProtoNumber(29) val oldName: String = "",
)

object WebUiIntentType {
    const val StreamFiles: String = "streamFiles"
    const val Ping: String = "ping"
    const val Navigate: String = "navigate"
    const val List: String = "list"
    const val QueryFiles: String = "queryFiles"
    const val FileInfo: String = "fileInfo"
    const val FileDetails: String = "fileDetails"
    const val FileRoots: String = "fileRoots"
    const val SummarizeFiles: String = "summarizeFiles"
    const val Select: String = "select"
    const val CreateDirectory: String = "createDirectory"
    const val CreateFile: String = "createFile"
    const val Rename: String = "rename"
    const val Delete: String = "delete"
    const val Copy: String = "copy"
    const val Move: String = "move"
    const val PauseTask: String = "pauseTask"
    const val ResumeTask: String = "resumeTask"
    const val CancelTask: String = "cancelTask"
    const val RetryTask: String = "retryTask"
    const val SetSetting: String = "setSetting"
    const val ConnectNetwork: String = "connectNetwork"
    const val ConfigureMcp: String = "configureMcp"
    const val ConnectDevice: String = "connectDevice"
    const val DisconnectDevice: String = "disconnectDevice"
    const val DecideDeviceRequest: String = "decideDeviceRequest"
    const val DismissDeviceFailure: String = "dismissDeviceFailure"
    const val TrustDeviceCertificate: String = "trustDeviceCertificate"
    const val DeviceRoots: String = "deviceRoots"
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebUiProtocolError(
    @ProtoNumber(1) val code: String = "",
    @ProtoNumber(2) val message: String = "",
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebUiSnapshot(
    @ProtoNumber(1) val sessionId: String = "",
    @ProtoNumber(2) val currentPath: String = "",
    @ProtoNumber(3) val protocol: String = "Local",
    @ProtoNumber(4) val sourceId: String = "",
    @ProtoNumber(5) val selectedPaths: List<String> = emptyList(),
    @ProtoNumber(6) val files: List<FileSimpleInfo> = emptyList(),
    @ProtoNumber(7) val roots: List<PathInfo> = emptyList(),
    @ProtoNumber(8) val pathSeparator: String = "/",
    @ProtoNumber(9) val homePath: String = "",
    @ProtoNumber(10) val cachePath: String = "",
    @ProtoNumber(11) val tasksJson: String = "[]",
    @ProtoNumber(12) val networksJson: String = "[]",
    @ProtoNumber(13) val settings: WebUiSettingsSnapshot = WebUiSettingsSnapshot(),
    @ProtoNumber(14) val mcp: WebUiMcpSnapshot = WebUiMcpSnapshot(),
    @ProtoNumber(15) val plaintextHttp: Boolean = false,
    @ProtoNumber(16) val devices: WebUiDevicesSnapshot = WebUiDevicesSnapshot(),
    @ProtoNumber(17) val endpointRoots: List<PathInfo> = emptyList(),
    @ProtoNumber(18) val serviceFailures: Map<String, String> = emptyMap(),
    @ProtoNumber(19) val populatedDomains: List<String> = emptyList(),
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebUiDevicesSnapshot(
    @ProtoNumber(1) val discovered: List<SocketDevice> = emptyList(),
    @ProtoNumber(2) val requests: List<WebUiDeviceRequest> = emptyList(),
    @ProtoNumber(3) val roles: List<WebUiDeviceRole> = emptyList(),
    @ProtoNumber(4) val localAddresses: List<String> = emptyList(),
    @ProtoNumber(5) val port: Int = 12040,
    @ProtoNumber(6) val failureDevice: SocketDevice? = null,
    @ProtoNumber(7) val failureMessage: String = "",
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebUiDeviceRequest(
    @ProtoNumber(1) val device: SocketDevice,
    @ProtoNumber(2) val requestedAt: Long,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebUiDeviceRole(
    @ProtoNumber(1) val id: Long,
    @ProtoNumber(2) val name: String,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebUiSettingsSnapshot(
    @ProtoNumber(1) val themeMode: String = "",
    @ProtoNumber(2) val language: String = "",
    @ProtoNumber(3) val dynamicColor: Boolean = true,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WebUiMcpSnapshot(
    @ProtoNumber(1) val supported: Boolean = true,
    @ProtoNumber(2) val running: Boolean = false,
    @ProtoNumber(3) val enabled: Boolean = false,
    @ProtoNumber(4) val port: Int = 0,
    @ProtoNumber(5) val lanAccess: Boolean = false,
    @ProtoNumber(6) val errorCode: String = "",
    @ProtoNumber(7) val errorMessage: String = "",
)

fun McpHttpServiceStatus.toWebUiSnapshot(enabled: Boolean, lanAccess: Boolean): WebUiMcpSnapshot =
    WebUiMcpSnapshot(
        supported = supported,
        running = running,
        enabled = enabled,
        port = port ?: 0,
        lanAccess = lanAccess,
        errorCode = errorCode.orEmpty(),
        errorMessage = errorMessage.orEmpty(),
    )

fun WebUiMcpSnapshot.toMcpHttpServiceStatus(): com.folderspan.service.mcp.http.McpHttpServiceStatus =
    com.folderspan.service.mcp.http.McpHttpServiceStatus(
        supported = supported,
        running = running,
        port = port.takeIf { item -> item > 0 },
        errorCode = errorCode.takeIf(String::isNotBlank),
        errorMessage = errorMessage.takeIf(String::isNotBlank),
    )

internal fun WebUiSnapshot.includes(domain: String): Boolean = populatedDomains.isEmpty() || domain in populatedDomains
