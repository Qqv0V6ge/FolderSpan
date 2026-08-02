package com.folderspan.ui.state.main

import strings.AppStrings

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import com.folderspan.PlatformType
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.ShareHistoryInput
import com.folderspan.data.file.ShareHistoryStore
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.share.Share
import com.folderspan.data.main.webrtc.WebRtcRoomProfile
import com.folderspan.data.main.webrtc.toWebRtcConfigResult
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.extensions.getSubnetIps
import com.folderspan.extensions.randomString
import com.folderspan.getSocketDevice
import com.folderspan.notification.*
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.resolveSafeAutoAuthorizeRoleId
import com.folderspan.security.secureRandomToken
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.*
import com.folderspan.service.data.ConnectType.Fail
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.http.client.*
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.CONNECT_TIMEOUT
import com.folderspan.service.http.server.SocketClientIPEnum
import com.folderspan.service.http.server.getAllIPAddresses
import com.folderspan.service.http.server.getLocalIpv4Set
import com.folderspan.service.http.server.selectAdvertisedHttpHost
import com.folderspan.service.http.tls.DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import com.folderspan.service.http.tls.containsMessage
import com.folderspan.service.http.tls.normalizeTlsFingerprintSha256
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.client.WebRtcDeviceBookmarkClient
import com.folderspan.service.webrtc.client.WebRtcDeviceFileClient
import com.folderspan.service.webrtc.client.WebRtcDevicePathClient
import com.folderspan.service.webrtc.controller.MultiPeerWebRtcController
import com.folderspan.service.webrtc.controller.core.WebRtcConnectRequestEvent
import com.folderspan.service.webrtc.controller.core.WebRtcConnectRequestOwner
import com.folderspan.service.webrtc.controller.core.WebRtcPeerSessionSummary
import com.folderspan.service.webrtc.download.WebRtcBrowserDownloadRegistry
import com.folderspan.service.webrtc.models.WebRtcConfig
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.signaling.HttpWebRtcDiscoveryClient
import com.folderspan.service.webrtc.signaling.SignalingDevice
import com.folderspan.service.webrtc.signaling.buildBrowserWebRtcDeviceBaseUrl
import com.folderspan.service.webrtc.signaling.canEnableBrowserWebRtcSignaling
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.FileShareStatus
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.theme.getDefaultColorScheme
import com.folderspan.ui.theme.toSerializable
import com.folderspan.utils.*
import com.folderspan.utils.serializer.SocketDeviceSerializer
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.utils.io.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

data class HttpDeviceConnectionFailure(
    val device: SocketDevice,
    val error: Throwable,
)

private data class PendingWebRtcConnectRequest(
    val peer: SignalingDevice,
    val controller: MultiPeerWebRtcController,
    val owner: WebRtcConnectRequestOwner,
)

private data class WebRtcApprovalTokenOwner(
    val deviceId: String,
    val controller: MultiPeerWebRtcController,
)

private data class PreparedWebRtcApprovalToken(
    val owner: WebRtcApprovalTokenOwner,
    val token: String,
    val previousToken: String?,
)

internal data class WebRtcApprovalTokenRotationSettlement(
    val activeToken: String?,
    val tokensToRevoke: Set<String>,
)

internal fun resolveWebRtcApprovalTokenRotation(
    previousToken: String?,
    preparedToken: String,
    approved: Boolean,
): WebRtcApprovalTokenRotationSettlement {
    require(preparedToken.isNotBlank())
    val activeToken = if (approved) preparedToken else previousToken
    val tokenToRevoke = if (approved) previousToken else preparedToken
    return WebRtcApprovalTokenRotationSettlement(
        activeToken = activeToken,
        tokensToRevoke = setOfNotNull(tokenToRevoke)
            .filterTo(mutableSetOf()) { token -> token != activeToken },
    )
}

internal sealed interface WebRtcConnectDecision {
    data class Approve(val roleId: Long) : WebRtcConnectDecision
    data object Reject : WebRtcConnectDecision
    data object Waiting : WebRtcConnectDecision
}

internal fun resolveStoredWebRtcConnectDecision(
    connectionType: DeviceConnectType?,
): WebRtcConnectDecision {
    return if (connectionType == DeviceConnectType.PERMANENTLY_BANNED) {
        WebRtcConnectDecision.Reject
    } else {
        // 信令中的 device id 和 session id 都由远端声明，不能作为持久身份凭据。
        // 在没有稳定公钥/证书绑定前，即使历史记录是 AUTO_CONNECT，也必须重新本机确认。
        WebRtcConnectDecision.Waiting
    }
}

internal enum class WebRtcPeerControllerOwnership {
    Room,
    Browser,
}

internal fun resolveWebRtcPeerControllerOwnership(
    deviceId: String,
    roomPeerIds: Set<String>,
    browserPeerIds: Set<String>,
): WebRtcPeerControllerOwnership {
    val belongsToRoom = deviceId in roomPeerIds
    val belongsToBrowser = deviceId in browserPeerIds
    require(belongsToRoom.xor(belongsToBrowser)) {
        "WebRTC peer 必须且只能属于一个控制器"
    }
    return if (belongsToBrowser) {
        WebRtcPeerControllerOwnership.Browser
    } else {
        WebRtcPeerControllerOwnership.Room
    }
}

internal fun findCrossControllerWebRtcPeerIdCollisions(
    roomPeerIds: Set<String>,
    browserPeerIds: Set<String>,
): Set<String> = roomPeerIds intersect browserPeerIds

internal fun canAdmitShareRequestId(
    deviceId: String,
    retainedDeviceIds: Set<String>,
    maxEntries: Int = NetworkSecurityDefaults.networkWork.maxPendingActions,
): Boolean {
    require(maxEntries > 0)
    return deviceId in retainedDeviceIds || retainedDeviceIds.size < maxEntries
}

internal suspend fun resolveWebRtcAutoAuthorizeRoleId(
    database: FolderSpanDatabase,
    preferredRoleId: Long,
): Long? = database.resolveSafeAutoAuthorizeRoleId(preferredRoleId)

internal fun shouldRevokeWebRtcApprovalToken(status: WebRtcConnectionStatus): Boolean {
    return status == WebRtcConnectionStatus.Disconnected ||
        status == WebRtcConnectionStatus.Error
}

internal enum class DeviceAddressConnectMode {
    HttpPing,
    BrowserWebRtc,
}

internal fun resolveDeviceAddressConnectMode(platformType: DeviceType): DeviceAddressConnectMode {
    return if (platformType == DeviceType.JS) {
        DeviceAddressConnectMode.BrowserWebRtc
    } else {
        DeviceAddressConnectMode.HttpPing
    }
}

private const val MAX_EPHEMERAL_DISCOVERED_HTTP_DEVICES = 256
private const val EPHEMERAL_DISCOVERED_HTTP_DEVICE_TTL_MS = 30_000L
private const val MAX_EPHEMERAL_DISCOVERED_DEVICE_ID_BYTES = 255

internal class EphemeralDiscoveryAdmission(
    private val maxEntries: Int = MAX_EPHEMERAL_DISCOVERED_HTTP_DEVICES,
    private val ttlMs: Long = EPHEMERAL_DISCOVERED_HTTP_DEVICE_TTL_MS,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val admittedAtMs = mutableMapOf<String, Long>()

    init {
        require(maxEntries > 0)
        require(ttlMs > 0L)
    }

    fun admit(deviceId: String, alreadyPresent: Boolean): Boolean {
        if (
            deviceId.isBlank() ||
            deviceId.length > MAX_EPHEMERAL_DISCOVERED_DEVICE_ID_BYTES ||
            deviceId.encodeToByteArray().size > MAX_EPHEMERAL_DISCOVERED_DEVICE_ID_BYTES
        ) {
            return false
        }
        val now = nowMs()
        if (deviceId in admittedAtMs) {
            admittedAtMs[deviceId] = now
            return true
        }
        if (alreadyPresent) return true
        if (admittedAtMs.size >= maxEntries) return false
        admittedAtMs[deviceId] = now
        return true
    }

    fun expireStale(atMs: Long = nowMs()): Set<String> {
        val staleIds = admittedAtMs
            .filterValues { admittedAt ->
                atMs >= admittedAt && atMs - admittedAt >= ttlMs
            }
            .keys
        admittedAtMs.keys.removeAll(staleIds)
        return staleIds
    }

    fun forgetAll(deviceIds: Set<String>) {
        admittedAtMs.keys.removeAll(deviceIds)
    }
}

internal fun canUseBrowserWebRtcSignalingBaseUrl(
    baseUrl: String,
    platformType: DeviceType,
    browserSecureContext: Boolean,
): Boolean {
    return canEnableBrowserWebRtcSignaling(
        baseUrl = baseUrl,
        browserSecureContext = platformType != DeviceType.JS || browserSecureContext,
    )
}

class DeviceState : KoinComponent {
    private val database by inject<FolderSpanDatabase>()
    private val shareHistoryStore by inject<ShareHistoryStore>()
    private val deviceCertificateState by inject<DeviceCertificateState>()
    private val fileShareState by inject<FileShareState>()
    private val notificationState by inject<NotificationState>()
    private val mainState by inject<MainState>()
    private val mainScope = MainScope()
    private val notificationConfig = NotificationFactoryConfig(
        showInBell = true,
        showInBanner = true,
        sendSystemNotification = true
    )
    private val connectionTimeoutJobs = mutableMapOf<String, Job>()
    private val shareTimeoutJobs = mutableMapOf<String, Job>()
    private val shareConnectionResultCleanupJobs = mutableMapOf<String, Job>()
    private val connectionRequestMutex = Mutex()
    private val client = createDiscoveryNoProxyHttpClient {
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 1000
            connectTimeoutMillis = 1000
            socketTimeoutMillis = 1000
        }
    }
    private val httpWebRtcDiscoveryClient = HttpWebRtcDiscoveryClient(client)
    private val webRtcController = MultiPeerWebRtcController(
        scope = mainScope,
        pathService = DevicePathService(deviceCertificateState),
        bookmarkService = DeviceBookmarkService(deviceCertificateState),
        fileService = DeviceFileService(deviceCertificateState),
        fileCopyService = DeviceFileCopyService(deviceCertificateState),
        themeProvider = { isDark ->
            val colorScheme = mainState.currentColorSchemes.value?.let { schemes ->
                if (isDark) schemes.dark else schemes.light
            } ?: getDefaultColorScheme(isDark)
            DeviceThemeResponse(colorScheme = colorScheme.toSerializable())
        },
    )
    private val browserWebRtcController = MultiPeerWebRtcController(
        scope = mainScope,
        pathService = DevicePathService(deviceCertificateState),
        bookmarkService = DeviceBookmarkService(deviceCertificateState),
        fileService = DeviceFileService(deviceCertificateState),
        fileCopyService = DeviceFileCopyService(deviceCertificateState),
        themeProvider = { isDark ->
            val colorScheme = mainState.currentColorSchemes.value?.let { schemes ->
                if (isDark) schemes.dark else schemes.light
            } ?: getDefaultColorScheme(isDark)
            DeviceThemeResponse(colorScheme = colorScheme.toSerializable())
        },
        incomingFileChunkWriterFactory = { finalPath, _, _, _ ->
            WebRtcBrowserDownloadRegistry.createFileWriter(
                fileName = finalPath.replace('\\', '/').substringAfterLast('/').ifBlank { "download.bin" },
                mimeType = null,
            )
        },
    )

    private val _isDeviceAdd: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isDeviceAdd: StateFlow<Boolean> = _isDeviceAdd
    fun updateDeviceAdd(value: Boolean) {
        _isDeviceAdd.value = value
    }

    private val _pendingConnectNewDevice: MutableStateFlow<SocketDevice?> = MutableStateFlow(null)
    val pendingConnectNewDevice: StateFlow<SocketDevice?> = _pendingConnectNewDevice

    private val _httpDeviceConnectionFailure: MutableStateFlow<HttpDeviceConnectionFailure?> =
        MutableStateFlow(null)
    val httpDeviceConnectionFailure: StateFlow<HttpDeviceConnectionFailure?> =
        _httpDeviceConnectionFailure

    fun consumeHttpDeviceConnectionFailure() {
        _httpDeviceConnectionFailure.value = null
    }

    fun trustHttpDeviceConnectionFailureNewCertificateAndConnect() {
        val failure = _httpDeviceConnectionFailure.value ?: return
        if (!failure.error.containsMessage(DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE)) return
        val device = failure.device
        if (device.normalizedTlsFingerprint().isBlank()) return

        _httpDeviceConnectionFailure.value = null
        updateSocketDeviceConnectType(device, ConnectType.Loading)
        mainScope.launch {
            try {
                connectHttpDevice(device, allowChangedTrustedCertificate = true)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                updateSocketDeviceConnectType(device, Fail)
            }
        }
    }

    fun requestConnectNewDevice(device: SocketDevice) {
        _pendingConnectNewDevice.value = device
    }

    fun consumeConnectNewDevice() {
        _pendingConnectNewDevice.value = null
    }

    val devices = mutableStateListOf<Device>()

    val socketDevices = mutableStateListOf<SocketDevice>()

    val webRtcConnectionStatus: StateFlow<WebRtcConnectionStatus> = webRtcController.connectionStatus
    val webRtcTransfers = webRtcController.transfers
    val webRtcLastError = webRtcController.lastError
    val webRtcRoomConfig = webRtcController.activeRoomConfig
    val webRtcPeerSessionStates = webRtcController.peerSessionStates
    val browserWebRtcConnectionStatus: StateFlow<WebRtcConnectionStatus> = browserWebRtcController.connectionStatus
    val browserWebRtcPeerSessionStates = browserWebRtcController.peerSessionStates

    // 存储已连接的远程设备ID和连接时间的映射，key为设备ID，value为连接时间戳
    val remoteDeviceConnections = mutableStateMapOf<String, Long>()

    private val _loadingDevices: MutableStateFlow<Boolean> = MutableStateFlow(true)
    val loadingDevices: StateFlow<Boolean> = _loadingDevices
    fun updateLoadingDevices(value: Boolean) {
        _loadingDevices.value = value
    }
    private val _scannerPaused: MutableStateFlow<Boolean> = MutableStateFlow(false)
    private var scannerJob: Job? = null

    fun pauseScanner() {
        _scannerPaused.value = true
        scannerJob?.cancel()
        updateLoadingDevices(false)
    }

    // Map<设备id, Pair<设备链接类型, 结束倒计时>>
    val connectionRequest = mutableStateMapOf<String, Pair<DeviceConnectType, Long>>()
    private val connectionRequestIds = mutableStateMapOf<String, String>()
    val connectionRequestsMissingNotification = mutableStateMapOf<String, Long>()
    private val pendingWebRtcConnectRequests = mutableMapOf<String, PendingWebRtcConnectRequest>()
    private val webRtcIssuedTokens = mutableMapOf<WebRtcApprovalTokenOwner, String>()

    suspend fun beginConnectionRequest(
        deviceId: String,
        requestedAt: Long,
        deviceName: String? = null,
    ): String? {
        val requestInstanceId = secureRandomToken(16)
        val requestId = RequestNotificationFactory.requestId(
            kind = RequestNotificationKind.DeviceConnect,
            deviceId = deviceId,
            requestInstanceId = requestInstanceId,
        )
        val accepted = connectionRequestMutex.withLock {
            if (connectionRequest[deviceId]?.first == DeviceConnectType.WAITING) {
                false
            } else {
                connectionRequest[deviceId] = Pair(DeviceConnectType.WAITING, requestedAt)
                connectionRequestIds[deviceId] = requestId
                true
            }
        }
        if (!accepted) return null

        scheduleConnectionTimeout(deviceId, requestedAt, requestId)
        val notificationResult = postConnectionRequestNotification(
            deviceId = deviceId,
            deviceName = deviceName,
            requestedAt = requestedAt,
            requestInstanceId = requestInstanceId,
        )
        if (notificationResult.needsFallbackHandling()) {
            connectionRequestsMissingNotification[deviceId] = requestedAt
            LogKit.w(
                AppStrings.ui_connection_request_does_not_establish_visible_notification_remains_waiting.format(
                    arg0 = deviceId,
                ) +
                    "inAppStored=${notificationResult.inAppStored}, " +
                    "inAppVisible=${notificationResult.inAppVisible}, " +
                    "systemRequested=${notificationResult.systemNotificationRequested}, " +
                    "systemSuppressed=${notificationResult.systemNotificationSuppressed}, " +
                    "systemPosted=${notificationResult.systemNotificationPosted}"
            )
        } else {
            connectionRequestsMissingNotification.remove(deviceId)
        }
        return requestId
    }

    fun isCurrentConnectionRequest(deviceId: String, requestId: String): Boolean {
        return requestId.isNotBlank() && connectionRequestIds[deviceId] == requestId
    }

    fun connectionRequestStatus(deviceId: String, requestId: String): DeviceConnectType? {
        if (!isCurrentConnectionRequest(deviceId, requestId)) return null
        return connectionRequest[deviceId]?.first
    }

    fun updateConnectionRequest(
        deviceId: String,
        connectionType: DeviceConnectType,
        requestedAt: Long,
        deviceName: String? = null,
        expectedRequestId: String? = null,
    ): Boolean {
        if (
            expectedRequestId != null &&
            !isCurrentConnectionRequest(deviceId, expectedRequestId)
        ) {
            return false
        }
        if (connectionType == DeviceConnectType.WAITING) {
            LogKit.w("连接请求必须通过 beginConnectionRequest 注册: deviceId=$deviceId")
            return false
        }
        val currentRequestId = connectionRequestIds[deviceId]
        connectionRequest[deviceId] = Pair(connectionType, requestedAt)
        clearConnectionTimeout(deviceId)
        currentRequestId?.let(::clearConnectionRequestNotification)
        connectionRequestsMissingNotification.remove(deviceId)
        pendingWebRtcConnectRequests.remove(deviceId)?.let { request ->
            val peer = request.peer
            when (connectionType) {
                DeviceConnectType.APPROVED,
                DeviceConnectType.AUTO_CONNECT -> {
                    mainScope.launch {
                        val preparedToken = prepareWebRtcApprovalToken(
                            deviceId = peer.id,
                            controller = request.controller,
                        )
                        if (preparedToken == null) {
                            LogKit.w(AppStrings.ui_webrtc_connection_approval_failed_failed_generate_access_token_device.format(arg0 = (peer.id).toString()))
                            updateConnectionRequest(
                                deviceId = peer.id,
                                connectionType = DeviceConnectType.REJECTED,
                                requestedAt = Clock.System.now().toEpochMilliseconds(),
                                deviceName = peer.name,
                                expectedRequestId = currentRequestId,
                            )
                            rejectWebRtcConnectRequest(
                                owner = request.owner,
                                controller = request.controller,
                            )
                            return@launch
                        }
                        if (
                            request.controller.approveConnectRequest(
                                owner = request.owner,
                                authToken = preparedToken.token,
                            )
                        ) {
                            if (!commitWebRtcApprovalToken(preparedToken)) {
                                LogKit.e(
                                    "WebRTC 连接批准令牌提交失败: device=${peer.id}"
                                )
                            }
                        } else {
                            rollbackWebRtcApprovalToken(preparedToken)
                            LogKit.w(
                                "WebRTC 连接批准已失效，回滚未交付令牌: device=${peer.id}"
                            )
                        }
                    }
                }

                DeviceConnectType.REJECTED,
                DeviceConnectType.PERMANENTLY_BANNED -> {
                    mainScope.launch {
                        rejectWebRtcConnectRequest(
                            owner = request.owner,
                            controller = request.controller,
                        )
                    }
                }

                DeviceConnectType.WAITING -> Unit
            }
        }
        return true
    }

    fun removeConnectionRequest(deviceId: String, expectedRequestId: String? = null): Boolean {
        if (
            expectedRequestId != null &&
            !isCurrentConnectionRequest(deviceId, expectedRequestId)
        ) {
            return false
        }
        val requestId = connectionRequestIds.remove(deviceId)
        connectionRequest.remove(deviceId)
        clearConnectionTimeout(deviceId)
        requestId?.let(::clearConnectionRequestNotification)
        connectionRequestsMissingNotification.remove(deviceId)
        return true
    }

    // 管理每台设备的心跳任务
    private val heartbeatJobs = mutableMapOf<String, Job>()
    private val ephemeralDiscoveryAdmission = EphemeralDiscoveryAdmission()

    private val presenceMonitor = DevicePresenceMonitor(
        scope = mainScope,
        client = client,
        getProbeTargets = {
            withContext(Dispatchers.Main) {
                socketDevices
                    .filter { item -> item.transportType == DeviceTransportType.Http }
                    .map { item -> item.withCopy(httpClient = null) }
            }
        },
        onStale = { staleIds ->
            withContext(Dispatchers.Main) {
                socketDevices.removeAll { item ->
                    item.transportType == DeviceTransportType.Http && item.id in staleIds
                }
                devices.removeAll { item -> item.id in staleIds }
                ephemeralDiscoveryAdmission.forgetAll(staleIds)
            }
            for (id in staleIds) {
                heartbeatJobs.remove(id)?.cancel()
            }
        }
    ).also { item -> item.start() }

    /**
     * 发现 Ping 未认证，只允许它更新有界、短生命周期的内存视图。
     * 持久化设备记录只在后续显式连接流程中完成，避免随机 ID 污染数据库。
     */
    suspend fun rememberDiscoveredHttpDevice(device: SocketDevice): Boolean {
        expireStaleDiscoveredHttpDevices()
        val admitted = withContext(Dispatchers.Main) {
            val index = socketDevices.indexOfFirst { item -> item.id == device.id }
            if (!ephemeralDiscoveryAdmission.admit(device.id, alreadyPresent = index >= 0)) {
                false
            } else {
                if (index == -1) {
                    socketDevices.add(device.withCopy(connectType = ConnectType.New))
                } else {
                    val existing = socketDevices[index]
                    if (!existing.hasActiveConnection()) {
                        socketDevices[index] = device.withCopy(connectType = existing.connectType)
                    }
                }
                true
            }
        }
        if (admitted) {
            presenceMonitor.markSeen(device.id)
        }
        return admitted
    }

    private suspend fun expireStaleDiscoveredHttpDevices() {
        val expiredIds = withContext(Dispatchers.Main) {
            val expired = ephemeralDiscoveryAdmission.expireStale()
            if (expired.isNotEmpty()) {
                val activeIds = socketDevices
                    .filter { item -> item.id in expired && item.hasActiveConnection() }
                    .mapTo(mutableSetOf()) { item -> item.id }
                val removableIds = expired - activeIds
                socketDevices.removeAll { item -> item.id in removableIds }
                devices.removeAll { item -> item.id in removableIds }
            }
            expired
        }
        expiredIds.forEach { deviceId ->
            heartbeatJobs.remove(deviceId)?.cancel()
            presenceMonitor.forget(deviceId)
        }
    }

    init {
        mainScope.launch {
            while (isActive) {
                delay((EPHEMERAL_DISCOVERED_HTTP_DEVICE_TTL_MS / 2L).milliseconds)
                expireStaleDiscoveredHttpDevices()
            }
        }
        webRtcPeerSessionStates
            .onEach { peerStates ->
                syncWebRtcSocketDevices(peerStates, webRtcController)
            }
            .launchIn(mainScope)
        webRtcController.connectRequests
            .onEach { event ->
                handleIncomingWebRtcConnectRequest(event, webRtcController)
            }
            .launchIn(mainScope)
        browserWebRtcPeerSessionStates
            .onEach { peerStates ->
                syncWebRtcSocketDevices(peerStates, browserWebRtcController)
            }
            .launchIn(mainScope)
        browserWebRtcController.connectRequests
            .onEach { event ->
                handleIncomingWebRtcConnectRequest(event, browserWebRtcController)
            }
            .launchIn(mainScope)
    }

    suspend fun scanner(address: List<String>, port: Int, resumeIfPaused: Boolean = false) {
        if (resumeIfPaused) {
            _scannerPaused.value = false
        }
        if (_scannerPaused.value || scannerJob?.isActive == true) return

        val currentJob = currentCoroutineContext().job
        scannerJob = currentJob
        updateLoadingDevices(true)
        try {
            val path = "${PathUtils.getCachePath()}${PathUtils.getPathSeparator()}scanner_server_cache"
            val readFile = withContext(Dispatchers.Default) {
                FileUtils.readFile(path)
            }
            currentCoroutineContext().ensureActive()
            // 扫描结果收集到本地集合，避免跨线程修改共享可变集合
            val scannedIps = mutableListOf<String>()
            val (localDeviceId, localIpSet) = withContext(Dispatchers.Default) {
                val device = runCatching { getSocketDevice() }.getOrNull()
                val ipSet = getLocalIpv4Set(address + listOfNotNull(device?.host))
                Pair(device?.id.orEmpty(), ipSet)
            }
            currentCoroutineContext().ensureActive()
            val ipAddresses = mutableSetOf<String>().apply {
                if (readFile.isSuccess) {
                    val bytes = readFile.getOrDefault(byteArrayOf())
                    addAll(
                        bytes.decodeToString(0, bytes.size)
                            .split(",")
                            .map { item -> item.trim() }
                            .filter { item -> item.isNotEmpty() }
                    )
                }
                for (host in address) {
                    addAll(host.getSubnetIps().filter { item -> item != host && item !in localIpSet })
                }
            }
            ipAddresses.removeAll(localIpSet)

            // 分批并发执行，每批 awaitAll，避免 while 轮询导致卡顿
            for (chunk in ipAddresses.chunked(64)) {
                currentCoroutineContext().ensureActive()
                val results = coroutineScope {
                    chunk.map { ip ->
                        async(Dispatchers.Default) {
                            if (ip in localIpSet) {
                                // 双重兜底：绝不扫描或 Ping 本机 IP。
                                return@async null
                            }
                            if (PlatformType == DeviceType.JS) {
                                return@async if (discoverBrowserWebRtcDevice(ip, port) != null) ip else null
                            }
                            val device = try {
                                pingDevice(ip, port, localIpSet)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                null
                            }
                            if (device != null) return@async ip

                            // ping 失败（异常或空响应）都视为离线：清理可能存在的旧记录
                            val removedIds = withContext(Dispatchers.Main) {
                                val ids = socketDevices
                                    .filter { item -> item.transportType == DeviceTransportType.Http && item.host == ip }
                                    .map { item -> item.id }
                                socketDevices.removeAll { item ->
                                    item.transportType == DeviceTransportType.Http && item.host == ip
                                }
                                devices.removeAll { item -> item.id in ids }
                                ids
                            }
                            for (id in removedIds) {
                                heartbeatJobs.remove(id)?.cancel()
                                presenceMonitor.forget(id)
                            }
                            null
                        }
                    }.awaitAll()
                }
                scannedIps.addAll(results.filterNotNull())
            }

            currentCoroutineContext().ensureActive()
            if (localDeviceId.isNotBlank()) {
                withContext(Dispatchers.Main) {
                    socketDevices.removeAll { item -> item.id == localDeviceId }
                    devices.removeAll { item -> item.id == localDeviceId }
                }
            }

            val toByteArray = scannedIps.joinToString(",").toByteArray()
            FileUtils.writeBytes(
                path,
                fileSize = toByteArray.size.toLong(),
                data = toByteArray,
                offset = 0
            )
        } finally {
            if (scannerJob == currentJob) {
                scannerJob = null
                updateLoadingDevices(false)
            }
        }
    }

    private suspend fun discoverBrowserWebRtcDevice(ip: String, port: Int): SocketDevice? {
        val baseUrl = buildBrowserWebRtcDeviceBaseUrl(ip, port)
        if (!canEnableBrowserWebRtc(baseUrl)) {
            return null
        }
        val hostResult = try {
            httpWebRtcDiscoveryClient.discoverHost(baseUrl)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        val host = hostResult?.getOrNull() ?: return null

        val device = host.toWebRtcSocketDevice(ConnectType.UnConnect).withCopy(
            host = ip,
            port = port,
            httpsPort = port,
            transportType = DeviceTransportType.WebRtc,
            httpClient = null,
        )
        withContext(Dispatchers.Main) {
            upsertDiscoveredSocketDevice(
                socketDevices = socketDevices,
                device = device,
                browserWebRtcTransport = true,
            )
            if (
                browserWebRtcConnectionStatus.value == WebRtcConnectionStatus.Idle ||
                browserWebRtcConnectionStatus.value == WebRtcConnectionStatus.Disconnected ||
                browserWebRtcConnectionStatus.value == WebRtcConnectionStatus.Error
            ) {
                browserWebRtcController.connectBrowserHttpSignalingClient(baseUrl)
            }
        }
        return device
    }

    fun connectWebRtcRoom(config: WebRtcConfig) {
        webRtcController.connect(config)
    }

    fun connectWebRtcRoom(room: WebRtcRoomProfile) {
        mainScope.launch {
            val config = room.toWebRtcConfigResult().getOrElse { error ->
                webRtcController.setConnectionError(
                    error.message ?: AppStrings.ui_webrtc_room_connection_parameters_not_available
                )
                return@launch
            }
            connectWebRtcRoom(config)
        }
    }

    fun disconnectWebRtcRoom() {
        pendingWebRtcConnectRequests.clear()
        webRtcController.disconnect()
    }

    fun connectWebRtcPeer(remoteId: String) {
        webRtcController.requestPeerConnection(remoteId)
    }

    fun disconnectWebRtcPeer(remoteId: String) {
        webRtcController.disconnectPeer(remoteId)
    }

    suspend fun getWebRtcDeviceTheme(deviceId: String, isDark: Boolean): Result<DeviceThemeResponse> {
        return resolveWebRtcControllerForPeer(deviceId).getPeerTheme(deviceId, isDark)
    }

    fun updateSocketDeviceConnectType(device: SocketDevice, connectType: ConnectType) {
        val shouldKeepHttpDevice =
            device.transportType == DeviceTransportType.WebRtc &&
                socketDevices.any { item ->
                    item.id == device.id &&
                        item.transportType == DeviceTransportType.Http &&
                        item.httpClient != null
                }
        if (!shouldKeepHttpDevice) {
            devices.removeAll { item -> item.id == device.id }
        }
        val updatedDevices = socketDevices.map { item ->
            if (!item.matchesRecord(device)) return@map item
            val keepHttpClient =
                item.transportType == DeviceTransportType.Http &&
                    (connectType == ConnectType.Connect || connectType == ConnectType.Loading)
            item.withCopy(
                connectType = connectType,
                httpClient = if (keepHttpClient) item.httpClient else null
            )
        }
        socketDevices.clear()
        socketDevices.addAll(updatedDevices)
    }

    fun disconnectSocketDevice(device: SocketDevice): Boolean {
        return when (device.transportType) {
            DeviceTransportType.Http -> {
                val disconnected = device.httpClient?.disconnect() == true
                if (disconnected || device.connectType == ConnectType.Loading) {
                    updateSocketDeviceConnectType(device, ConnectType.UnConnect)
                }
                disconnected || device.connectType == ConnectType.Loading
            }

            DeviceTransportType.WebRtc -> {
                disconnectWebRtcPeer(device.id)
                revokeWebRtcApprovalToken(device.id)
                updateSocketDeviceConnectType(device, ConnectType.UnConnect)
                true
            }
        }
    }

    suspend fun connectDeviceByAddress(ip: String, port: Int): SocketDevice? {
        return when (resolveDeviceAddressConnectMode(PlatformType)) {
            DeviceAddressConnectMode.BrowserWebRtc -> {
                val device = discoverBrowserWebRtcDevice(ip, port) ?: return null
                connectBrowserWebRtcDevice(device)
                device
            }

            DeviceAddressConnectMode.HttpPing -> {
                val socketDevice = pingDevice(ip, port)
                socketDevice?.let { device ->
                    connect(device)
                }
                socketDevice
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun pingDevice(ip: String, port: Int, localIpSet: Set<String>? = null): SocketDevice? {
        if (PlatformType == DeviceType.JS) {
            LogKit.w(AppStrings.ui_browser_webrtc_prohibits_sending_device_ping_target_arg0_arg1.format(arg0 = (ip).toString(), arg1 = (port).toString()))
            return null
        }

        // 构造将要发送的本机设备信息：若本机 host 与目标 ip 不在同一网段(/24)，
        // 则选择一个与目标 ip 同网段的本机 IPv4 地址作为 host。
        val localAddresses = getAllIPAddresses(SocketClientIPEnum.IPV4_UP)
        val selfDevice = getSocketDevice()
        val requestDevice = selfDevice.withCopy(
            host = selectAdvertisedHttpHost(
                currentHost = selfDevice.host,
                targetHost = ip,
                candidateHosts = localAddresses,
            )
        )
        val resolvedLocalIps = localIpSet ?: getLocalIpv4Set(listOf(requestDevice.host))
        if (ip in resolvedLocalIps) {
            // 避免向本机或本地地址发送 Ping。
            return null
        }

        val response = try {
            client.post {
                url {
                    host = ip
                    path("/ping")
                    this.port = port
                    protocol = deviceApiProtocol()
                }

                contentType(ContentType.Application.ProtoBuf)
                header(DISCOVERY_PING_HEADER, "true")
                setFolderSpanRequestBody(
                    ProtoBuf.encodeToByteArray(SocketDeviceSerializer(), requestDevice),
                    encrypted = false
                )
            }
        } catch (e: Exception) {
            throw e
        }

        val socketDevice = response.folderSpanBodyBytes().takeIf { item -> item.isNotEmpty() }?.let { item ->
            ProtoBuf.decodeFromByteArray(SocketDeviceSerializer(), item)
        }?.takeIf { item -> item.id != requestDevice.id } ?: return null

        socketDevice.host = ip
        socketDevice.httpsPort = socketDevice.httpsPortOrFallback()
        if (!rememberDiscoveredHttpDevice(socketDevice)) {
            return null
        }

        // 发现响应未经认证，只查询既有自动连接策略；不得在此持久化响应控制的设备字段。
        val connection = database.deviceConnectQueries
            .queryByIdAndCategory(socketDevice.id, DeviceCategory.CLIENT)
            .executeAsOneOrNullAwait()
        if (connection == null) {
            socketDevice.connectType = ConnectType.New
        } else if (connection.connectionType == DeviceConnectType.AUTO_CONNECT) {
            socketDevice.connectType = ConnectType.Loading
            rememberDiscoveredHttpDevice(socketDevice)
            try {
                connect(socketDevice)
            } catch (_: Exception) {
                socketDevice.connectType = Fail
                rememberDiscoveredHttpDevice(socketDevice)
            }
        }

        return socketDevice
    }

    fun connectInBackground(connectDevice: SocketDevice) {
        mainScope.launch {
            try {
                connect(connectDevice)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                updateSocketDeviceConnectType(connectDevice, Fail)
                inject<FileState>().value.updateDesk(FileProtocol.Local, Local())
            }
        }
    }

    suspend fun connect(connectDevice: SocketDevice) {
        if (connectDevice.transportType == DeviceTransportType.WebRtc) {
            connectWebRtcDevice(connectDevice)
            return
        }
        if (shouldConnectHttpDeviceThroughBrowserWebRtc(connectDevice)) {
            connectBrowserWebRtcDevice(connectDevice)
            return
        }
        connectHttpDevice(connectDevice)
    }

    private suspend fun connectBrowserWebRtcDevice(connectDevice: SocketDevice) {
        val baseUrl = connectDevice.browserWebRtcBaseUrl()
        if (baseUrl.isBlank()) {
            throw IllegalStateException("浏览器 WebRTC 连接地址不完整")
        }
        if (!canEnableBrowserWebRtc(baseUrl)) {
            throw IllegalStateException("浏览器 WebRTC 页面必须是安全上下文，设备信令地址必须使用 HTTP")
        }
        if (
            browserWebRtcConnectionStatus.value == WebRtcConnectionStatus.Idle ||
            browserWebRtcConnectionStatus.value == WebRtcConnectionStatus.Disconnected ||
            browserWebRtcConnectionStatus.value == WebRtcConnectionStatus.Error
        ) {
            browserWebRtcController.connectBrowserHttpSignalingClient(baseUrl)
        }
        val peer = SignalingDevice(
            id = connectDevice.id,
            name = connectDevice.name,
            pathSeparator = connectDevice.pathSeparator,
            host = connectDevice.host,
            port = connectDevice.httpsPortOrFallback(),
            type = connectDevice.type.name
        )
        upsertWebRtcSocketDevice(peer, ConnectType.Loading)
        withContext(Dispatchers.Main) {
            removeHttpDevicesForBrowserWebRtcPeers(
                socketDevices = socketDevices,
                peerIds = setOf(connectDevice.id),
                browserWebRtcTransport = true,
            )
        }
        waitForBrowserWebRtcPeer(connectDevice.id)
        browserWebRtcController.requestPeerConnection(connectDevice.id)
    }

    private suspend fun waitForBrowserWebRtcPeer(deviceId: String) {
        withTimeout((CONNECT_TIMEOUT * 1000L).milliseconds) {
            while (browserWebRtcPeerSessionStates.value.none { item -> item.peer.id == deviceId }) {
                delay(100.milliseconds)
            }
        }
    }

    private fun shouldConnectHttpDeviceThroughBrowserWebRtc(device: SocketDevice): Boolean {
        return PlatformType == DeviceType.JS &&
            device.transportType == DeviceTransportType.Http &&
            device.host.isNotBlank()
    }

    private fun SocketDevice.browserWebRtcBaseUrl(): String {
        val port = httpsPortOrFallback()
        return buildBrowserWebRtcDeviceBaseUrl(host, port)
    }

    private fun canEnableBrowserWebRtc(baseUrl: String): Boolean =
        canUseBrowserWebRtcSignalingBaseUrl(
            baseUrl = baseUrl,
            platformType = PlatformType,
            browserSecureContext = WebRtcBrowserDownloadRegistry.isSecureContext(),
        )

    fun resolveConnectedDevice(
        deviceId: String,
        preferredDevice: Device? = null,
    ): Device? {
        if (preferredDevice != null && (deviceId.isBlank() || preferredDevice.id == deviceId)) {
            return preferredDevice
        }
        if (deviceId.isBlank()) return null

        devices.firstOrNull { item -> item.id == deviceId }?.let { return it }

        val socketDevice = socketDevices.firstOrNull { item ->
            item.id == deviceId &&
                when (item.transportType) {
                    DeviceTransportType.Http -> item.httpClient != null
                    DeviceTransportType.WebRtc -> item.connectType == ConnectType.Connect
                }
        } ?: return null

        return when (socketDevice.transportType) {
            DeviceTransportType.Http -> socketDevice.toDevice()
            DeviceTransportType.WebRtc -> socketDevice.toConnectedWebRtcDevice()
        }
    }

    private fun connectWebRtcDevice(connectDevice: SocketDevice) {
        val controller = resolveWebRtcControllerForPeer(connectDevice.id)
        if (controller.connectionStatus.value != WebRtcConnectionStatus.Connected) {
            throw IllegalStateException("请先加入 WebRTC 房间")
        }
        if (controller.peerSessionStates.value.none { item -> item.peer.id == connectDevice.id }) {
            throw IllegalStateException("设备已不在当前房间中")
        }
        controller.requestPeerConnection(connectDevice.id)
    }

    private fun resolveWebRtcControllerForPeer(deviceId: String): MultiPeerWebRtcController {
        val roomPeerIds = webRtcPeerSessionStates.value.mapTo(mutableSetOf()) { item -> item.peer.id }
        val browserPeerIds = browserWebRtcPeerSessionStates.value.mapTo(mutableSetOf()) { item -> item.peer.id }
        return when (
            resolveWebRtcPeerControllerOwnership(
                deviceId = deviceId,
                roomPeerIds = roomPeerIds,
                browserPeerIds = browserPeerIds,
            )
        ) {
            WebRtcPeerControllerOwnership.Room -> webRtcController
            WebRtcPeerControllerOwnership.Browser -> browserWebRtcController
        }
    }

    private suspend fun connectHttpDevice(
        connectDevice: SocketDevice,
        allowChangedTrustedCertificate: Boolean = false,
    ) {
        val fileState = inject<FileState>().value
        val connection = mainScope.async(Dispatchers.Default) {
            val httpRouteClientManager = HttpRouteClientManager()
            httpRouteClientManager.onCancelConnect { reason ->
                val connectType = when (reason) {
                    HttpRouteDisconnectReason.Unauthorized -> Fail
                    HttpRouteDisconnectReason.Explicit -> ConnectType.UnConnect
                }
                clearHttpDeviceConnection(
                    deviceId = connectDevice.id,
                    fileState = fileState,
                    connectType = connectType,
                )
            }

            try {
                val approval = httpRouteClientManager.connect(
                    connectDevice = connectDevice,
                    allowChangedTrustedCertificate = allowChangedTrustedCertificate,
                )
                if (approval == DeviceConnectType.APPROVED) {
                    persistAuthenticatedHttpDevice(connectDevice)
                    startHttpHeartbeat(connectDevice.id, httpRouteClientManager, fileState)
                }
            } catch (error: Throwable) {
                if (error !is CancellationException) {
                    LogKit.e(
                        AppStrings.ui_http_device_connection_failed_id_arg0_host_arg1_arg2.format(arg0 = (connectDevice.id).toString(), arg1 = (connectDevice.host).toString(), arg2 = (connectDevice.httpsPort).toString()) +
                            "message=${error.message}",
                        error
                    )
                    recordHttpDeviceConnectionFailure(connectDevice, error)
                    clearHttpDeviceConnection(
                        deviceId = connectDevice.id,
                        fileState = fileState,
                        connectType = Fail,
                    )
                }
                throw error
            }
        }
        connection.await()
    }

    /**
     * 仅在远端通过带 TLS 身份和审批令牌的连接流程后，才把发现记录提升为持久设备配置。
     */
    private suspend fun persistAuthenticatedHttpDevice(device: SocketDevice) {
        val existing = database.deviceQueries.queryById(device.id).executeAsOneOrNullAwait()
        var changed = false
        if (existing == null) {
            database.deviceQueries.insert(
                id = device.id,
                name = device.name,
                host = device.host,
                port = device.httpsPort.toLong(),
                type = device.type,
            ).awaitDatabaseReady()
            changed = true
        } else {
            if (
                (existing.name != device.name && existing.hasRemarks == false) ||
                existing.type != device.type
            ) {
                database.deviceQueries.updateNameAndTypeById(
                    name = device.name,
                    type = device.type,
                    id = device.id,
                ).awaitDatabaseReady()
                changed = true
            }
            if (
                existing.host != device.host ||
                existing.port != device.httpsPort.toLong() ||
                existing.type != device.type
            ) {
                database.deviceQueries.updateEndpointById(
                    host = device.host,
                    port = device.httpsPort.toLong(),
                    type = device.type,
                    id = device.id,
                ).awaitDatabaseReady()
                changed = true
            }
        }
        if (changed) {
            SyncSnapshotChangeNotifier.onDeviceConfigurationChanged()
        }
        withContext(Dispatchers.Main) {
            ephemeralDiscoveryAdmission.forgetAll(setOf(device.id))
        }
    }

    private suspend fun recordHttpDeviceConnectionFailure(
        connectDevice: SocketDevice,
        error: Throwable,
    ) {
        withContext(Dispatchers.Main) {
            _httpDeviceConnectionFailure.value = HttpDeviceConnectionFailure(connectDevice, error)
        }
    }

    private suspend fun clearHttpDeviceConnection(
        deviceId: String,
        fileState: FileState,
        connectType: ConnectType,
        cancelHeartbeat: Boolean = true,
    ) {
        withContext(Dispatchers.Main) {
            // 401、显式断开或心跳失败时，移除该设备的连接状态
            devices.removeAll { item -> item.id == deviceId }
            val updatedDevices = socketDevices.map { item ->
                if (item.id == deviceId) {
                    item.withCopy(connectType = connectType, httpClient = null)
                } else {
                    item
                }
            }
            socketDevices.clear()
            socketDevices.addAll(updatedDevices)
            fileState.updateDesk(FileProtocol.Local, Local())
            // 取消并移除对应心跳任务
            if (cancelHeartbeat) {
                heartbeatJobs.remove(deviceId)?.cancel()
            }
        }
    }

    private suspend fun startHttpHeartbeat(
        deviceId: String,
        httpRouteClientManager: HttpRouteClientManager,
        fileState: FileState,
    ) {
        withContext(Dispatchers.Main) {
            // 在长生命周期作用域中启动心跳任务，避免受 UI 组合作用域取消影响
            heartbeatJobs[deviceId]?.cancel()
            heartbeatJobs[deviceId] = mainScope.launch {
                try {
                    httpRouteClientManager.deviceRouteClient.heartbeat()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    LogKit.e(AppStrings.ui_http_device_heartbeat_failed_disconnected_id_arg0_message_arg1.format(arg0 = (deviceId).toString(), arg1 = (error.message).toString()), error)
                    clearHttpDeviceConnection(
                        deviceId = deviceId,
                        fileState = fileState,
                        connectType = Fail,
                        cancelHeartbeat = false,
                    )
                    // 心跳异常结束，无需额外处理（onCancelConnect/服务端清理会同步状态）
                } finally {
                    // 结束即移除记录
                    heartbeatJobs.remove(deviceId)
                }
            }
        }
    }

    private fun syncWebRtcSocketDevices(
        peerStates: List<WebRtcPeerSessionSummary>,
        controller: MultiPeerWebRtcController
    ) {
        val collisionIds = rejectCrossControllerWebRtcPeerIdCollisions()
        val acceptedPeerStates = peerStates.filterNot { item -> item.peer.id in collisionIds }
        val peerIds = acceptedPeerStates.mapTo(mutableSetOf()) { item -> item.peer.id }
        val allPeerIds = buildSet {
            webRtcPeerSessionStates.value.forEach { item ->
                if (item.peer.id !in collisionIds) add(item.peer.id)
            }
            browserWebRtcPeerSessionStates.value.forEach { item ->
                if (item.peer.id !in collisionIds) add(item.peer.id)
            }
        }
        removeHttpDevicesForBrowserWebRtcPeers(
            socketDevices = socketDevices,
            peerIds = peerIds,
            browserWebRtcTransport = controller === browserWebRtcController,
        )
        val removedIds = socketDevices
            .filter { item -> item.transportType == DeviceTransportType.WebRtc && item.id !in allPeerIds }
            .map { item -> item.id }
        if (removedIds.isNotEmpty()) {
            removedIds.forEach { deviceId ->
                pendingWebRtcConnectRequests.remove(deviceId)
                revokeWebRtcApprovalToken(deviceId, controller)
            }
            socketDevices.removeAll { item ->
                item.transportType == DeviceTransportType.WebRtc && item.id !in allPeerIds
            }
            devices.removeAll { item ->
                item.id in removedIds &&
                    socketDevices.none { socket ->
                        socket.transportType == DeviceTransportType.Http &&
                            socket.id == item.id &&
                            socket.httpClient != null
                    }
            }
        }

        acceptedPeerStates.forEach { peerState ->
            val peer = peerState.peer
            if (shouldRevokeWebRtcApprovalToken(peerState.status)) {
                revokeWebRtcApprovalToken(peer.id, controller)
            }
            val device = peer.toWebRtcSocketDevice(mapWebRtcStatus(peerState.status))
            val existingIndex = socketDevices.indexOfFirst { item -> item.matchesRecord(device) }
            if (existingIndex == -1) {
                socketDevices.add(device)
            } else {
                val existing = socketDevices[existingIndex]
                socketDevices[existingIndex] = existing.withCopy(
                    name = device.name,
                    pathSeparator = device.pathSeparator,
                    host = device.host,
                    port = device.port,
                    type = device.type,
                    connectType = device.connectType,
                    transportType = DeviceTransportType.WebRtc
                )
            }
        }
        syncConnectedWebRtcDevices(acceptedPeerStates, controller)
        syncCurrentDeskAfterWebRtcStateChange(
            (webRtcPeerSessionStates.value + browserWebRtcPeerSessionStates.value)
                .filterNot { item -> item.peer.id in collisionIds },
        )
    }

    private fun rejectCrossControllerWebRtcPeerIdCollisions(): Set<String> {
        val roomPeerIds = webRtcPeerSessionStates.value.mapTo(mutableSetOf()) { item -> item.peer.id }
        val browserPeerIds = browserWebRtcPeerSessionStates.value.mapTo(mutableSetOf()) { item -> item.peer.id }
        val collisions = findCrossControllerWebRtcPeerIdCollisions(roomPeerIds, browserPeerIds)
        collisions.forEach { deviceId ->
            LogKit.w("检测到跨 WebRTC 控制器 peer id 冲突，已拒绝两侧会话: device=$deviceId")
            pendingWebRtcConnectRequests.remove(deviceId)
            revokeWebRtcApprovalToken(deviceId, webRtcController)
            revokeWebRtcApprovalToken(deviceId, browserWebRtcController)
            webRtcController.disconnectPeer(deviceId)
            browserWebRtcController.disconnectPeer(deviceId)
            socketDevices.removeAll { item ->
                item.transportType == DeviceTransportType.WebRtc && item.id == deviceId
            }
            if (
                socketDevices.none { item ->
                    item.transportType == DeviceTransportType.Http &&
                        item.id == deviceId &&
                        item.httpClient != null
                }
            ) {
                devices.removeAll { item -> item.id == deviceId }
            }
        }
        return collisions
    }

    private fun mapWebRtcStatus(status: WebRtcConnectionStatus): ConnectType {
        return when (status) {
            WebRtcConnectionStatus.Idle -> ConnectType.UnConnect
            WebRtcConnectionStatus.Connecting -> ConnectType.Loading
            WebRtcConnectionStatus.Connected -> ConnectType.Connect
            WebRtcConnectionStatus.Disconnected -> ConnectType.UnConnect
            WebRtcConnectionStatus.Error -> Fail
        }
    }

    private fun SignalingDevice.toWebRtcSocketDevice(connectType: ConnectType): SocketDevice {
        return SocketDevice(
            id = id,
            name = name?.takeIf { item -> item.isNotBlank() } ?: id,
            pathSeparator = pathSeparator ?: "/",
            host = host ?: "",
            port = port ?: 0,
            type = type
                ?.takeIf { item -> item.isNotBlank() }
                ?.let { item -> runCatching { enumValueOf<DeviceType>(item) }.getOrNull() }
                ?: DeviceType.JVM,
            connectType = connectType,
            transportType = DeviceTransportType.WebRtc
        )
    }

    private fun SocketDevice.toConnectedWebRtcDevice(controller: MultiPeerWebRtcController = webRtcController): Device {
        return Device(
            id = id,
            name = name.ifBlank { id },
            pathSeparator = pathSeparator.ifBlank { PathUtils.getPathSeparator() },
            host = mutableMapOf(),
            type = type,
            token = token,
            pathClient = WebRtcDevicePathClient(controller, id),
            bookmarkClient = WebRtcDeviceBookmarkClient(controller, id),
            fileClient = WebRtcDeviceFileClient(controller, id),
        )
    }

    private fun syncConnectedWebRtcDevices(
        peerStates: List<WebRtcPeerSessionSummary>,
        controller: MultiPeerWebRtcController
    ) {
        val connectedPeers = peerStates.filter { item -> item.status == WebRtcConnectionStatus.Connected }
        val connectedIds = buildSet {
            webRtcPeerSessionStates.value.forEach { item ->
                if (item.status == WebRtcConnectionStatus.Connected) add(item.peer.id)
            }
            browserWebRtcPeerSessionStates.value.forEach { item ->
                if (item.status == WebRtcConnectionStatus.Connected) add(item.peer.id)
            }
        }

        devices.removeAll { item ->
            item.id !in connectedIds &&
                socketDevices.any { socket ->
                    socket.transportType == DeviceTransportType.WebRtc && socket.id == item.id
                } &&
                socketDevices.none { socket ->
                    socket.transportType == DeviceTransportType.Http &&
                        socket.id == item.id &&
                        socket.httpClient != null
                }
        }

        connectedPeers.forEach { peerState ->
            val peer = peerState.peer
            val device = peer
                .toWebRtcSocketDevice(ConnectType.Connect)
                .toConnectedWebRtcDevice(controller)
            val index = devices.indexOfFirst { item -> item.id == peer.id }
            if (index == -1) {
                devices.add(device)
            } else if (socketDevices.none { item -> item.id == peer.id && item.transportType == DeviceTransportType.Http && item.httpClient != null }) {
                devices[index] = device
            }
        }
    }

    private fun syncCurrentDeskAfterWebRtcStateChange(peerStates: List<WebRtcPeerSessionSummary>) {
        val fileState = inject<FileState>().value
        val currentDesk = fileState.deskType.value as? Device ?: return
        if (!currentDesk.isWebRtcDesk()) return

        val peerState = peerStates.firstOrNull { item -> item.peer.id == currentDesk.id }
        val shouldFallback =
            peerState == null ||
                peerState.status == WebRtcConnectionStatus.Idle ||
                peerState.status == WebRtcConnectionStatus.Disconnected ||
                peerState.status == WebRtcConnectionStatus.Error
        if (!shouldFallback) return

        val replacement = devices.firstOrNull { item -> item.id == currentDesk.id && item !== currentDesk }
        if (replacement != null) {
            fileState.updateDesk(FileProtocol.Device, replacement)
        } else {
            fileState.updateDesk(FileProtocol.Local, Local())
        }
    }

    private fun Device.isWebRtcDesk(): Boolean {
        return host.isEmpty() &&
            (
                pathClient is WebRtcDevicePathClient ||
                    bookmarkClient is WebRtcDeviceBookmarkClient ||
                    fileClient is WebRtcDeviceFileClient
                )
    }

    private suspend fun handleIncomingWebRtcConnectRequest(
        event: WebRtcConnectRequestEvent,
        controller: MultiPeerWebRtcController
    ) {
        if (!controller.isConnectRequestEventCurrent(event)) return
        if (event.peer.id in rejectCrossControllerWebRtcPeerIdCollisions()) return
        val peer = event.peer
        val decision = resolveWebRtcConnectDecision(peer.id)
        if (!controller.isConnectRequestEventCurrent(event)) return
        if (event.replacedExistingAuthorization) {
            revokeWebRtcApprovalToken(peer.id, controller)
            if (!controller.isConnectRequestEventCurrent(event)) return
        }
        val requestedAt = Clock.System.now().toEpochMilliseconds()
        val currentConnectType = controller.peerSessionStates.value
            .firstOrNull { item -> item.peer.id == peer.id }
            ?.status
            ?.let(::mapWebRtcStatus)
            ?: ConnectType.UnConnect
        upsertWebRtcSocketDevice(peer, currentConnectType)
        if (!controller.isConnectRequestEventCurrent(event)) return

        when (decision) {
            is WebRtcConnectDecision.Approve -> {
                pendingWebRtcConnectRequests.remove(peer.id)
                val preparedToken = prepareWebRtcApprovalToken(
                    deviceId = peer.id,
                    controller = controller,
                    autoAuthorizeRoleId = decision.roleId,
                )
                if (!controller.isConnectRequestEventCurrent(event)) {
                    preparedToken?.let(::rollbackWebRtcApprovalToken)
                    return
                }
                if (preparedToken == null) {
                    LogKit.w(AppStrings.ui_webrtc_auto_approval_failed_failed_generate_access_token_device.format(arg0 = (peer.id).toString()))
                    val requestId = beginConnectionRequest(
                        deviceId = peer.id,
                        requestedAt = requestedAt,
                        deviceName = peer.name,
                    )
                    if (requestId == null) {
                        rejectWebRtcConnectRequest(
                            owner = event.owner,
                            controller = controller,
                            message = "该设备已有待处理连接请求",
                        )
                    } else {
                        pendingWebRtcConnectRequests[peer.id] = PendingWebRtcConnectRequest(
                            peer = peer,
                            controller = controller,
                            owner = event.owner,
                        )
                    }
                } else {
                    if (
                        controller.approveConnectRequest(
                            owner = event.owner,
                            authToken = preparedToken.token,
                        )
                    ) {
                        if (!commitWebRtcApprovalToken(preparedToken)) {
                            LogKit.e(
                                "WebRTC 自动批准令牌提交失败: device=${peer.id}"
                            )
                        }
                    } else {
                        rollbackWebRtcApprovalToken(preparedToken)
                        LogKit.w(
                            "WebRTC 自动批准已失效，回滚未交付令牌: device=${peer.id}"
                        )
                    }
                }
            }

            WebRtcConnectDecision.Reject -> {
                pendingWebRtcConnectRequests.remove(peer.id)
                rejectWebRtcConnectRequest(
                    owner = event.owner,
                    controller = controller,
                )
            }

            WebRtcConnectDecision.Waiting -> {
                val requestId = beginConnectionRequest(
                    deviceId = peer.id,
                    requestedAt = requestedAt,
                    deviceName = peer.name
                )
                if (requestId == null) {
                    rejectWebRtcConnectRequest(
                        owner = event.owner,
                        controller = controller,
                        message = "该设备已有待处理连接请求",
                    )
                } else {
                    pendingWebRtcConnectRequests[peer.id] = PendingWebRtcConnectRequest(
                        peer = peer,
                        controller = controller,
                        owner = event.owner,
                    )
                }
            }
        }
    }

    private suspend fun resolveWebRtcConnectDecision(deviceId: String): WebRtcConnectDecision {
        val queriedDevice = database.deviceConnectQueries
            .queryByIdAndCategory(deviceId, DeviceCategory.SERVER)
            .executeAsOneOrNullAwait()
        return resolveStoredWebRtcConnectDecision(queriedDevice?.connectionType)
    }

    private suspend fun prepareWebRtcApprovalToken(
        deviceId: String,
        controller: MultiPeerWebRtcController,
        autoAuthorizeRoleId: Long? = null,
    ): PreparedWebRtcApprovalToken? {
        val queriedDevice = database.deviceConnectQueries
            .queryByIdAndCategory(deviceId, DeviceCategory.SERVER)
            .executeAsOneOrNullAwait()

        val roleId = if (autoAuthorizeRoleId != null) {
            resolveWebRtcAutoAuthorizeRoleId(database, autoAuthorizeRoleId)
        } else {
            when {
                queriedDevice != null && queriedDevice.roleId > 0L -> queriedDevice.roleId
                SettingsUtils.getBoolean(SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT, false) -> {
                    resolveWebRtcAutoAuthorizeRoleId(
                        database = database,
                        preferredRoleId = SettingsUtils.getLong(
                            SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_ROLE_ID,
                            2L,
                        ),
                    )
                }

                else -> null
            }
        } ?: return null

        val owner = WebRtcApprovalTokenOwner(deviceId, controller)
        val previousToken = webRtcIssuedTokens[owner]
        var token = 32.randomString()
        while (token == previousToken) {
            token = 32.randomString()
        }
        deviceCertificateState.setTokenPermission(
            token = token,
            roleId = roleId,
        )
        return PreparedWebRtcApprovalToken(
            owner = owner,
            token = token,
            previousToken = previousToken,
        )
    }

    private fun commitWebRtcApprovalToken(prepared: PreparedWebRtcApprovalToken): Boolean {
        return settlePreparedWebRtcApprovalToken(prepared, approved = true)
    }

    private fun rollbackWebRtcApprovalToken(prepared: PreparedWebRtcApprovalToken): Boolean {
        return settlePreparedWebRtcApprovalToken(prepared, approved = false)
    }

    private fun settlePreparedWebRtcApprovalToken(
        prepared: PreparedWebRtcApprovalToken,
        approved: Boolean,
    ): Boolean {
        if (webRtcIssuedTokens[prepared.owner] != prepared.previousToken) {
            deviceCertificateState.removeToken(prepared.token)
            return false
        }
        val settlement = resolveWebRtcApprovalTokenRotation(
            previousToken = prepared.previousToken,
            preparedToken = prepared.token,
            approved = approved,
        )
        if (settlement.activeToken == null) {
            webRtcIssuedTokens.remove(prepared.owner)
        } else {
            webRtcIssuedTokens[prepared.owner] = settlement.activeToken
        }
        settlement.tokensToRevoke.forEach(deviceCertificateState::removeToken)
        return true
    }

    private fun rejectWebRtcConnectRequest(
        owner: WebRtcConnectRequestOwner,
        controller: MultiPeerWebRtcController,
        message: String = "连接请求已被拒绝",
    ): Boolean {
        val rejection = controller.rejectConnectRequest(
            owner = owner,
            message = message,
        )
        if (rejection.shouldRevokeAuthorization) {
            revokeWebRtcApprovalToken(owner.remoteId, controller)
        }
        return rejection.wasRejected
    }

    private fun revokeWebRtcApprovalToken(
        deviceId: String,
        controller: MultiPeerWebRtcController? = null,
    ) {
        val owners = webRtcIssuedTokens.keys.filter { owner ->
            owner.deviceId == deviceId &&
                (controller == null || owner.controller === controller)
        }
        owners.forEach { owner ->
            webRtcIssuedTokens.remove(owner)?.let(deviceCertificateState::removeToken)
        }
    }

    private fun upsertWebRtcSocketDevice(peer: SignalingDevice, connectType: ConnectType) {
        val device = peer.toWebRtcSocketDevice(connectType)
        val index = socketDevices.indexOfFirst { item -> item.matchesRecord(device) }
        if (index == -1) {
            socketDevices.add(device)
        } else if (socketDevices[index].transportType == DeviceTransportType.WebRtc) {
            socketDevices[index] = socketDevices[index].withCopy(
                name = device.name,
                pathSeparator = device.pathSeparator,
                host = device.host,
                port = device.port,
                type = device.type,
                connectType = connectType,
                transportType = DeviceTransportType.WebRtc
            )
        }
    }

    val shares = mutableStateListOf<Share>()

    // Map<设备id, Pair<设备链接类型, 结束倒计时>>
    val shareRequest = mutableStateMapOf<String, Pair<DeviceConnectType, Long>>()
    private val shareRequestIds = mutableStateMapOf<String, String>()

    fun updateShareRequest(
        deviceId: String,
        connectionType: DeviceConnectType,
        requestedAt: Long,
        deviceName: String? = null,
        requestInstanceId: String? = null,
        expectedRequestId: String? = null,
    ): Boolean {
        if (expectedRequestId != null && !isCurrentShareRequest(deviceId, expectedRequestId)) {
            return false
        }
        shareRequest[deviceId] = Pair(connectionType, requestedAt)
        if (connectionType == DeviceConnectType.WAITING) {
            val instanceId = requestInstanceId?.takeIf { it.isNotBlank() } ?: secureRandomToken(16)
            val requestId = RequestNotificationFactory.requestId(
                kind = RequestNotificationKind.DeviceShare,
                deviceId = deviceId,
                requestInstanceId = instanceId,
            )
            shareRequestIds[deviceId] = requestId
            scheduleShareTimeout(deviceId, requestedAt, requestId)
            postShareRequestNotification(deviceId, deviceName, requestedAt, instanceId)
        } else {
            clearShareTimeout(deviceId)
            shareRequestIds[deviceId]?.let(::clearShareRequestNotification)
        }
        return true
    }

    fun isCurrentShareRequest(deviceId: String, requestId: String): Boolean {
        return requestId.isNotBlank() && shareRequestIds[deviceId] == requestId
    }

    fun removeShareRequest(deviceId: String, expectedRequestId: String? = null): Boolean {
        if (expectedRequestId != null && !isCurrentShareRequest(deviceId, expectedRequestId)) {
            return false
        }
        val requestId = shareRequestIds.remove(deviceId)
        shareRequest.remove(deviceId)
        shareRequestDevices.remove(deviceId)
        clearShareTimeout(deviceId)
        requestId?.let(::clearShareRequestNotification)
        return true
    }

    // 允许远程设备连接快捷分享服务
    val allowDeviceShareConnection = mutableStateMapOf<String, DeviceShareConnectionGrant>()

    private val shareRequestDevices = mutableStateMapOf<String, SocketDevice>()

    // 共享连接结果 Map<设备Id, 共享连接结果>
    private val shareConnectionResults = mutableStateMapOf<String, DeviceShareConnectionResult>()

    fun publishShareConnectionResult(
        deviceId: String,
        status: FileShareStatus,
        message: String = ""
    ) {
        val result = DeviceShareConnectionResult(status, message)
        shareConnectionResults[deviceId] = result
        shareConnectionResultCleanupJobs.remove(deviceId)?.cancel()
        shareConnectionResultCleanupJobs[deviceId] = mainScope.launch {
            delay(CONNECT_TIMEOUT * 1000L)
            if (shareConnectionResults[deviceId] == result) {
                shareConnectionResults.remove(deviceId)
            }
            shareConnectionResultCleanupJobs.remove(deviceId)
        }
    }

    fun consumeShareConnectionResult(deviceId: String): DeviceShareConnectionResult? {
        shareConnectionResultCleanupJobs.remove(deviceId)?.cancel()
        return shareConnectionResults.remove(deviceId)
    }

    // 设备分享会话任务
    private val shareJobs = mutableMapOf<String, Job>()

    private fun resolveDeviceName(deviceId: String, deviceName: String?): String {
        return deviceName
            ?: socketDevices.firstOrNull { item -> item.id == deviceId }?.name
            ?: deviceId
    }

    fun rememberShareRequestDevice(device: SocketDevice, connectNonce: String): Boolean {
        val retainedDeviceIds = buildSet {
            addAll(shareRequest.keys)
            addAll(shareRequestDevices.keys)
            addAll(shareConnectionResults.keys)
            addAll(shareTimeoutJobs.keys)
        }
        if (!canAdmitShareRequestId(device.id, retainedDeviceIds)) {
            return false
        }
        val existing = shareRequestDevices[device.id]
        if (
            shareRequest[device.id]?.first == DeviceConnectType.WAITING &&
            existing != null &&
            existing.shareConnectNonce != connectNonce
        ) {
            return false
        }
        shareRequestDevices[device.id] = device.withCopy(shareConnectNonce = connectNonce)
        return true
    }

    fun resolveShareRequestDevice(deviceId: String): SocketDevice? {
        return shareRequestDevices[deviceId]
            ?: socketDevices.firstOrNull { item -> item.id == deviceId }
    }

    private fun allowDeviceShareConnection(device: SocketDevice, nonce: String) {
        if (device.id.isBlank() || nonce.isBlank()) return
        allowDeviceShareConnection[device.id] = DeviceShareConnectionGrant(
            deviceId = device.id,
            tlsFingerprintSha256 = device.normalizedTlsFingerprint(),
            nonce = nonce,
            expiresAtMillis = Clock.System.now().toEpochMilliseconds() + CONNECT_TIMEOUT * 1000L,
        )
    }

    fun consumeAllowedDeviceShareConnection(device: SocketDevice, nonce: String): Boolean {
        val grant = allowDeviceShareConnection[device.id] ?: return false
        val now = Clock.System.now().toEpochMilliseconds()
        if (now > grant.expiresAtMillis) {
            allowDeviceShareConnection.remove(device.id)
            return false
        }
        if (!grant.matches(device, nonce, now)) {
            return false
        }
        allowDeviceShareConnection.remove(device.id)
        return true
    }

    private fun postConnectionRequestNotification(
        deviceId: String,
        deviceName: String?,
        requestedAt: Long,
        requestInstanceId: String,
    ): RequestNotificationPostResult {
        val resolvedName = resolveDeviceName(deviceId, deviceName)
        val bundle = RequestNotificationFactory.buildDeviceConnectNotification(
            deviceId = deviceId,
            deviceName = resolvedName,
            timestamp = requestedAt,
            requestInstanceId = requestInstanceId,
            config = notificationConfig
        )
        return RequestNotificationDispatcher.post(notificationState, bundle)
    }

    private fun clearConnectionRequestNotification(requestId: String) {
        RequestNotificationDispatcher.remove(notificationState, requestId)
    }

    private fun postShareRequestNotification(
        deviceId: String,
        deviceName: String?,
        requestedAt: Long,
        requestInstanceId: String,
    ) {
        val resolvedName = resolveDeviceName(deviceId, deviceName)
        val bundle = RequestNotificationFactory.buildDeviceShareNotification(
            deviceId = deviceId,
            deviceName = resolvedName,
            timestamp = requestedAt,
            requestInstanceId = requestInstanceId,
            config = notificationConfig
        )
        RequestNotificationDispatcher.post(notificationState, bundle)
    }

    private fun clearShareRequestNotification(requestId: String) {
        RequestNotificationDispatcher.remove(notificationState, requestId)
    }

    private fun scheduleConnectionTimeout(deviceId: String, requestedAt: Long, requestId: String) {
        connectionTimeoutJobs.remove(deviceId)?.cancel()
        val deadline = requestedAt + CONNECT_TIMEOUT * 1000L
        connectionTimeoutJobs[deviceId] = mainScope.launch {
            while (connectionRequestStatus(deviceId, requestId) == DeviceConnectType.WAITING) {
                val remaining = deadline - Clock.System.now().toEpochMilliseconds()
                if (remaining <= 0) {
                    updateConnectionRequest(
                        deviceId = deviceId,
                        connectionType = DeviceConnectType.REJECTED,
                        requestedAt = Clock.System.now().toEpochMilliseconds(),
                        deviceName = resolveDeviceName(deviceId, pendingWebRtcConnectRequests[deviceId]?.peer?.name),
                        expectedRequestId = requestId,
                    )
                    break
                }
                delay(1000.milliseconds)
            }
            clearConnectionTimeout(deviceId)
        }
    }

    private fun clearConnectionTimeout(deviceId: String) {
        connectionTimeoutJobs.remove(deviceId)?.cancel()
    }

    private fun scheduleShareTimeout(deviceId: String, requestedAt: Long, requestId: String) {
        shareTimeoutJobs.remove(deviceId)?.cancel()
        val deadline = requestedAt + CONNECT_TIMEOUT * 1000L
        shareTimeoutJobs[deviceId] = mainScope.launch {
            while (
                isCurrentShareRequest(deviceId, requestId) &&
                shareRequest[deviceId]?.first == DeviceConnectType.WAITING
            ) {
                val remaining = deadline - Clock.System.now().toEpochMilliseconds()
                if (remaining <= 0) {
                    shareRequest.remove(deviceId)
                    shareRequestIds.remove(deviceId)
                    shareRequestDevices.remove(deviceId)
                    shareTimeoutJobs.remove(deviceId)
                    publishShareConnectionResult(
                        deviceId = deviceId,
                        status = FileShareStatus.REJECTED,
                        message = AppStrings.ui_other_party_did_not_receive
                    )
                    clearShareRequestNotification(requestId)
                    break
                }
                delay(1000.milliseconds)
            }
            clearShareTimeout(deviceId)
        }
    }

    private fun clearShareTimeout(deviceId: String) {
        shareTimeoutJobs.remove(deviceId)?.cancel()
    }

    fun share(device: SocketDevice) {
        // 若已存在任务则先取消，确保最新会话
        shareJobs.remove(device.id)?.cancel()
        fileShareState.sendFileMessage.remove(device.id)

        shareJobs[device.id] = mainScope.launch {
            var httpClient: HttpClient? = null
            try {
                LogKit.i(AppStrings.ui_initiate_shared_short_polling_deviceid_arg0_host_arg1_arg2.format(arg0 = (device.id).toString(), arg1 = (device.host).toString(), arg2 = (device.port).toString()))
                val shareConnectNonce = 32.randomString(includeSpecial = false)
                val selfDevice = getSocketDevice()
                val requestDevice = selfDevice.withCopy(
                    host = selectAdvertisedHttpHost(
                        currentHost = selfDevice.host,
                        targetHost = device.host,
                        candidateHosts = getAllIPAddresses(SocketClientIPEnum.IPV4_UP),
                    )
                )
                val tlsFingerprint = device.normalizedTlsFingerprint()
                val baseUrl = device.deviceApiBaseUrl()
                httpClient = createPinnedNoProxyHttpClient(tlsFingerprint) {
                    expectSuccess = false
                    install(HttpTimeout) {
                        requestTimeoutMillis = 2000
                        connectTimeoutMillis = 2000
                        socketTimeoutMillis = 2000
                    }
                }

                var recordedWaiting = false
                var completedOnce = false
                while (isActive) {
                    val response = httpClient.post("$baseUrl/api/share/heartbeat") {
                        contentType(ContentType.Application.ProtoBuf)
                        setFolderSpanRequestBody(
                            ProtoBufCodec.encode(
                                ShareRequestPollRequest(
                                    device = requestDevice,
                                    checkOnly = completedOnce,
                                    connectNonce = shareConnectNonce
                                )
                            ),
                            encrypted = false
                        )
                    }

                    if (!response.status.isSuccess()) {
                        val error = readHttpResponseException(response)
                        LogKit.w("共享短轮询失败: HTTP ${response.status.value} ${error.message}")
                        if (completedOnce) {
                            LogKit.i(AppStrings.ui_shared_connection_was_disconnected_abnormally_clean_up_session_deviceid.format(arg0 = (device.id).toString()))
                            markShareDisconnected(device.id)
                            return@launch
                        }
                        fileShareState.sendFile[device.id] = FileShareStatus.ERROR
                        break
                    }

                    val pollResponse = try {
                        val bytes = response.folderSpanBodyBytes()
                        ProtoBufCodec.decode<ShareRequestPollResponse>(bytes)
                    } catch (e: Exception) {
                        LogKit.e(AppStrings.ui_shared_short_poll_parsing_failed_arg0.format(arg0 = (e.message).toString()), e)
                        if (completedOnce) {
                            LogKit.i(AppStrings.ui_shared_connection_was_disconnected_abnormally_clean_up_session_deviceid.format(arg0 = (device.id).toString()))
                            markShareDisconnected(device.id)
                            return@launch
                        }
                        fileShareState.sendFile[device.id] = FileShareStatus.ERROR
                        break
                    }

                    val fileShareStatus = pollResponse.status
                    val responseMessage = pollResponse.message
                    LogKit.d(AppStrings.ui_shared_short_polling_status_status_arg0_deviceid_arg1.format(arg0 = (fileShareStatus).toString(), arg1 = (device.id).toString()))
                    if (completedOnce && fileShareStatus != FileShareStatus.COMPLETED) {
                        LogKit.i(AppStrings.ui_shared_connection_has_been_disconnected_clean_up_session_deviceid.format(arg0 = (device.id).toString()))
                        markShareDisconnected(device.id)
                        return@launch
                    }
                    if (fileShareStatus == FileShareStatus.REJECTED) {
                        LogKit.i(AppStrings.ui_sharing_request_denied_clearing_session_deviceid_arg0.format(arg0 = (device.id).toString()))
                        markShareRejected(
                            deviceId = device.id,
                            message = responseMessage.ifBlank { AppStrings.ui_other_party_did_not_receive }
                        )
                        return@launch
                    }
                    when (fileShareStatus) {
                        FileShareStatus.SENDING -> {}
                        FileShareStatus.ERROR -> {
                            if (responseMessage.isNotBlank()) {
                                fileShareState.sendFileMessage[device.id] = responseMessage
                            }
                        }

                        FileShareStatus.COMPLETED -> {
                            if (!completedOnce) {
                                LogKit.i(AppStrings.ui_shared_short_polling_completed_other_party_allowed_connect_deviceid.format(arg0 = (device.id).toString()))
                                allowDeviceShareConnection(device, shareConnectNonce)
                                completedOnce = true
                            }
                        }

                        FileShareStatus.WAITING -> {
                            LogKit.d(AppStrings.ui_shared_short_polling_waiting_confirmation_other_party_deviceid_arg0.format(arg0 = (device.id).toString()))
                            allowDeviceShareConnection(device, shareConnectNonce)
                            if (!recordedWaiting) {
                                recordedWaiting = true
                                withContext(Dispatchers.Default) {
                                    fileShareState.shareToDevices[device.id]?.second?.forEach { fileSimpleInfo ->
                                        shareHistoryStore.add(
                                            ShareHistoryInput(
                                                fileName = fileSimpleInfo.name,
                                                filePath = fileSimpleInfo.path,
                                                fileSize = fileSimpleInfo.size,
                                                isDirectory = fileSimpleInfo.isDirectory,
                                                sourceDeviceId = "",
                                                sourceDeviceName = AppStrings.ui_me,
                                                sourceDeviceType = DeviceType.JS,
                                                targetDeviceId = device.id,
                                                targetDeviceName = device.name,
                                                targetDeviceType = device.type,
                                                isOutgoing = true,
                                                status = fileShareStatus,
                                                errorMessage = "",
                                                savePath = "",
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    fileShareState.sendFile[device.id] = fileShareStatus

                    if (!completedOnce &&
                        fileShareStatus != FileShareStatus.WAITING &&
                        fileShareStatus != FileShareStatus.SENDING
                    ) {
                        break
                    }
                    delay(if (completedOnce) 2000.milliseconds else 1000.milliseconds)
                }
            } catch (_: CancellationException) {
                // 取消分享会话：重置状态
                LogKit.d(AppStrings.ui_shared_short_polling_session_canceled_deviceid_arg0.format(arg0 = (device.id).toString()))
            } catch (e: Exception) {
                LogKit.e(AppStrings.ui_shared_short_polling_session_exception_arg0.format(arg0 = (e.message).toString()), e)
                fileShareState.sendFile[device.id] = FileShareStatus.ERROR
            } finally {
                // 关闭本次会话的 HttpClient
                runCatching { httpClient?.close() }
                LogKit.d(AppStrings.ui_shared_short_polling_session_ended_closed_deviceid_arg0.format(arg0 = (device.id).toString()))
            }
        }
    }

    fun cancelShare(deviceId: String) {
        // 取消共享轮询任务
        shareJobs.remove(deviceId)?.cancel()
        // 撤销允许连接标记，避免对方继续访问
        allowDeviceShareConnection.remove(deviceId)
        shareRequestDevices.remove(deviceId)
        // 清理状态与数据，恢复为未开始
        val shareState = fileShareState
        shareState.sendFileMessage.remove(deviceId)
        val tokensToRemove = shareState.deviceToken
            .filterValues { item -> item.deviceId == deviceId }
            .keys
            .toList()
        tokensToRemove.forEach { token ->
            shareState.deviceToken.remove(token)
        }
        shareState.shareToDevices.remove(deviceId)
        shareState.sendFile.remove(deviceId)
    }

    fun markShareDisconnected(deviceId: String, message: String = AppStrings.ui_user_disconnected) {
        cancelShare(deviceId)
        val shareState = fileShareState
        shareState.sendFile[deviceId] = FileShareStatus.ERROR
        shareState.sendFileMessage[deviceId] = message
    }

    fun markShareRejected(deviceId: String, message: String = AppStrings.ui_other_party_did_not_receive) {
        cancelShare(deviceId)
        val shareState = fileShareState
        shareState.sendFile[deviceId] = FileShareStatus.REJECTED
        if (message.isNotBlank()) {
            shareState.sendFileMessage[deviceId] = message
        }
    }


    fun connectShare(
        device: SocketDevice,
        action: DeviceShareRequestAction = DeviceShareRequestAction.View,
        savePath: String? = null
    ) {
        mainScope.launch(Dispatchers.Default) {
            try {
                val clientManager = HttpShareRouteClientManager()
                clientManager.share(device, action = action, savePath = savePath)
            } catch (e: Exception) {
                LogKit.e(AppStrings.ui_connection_sharing_failed_arg0.format(arg0 = (e.message).toString()), e)
            }
        }
    }
}

data class DeviceShareConnectionGrant(
    val deviceId: String,
    val tlsFingerprintSha256: String,
    val nonce: String,
    val expiresAtMillis: Long,
) {
    fun matches(device: SocketDevice, requestNonce: String, nowMillis: Long): Boolean {
        if (device.id != deviceId || nowMillis > expiresAtMillis) return false
        val expectedFingerprint = normalizeTlsFingerprintSha256(tlsFingerprintSha256)
        val actualFingerprint = device.normalizedTlsFingerprint()
        return !(expectedFingerprint.isBlank() || actualFingerprint.isBlank() || expectedFingerprint != actualFingerprint) && nonce.constantTimeEquals(requestNonce)
    }
}

data class DeviceShareConnectionResult(
    val status: FileShareStatus,
    val message: String,
)

private fun String.constantTimeEquals(other: String): Boolean {
    val expected = encodeToByteArray()
    val actual = other.encodeToByteArray()
    var diff = expected.size xor actual.size
    val maxSize = maxOf(expected.size, actual.size)
    for (index in 0 until maxSize) {
        val expectedByte = expected.getOrNull(index)?.toInt() ?: 0
        val actualByte = actual.getOrNull(index)?.toInt() ?: 0
        diff = diff or (expectedByte xor actualByte)
    }
    return diff == 0
}
