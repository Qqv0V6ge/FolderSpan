package app.filemanager.service.webrtc

import app.filemanager.PlatformType
import app.filemanager.createSettings
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.extensions.formatFileSize
import app.filemanager.extensions.randomString
import app.filemanager.getSocketDevice
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.data.AppendToFileRequest
import app.filemanager.service.data.CreateBookmarkRequest
import app.filemanager.service.data.CreateFileRequest
import app.filemanager.service.data.CreateFolderRequest
import app.filemanager.service.data.CopyPathControlRequest
import app.filemanager.service.data.CopyPathProgress
import app.filemanager.service.data.CopyPathRequest
import app.filemanager.service.data.CreateDirectoryRequest
import app.filemanager.service.data.DeleteBookmarkRequest
import app.filemanager.service.data.DeleteRequest
import app.filemanager.service.data.DeleteDirectoryRequest
import app.filemanager.service.data.DeviceThemeRequest
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.data.GetFileByPathAndNameRequest
import app.filemanager.service.data.GetFileByPathRequest
import app.filemanager.service.data.ListRequest
import app.filemanager.service.data.PathExistsRequest
import app.filemanager.service.data.ReadBytesRequest
import app.filemanager.service.data.ReadFileLinesRequest
import app.filemanager.service.data.RenameRequest
import app.filemanager.service.data.SerializableResult
import app.filemanager.service.data.UpdateBookmarkRequest
import app.filemanager.service.data.WriteBytesRequest
import app.filemanager.service.data.toResult
import app.filemanager.service.data.toSerializableResult
import app.filemanager.service.path.DevicePathEntries
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.path.restoreDevicePathEntries
import app.filemanager.ui.state.file.DrawerBookmark
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray

data class WebRtcPeerSessionSummary(
    val peer: SignalingDevice,
    val status: WebRtcConnectionStatus,
    val displayStatus: WebRtcPeerSessionDisplayStatus,
    val isOfferer: Boolean,
    val isSelectedTarget: Boolean,
    val isPreferredPeer: Boolean,
    val isAwaitingApproval: Boolean
)

data class WebRtcConnectRequestEvent(
    val peer: SignalingDevice,
    val roomId: String
)

internal fun buildWebRtcTransferProgressId(peerId: String, transferId: String): String {
    return "$peerId::$transferId"
}

internal fun FileSimpleInfo.normalizeWebRtcRemoteProtocolId(remoteId: String): FileSimpleInfo {
    if (protocol != FileProtocol.Device || remoteId.isBlank() || protocolId == remoteId) {
        return this
    }
    return withCopy(protocolId = remoteId)
}

internal fun FileInfo.normalizeWebRtcRemoteProtocolId(remoteId: String): FileInfo {
    if (protocol != FileProtocol.Device || remoteId.isBlank() || protocolId == remoteId) {
        return this
    }
    return copy(protocolId = remoteId)
}

internal fun chooseTransferTargetPeerId(
    selectedPeerId: String?,
    preferredPeerId: String?,
    connectedPeerIds: Set<String>,
    availablePeerIds: Set<String>
): String? {
    return when {
        !selectedPeerId.isNullOrBlank() && selectedPeerId in connectedPeerIds -> selectedPeerId
        !preferredPeerId.isNullOrBlank() && preferredPeerId in connectedPeerIds -> preferredPeerId
        connectedPeerIds.isNotEmpty() -> connectedPeerIds.sorted().first()
        !selectedPeerId.isNullOrBlank() && selectedPeerId in availablePeerIds -> selectedPeerId
        !preferredPeerId.isNullOrBlank() && preferredPeerId in availablePeerIds -> preferredPeerId
        availablePeerIds.isNotEmpty() -> availablePeerIds.sorted().first()
        else -> null
    }
}

internal fun shouldResetApprovalOnInboundConnectRequest(isConnected: Boolean): Boolean {
    return !isConnected
}

internal fun shouldReconnectAfterConnectApproved(
    isConnected: Boolean,
    hasPendingAccessTokenRequest: Boolean
): Boolean {
    return !isConnected && !hasPendingAccessTokenRequest
}

internal fun shouldDisconnectOnConnectRejected(
    isConnected: Boolean,
    hasPendingAccessTokenRequest: Boolean
): Boolean {
    return !isConnected && !hasPendingAccessTokenRequest
}

internal fun shouldReuseConnectedSessionForConnectRequest(isConnected: Boolean): Boolean {
    return isConnected
}

@OptIn(ExperimentalSerializationApi::class)
class MultiPeerWebRtcController(
    private val scope: CoroutineScope,
    private val pathService: DevicePathService? = null,
    private val bookmarkService: DeviceBookmarkService? = null,
    private val fileService: DeviceFileService? = null,
    private val fileCopyService: DeviceFileCopyService? = null,
    private val themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
) {
    @Serializable
    private data class FileMeta(
        val id: String,
        val name: String,
        val size: Long,
        val mime: String? = null,
        val streams: Int? = null,
        val chunkSize: Int? = null
    )

    private enum class ChannelRole {
        Control,
        Legacy,
        Stream
    }

    private enum class ChannelOrigin {
        Local,
        Remote
    }

    private data class StreamLabelInfo(
        val transferId: String,
        val transferIdBytes: ByteArray,
        val streamIndex: Int
    )

    private data class ReceiveTransferState(
        val progressId: String,
        val rawTransferId: String,
        val name: String,
        val totalBytes: Long,
        val tracker: SpeedTracker,
        val striped: Boolean,
        val incomingFileTarget: IncomingFileTarget? = null,
        val receivedRangeTracker: ReceivedByteRangeTracker? = null,
        var receivedBytes: Long = 0L,
        var lastProgressBytes: Long = 0L,
        var lastProgressAtMs: Long = 0L,
        val mutex: Mutex = Mutex()
    )

    private data class IncomingFileTarget(
        val transferId: String,
        val finalPath: String,
        val totalBytes: Long,
        val onProgress: (suspend (Long, Long) -> Unit)? = null,
        val localResult: CompletableDeferred<Result<Boolean>>? = null,
        val writeMutex: Mutex = Mutex(),
    )

    private data class ReceiveProgressDecision(
        val receivedBytes: Long,
        val snapshot: SpeedSnapshot,
        val addedBytes: Long,
        val shouldPublish: Boolean
    )

    private data class PayloadCompletionState(
        val receivedBytes: Long,
        val totalBytes: Long,
        val missingRanges: List<WebRtcFileStreamMissingRange>
    )

    private sealed class OutgoingChunk {
        abstract val offset: Long
        abstract val payloadSize: Int

        data class Payload(
            override val offset: Long,
            val data: ByteArray
        ) : OutgoingChunk() {
            override val payloadSize: Int
                get() = data.size
        }

        data class Random(
            override val offset: Long,
            override val payloadSize: Int
        ) : OutgoingChunk()
    }

    private enum class FrameSendResult {
        Sent,
        Closed,
        Failed
    }

    private inner class PeerSession(initialPeer: SignalingDevice) {
        var peer: SignalingDevice = initialPeer
        var status: WebRtcConnectionStatus = WebRtcConnectionStatus.Idle
        var isOfferer: Boolean = false
        var connectRequested: Boolean = false
        var manualDisconnect: Boolean = false
        var started: Boolean = false
        var generation: Int = 0
        var keepAliveJob: Job? = null
        var peerConnection: WebRtcPeerConnection? = null
        var peerConnectionState: WebRtcPeerConnectionState? = null
        var controlChannel: WebRtcDataChannel? = null
        var legacyChannel: WebRtcDataChannel? = null
        var payloadChannel: WebRtcDataChannel? = null
        val activeChannels = mutableSetOf<WebRtcDataChannel>()
        val inboundStreamChannels = mutableMapOf<String, MutableList<WebRtcDataChannel>>()
        val receiveTransfers = mutableMapOf<String, ReceiveTransferState>()
        val pendingIncomingFileTargets = mutableMapOf<String, IncomingFileTarget>()
        val pendingStripedRanges = mutableMapOf<String, ReceivedByteRangeTracker>()
        val receiveOrder = ArrayDeque<String>()
        val receiveMutex = Mutex()
        val sendSemaphore = Semaphore(maxConcurrentOutgoingTransfers)
        val outgoingTransferMutex = Mutex()
        var activeOutgoingTransferCount: Int = 0
        var remoteTransportCapabilities: WebRtcTransportCapabilities? = null
        val remoteIceCandidates = mutableListOf<WebRtcIceCandidate>()
        var isRelayConnection: Boolean = false

        val remoteId: String
            get() = peer.id

        fun primaryChannel(): WebRtcDataChannel? {
            return controlChannel?.takeIf { it.state == WebRtcDataChannelState.Open }
                ?: legacyChannel?.takeIf { it.state == WebRtcDataChannelState.Open }
        }

        fun isConnected(): Boolean {
            return status == WebRtcConnectionStatus.Connected && primaryChannel() != null
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val transferLogIntervalMs = 1000L
    private val transferPublishIntervalMs = 100L
    private val transferPublishStepBytes = 512 * 1024L
    private val controlLabel = "control"
    private val legacyLabel = "file"
    private val payloadLabel = WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL
    private val streamLabelPrefix = "file:"
    private val frameKeepAlive: Byte = 0
    private val frameMeta: Byte = 1
    private val frameChunk: Byte = 2
    private val frameTransport: Byte = 3
    private val frameDeviceRpc: Byte = 4
    private val frameCopyProgress: Byte = 5
    private val frameFileStreamControl: Byte = 6
    private val keepAliveIntervalMs = 5000L
    private val bufferedAmountLimitBytes = 4L * 1024L * 1024L
    private val bufferedAmountDelayMs = 2L
    private val deviceRpcTimeoutMs = 10_000L
    private val fileStreamPrepareTimeoutMs = 10_000L
    private val fileStreamResultTimeoutMs = 60_000L
    private val fileStreamRecoveryMaxRounds = 4
    private val streamOpenTimeoutMs = 8000L
    private val transportCapabilityWaitTimeoutMs = 1500L
    private val transferProgressBatchIntervalMs = 50L
    private val transferProgressWorkerFlushBytes = transferPublishStepBytes
    private val stripedWindowLeaseFrames = 4
    private val maxConcurrentOutgoingTransfers = 1
    private val accessTokenRequestTimeoutMs = 600_000L

    private val peerSessions = mutableMapOf<String, PeerSession>()
    private val latestTransfers = mutableMapOf<String, TransferProgress>()
    private val loggedTransferProgress = mutableMapOf<String, Int>()
    private val loggedTransferTimeMs = mutableMapOf<String, Long>()
    private val publishedTransferBytes = mutableMapOf<String, Long>()
    private val publishedTransferTimeMs = mutableMapOf<String, Long>()
    private val pendingOutboundApprovalIds = mutableSetOf<String>()
    private val pendingInboundApprovalIds = mutableSetOf<String>()
    private val approvedPeerIds = mutableSetOf<String>()
    private val peerDeviceAuthTokens = mutableMapOf<String, String>()
    private val pendingDeviceRpcRequests = mutableMapOf<String, CompletableDeferred<WebRtcDeviceRpcEnvelope>>()
    private val pendingDeviceRpcMutex = Mutex()
    private val pendingCopyProgressChannels = mutableMapOf<String, Channel<CopyPathProgress>>()
    private val pendingCopyProgressMutex = Mutex()
    private val pendingFileStreamReady = mutableMapOf<String, CompletableDeferred<WebRtcFileStreamControlEnvelope>>()
    private val pendingFileStreamReadyMutex = Mutex()
    private val pendingFileStreamPayloadReady =
        mutableMapOf<String, CompletableDeferred<WebRtcFileStreamControlEnvelope>>()
    private val pendingFileStreamPayloadReadyMutex = Mutex()
    private val pendingFileStreamResults = mutableMapOf<String, Channel<WebRtcFileStreamControlEnvelope>>()
    private val pendingFileStreamResultMutex = Mutex()
    private val pendingPeerAccessTokenRequests = mutableMapOf<String, CompletableDeferred<Result<String>>>()
    private val pendingPeerAccessTokenRequestMutex = Mutex()

    private var signalingClient: WebRtcSignalingClient? = null
    private var signalingJob: Job? = null
    private var signalingClosedJob: Job? = null
    private var sendJob: Job? = null
    private var sendScope: CoroutineScope? = null
    private var currentConfig: WebRtcConfig? = null

    private val _connectionStatus = MutableStateFlow(WebRtcConnectionStatus.Idle)
    val connectionStatus: StateFlow<WebRtcConnectionStatus> = _connectionStatus.asStateFlow()

    private val _activeRoomConfig = MutableStateFlow<WebRtcConfig?>(null)
    val activeRoomConfig: StateFlow<WebRtcConfig?> = _activeRoomConfig.asStateFlow()

    private val _transfers = MutableStateFlow<Map<String, TransferProgress>>(emptyMap())
    val transfers: StateFlow<Map<String, TransferProgress>> = _transfers.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _availablePeers = MutableStateFlow<List<SignalingDevice>>(emptyList())
    val availablePeers: StateFlow<List<SignalingDevice>> = _availablePeers.asStateFlow()

    private val _suggestedRemoteId = MutableStateFlow<String?>(null)
    val suggestedRemoteId: StateFlow<String?> = _suggestedRemoteId.asStateFlow()

    private val _selectedTransferPeerId = MutableStateFlow<String?>(null)
    val selectedTransferPeerId: StateFlow<String?> = _selectedTransferPeerId.asStateFlow()

    private val _peerSessionStates = MutableStateFlow<List<WebRtcPeerSessionSummary>>(emptyList())
    val peerSessionStates: StateFlow<List<WebRtcPeerSessionSummary>> = _peerSessionStates.asStateFlow()
    private val _connectRequests = MutableSharedFlow<WebRtcConnectRequestEvent>(extraBufferCapacity = 16)
    val connectRequests = _connectRequests

    fun requestPeerConnection(remoteId: String) {
        val config = currentConfig ?: run {
            _lastError.value = "请先加入房间"
            return
        }
        if (remoteId.isBlank()) {
            _lastError.value = "远端 Device ID 不能为空"
            return
        }
        if (!isPeerAvailable(remoteId)) {
            _lastError.value = "目标设备已离线"
            return
        }
        val session = ensureSession(remoteId)
        session.manualDisconnect = false
        pendingOutboundApprovalIds += remoteId
        if (!shouldReuseConnectedSessionForConnectRequest(session.isConnected())) {
            session.connectRequested = false
            session.status = WebRtcConnectionStatus.Connecting
            approvedPeerIds.remove(remoteId)
        }
        if (_selectedTransferPeerId.value.isNullOrBlank()) {
            _selectedTransferPeerId.value = remoteId
        }
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                SignalingMessage(
                    type = "connect-request",
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    ts = nowMs()
                )
            )
        }
    }

    fun connect(config: WebRtcConfig) {
        disconnectInternal(clearConfig = true, clearTransfers = true)
        resetSendScope()
        _selectedTransferPeerId.value = config.remoteDeviceId.takeIf { it.isNotBlank() }
        _suggestedRemoteId.value = config.remoteDeviceId.takeIf { it.isNotBlank() }
        if (config.wssUrl.isBlank() || config.roomId.isBlank() || config.localDeviceId.isBlank()) {
            _lastError.value = "连接参数不完整"
            _connectionStatus.value = WebRtcConnectionStatus.Error
            return
        }
        if (!isValidRoomId(config.roomId)) {
            _lastError.value = "Room ID 无效（需 base64url 256-bit）"
            _connectionStatus.value = WebRtcConnectionStatus.Error
            return
        }
        currentConfig = config
        _activeRoomConfig.value = config

        LogKit.i(
            "WebRTC room connect: wss=${config.wssUrl} room=${config.roomId} " +
                "local=${config.localDeviceId} preferred=${config.remoteDeviceId} " +
                "ice=${config.iceServers.flatMap { it.urls }} unreliable=${config.unreliableMode}"
        )

        _connectionStatus.value = WebRtcConnectionStatus.Connecting
        connectSignaling(config)
    }

    fun disconnect() {
        disconnectInternal(clearConfig = true, clearTransfers = true)
    }

    fun updateRemoteDeviceId(remoteId: String) {
        val config = currentConfig
        if (config != null && config.remoteDeviceId != remoteId) {
            val updatedConfig = config.copy(remoteDeviceId = remoteId)
            currentConfig = updatedConfig
            _activeRoomConfig.value = updatedConfig
        }
        _selectedTransferPeerId.value = remoteId.takeIf { it.isNotBlank() }
        _suggestedRemoteId.value = remoteId.takeIf { it.isNotBlank() }
        publishPeerSessionStates()
    }

    fun connectPeer(remoteId: String) {
        val config = currentConfig ?: run {
            _lastError.value = "请先加入房间"
            return
        }
        if (remoteId.isBlank()) {
            _lastError.value = "远端 Device ID 不能为空"
            return
        }
        val session = ensureSession(remoteId)
        session.manualDisconnect = false
        session.connectRequested = true
        session.isOfferer = config.localDeviceId < remoteId
        if (session.peerConnection == null) {
            setupPeerConnection(session)
        } else if (session.status == WebRtcConnectionStatus.Idle) {
            session.status = WebRtcConnectionStatus.Connecting
        }
        if (_selectedTransferPeerId.value.isNullOrBlank()) {
            _selectedTransferPeerId.value = remoteId
        }
        publishPeerSessionStates()
        if (session.isOfferer && isPeerAvailable(remoteId)) {
            startOfferIfNeeded(session)
        }
    }

    fun disconnectPeer(remoteId: String) {
        pendingOutboundApprovalIds.remove(remoteId)
        pendingInboundApprovalIds.remove(remoteId)
        approvedPeerIds.remove(remoteId)
        peerDeviceAuthTokens.remove(remoteId)
        scope.launch {
            failPendingPeerAccessTokenRequests(remoteId = remoteId, reason = "连接已关闭")
        }
        val session = peerSessions.remove(remoteId) ?: return
        session.manualDisconnect = true
        session.connectRequested = false
        failActiveTransfersForPeer(remoteId, "连接已关闭")
        closeSessionResources(session, reason = "连接已关闭")
        publishPeerSessionStates()
    }

    private fun isPeerAvailable(remoteId: String): Boolean {
        return _availablePeers.value.any { it.id == remoteId }
    }

    fun sendFiles(files: List<FileSimpleInfo>) {
        if (files.isEmpty()) return
        val session = resolveActiveTransferSession() ?: run {
            _lastError.value = "未选择已连接的目标设备"
            return
        }
        val senderScope = sendScope ?: run {
            _lastError.value = "连接未就绪"
            return
        }
        files.forEach { file ->
            if (session.sendSemaphore.availablePermits == 0) {
                LogKit.w("Queue transfer: peer=${session.remoteId} file=${file.name} (concurrency limit)")
            }
            senderScope.launch(Dispatchers.Default) {
                session.sendSemaphore.withPermit {
                    sendFile(session, file)
                }
            }
        }
    }

    fun sendRandomData(sizeBytes: Long) {
        if (sizeBytes <= 0L) return
        val session = resolveActiveTransferSession() ?: run {
            _lastError.value = "未选择已连接的目标设备"
            return
        }
        val senderScope = sendScope ?: run {
            _lastError.value = "连接未就绪"
            return
        }
        senderScope.launch(Dispatchers.Default) {
            session.sendSemaphore.withPermit {
                sendRandomPayload(session, sizeBytes)
            }
        }
    }

    suspend fun uploadLocalFileToPeer(
        remoteId: String,
        source: FileSimpleInfo,
        destPath: String,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
    ): Result<Boolean> {
        if (source.isDirectory) {
            return Result.failure(IllegalArgumentException("暂不支持目录流传输"))
        }
        val authToken = awaitPeerAccessToken(remoteId).getOrElse { error ->
            return Result.failure(error)
        }
        val session = peerSessions[remoteId]
            ?.takeIf { it.isConnected() }
            ?: return Result.failure(IllegalStateException("目标设备未连接"))
        val transferId = 12.randomString(includeSpecial = false)
        val readyDeferred = registerPendingFileStreamReady(transferId)
        val payloadReadyDeferred = registerPendingFileStreamPayloadReady(transferId)
        val resultChannel = registerPendingFileStreamResult(transferId)

        return try {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceive,
                    transferId = transferId,
                    authToken = authToken,
                    path = destPath,
                    name = source.name,
                    fileSize = source.size,
                    mimeType = source.mineType
                )
            )
            val ready = withTimeout(fileStreamPrepareTimeoutMs) { readyDeferred.await() }
            if (!ready.success) {
                return Result.failure(IllegalStateException(ready.errorMessage.ifBlank { "远端拒绝接收文件" }))
            }
            session.sendSemaphore.withPermit {
                beginOutgoingTransfer(session)
                try {
                    sendPreparedFile(
                        session = session,
                        file = source,
                        transferId = transferId,
                        awaitReceiverPayloadReady = payloadReadyDeferred,
                        awaitReceiverResult = resultChannel,
                        onProgress = onProgress,
                    ).map { true }
                } finally {
                    endOutgoingTransfer(session)
                }
            }
        } finally {
            pendingFileStreamReadyMutex.withLock {
                pendingFileStreamReady.remove(transferId)
            }
            pendingFileStreamPayloadReadyMutex.withLock {
                pendingFileStreamPayloadReady.remove(transferId)
            }
            pendingFileStreamResultMutex.withLock {
                pendingFileStreamResults.remove(transferId)
            }?.close()
        }
    }

    suspend fun downloadPeerFileToLocal(
        remoteId: String,
        source: FileSimpleInfo,
        destPath: String,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
    ): Result<Boolean> {
        if (source.isDirectory) {
            return Result.failure(IllegalArgumentException("暂不支持目录流传输"))
        }
        val authToken = awaitPeerAccessToken(remoteId).getOrElse { error ->
            return Result.failure(error)
        }
        val session = peerSessions[remoteId]
            ?.takeIf { it.isConnected() }
            ?: return Result.failure(IllegalStateException("目标设备未连接"))
        val transferId = 12.randomString(includeSpecial = false)
        val readyDeferred = registerPendingFileStreamReady(transferId)
        val localResult = CompletableDeferred<Result<Boolean>>()
        val target = prepareIncomingFileTarget(
            finalPath = destPath,
            totalBytes = source.size,
            transferId = transferId,
            onProgress = onProgress,
            localResult = localResult,
        )
        session.receiveMutex.withLock {
            session.pendingIncomingFileTargets[transferId] = target
        }

        return try {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSend,
                    transferId = transferId,
                    authToken = authToken,
                    path = source.path
                )
            )
            val ready = withTimeout(fileStreamPrepareTimeoutMs) { readyDeferred.await() }
            if (!ready.success) {
                cleanupIncomingFileTarget(target)
                session.receiveMutex.withLock {
                    session.pendingIncomingFileTargets.remove(transferId)
                }
                return Result.failure(IllegalStateException(ready.errorMessage.ifBlank { "远端拒绝发送文件" }))
            }
            val downloadTimeoutMs = if (session.isRelayConnection && source.size > 0) {
                // For relay: estimate at conservative 256KB/s minimum, with 3x safety
                val conservativeSpeedBps = 256L * 1024L
                val estimatedSec = source.size.toDouble() / conservativeSpeedBps
                (estimatedSec * 3.0 * 1000).toLong().coerceIn(fileStreamResultTimeoutMs, 600_000L)
            } else {
                fileStreamResultTimeoutMs
            }
            withTimeout(downloadTimeoutMs) {
                localResult.await()
            }
        } finally {
            pendingFileStreamReadyMutex.withLock {
                pendingFileStreamReady.remove(transferId)
            }
        }
    }

    suspend fun getPeerRootPaths(remoteId: String): Result<List<PathInfo>> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.RootPaths,
            requestPayload = null,
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<List<PathInfo>>(envelope.payload))
            }
        }
    }

    suspend fun listPeerPath(remoteId: String, request: ListRequest): Result<List<FileSimpleInfo>> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.List,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                val result = ProtoBuf.decodeFromByteArray<SerializableResult<DevicePathEntries>>(envelope.payload).toResult()
                result.map { entries ->
                    restoreDevicePathEntries(request.path, entries)
                        .map { info -> info.normalizeWebRtcRemoteProtocolId(remoteId) }
                }
            }
        }
    }

    suspend fun existsPeerPath(remoteId: String, request: PathExistsRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.Exists,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun createPeerDirectory(remoteId: String, request: CreateDirectoryRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.CreateDirectory,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun deletePeerDirectory(remoteId: String, request: DeleteDirectoryRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.DeleteDirectory,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun getPeerBookmarks(remoteId: String): Result<List<DrawerBookmark>> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetBookmarks,
            requestPayload = null,
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<List<DrawerBookmark>>(envelope.payload))
            }
        }
    }

    suspend fun createPeerBookmark(remoteId: String, request: CreateBookmarkRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.CreateBookmark,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun updatePeerBookmark(remoteId: String, request: UpdateBookmarkRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.UpdateBookmark,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun deletePeerBookmark(remoteId: String, request: DeleteBookmarkRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.DeleteBookmark,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun renamePeerFiles(remoteId: String, request: RenameRequest): Result<List<Result<Boolean>>> {
        return requestBatchBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.RenameFiles,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun createPeerFolders(remoteId: String, request: CreateFolderRequest): Result<List<Result<Boolean>>> {
        return requestBatchBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.CreateFolders,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun createPeerFiles(remoteId: String, request: CreateFileRequest): Result<List<Result<Boolean>>> {
        return requestBatchBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.CreateFiles,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun deletePeerFiles(remoteId: String, request: DeleteRequest): Result<List<Result<Boolean>>> {
        return requestBatchBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.DeleteFiles,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun writePeerBytes(remoteId: String, request: WriteBytesRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.WriteBytes,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun readPeerBytes(remoteId: String, request: ReadBytesRequest): Result<ByteArray> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ReadBytes,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<ByteArray>(envelope.payload))
            }
        }
    }

    suspend fun getPeerFileByPath(remoteId: String, request: GetFileByPathRequest): Result<FileSimpleInfo> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetFileByPath,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<FileSimpleInfo>(envelope.payload)
                        .normalizeWebRtcRemoteProtocolId(remoteId)
                )
            }
        }
    }

    suspend fun getPeerFileByPathAndName(remoteId: String, request: GetFileByPathAndNameRequest): Result<FileSimpleInfo> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetFileByPathAndName,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<FileSimpleInfo>(envelope.payload)
                        .normalizeWebRtcRemoteProtocolId(remoteId)
                )
            }
        }
    }

    suspend fun getPeerFileInfoByPath(remoteId: String, request: GetFileByPathRequest): Result<FileInfo> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetFileInfoByPath,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<FileInfo>(envelope.payload)
                        .normalizeWebRtcRemoteProtocolId(remoteId)
                )
            }
        }
    }

    suspend fun getPeerFileInfoByPathAndName(remoteId: String, request: GetFileByPathAndNameRequest): Result<FileInfo> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetFileInfoByPathAndName,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<FileInfo>(envelope.payload)
                        .normalizeWebRtcRemoteProtocolId(remoteId)
                )
            }
        }
    }

    suspend fun readPeerFileLines(remoteId: String, request: ReadFileLinesRequest): Result<List<String>> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ReadFileLines,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<List<String>>(envelope.payload))
            }
        }
    }

    suspend fun appendPeerFile(remoteId: String, request: AppendToFileRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.AppendToFile,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun copyPeerPath(
        remoteId: String,
        request: CopyPathRequest,
        onProgress: (suspend (CopyPathProgress) -> Unit)? = null,
    ): Result<Boolean> {
        val copyRequestId = request.requestId.ifBlank { "copy:${12.randomString(includeSpecial = false)}" }
        val progressChannel = Channel<CopyPathProgress>(capacity = Channel.BUFFERED)
        pendingCopyProgressMutex.withLock {
            pendingCopyProgressChannels[copyRequestId] = progressChannel
        }

        return try {
            val startResult = requestBooleanDeviceRpc(
                remoteId = remoteId,
                method = WebRtcDeviceRpcMethod.CopyPath,
                requestPayload = ProtoBuf.encodeToByteArray(request.copy(requestId = copyRequestId)),
            )
            if (startResult.isFailure || !startResult.getOrDefault(false)) {
                return startResult
            }

            var terminal: CopyPathProgress? = null
            while (true) {
                val progress = progressChannel.receive()
                onProgress?.invoke(progress)
                if (progress.done) {
                    terminal = progress
                    break
                }
            }
            val terminalEvent = terminal ?: return Result.failure(IllegalStateException("复制进度中断"))
            if (!terminalEvent.success) {
                return Result.failure(Exception(terminalEvent.message.ifBlank { "复制失败" }))
            }
            Result.success(true)
        } catch (error: Throwable) {
            Result.failure(error)
        } finally {
            pendingCopyProgressMutex.withLock {
                pendingCopyProgressChannels.remove(copyRequestId)
            }
            progressChannel.close()
        }
    }

    suspend fun controlPeerCopy(remoteId: String, request: CopyPathControlRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ControlCopy,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun getPeerTheme(remoteId: String, isDark: Boolean): Result<DeviceThemeResponse> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetTheme,
            requestPayload = ProtoBuf.encodeToByteArray(DeviceThemeRequest(isDark)),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<DeviceThemeResponse>(envelope.payload))
            }
        }
    }

    private fun disconnectInternal(clearConfig: Boolean, clearTransfers: Boolean) {
        sendJob?.cancel()
        sendJob = null
        sendScope = null
        closeCurrentSignalingConnection()

        val sessions = peerSessions.values.toList()
        peerSessions.clear()
        pendingOutboundApprovalIds.clear()
        pendingInboundApprovalIds.clear()
        approvedPeerIds.clear()
        peerDeviceAuthTokens.clear()
        failPendingDeviceRpcRequests("房间连接已关闭")
        scope.launch {
            failPendingPeerAccessTokenRequests(reason = "房间连接已关闭")
        }
        scope.launch {
            failPendingFileStreamWaiters("房间连接已关闭")
        }
        sessions.forEach { session ->
            session.manualDisconnect = true
            session.connectRequested = false
            closeSessionResources(session, reason = "房间连接已关闭")
        }

        _availablePeers.value = emptyList()
        _peerSessionStates.value = emptyList()
        _selectedTransferPeerId.value = null
        _suggestedRemoteId.value = null
        _lastError.value = null
        _connectionStatus.value = WebRtcConnectionStatus.Idle

        if (clearTransfers) {
            latestTransfers.clear()
            loggedTransferProgress.clear()
            loggedTransferTimeMs.clear()
            publishedTransferBytes.clear()
            publishedTransferTimeMs.clear()
            _transfers.value = emptyMap()
        }
        if (clearConfig) {
            currentConfig = null
            _activeRoomConfig.value = null
        }
    }

    private fun resetSendScope() {
        sendJob?.cancel()
        sendJob = SupervisorJob()
        sendScope = CoroutineScope(scope.coroutineContext + sendJob!!)
    }

    private fun connectSignaling(config: WebRtcConfig) {
        closeCurrentSignalingConnection()
        val signaling = WebRtcSignalingClient(config.wssUrl)
        signalingClient = signaling
        signaling.connect(scope)
        signalingJob = signaling.messages.onEach { message ->
            handleSignal(message)
        }.launchIn(scope)
        signalingClosedJob = signaling.closedEvents.onEach {
            if (signalingClient !== signaling) return@onEach
            signalingClient = null
            signalingJob?.cancel()
            signalingJob = null
            if (currentConfig == null) return@onEach
            handleUnexpectedRoomDisconnect("Signaling WebSocket disconnected")
        }.launchIn(scope)

        scope.launch {
            sendSignaling(
                SignalingMessage(
                    type = "join",
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    ts = nowMs()
                )
            )
        }
    }

    private fun closeCurrentSignalingConnection() {
        signalingClosedJob?.cancel()
        signalingClosedJob = null
        signalingJob?.cancel()
        signalingJob = null
        val client = signalingClient
        signalingClient = null
        scope.launch {
            client?.close()
        }
    }

    private fun handleUnexpectedRoomDisconnect(reason: String) {
        if (currentConfig == null) return
        LogKit.w("WebRTC room disconnected: $reason")
        disconnectInternal(clearConfig = false, clearTransfers = true)
        _connectionStatus.value = WebRtcConnectionStatus.Disconnected
        _lastError.value = "WebRTC 房间连接已关闭，请手动重新连接"
    }

    private fun handleUnexpectedPeerDisconnect(
        session: PeerSession,
        reason: String,
        status: WebRtcConnectionStatus = WebRtcConnectionStatus.Disconnected
    ) {
        if (session.manualDisconnect) return
        pendingOutboundApprovalIds.remove(session.remoteId)
        pendingInboundApprovalIds.remove(session.remoteId)
        approvedPeerIds.remove(session.remoteId)
        peerDeviceAuthTokens.remove(session.remoteId)
        failActiveTransfersForPeer(session.remoteId, reason)
        scope.launch {
            failPendingPeerAccessTokenRequests(remoteId = session.remoteId, reason = reason)
        }
        closeSessionResources(session, reason)
        session.connectRequested = false
        session.status = status
        _lastError.value = "与设备 ${session.peer.name?.takeIf { it.isNotBlank() } ?: session.remoteId} 的连接已断开，请手动重新连接"
        publishPeerSessionStates()
    }

    private fun handleSignal(message: SignalingMessage) {
        val config = currentConfig ?: return
        LogKit.d(
            "Signal recv: type=${message.type} from=${message.from?.id} to=${message.to?.id} room=${message.roomId}"
        )
        message.from?.let { updatePeers(config.localDeviceId, listOf(it), appendOnly = true) }
        when (message.type) {
            "joined" -> {
                val peers = message.peers.orEmpty()
                _connectionStatus.value = WebRtcConnectionStatus.Connected
                updatePeers(config.localDeviceId, peers)
            }

            "peer-joined" -> {
                message.from?.let { peer ->
                    updatePeers(config.localDeviceId, listOf(peer), appendOnly = true)
                }
            }

            "connect-request" -> {
                val remote = message.from ?: return
                val session = ensureSession(remote.id, remote)
                pendingInboundApprovalIds += remote.id
                if (shouldResetApprovalOnInboundConnectRequest(session.isConnected())) {
                    approvedPeerIds.remove(remote.id)
                }
                publishPeerSessionStates()
                _connectRequests.tryEmit(
                    WebRtcConnectRequestEvent(
                        peer = remote,
                        roomId = message.roomId ?: config.roomId
                    )
                )
            }

            "connect-approved" -> {
                val remote = message.from ?: return
                val session = ensureSession(remote.id, remote)
                val isConnected = session.isConnected()
                pendingOutboundApprovalIds.remove(remote.id)
                pendingInboundApprovalIds.remove(remote.id)
                approvedPeerIds.add(remote.id)
                val authToken = message.authToken?.takeIf { it.isNotBlank() }
                if (authToken != null) {
                    peerDeviceAuthTokens[remote.id] = authToken
                }
                scope.launch {
                    val pendingAccessTokenRequest = completePendingPeerAccessTokenRequest(
                        remoteId = remote.id,
                        result = authToken
                            ?.let { Result.success(it) }
                            ?: Result.failure(IllegalStateException("远端未签发访问令牌"))
                    )
                    publishPeerSessionStates()
                    if (shouldReconnectAfterConnectApproved(isConnected, pendingAccessTokenRequest)) {
                        connectPeer(remote.id)
                    }
                }
            }

            "connect-rejected" -> {
                val remote = message.from ?: return
                val session = ensureSession(remote.id, remote)
                val isConnected = session.isConnected()
                pendingOutboundApprovalIds.remove(remote.id)
                pendingInboundApprovalIds.remove(remote.id)
                scope.launch {
                    val pendingAccessTokenRequest = completePendingPeerAccessTokenRequest(
                        remoteId = remote.id,
                        result = Result.failure(IllegalStateException(message.errorMessage ?: "远端拒绝签发访问令牌"))
                    )
                    if (shouldDisconnectOnConnectRejected(isConnected, pendingAccessTokenRequest)) {
                        approvedPeerIds.remove(remote.id)
                        peerDeviceAuthTokens.remove(remote.id)
                        session.connectRequested = false
                        session.status = WebRtcConnectionStatus.Error
                        session.manualDisconnect = true
                        closeSessionPeerConnection(session)
                    }
                    publishPeerSessionStates()
                    _lastError.value = message.errorMessage ?: "远端拒绝了连接请求"
                }
            }

            "offer" -> {
                val sdp = message.sdp ?: return
                val remote = message.from ?: return
                if (remote.id !in approvedPeerIds) {
                    _lastError.value = "未获授权的 WebRTC 连接请求"
                    LogKit.w("忽略未授权 offer: remote=${remote.id}")
                    return
                }
                val session = ensureSession(remote.id, remote)
                session.manualDisconnect = false
                session.connectRequested = true
                session.isOfferer = false
                _suggestedRemoteId.value = remote.id
                if (_selectedTransferPeerId.value.isNullOrBlank()) {
                    _selectedTransferPeerId.value = remote.id
                }
                if (session.peerConnection == null) {
                    setupPeerConnection(session)
                }
                scope.launch {
                    val pc = session.peerConnection ?: return@launch
                    runCatching {
                        pc.setRemoteDescription(WebRtcSessionDescription(WebRtcSdpType.Offer, sdp))
                        val answer = pc.createAnswer()
                        pc.setLocalDescription(answer)
                        sendSignaling(
                            SignalingMessage(
                                type = "answer",
                                roomId = config.roomId,
                                from = resolveLocalDevice(config),
                                to = session.peer.asTargetDevice(),
                                sdp = answer.sdp,
                                ts = nowMs()
                            )
                        )
                    }.onFailure { error ->
                        session.status = WebRtcConnectionStatus.Error
                        publishPeerSessionStates()
                        _lastError.value = error.message ?: "处理 offer 失败"
                        LogKit.w("处理 WebRTC offer 失败: remote=${session.remoteId} ${error.message}")
                    }
                }
            }

            "answer" -> {
                val sdp = message.sdp ?: return
                val remote = message.from ?: return
                val session = ensureSession(remote.id, remote)
                scope.launch {
                    runCatching {
                        session.peerConnection?.setRemoteDescription(
                            WebRtcSessionDescription(WebRtcSdpType.Answer, sdp)
                        )
                    }.onFailure { error ->
                        session.status = WebRtcConnectionStatus.Error
                        publishPeerSessionStates()
                        _lastError.value = error.message ?: "处理 answer 失败"
                        LogKit.w("处理 WebRTC answer 失败: remote=${session.remoteId} ${error.message}")
                    }
                }
            }

            "ice" -> {
                val candidate = message.candidate ?: return
                val remote = message.from ?: return
                val session = ensureSession(remote.id, remote)
                if (session.peerConnection == null) {
                    setupPeerConnection(session)
                }
                val iceCandidate = WebRtcIceCandidate(
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex,
                    candidate = candidate.candidate
                )
                session.remoteIceCandidates.add(iceCandidate)
                updateRelayDetection(session)
                scope.launch {
                    runCatching {
                        session.peerConnection?.addIceCandidate(iceCandidate)
                    }.onFailure { error ->
                        LogKit.w("添加 ICE 失败: remote=${session.remoteId} ${error.message}")
                    }
                }
            }

            "peer-left" -> {
                val remoteId = message.from?.id ?: return
                updatePeers(config.localDeviceId, listOf(SignalingDevice(id = remoteId)), removeOnly = true)
                pendingOutboundApprovalIds.remove(remoteId)
                pendingInboundApprovalIds.remove(remoteId)
                approvedPeerIds.remove(remoteId)
                peerDeviceAuthTokens.remove(remoteId)
                scope.launch {
                    failPendingPeerAccessTokenRequests(remoteId = remoteId, reason = "远端已离线")
                }
                peerSessions.remove(remoteId)?.let { session ->
                    session.manualDisconnect = true
                    session.connectRequested = false
                    failActiveTransfersForPeer(remoteId, "远端已离线")
                    closeSessionResources(session, reason = "远端已离线")
                }
                publishPeerSessionStates()
            }

            "error" -> {
                _lastError.value = message.errorMessage ?: message.code ?: "信令错误"
                _connectionStatus.value = WebRtcConnectionStatus.Error
            }
        }
    }

    private fun ensureSession(remoteId: String, incomingPeer: SignalingDevice? = null): PeerSession {
        val existing = peerSessions[remoteId]
        if (existing != null) {
            if (incomingPeer != null) {
                existing.peer = mergeSignalingDevice(existing.peer, incomingPeer)
            } else {
                _availablePeers.value.firstOrNull { it.id == remoteId }?.let { peer ->
                    existing.peer = mergeSignalingDevice(existing.peer, peer)
                }
            }
            publishPeerSessionStates()
            return existing
        }

        val peer = incomingPeer
            ?: _availablePeers.value.firstOrNull { it.id == remoteId }
            ?: SignalingDevice(id = remoteId)
        val session = PeerSession(peer)
        session.isOfferer = currentConfig?.localDeviceId?.let { it < remoteId } == true
        peerSessions[remoteId] = session
        publishPeerSessionStates()
        return session
    }

    private fun setupPeerConnection(session: PeerSession) {
        closeSessionPeerConnection(session)
        val config = currentConfig ?: return
        val pc = createPeerConnection(config.iceServers, session.remoteId).getOrElse { error ->
            session.peerConnection = null
            session.status = WebRtcConnectionStatus.Error
            publishPeerSessionStates()
            _lastError.value = "创建 PeerConnection 失败: ${error.message ?: "unknown"}"
            return
        }
        val generation = session.generation
        session.peerConnection = pc
        session.peerConnectionState = WebRtcPeerConnectionState.New
        session.remoteTransportCapabilities = null
        session.status = WebRtcConnectionStatus.Connecting
        session.started = false
        publishPeerSessionStates()

        pc.onIceCandidate.onEach { candidate ->
            if (generation != session.generation) return@onEach
            if (candidate.candidate.isBlank()) return@onEach
            sendSignaling(
                SignalingMessage(
                    type = "ice",
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    candidate = SignalingIceCandidate(
                        sdpMid = candidate.sdpMid,
                        sdpMLineIndex = candidate.sdpMLineIndex,
                        candidate = candidate.candidate
                    ),
                    ts = nowMs()
                )
            )
        }.launchIn(scope)

        pc.onDataChannel.onEach { channel ->
            if (generation != session.generation) return@onEach
            attachDataChannel(session, channel, generation, ChannelOrigin.Remote)
        }.launchIn(scope)

        pc.onConnectionStateChange.onEach { state ->
            if (generation != session.generation) return@onEach
            session.peerConnectionState = state
            val mapped = when (state) {
                WebRtcPeerConnectionState.New,
                WebRtcPeerConnectionState.Connecting -> WebRtcConnectionStatus.Connecting
                WebRtcPeerConnectionState.Connected -> {
                    if (session.primaryChannel() != null) {
                        WebRtcConnectionStatus.Connected
                    } else {
                        WebRtcConnectionStatus.Connecting
                    }
                }
                WebRtcPeerConnectionState.Disconnected -> WebRtcConnectionStatus.Disconnected
                WebRtcPeerConnectionState.Failed -> WebRtcConnectionStatus.Error
                WebRtcPeerConnectionState.Closed -> WebRtcConnectionStatus.Disconnected
            }
            session.status = mapped
            publishPeerSessionStates()
            if (
                state == WebRtcPeerConnectionState.Disconnected ||
                state == WebRtcPeerConnectionState.Failed ||
                state == WebRtcPeerConnectionState.Closed
            ) {
                LogKit.w("PeerConnection state: remote=${session.remoteId} state=$state")
                if (!session.manualDisconnect && session.connectRequested) {
                    handleUnexpectedPeerDisconnect(
                        session = session,
                        reason = "PeerConnection $state",
                        status = if (state == WebRtcPeerConnectionState.Failed) {
                            WebRtcConnectionStatus.Error
                        } else {
                            WebRtcConnectionStatus.Disconnected
                        }
                    )
                }
            }
        }.launchIn(scope)
    }

    private fun createPeerConnection(
        iceServers: List<WebRtcIceServerConfig>,
        remoteId: String
    ): Result<WebRtcPeerConnection> {
        var lastError: Throwable? = null
        buildWebRtcIceServerAttempts(iceServers).forEach { attempt ->
            val result = runCatching { WebRtcPeerConnection(attempt.iceServers) }
            if (result.isSuccess) {
                if (attempt.label != "configured") {
                    LogKit.w(
                        "PeerConnection created with fallback: remote=$remoteId " +
                            "attempt=${attempt.label} ice=${attempt.iceServers.toDebugSummary()}"
                    )
                }
                return result
            }
            lastError = result.exceptionOrNull()
            LogKit.w(
                "PeerConnection create failed: remote=$remoteId " +
                    "attempt=${attempt.label} ice=${attempt.iceServers.toDebugSummary()} " +
                    "reason=${lastError?.message}",
                lastError
            )
        }
        return Result.failure(lastError ?: IllegalStateException("Creating PeerConnection failed"))
    }

    private fun startOfferIfNeeded(session: PeerSession) {
        val config = currentConfig ?: return
        if (session.started) return
        if (!session.isOfferer) return
        val pc = session.peerConnection ?: return
        session.started = true
        val generation = session.generation
        val options = resolveControlChannelOptions(config)
        val channel = pc.createDataChannel(
            label = controlLabel,
            ordered = options.ordered,
            maxRetransmits = options.maxRetransmits
        )
        if (channel != null) {
            attachDataChannel(session, channel, generation, ChannelOrigin.Local)
        } else {
            LogKit.w("Create control channel failed: remote=${session.remoteId}")
        }
        val deliveryMode = resolveStreamDeliveryMode(config)
        if (
            createPersistentPayloadChannel(
                session = session,
                pc = pc,
                ordered = deliveryMode.ordered,
                maxRetransmits = deliveryMode.maxRetransmits,
                generation = generation
            ) == null
        ) {
            LogKit.w("Create persistent payload channel failed: remote=${session.remoteId}")
        }
        scope.launch {
            runCatching {
                val offer = pc.createOffer()
                pc.setLocalDescription(offer)
                sendSignaling(
                    SignalingMessage(
                        type = "offer",
                        roomId = config.roomId,
                        from = resolveLocalDevice(config),
                        to = session.peer.asTargetDevice(),
                        sdp = offer.sdp,
                        ts = nowMs()
                    )
                )
            }.onFailure { error ->
                session.started = false
                session.status = WebRtcConnectionStatus.Error
                publishPeerSessionStates()
                _lastError.value = error.message ?: "创建 offer 失败"
                LogKit.w("创建 WebRTC offer 失败: remote=${session.remoteId} ${error.message}")
            }
        }
    }

    private fun attachDataChannel(
        session: PeerSession,
        channel: WebRtcDataChannel,
        generation: Int,
        origin: ChannelOrigin
    ) {
        val channelLabel = channel.label
        val role = resolveChannelRole(channelLabel)
        val isPersistentPayloadChannel = isWebRtcPersistentPayloadChannelLabel(channelLabel)
        val streamInfo = if (role == ChannelRole.Stream) parseStreamLabel(channelLabel) else null
        when (role) {
            ChannelRole.Control -> {
                if (session.controlChannel != null && session.controlChannel != channel) {
                    LogKit.w("Duplicate control channel ignored: remote=${session.remoteId} label=$channelLabel")
                    runCatching { channel.close() }
                    return
                }
                session.controlChannel = channel
            }
            ChannelRole.Legacy -> {
                session.legacyChannel = channel
            }
            ChannelRole.Stream -> {
                if (isPersistentPayloadChannel) {
                    val existing = session.payloadChannel
                    if (
                        existing != null &&
                        existing != channel &&
                        !shouldRecreateWebRtcPersistentPayloadChannel(existing.label, existing.state)
                    ) {
                        LogKit.w(
                            "Duplicate payload channel ignored: remote=${session.remoteId} label=$channelLabel origin=$origin"
                        )
                        runCatching { channel.close() }
                        return
                    }
                    session.payloadChannel = channel
                } else if (origin == ChannelOrigin.Remote && streamInfo != null) {
                    session.inboundStreamChannels.getOrPut(streamInfo.transferId) { mutableListOf() }.add(channel)
                }
            }
        }
        session.activeChannels.add(channel)
        LogKit.i(
            "DataChannel attached: remote=${session.remoteId} label=$channelLabel role=$role origin=$origin state=${channel.state}"
        )

        suspend fun handleOpenEvent() {
            if (generation != session.generation) return
            if (role == ChannelRole.Control || (role == ChannelRole.Legacy && session.controlChannel == null)) {
                session.status = WebRtcConnectionStatus.Connected
                publishPeerSessionStates()
                startKeepAlive(session, channel, generation)
                sendLocalTransportCapabilities(session, channel, generation)
            }
        }

        channel.onOpen.onEach {
            handleOpenEvent()
        }.launchIn(scope)

        if (channel.state == WebRtcDataChannelState.Open) {
            scope.launch(Dispatchers.Default) {
                handleOpenEvent()
            }
        }

        channel.onClose.onEach {
            if (generation != session.generation) return@onEach
            session.activeChannels.remove(channel)
            if (role == ChannelRole.Control && session.controlChannel == channel) {
                session.controlChannel = null
            }
            if (role == ChannelRole.Legacy && session.legacyChannel == channel) {
                session.legacyChannel = null
            }
            if (role == ChannelRole.Stream) {
                if (isPersistentPayloadChannel && session.payloadChannel == channel) {
                    session.payloadChannel = null
                }
                handleStreamClosed(session, channelLabel, isPersistentPayloadChannel)
            }
            LogKit.w(
                "DataChannel closed: remote=${session.remoteId} label=$channelLabel role=$role buffered=${channel.bufferedAmount}"
            )
            if (
                isPersistentPayloadChannel &&
                session.isOfferer &&
                !session.manualDisconnect &&
                session.connectRequested &&
                session.primaryChannel() != null
            ) {
                recreatePersistentPayloadChannelAsync(session, generation)
            }
            if (role == ChannelRole.Control || (role == ChannelRole.Legacy && session.controlChannel == null)) {
                stopKeepAlive(session)
                session.remoteTransportCapabilities = null
                session.status = WebRtcConnectionStatus.Disconnected
                publishPeerSessionStates()
                if (!session.manualDisconnect && session.connectRequested) {
                    handleUnexpectedPeerDisconnect(session, "DataChannel closed")
                }
            }
        }.launchIn(scope)

        scope.launch(Dispatchers.Default) {
            channel.onMessage.collect { data ->
                if (generation != session.generation) return@collect
                handleIncomingData(session, data, role, channelLabel, streamInfo)
            }
        }
    }

    private fun createPersistentPayloadChannel(
        session: PeerSession,
        pc: WebRtcPeerConnection,
        ordered: Boolean,
        maxRetransmits: Int?,
        generation: Int
    ): WebRtcDataChannel? {
        val existing = session.payloadChannel
        if (!shouldRecreateWebRtcPersistentPayloadChannel(existing?.label, existing?.state)) {
            return existing
        }
        val channel = pc.createDataChannel(
            label = payloadLabel,
            ordered = ordered,
            maxRetransmits = maxRetransmits
        )
        if (channel != null) {
            attachDataChannel(session, channel, generation, ChannelOrigin.Local)
        }
        return channel
    }

    private suspend fun ensurePersistentPayloadChannel(
        session: PeerSession,
        ordered: Boolean,
        maxRetransmits: Int?,
        generation: Int,
        timeoutMs: Long = streamOpenTimeoutMs
    ): WebRtcDataChannel? {
        if (generation != session.generation) return null
        val current = session.payloadChannel
        if (!shouldRecreateWebRtcPersistentPayloadChannel(current?.label, current?.state)) {
            return if (awaitChannelOpen(current!!, timeoutMs)) current else null
        }

        if (session.isOfferer) {
            val pc = session.peerConnection ?: return null
            createPersistentPayloadChannel(
                session = session,
                pc = pc,
                ordered = ordered,
                maxRetransmits = maxRetransmits,
                generation = generation
            )
        }

        val deadline = nowMs() + timeoutMs
        while (nowMs() < deadline) {
            if (generation != session.generation) return null
            val payloadChannel = session.payloadChannel
            if (!shouldRecreateWebRtcPersistentPayloadChannel(payloadChannel?.label, payloadChannel?.state)) {
                val remaining = (deadline - nowMs()).coerceAtLeast(1L)
                if (awaitChannelOpen(payloadChannel!!, remaining)) {
                    return payloadChannel
                }
            }
            delay(20L)
        }

        val payloadChannel = session.payloadChannel
        return payloadChannel?.takeIf {
            !shouldRecreateWebRtcPersistentPayloadChannel(it.label, it.state) &&
                it.state == WebRtcDataChannelState.Open
        }
    }

    private fun recreatePersistentPayloadChannelAsync(session: PeerSession, generation: Int) {
        val config = currentConfig ?: return
        val pc = session.peerConnection ?: return
        if (generation != session.generation) return
        val deliveryMode = resolveStreamDeliveryMode(config)
        scope.launch(Dispatchers.Default) {
            if (generation != session.generation) return@launch
            if (!shouldRecreateWebRtcPersistentPayloadChannel(session.payloadChannel?.label, session.payloadChannel?.state)) {
                return@launch
            }
            val recreated = createPersistentPayloadChannel(
                session = session,
                pc = pc,
                ordered = deliveryMode.ordered,
                maxRetransmits = deliveryMode.maxRetransmits,
                generation = generation
            )
            if (recreated == null) {
                LogKit.w("Recreate persistent payload channel failed: remote=${session.remoteId}")
            }
        }
    }

    private suspend fun handleIncomingData(
        session: PeerSession,
        payload: ByteArray,
        role: ChannelRole,
        label: String,
        streamInfo: StreamLabelInfo?
    ) {
        if (payload.isEmpty()) return
        when (payload[0]) {
            frameKeepAlive -> return
            frameMeta -> handleMetaFrame(session, payload)
            frameChunk -> handleChunkFrame(session, payload, role, label, streamInfo)
            frameDeviceRpc -> handleDeviceRpcFrame(session, payload)
            frameCopyProgress -> handleCopyProgressFrame(payload)
            frameTransport -> handleTransportFrame(session, payload, role, label)
            frameFileStreamControl -> handleFileStreamControlFrame(session, payload)
        }
    }

    private suspend fun handleCopyProgressFrame(payload: ByteArray) {
        val envelope = runCatching {
            decodeWebRtcCopyProgressEnvelope(payload.copyOfRange(1, payload.size))
        }.getOrElse { error ->
            LogKit.w("复制进度帧解码失败: ${error.message}")
            return
        }
        val channel = pendingCopyProgressMutex.withLock {
            pendingCopyProgressChannels[envelope.requestId]
        } ?: return
        channel.trySend(envelope.progress)
        if (envelope.progress.done) {
            pendingCopyProgressMutex.withLock {
                pendingCopyProgressChannels.remove(envelope.requestId)
            }
            channel.close()
        }
    }

    private suspend fun handleFileStreamControlFrame(session: PeerSession, payload: ByteArray) {
        val envelope = runCatching {
            decodeWebRtcFileStreamControlEnvelope(payload.copyOfRange(1, payload.size))
        }.getOrElse { error ->
            LogKit.w("文件流控制帧解码失败: remote=${session.remoteId} msg=${error.message}")
            return
        }
        if (
            envelope.type == WebRtcFileStreamControlType.PayloadReady ||
            envelope.type == WebRtcFileStreamControlType.TransferResult ||
            envelope.type == WebRtcFileStreamControlType.PayloadComplete
        ) {
            LogKit.i(
                "文件流控制帧接收: remote=${session.remoteId} transferId=${envelope.transferId} " +
                    "type=${envelope.type} success=${envelope.success} error=${envelope.errorMessage}"
            )
        }

        when (envelope.type) {
            WebRtcFileStreamControlType.PrepareReceive -> handlePrepareReceiveFileRequest(session, envelope)
            WebRtcFileStreamControlType.PrepareReceiveResult,
            WebRtcFileStreamControlType.RequestSendResult -> {
                pendingFileStreamReadyMutex.withLock {
                    pendingFileStreamReady.remove(envelope.transferId)
                }?.complete(envelope)
            }
            WebRtcFileStreamControlType.PayloadReady -> {
                pendingFileStreamPayloadReadyMutex.withLock {
                    pendingFileStreamPayloadReady.remove(envelope.transferId)
                }?.complete(envelope)
            }
            WebRtcFileStreamControlType.RequestSend -> handleRequestSendFile(session, envelope)
            WebRtcFileStreamControlType.PayloadComplete -> handlePayloadComplete(session, envelope)
            WebRtcFileStreamControlType.TransferResult -> {
                pendingFileStreamResultMutex.withLock {
                    pendingFileStreamResults[envelope.transferId]
                }?.trySend(envelope)
            }
        }
    }

    private suspend fun handlePrepareReceiveFileRequest(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ) {
        val service = fileService ?: run {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "当前设备未启用文件 RPC"
                )
            )
            return
        }
        val validation = service.prepareStreamWrite(
            authToken = envelope.authToken,
            path = envelope.path,
            fileSize = envelope.fileSize,
        )
        if (validation.isFailure || !validation.getOrDefault(false)) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = validation.exceptionOrNull()?.message ?: "准备接收失败"
                )
            )
            return
        }
        val target = prepareIncomingFileTarget(
            finalPath = envelope.path,
            totalBytes = envelope.fileSize.coerceAtLeast(0L),
            transferId = envelope.transferId,
        )
        session.receiveMutex.withLock {
            session.pendingIncomingFileTargets[envelope.transferId] = target
        }
        LogKit.i(
            "准备接收文件成功: remote=${session.remoteId} transferId=${envelope.transferId} " +
                "path=${envelope.path} size=${envelope.fileSize}"
        )
        sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.PrepareReceiveResult,
                transferId = envelope.transferId,
                success = true
            )
        )
    }

    private suspend fun handleRequestSendFile(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ) {
        val service = fileService ?: run {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = "当前设备未启用文件 RPC"
                )
            )
            return
        }
        val sourceResult = service.prepareStreamRead(envelope.authToken, envelope.path)
        val file = sourceResult.getOrElse { error ->
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = error.message ?: "准备发送失败"
                )
            )
            return
        }
        sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.RequestSendResult,
                transferId = envelope.transferId,
                success = true,
                name = file.name,
                fileSize = file.size,
                mimeType = file.mineType
            )
        )
        val payloadReadyDeferred = registerPendingFileStreamPayloadReady(envelope.transferId)
        val resultChannel = registerPendingFileStreamResult(envelope.transferId)
        scope.launch(Dispatchers.Default) {
            try {
                val result = session.sendSemaphore.withPermit {
                    beginOutgoingTransfer(session)
                    try {
                        sendPreparedFile(
                            session = session,
                            file = file,
                            transferId = envelope.transferId,
                            awaitReceiverPayloadReady = payloadReadyDeferred,
                            awaitReceiverResult = resultChannel,
                        )
                    } finally {
                        endOutgoingTransfer(session)
                    }
                }
                if (result.isFailure) {
                    LogKit.w(
                        "按需发送远端文件失败: remote=${session.remoteId} path=${envelope.path} " +
                            "transferId=${envelope.transferId} msg=${result.exceptionOrNull()?.message}"
                    )
                }
            } finally {
                pendingFileStreamPayloadReadyMutex.withLock {
                    pendingFileStreamPayloadReady.remove(envelope.transferId)
                }
                pendingFileStreamResultMutex.withLock {
                    pendingFileStreamResults.remove(envelope.transferId)
                }?.close()
            }
        }
    }

    private suspend fun handlePayloadComplete(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ) {
        val state = session.receiveMutex.withLock { session.receiveTransfers[envelope.transferId] } ?: return
        val completion = state.mutex.withLock {
            val missingRanges = state.receivedRangeTracker?.missingRanges(state.totalBytes).orEmpty()
            PayloadCompletionState(
                receivedBytes = state.receivedBytes,
                totalBytes = state.totalBytes,
                missingRanges = buildWebRtcFileStreamMissingRanges(missingRanges, state.totalBytes),
            )
        }
        if (completion.receivedBytes >= completion.totalBytes || completion.missingRanges.isEmpty()) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = true,
                closeStreams = true,
            )
            return
        }
        LogKit.w(
            "文件缺块等待重传: remote=${session.remoteId} transferId=${state.rawTransferId} " +
                "received=${completion.receivedBytes}/${completion.totalBytes} missing=${completion.missingRanges.size}"
        )
        sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.TransferResult,
                transferId = state.rawTransferId,
                success = false,
                errorMessage = "缺少数据块",
                missingRanges = completion.missingRanges,
            )
        )
    }

    private suspend fun handleTransportFrame(
        session: PeerSession,
        payload: ByteArray,
        role: ChannelRole,
        label: String
    ) {
        if (role != ChannelRole.Control && role != ChannelRole.Legacy) {
            LogKit.w("Ignore transport frame on non-control channel: remote=${session.remoteId} label=$label role=$role")
            return
        }
        val capabilities = runCatching {
            json.decodeFromString(
                WebRtcTransportCapabilities.serializer(),
                payload.decodeToString(startIndex = 1, endIndex = payload.size)
            )
        }.getOrNull()
        if (capabilities == null) {
            LogKit.w("Ignore invalid transport frame: remote=${session.remoteId} label=$label role=$role size=${payload.size}")
            return
        }
        val sanitized = sanitizeWebRtcTransportCapabilities(capabilities)
        session.remoteTransportCapabilities = sanitized
        LogKit.i(
            "Transport capabilities recv: remote=${session.remoteId} platform=${sanitized.platformType} " +
                "profile=${sanitized.profileLabel} streams=${sanitized.maxStreams} " +
                "chunk=${sanitized.maxChunkPayloadBytes} queue=${sanitized.maxStreamQueueCapacity} " +
                "buffered=${sanitized.maxBufferedAmountLimit}/${sanitized.maxTotalBufferedAmountLimit} " +
                "delay=${sanitized.bufferedAmountDelayMs}ms frame=${sanitized.maxFrameBytes}"
        )
    }

    private suspend fun handleDeviceRpcFrame(session: PeerSession, payload: ByteArray) {
        val envelope = runCatching {
            decodeWebRtcDeviceRpcEnvelope(
                payload.copyOfRange(1, payload.size)
            )
        }.getOrElse { error ->
            LogKit.w("RPC 帧解码失败: remote=${session.remoteId} msg=${error.message}")
            return
        }

        if (envelope.isResponse) {
            val pending = pendingDeviceRpcMutex.withLock {
                pendingDeviceRpcRequests.remove(envelope.requestId)
            }
            pending?.complete(envelope)
            return
        }

        val response = try {
            when (envelope.method) {
                WebRtcDeviceRpcMethod.RootPaths -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val result = service.rootPaths(envelope.authToken)
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: "获取根路径失败"
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrDefault(emptyList()))
                        )
                    }
                }

                WebRtcDeviceRpcMethod.List -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val request = ProtoBuf.decodeFromByteArray<ListRequest>(envelope.payload)
                    val result = service.list(envelope.authToken, request).toSerializableResult()
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = ProtoBuf.encodeToByteArray(result)
                    )
                }

                WebRtcDeviceRpcMethod.Exists -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val request = ProtoBuf.decodeFromByteArray<PathExistsRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.exists(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.CreateDirectory -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CreateDirectoryRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.createDirectory(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.DeleteDirectory -> {
                    val service = pathService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用路径 RPC")
                    val request = ProtoBuf.decodeFromByteArray<DeleteDirectoryRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.deleteDirectory(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetBookmarks -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用书签 RPC")
                    val result = service.getBookmarks(envelope.authToken)
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: "获取书签失败"
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrDefault(emptyList()))
                        )
                    }
                }

                WebRtcDeviceRpcMethod.CreateBookmark -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用书签 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CreateBookmarkRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.createBookmark(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.UpdateBookmark -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用书签 RPC")
                    val request = ProtoBuf.decodeFromByteArray<UpdateBookmarkRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.updateBookmark(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.DeleteBookmark -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用书签 RPC")
                    val request = ProtoBuf.decodeFromByteArray<DeleteBookmarkRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.deleteBookmark(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.RenameFiles -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<RenameRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(envelope, service.renames(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.CreateFolders -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CreateFolderRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(envelope, service.createFolders(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.CreateFiles -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CreateFileRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(envelope, service.createFiles(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.DeleteFiles -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<DeleteRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(envelope, service.deletes(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.WriteBytes -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<WriteBytesRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.writeBytes(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.ReadBytes -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<ReadBytesRequest>(envelope.payload)
                    val result = service.readBytes(envelope.authToken, request)
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: "读取文件失败"
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrThrow())
                        )
                    }
                }

                WebRtcDeviceRpcMethod.GetFileByPath -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathRequest>(envelope.payload)
                    encodeFileSimpleInfoDeviceRpcResponse(envelope, service.getFileByPath(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetFileByPathAndName -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathAndNameRequest>(envelope.payload)
                    encodeFileSimpleInfoDeviceRpcResponse(envelope, service.getFileByPathAndName(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetFileInfoByPath -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathRequest>(envelope.payload)
                    encodeFileInfoDeviceRpcResponse(envelope, service.getFileInfoByPath(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetFileInfoByPathAndName -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathAndNameRequest>(envelope.payload)
                    encodeFileInfoDeviceRpcResponse(envelope, service.getFileInfoByPathAndName(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.ReadFileLines -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<ReadFileLinesRequest>(envelope.payload)
                    val result = service.readFileLines(envelope.authToken, request)
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: "读取文件行失败"
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrDefault(emptyList()))
                        )
                    }
                }

                WebRtcDeviceRpcMethod.AppendToFile -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用文件 RPC")
                    val request = ProtoBuf.decodeFromByteArray<AppendToFileRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.appendToFile(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.CopyPath -> {
                    val service = fileCopyService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用复制 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CopyPathRequest>(envelope.payload)
                    scope.launch {
                        service.copyPath(envelope.authToken, request) { progress ->
                            sendCopyProgressEnvelope(
                                session = session,
                                envelope = WebRtcCopyProgressEnvelope(
                                    requestId = request.requestId,
                                    progress = progress,
                                )
                            )
                        }
                    }
                    encodeBooleanDeviceRpcResponse(envelope, Result.success(true))
                }

                WebRtcDeviceRpcMethod.ControlCopy -> {
                    val service = fileCopyService ?: return sendDeviceRpcError(session, envelope, "当前设备未启用复制 RPC")
                    val request = ProtoBuf.decodeFromByteArray<CopyPathControlRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.controlCopy(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetTheme -> {
                    val provider = themeProvider ?: return sendDeviceRpcError(session, envelope, "当前设备未启用主题 RPC")
                    val request = ProtoBuf.decodeFromByteArray<DeviceThemeRequest>(envelope.payload)
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = ProtoBuf.encodeToByteArray(provider(request.isDark))
                    )
                }
            }
        } catch (error: Throwable) {
            WebRtcDeviceRpcEnvelope(
                requestId = envelope.requestId,
                method = envelope.method,
                isResponse = true,
                errorMessage = error.message ?: "设备 RPC 处理失败"
            )
        }

        sendDeviceRpcEnvelope(session, response)
    }

    private fun encodeBooleanDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<Boolean>,
    ): WebRtcDeviceRpcEnvelope {
        return WebRtcDeviceRpcEnvelope(
            requestId = requestEnvelope.requestId,
            method = requestEnvelope.method,
            isResponse = true,
            payload = ProtoBuf.encodeToByteArray(result.toSerializableResult())
        )
    }

    private fun encodeBatchBooleanDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<List<Result<Boolean>>>,
    ): WebRtcDeviceRpcEnvelope {
        return if (result.isFailure) {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = result.exceptionOrNull()?.message ?: "文件操作失败"
            )
        } else {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                payload = ProtoBuf.encodeToByteArray(
                    result.getOrDefault(emptyList()).map { item -> item.toSerializableResult() }
                )
            )
        }
    }

    private fun encodeFileSimpleInfoDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<FileSimpleInfo>,
    ): WebRtcDeviceRpcEnvelope {
        return if (result.isFailure) {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = result.exceptionOrNull()?.message ?: "获取文件信息失败"
            )
        } else {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                payload = ProtoBuf.encodeToByteArray(result.getOrThrow())
            )
        }
    }

    private fun encodeFileInfoDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<FileInfo>,
    ): WebRtcDeviceRpcEnvelope {
        return if (result.isFailure) {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = result.exceptionOrNull()?.message ?: "获取文件详情失败"
            )
        } else {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                payload = ProtoBuf.encodeToByteArray(result.getOrThrow())
            )
        }
    }

    private suspend fun sendDeviceRpcEnvelope(session: PeerSession, envelope: WebRtcDeviceRpcEnvelope) {
        val channel = session.primaryChannel() ?: return
        val frame = buildDeviceRpcFrame(envelope).getOrElse { error ->
            LogKit.w(
                "丢弃超限设备 RPC 响应: remote=${session.remoteId} requestId=${envelope.requestId} " +
                    "method=${envelope.method} error=${error.message}"
            )
            return
        }
        if (!sendFrameWithBackpressure(channel, frame)) {
            LogKit.w("发送设备 RPC 响应失败: remote=${session.remoteId} requestId=${envelope.requestId}")
        }
    }

    private suspend fun sendCopyProgressEnvelope(session: PeerSession, envelope: WebRtcCopyProgressEnvelope) {
        val channel = session.primaryChannel() ?: return
        val frame = wrapFrame(frameCopyProgress, encodeWebRtcCopyProgressEnvelope(envelope))
        if (!sendFrameWithBackpressure(channel, frame)) {
            LogKit.w("发送复制进度失败: remote=${session.remoteId} requestId=${envelope.requestId}")
        }
    }

    private suspend fun sendFileStreamControlEnvelope(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ): Boolean {
        val channel = session.primaryChannel()
        if (channel == null) {
            LogKit.w(
                "发送文件流控制消息失败: remote=${session.remoteId} transferId=${envelope.transferId} " +
                    "type=${envelope.type} reason=no-primary-channel"
            )
            return false
        }
        val frame = wrapFrame(frameFileStreamControl, encodeWebRtcFileStreamControlEnvelope(envelope))
        if (!sendFrameWithBackpressure(channel, frame)) {
            LogKit.w(
                "发送文件流控制消息失败: remote=${session.remoteId} transferId=${envelope.transferId} type=${envelope.type}"
            )
            return false
        } else if (
            envelope.type == WebRtcFileStreamControlType.PayloadReady ||
            envelope.type == WebRtcFileStreamControlType.TransferResult ||
            envelope.type == WebRtcFileStreamControlType.PayloadComplete
        ) {
            LogKit.i(
                "发送文件流控制消息成功: remote=${session.remoteId} transferId=${envelope.transferId} " +
                    "type=${envelope.type} success=${envelope.success} error=${envelope.errorMessage}"
            )
        }
        return true
    }

    private suspend fun sendDeviceRpcError(
        session: PeerSession,
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        message: String,
    ) {
        sendDeviceRpcEnvelope(
            session,
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = message
            )
        )
    }

    private suspend fun handleMetaFrame(session: PeerSession, payload: ByteArray) {
        val meta = runCatching {
            json.decodeFromString(
                FileMeta.serializer(),
                payload.decodeToString(startIndex = 1, endIndex = payload.size)
            )
        }.getOrNull() ?: return

        val state = session.receiveMutex.withLock {
            if (session.receiveTransfers.containsKey(meta.id)) {
                return@withLock null
            }
            val incomingFileTarget = session.pendingIncomingFileTargets.remove(meta.id)
            val striped = meta.streams != null
            val rangeTracker = if (striped) {
                session.pendingStripedRanges.remove(meta.id)?.also { it.clampTo(meta.size) }
                    ?: ReceivedByteRangeTracker().apply { clampTo(meta.size) }
            } else {
                null
            }
            val receivedBytes = if (striped) rangeTracker?.totalBytes ?: 0L else 0L
            val tracker = SpeedTracker(::nowMs)
            tracker.start(receivedBytes)
            val newState = ReceiveTransferState(
                progressId = buildWebRtcTransferProgressId(session.remoteId, meta.id),
                rawTransferId = meta.id,
                name = meta.name,
                totalBytes = meta.size,
                tracker = tracker,
                striped = striped,
                incomingFileTarget = incomingFileTarget,
                receivedRangeTracker = rangeTracker,
                receivedBytes = receivedBytes,
                lastProgressBytes = receivedBytes,
                lastProgressAtMs = nowMs()
            )
            session.receiveTransfers[meta.id] = newState
            if (!striped) {
                session.receiveOrder.add(meta.id)
            }
            newState
        } ?: return

        val (receivedBytes, snapshot) = state.mutex.withLock {
            state.receivedBytes to state.tracker.snapshot()
        }
        LogKit.i(
            "接收文件元信息: remote=${session.remoteId} transferId=${meta.id} striped=${state.striped} " +
                "target=${state.incomingFileTarget?.finalPath ?: "<memory>"} pending=$receivedBytes/${meta.size}"
        )
        if (state.striped) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PayloadReady,
                    transferId = meta.id,
                    success = true
                )
            )
        }
        logTransferMeta(TransferDirection.Receive, meta, session, pendingBytes = receivedBytes)
        updateTransfer(
            TransferProgress(
                id = state.progressId,
                name = meta.name,
                totalBytes = meta.size,
                transferredBytes = receivedBytes,
                speedBytesPerSec = snapshot.instantBytesPerSec,
                direction = TransferDirection.Receive,
                status = TransferStatus.InProgress,
                averageSpeedBytesPerSec = snapshot.averageBytesPerSec,
                elapsedMs = snapshot.elapsedMs,
                peerId = session.remoteId,
                peerName = session.peer.name
            )
        )
        if (meta.size == 0L || receivedBytes >= meta.size) {
            if (state.incomingFileTarget != null) {
                finalizeIncomingFileTransfer(
                    session = session,
                    state = state,
                    success = true,
                    closeStreams = true,
                )
            } else {
                markTransferCompleted(state.progressId, receivedBytes)
                closeInboundStreams(session, meta.id)
                session.receiveMutex.withLock {
                    session.receiveTransfers.remove(meta.id)
                    session.receiveOrder.remove(meta.id)
                }
            }
        }
    }

    private suspend fun handleChunkFrame(
        session: PeerSession,
        payload: ByteArray,
        role: ChannelRole,
        label: String,
        streamInfo: StreamLabelInfo?
    ) {
        if (role == ChannelRole.Stream) {
            if (streamInfo != null) {
                val decoded = WebRtcChunkCodec.decodeViewForKnownStream(
                    buffer = payload,
                    transferId = streamInfo.transferId,
                    transferIdBytes = streamInfo.transferIdBytes,
                    streamIndex = streamInfo.streamIndex,
                    startIndex = 1
                )
                if (decoded != null) {
                    handleStripedChunk(session, decoded, payload)
                    return
                }
                LogKit.w("Striped chunk decode failed: remote=${session.remoteId} label=$label")
                return
            }
            if (isWebRtcPersistentPayloadChannelLabel(label)) {
                val decoded = WebRtcChunkCodec.decodeView(payload, startIndex = 1)
                if (decoded != null) {
                    handleStripedChunk(session, decoded, payload)
                } else {
                    LogKit.w("Persistent payload chunk decode failed: remote=${session.remoteId} label=$label")
                }
                return
            }
        }

        val decoded = WebRtcChunkCodec.decodeView(payload, startIndex = 1)
        val knownTransfer = if (decoded != null) {
            session.receiveMutex.withLock {
                session.receiveTransfers.containsKey(decoded.transferId) ||
                    session.pendingStripedRanges.containsKey(decoded.transferId)
            }
        } else {
            false
        }
        if (decoded != null && knownTransfer) {
            handleStripedChunk(session, decoded, payload)
            return
        }
        handleLegacyChunk(session, (payload.size - 1).coerceAtLeast(0))
    }

    private suspend fun handleStripedChunk(
        session: PeerSession,
        chunk: WebRtcChunkCodec.DecodedChunkView,
        frame: ByteArray,
    ) {
        val payloadSize = chunk.payloadSize.toLong()
        if (payloadSize <= 0L) return
        val state = session.receiveMutex.withLock { session.receiveTransfers[chunk.transferId] }
        if (state == null) {
            session.receiveMutex.withLock {
                session.pendingStripedRanges.getOrPut(chunk.transferId) { ReceivedByteRangeTracker() }
                    .add(chunk.offset, payloadSize)
            }
            return
        }
        val rangeTracker = state.receivedRangeTracker ?: return
        val incomingFileTarget = state.incomingFileTarget
        if (incomingFileTarget != null) {
            val chunkBytes = frame.copyOfRange(chunk.payloadOffset, chunk.payloadOffset + chunk.payloadSize)
            val writeResult = incomingFileTarget.writeMutex.withLock {
                FileUtils.writeBytes(
                    path = incomingFileTarget.finalPath,
                    fileSize = state.totalBytes,
                    data = chunkBytes,
                    offset = chunk.offset
                )
            }
            if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                val message = writeResult.exceptionOrNull()?.message ?: "写入接收文件失败"
                finalizeIncomingFileTransfer(
                    session = session,
                    state = state,
                    success = false,
                    errorMessage = message,
                    closeStreams = true,
                )
                return
            }
        }
        val decision = state.mutex.withLock {
            val added = rangeTracker.add(chunk.offset, payloadSize)
            if (added <= 0L) {
                return@withLock ReceiveProgressDecision(
                    receivedBytes = state.receivedBytes,
                    snapshot = state.tracker.snapshot(state.receivedBytes),
                    addedBytes = 0L,
                    shouldPublish = false
                )
            }
            state.receivedBytes = rangeTracker.totalBytes.coerceAtMost(state.totalBytes)
            val now = nowMs()
            val shouldPublish =
                state.receivedBytes >= state.totalBytes ||
                    shouldRefreshTransferProgress(
                        lastProgressBytes = state.lastProgressBytes,
                        currentBytes = state.receivedBytes,
                        lastProgressAtMs = state.lastProgressAtMs,
                        now = now
                    )
            val snapshot = if (shouldPublish) {
                state.lastProgressBytes = state.receivedBytes
                state.lastProgressAtMs = now
                state.tracker.update(state.receivedBytes)
            } else {
                state.tracker.snapshot(state.receivedBytes)
            }
            ReceiveProgressDecision(
                receivedBytes = state.receivedBytes,
                snapshot = snapshot,
                addedBytes = added,
                shouldPublish = shouldPublish
            )
        }
        if (decision.addedBytes <= 0L) return
        incomingFileTarget?.onProgress?.invoke(decision.receivedBytes, state.totalBytes)
        if (decision.shouldPublish) {
            updateTransfer(
                TransferProgress(
                    id = state.progressId,
                    name = state.name,
                    totalBytes = state.totalBytes,
                    transferredBytes = decision.receivedBytes,
                    speedBytesPerSec = decision.snapshot.instantBytesPerSec,
                    direction = TransferDirection.Receive,
                    status = TransferStatus.InProgress,
                    averageSpeedBytesPerSec = decision.snapshot.averageBytesPerSec,
                    elapsedMs = decision.snapshot.elapsedMs,
                    peerId = session.remoteId,
                    peerName = session.peer.name
                )
            )
        }
        if (decision.receivedBytes >= state.totalBytes) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = true,
                closeStreams = true,
            )
        }
    }

    private suspend fun handleLegacyChunk(session: PeerSession, bodySize: Int) {
        if (bodySize <= 0) return
        val currentId = session.receiveMutex.withLock { session.receiveOrder.firstOrNull() } ?: return
        val state = session.receiveMutex.withLock { session.receiveTransfers[currentId] } ?: return
        val decision = state.mutex.withLock {
            state.receivedBytes += bodySize
            val now = nowMs()
            val shouldPublish =
                state.receivedBytes >= state.totalBytes ||
                    shouldRefreshTransferProgress(
                        lastProgressBytes = state.lastProgressBytes,
                        currentBytes = state.receivedBytes,
                        lastProgressAtMs = state.lastProgressAtMs,
                        now = now
                    )
            val snapshot = if (shouldPublish) {
                state.lastProgressBytes = state.receivedBytes
                state.lastProgressAtMs = now
                state.tracker.update(state.receivedBytes)
            } else {
                state.tracker.snapshot(state.receivedBytes)
            }
            ReceiveProgressDecision(
                receivedBytes = state.receivedBytes,
                snapshot = snapshot,
                addedBytes = bodySize.toLong(),
                shouldPublish = shouldPublish
            )
        }
        if (decision.shouldPublish) {
            updateTransfer(
                TransferProgress(
                    id = state.progressId,
                    name = state.name,
                    totalBytes = state.totalBytes,
                    transferredBytes = decision.receivedBytes,
                    speedBytesPerSec = decision.snapshot.instantBytesPerSec,
                    direction = TransferDirection.Receive,
                    status = TransferStatus.InProgress,
                    averageSpeedBytesPerSec = decision.snapshot.averageBytesPerSec,
                    elapsedMs = decision.snapshot.elapsedMs,
                    peerId = session.remoteId,
                    peerName = session.peer.name
                )
            )
        }
        if (decision.receivedBytes >= state.totalBytes) {
            markTransferCompleted(state.progressId, decision.receivedBytes)
            session.receiveMutex.withLock {
                session.receiveTransfers.remove(state.rawTransferId)
                if (session.receiveOrder.isNotEmpty()) {
                    session.receiveOrder.removeFirst()
                }
            }
        }
    }

    private suspend fun finalizeIncomingFileTransfer(
        session: PeerSession,
        state: ReceiveTransferState,
        success: Boolean,
        errorMessage: String = "",
        closeStreams: Boolean = false,
    ) {
        val target = state.incomingFileTarget
        val finalResult = if (target != null && success) {
            commitIncomingFileTarget(target)
        } else if (target != null) {
            cleanupIncomingFileTarget(target)
            Result.failure(IllegalStateException(errorMessage.ifBlank { "接收文件失败" }))
        } else if (success) {
            Result.success(true)
        } else {
            Result.failure(IllegalStateException(errorMessage.ifBlank { "接收文件失败" }))
        }

        if (finalResult.isSuccess && finalResult.getOrDefault(false)) {
            markTransferCompleted(state.progressId, state.totalBytes)
        } else {
            markTransferFailed(
                state.progressId,
                finalResult.exceptionOrNull()?.message ?: errorMessage.ifBlank { "接收文件失败" }
            )
        }

        if (closeStreams) {
            closeInboundStreams(session, state.rawTransferId)
        }
        session.receiveMutex.withLock {
            session.receiveTransfers.remove(state.rawTransferId)
            session.receiveOrder.remove(state.rawTransferId)
            session.pendingIncomingFileTargets.remove(state.rawTransferId)
        }
        target?.localResult?.complete(finalResult)
        LogKit.i(
            "接收文件收尾: remote=${session.remoteId} transferId=${state.rawTransferId} " +
                "success=${finalResult.isSuccess && finalResult.getOrDefault(false)} " +
                "target=${target?.finalPath ?: "<memory>"} " +
                "control=${session.controlChannel?.state}:${session.controlChannel?.bufferedAmount ?: 0L} " +
                "legacy=${session.legacyChannel?.state}:${session.legacyChannel?.bufferedAmount ?: 0L} " +
                "payload=${session.payloadChannel?.state}:${session.payloadChannel?.bufferedAmount ?: 0L}"
        )
        if (target != null) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.TransferResult,
                    transferId = state.rawTransferId,
                    success = finalResult.isSuccess && finalResult.getOrDefault(false),
                    errorMessage = finalResult.exceptionOrNull()?.message ?: errorMessage
                )
            )
        }
    }

    private fun commitIncomingFileTarget(target: IncomingFileTarget): Result<Boolean> {
        return Result.success(true)
    }

    private suspend fun handleStreamClosed(
        session: PeerSession,
        label: String,
        isPersistentPayloadChannel: Boolean = false
    ) {
        if (isPersistentPayloadChannel) {
            val activeTransferIds = session.receiveMutex.withLock {
                session.receiveTransfers.values
                    .filter { it.striped }
                    .map { it.rawTransferId }
            }
            activeTransferIds.forEach { transferId ->
                val state = session.receiveMutex.withLock { session.receiveTransfers[transferId] } ?: return@forEach
                repeat(3) {
                    yield()
                    delay(50L)
                    val done = state.mutex.withLock { state.receivedBytes >= state.totalBytes }
                    if (done) return@forEach
                }
                val stillTracked = session.receiveMutex.withLock { session.receiveTransfers.containsKey(transferId) }
                if (!stillTracked) return@forEach
                val incomplete = state.mutex.withLock { state.receivedBytes < state.totalBytes }
                if (incomplete) {
                    finalizeIncomingFileTransfer(
                        session = session,
                        state = state,
                        success = false,
                        errorMessage = "数据通道已关闭",
                        closeStreams = false,
                    )
                }
            }
            return
        }
        val info = parseStreamLabel(label) ?: return
        val remainingStreams = session.receiveMutex.withLock {
            session.inboundStreamChannels[info.transferId]?.let { list ->
                list.removeAll { it.label == label }
                if (list.isEmpty()) {
                    session.inboundStreamChannels.remove(info.transferId)
                    0
                } else {
                    list.size
                }
            } ?: 0
        }
        if (remainingStreams > 0) return
        val state = session.receiveMutex.withLock { session.receiveTransfers[info.transferId] } ?: return
        // Grace period: onClose can race with pending onMessage data still in the flow buffer.
        // Yield and delay briefly so chunk handlers can finish processing before we declare failure.
        repeat(3) {
            yield()
            delay(50L)
            val done = state.mutex.withLock { state.receivedBytes >= state.totalBytes }
            if (done) return
        }
        val stillTracked = session.receiveMutex.withLock { session.receiveTransfers.containsKey(info.transferId) }
        if (!stillTracked) return
        val incomplete = state.mutex.withLock { state.receivedBytes < state.totalBytes }
        if (incomplete) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = false,
                errorMessage = "数据通道已关闭",
                closeStreams = true,
            )
        }
    }

    private suspend fun closeInboundStreams(session: PeerSession, transferId: String) {
        val channels = session.receiveMutex.withLock { session.inboundStreamChannels.remove(transferId) } ?: return
        channels.forEach { channel ->
            runCatching { channel.close() }
        }
        val deadline = nowMs() + 2000L
        while (nowMs() < deadline) {
            if (channels.all { it.state == WebRtcDataChannelState.Closed }) return
            delay(20L)
        }
    }

    private fun startKeepAlive(session: PeerSession, channel: WebRtcDataChannel, generation: Int) {
        stopKeepAlive(session)
        session.keepAliveJob = scope.launch(Dispatchers.Default) {
            val ping = byteArrayOf(frameKeepAlive)
            while (generation == session.generation && channel.state == WebRtcDataChannelState.Open) {
                channel.send(ping)
                delay(keepAliveIntervalMs)
            }
        }
    }

    private fun stopKeepAlive(session: PeerSession) {
        session.keepAliveJob?.cancel()
        session.keepAliveJob = null
    }

    private fun closeSessionResources(session: PeerSession, reason: String) {
        stopKeepAlive(session)
        session.remoteTransportCapabilities = null
        closeSessionPeerConnection(session)
        clearSessionReceiveState(session, reason)
    }

    private fun closeSessionPeerConnection(session: PeerSession) {
        // 先推进代际，再关闭旧连接，避免旧 onClose/onConnectionStateChange 事件污染新会话状态。
        session.generation += 1
        val pc = session.peerConnection
        val channels = session.activeChannels.toList()
        session.peerConnection = null
        session.peerConnectionState = null
        session.controlChannel = null
        session.legacyChannel = null
        session.payloadChannel = null
        session.remoteTransportCapabilities = null
        session.remoteIceCandidates.clear()
        session.isRelayConnection = false
        session.activeChannels.clear()
        session.started = false
        channels.forEach { channel ->
            runCatching { channel.close() }
        }
        pc?.close()
    }

    private fun clearSessionReceiveState(session: PeerSession, reason: String) {
        session.receiveTransfers.values.forEach { state ->
            markTransferFailed(state.progressId, reason)
            state.incomingFileTarget?.let { target ->
                cleanupIncomingFileTarget(target)
                target.localResult?.complete(Result.failure(IllegalStateException(reason)))
            }
        }
        val pendingTargets = session.pendingIncomingFileTargets.values.toList()
        pendingTargets.forEach { target ->
            cleanupIncomingFileTarget(target)
            target.localResult?.complete(Result.failure(IllegalStateException(reason)))
        }
        val pendingChannels = session.inboundStreamChannels.values.flatten()
        pendingChannels.forEach { channel ->
            runCatching { channel.close() }
        }
        session.inboundStreamChannels.clear()
        session.receiveTransfers.clear()
        session.pendingIncomingFileTargets.clear()
        session.pendingStripedRanges.clear()
        session.receiveOrder.clear()
    }

    private fun prepareIncomingFileTarget(
        finalPath: String,
        totalBytes: Long,
        transferId: String,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        localResult: CompletableDeferred<Result<Boolean>>? = null,
    ): IncomingFileTarget {
        return IncomingFileTarget(
            transferId = transferId,
            finalPath = finalPath,
            totalBytes = totalBytes,
            onProgress = onProgress,
            localResult = localResult,
        )
    }

    private fun cleanupPath(path: String) {
        if (!PathUtils.exists(path)) return
        val file = FileUtils.getFile(path).getOrNull() ?: return
        if (file.isDirectory) {
            PathUtils.deleteDirectory(path)
        } else {
            runCatching { FileUtils.deleteFile(path) }.getOrNull()
        }
    }

    private fun cleanupIncomingFileTarget(target: IncomingFileTarget) {
        runCatching { cleanupPath(target.finalPath) }
    }

    private fun failActiveTransfersForPeer(peerId: String, reason: String) {
        val active = buildMap {
            latestTransfers.values.forEach { progress ->
                if (progress.peerId == peerId) {
                    put(progress.id, progress)
                }
            }
            _transfers.value.values.forEach { progress ->
                if (progress.peerId == peerId) {
                    put(progress.id, progress)
                }
            }
        }
        active.values
            .filter { it.status == TransferStatus.InProgress }
            .forEach { progress ->
                markTransferFailed(progress.id, reason)
            }
    }

    private fun resolveActiveTransferSession(): PeerSession? {
        val preferred = currentConfig?.remoteDeviceId
        val selected = chooseTransferTargetPeerId(
            selectedPeerId = _selectedTransferPeerId.value,
            preferredPeerId = preferred,
            connectedPeerIds = peerSessions.values.filter { it.isConnected() }.mapTo(mutableSetOf()) { it.remoteId },
            availablePeerIds = _availablePeers.value.mapTo(mutableSetOf()) { it.id }
        )
        if (selected != _selectedTransferPeerId.value) {
            _selectedTransferPeerId.value = selected
            publishPeerSessionStates()
        }
        return selected?.let { peerSessions[it] }?.takeIf { it.isConnected() }
    }

    private suspend fun sendFile(session: PeerSession, file: FileSimpleInfo) {
        if (file.isDirectory) {
            updateTransfer(
                TransferProgress(
                    id = buildWebRtcTransferProgressId(session.remoteId, "${file.path}-${nowMs()}"),
                    name = file.name,
                    totalBytes = 0L,
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    direction = TransferDirection.Send,
                    status = TransferStatus.Failed,
                    errorMessage = "暂不支持目录发送",
                    peerId = session.remoteId,
                    peerName = session.peer.name
                ),
                force = true
            )
            return
        }

        val activeTransferCount = beginOutgoingTransfer(session)
        try {
            sendPreparedFile(
                session = session,
                file = file,
                transferId = 12.randomString(includeSpecial = false),
            )
        } finally {
            endOutgoingTransfer(session)
        }
    }

    private suspend fun sendPreparedFile(
        session: PeerSession,
        file: FileSimpleInfo,
        transferId: String,
        awaitReceiverPayloadReady: CompletableDeferred<WebRtcFileStreamControlEnvelope>? = null,
        awaitReceiverResult: Channel<WebRtcFileStreamControlEnvelope>? = null,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
    ): Result<Long> {
        val activeTransferCount = session.outgoingTransferMutex.withLock {
            session.activeOutgoingTransferCount.coerceAtLeast(1)
        }
        session.peerConnection ?: return Result.failure(IllegalStateException("目标设备连接未就绪"))
        val control = session.controlChannel?.takeIf { it.state == WebRtcDataChannelState.Open }
            ?: session.primaryChannel()
            ?: return Result.failure(IllegalStateException("目标设备数据通道未打开"))
        val progressId = buildWebRtcTransferProgressId(session.remoteId, transferId)
        val tracker = SpeedTracker(::nowMs)
        val generation = session.generation
        val deliveryMode = resolveStreamDeliveryMode()
        val plan = adaptWebRtcTransferPlanForConcurrency(
            plan = resolveNegotiatedTransferPlan(session, deliveryMode),
            activeTransferCount = activeTransferCount
        )
        val tuning = plan.tuning
        val chunkSize = resolveWebRtcChunkPayloadSize(
            tuning = tuning,
            transferId = transferId,
            striped = true,
            frameLimitBytes = plan.frameLimitBytes
        )
        val streamQueueCapacity = plan.streamQueueCapacity

        updateTransfer(
            TransferProgress(
                id = progressId,
                name = file.name,
                totalBytes = file.size,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                direction = TransferDirection.Send,
                status = TransferStatus.InProgress,
                peerId = session.remoteId,
                peerName = session.peer.name
            )
        )

        val payloadChannel = ensurePersistentPayloadChannel(
            session = session,
            ordered = deliveryMode.ordered,
            maxRetransmits = deliveryMode.maxRetransmits,
            generation = generation
        )
        if (payloadChannel == null) {
            markTransferFailed(progressId, "数据通道未打开")
            return Result.failure(IllegalStateException("数据通道未打开"))
        }
        val openChannels = listOf(payloadChannel)
        LogKit.i(
            "Payload channel ready: peer=${session.remoteId} transferId=$transferId " +
                "label=${payloadChannel.label} open=${openChannels.size} " +
                "delivery=${deliveryMode.label} profile=${plan.profileLabel} source=${plan.source} " +
                "chunk=$chunkSize queue=$streamQueueCapacity " +
                "buffered=${tuning.bufferedAmountLimit}/${tuning.totalBufferedAmountLimit}"
        )

        val meta = FileMeta(
            id = transferId,
            name = file.name,
            size = file.size,
            mime = file.mineType,
            streams = openChannels.size,
            chunkSize = chunkSize
        )
        val metaPayload = json.encodeToString(FileMeta.serializer(), meta).encodeToByteArray()
        if (!sendFrameWithBackpressure(control, wrapFrame(frameMeta, metaPayload))) {
            markTransferFailed(progressId, "发送文件信息失败")
            return Result.failure(IllegalStateException("发送文件信息失败"))
        }
        logTransferMeta(TransferDirection.Send, meta, session)

        if (awaitReceiverPayloadReady != null) {
            val payloadReady = withTimeout(fileStreamPrepareTimeoutMs) {
                awaitReceiverPayloadReady.await()
            }
            if (!payloadReady.success) {
                val message = payloadReady.errorMessage.ifBlank { "接收端未就绪" }
                markTransferFailed(progressId, message)
                return Result.failure(IllegalStateException(message))
            }
        }

        if (file.size == 0L) {
            if (awaitReceiverResult != null) {
                val receiverResult = awaitReceiverTransferResult(
                    session = session,
                    transferId = transferId,
                    progressId = progressId,
                    fileSize = file.size,
                    tracker = tracker,
                    awaitReceiverResult = awaitReceiverResult,
                )
                if (receiverResult.isFailure) {
                    return Result.failure(receiverResult.exceptionOrNull() ?: IllegalStateException("接收端写入失败"))
                }
                if (!receiverResult.getOrThrow().success) {
                    return Result.failure(IllegalStateException(receiverResult.getOrThrow().errorMessage.ifBlank { "接收端写入失败" }))
                }
            }
            markTransferCompleted(progressId, 0L)
            return Result.success(0L)
        }

        tracker.start()
        return try {
            val sentBytes = sendStripedTransfer(
                session = session,
                progressId = progressId,
                transferId = transferId,
                name = file.name,
                totalBytes = file.size,
                channels = openChannels,
                tuning = tuning,
                streamQueueCapacity = streamQueueCapacity,
                framePayloadCapacity = chunkSize,
                generation = generation,
                tracker = tracker,
                onProgress = onProgress,
            ) { emit ->
                FileUtils.readFileChunks(file.path, chunkSize.toLong()).collect { result ->
                    if (result.isFailure) {
                        throw IllegalStateException("读取文件失败")
                    }
                    val (index, data) = result.getOrNull() ?: return@collect
                    val offset = index * chunkSize.toLong()
                    emit(OutgoingChunk.Payload(offset = offset, data = data))
                }
            }
            if (sentBytes >= file.size) {
                awaitStreamChannelsDrainedOrThrow(
                    transferId, openChannels, tuning,
                    averageSpeedBytesPerSec = tracker.snapshot().averageBytesPerSec,
                    isRelay = session.isRelayConnection
                )
                onProgress?.invoke(sentBytes, file.size)
                if (awaitReceiverResult != null) {
                    val recoveryResult = completeStripedTransferWithRecovery(
                        session = session,
                        control = control,
                        file = file,
                        transferId = transferId,
                        progressId = progressId,
                        channels = openChannels,
                        tuning = tuning,
                        streamQueueCapacity = streamQueueCapacity,
                        chunkSize = chunkSize,
                        generation = generation,
                        tracker = tracker,
                        awaitReceiverResult = awaitReceiverResult,
                    )
                    if (recoveryResult.isFailure) {
                        return Result.failure(recoveryResult.exceptionOrNull() ?: IllegalStateException("接收端写入失败"))
                    }
                }
                markTransferCompleted(progressId, sentBytes)
            }
            Result.success(sentBytes)
        } catch (error: Throwable) {
            if (_transfers.value[progressId]?.status != TransferStatus.Failed) {
                markTransferFailed(progressId, error.message ?: "发送失败")
            }
            Result.failure(error)
        }
    }

    private suspend fun completeStripedTransferWithRecovery(
        session: PeerSession,
        control: WebRtcDataChannel,
        file: FileSimpleInfo,
        transferId: String,
        progressId: String,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        streamQueueCapacity: Int,
        chunkSize: Int,
        generation: Int,
        tracker: SpeedTracker,
        awaitReceiverResult: Channel<WebRtcFileStreamControlEnvelope>,
    ): Result<Unit> {
        repeat(fileStreamRecoveryMaxRounds) { round ->
            if (!sendPayloadCompleteFrame(session, control, transferId, round)) {
                markTransferFailed(progressId, "发送传输完成确认失败")
                return Result.failure(IllegalStateException("发送传输完成确认失败"))
            }
            val receiverResult = awaitReceiverTransferResult(
                session = session,
                transferId = transferId,
                progressId = progressId,
                fileSize = file.size,
                tracker = tracker,
                awaitReceiverResult = awaitReceiverResult,
            )
            val envelope = receiverResult.getOrElse { error ->
                return Result.failure(error)
            }
            if (envelope.success) {
                return Result.success(Unit)
            }

            val missingRanges = normalizeWebRtcFileStreamMissingRanges(envelope.missingRanges, file.size)
            if (missingRanges.isEmpty()) {
                val message = envelope.errorMessage.ifBlank { "接收端写入失败" }
                markTransferFailed(progressId, message)
                return Result.failure(IllegalStateException(message))
            }
            if (round == fileStreamRecoveryMaxRounds - 1) {
                val message = "缺块重传仍未完成: ranges=${missingRanges.size}"
                markTransferFailed(progressId, message)
                return Result.failure(IllegalStateException(message))
            }

            LogKit.w(
                "开始缺块重传: transferId=$transferId round=${round + 1}/$fileStreamRecoveryMaxRounds " +
                    "ranges=${missingRanges.size}"
            )
            retransmitMissingRanges(
                session = session,
                progressId = progressId,
                transferId = transferId,
                name = file.name,
                totalBytes = file.size,
                file = file,
                missingRanges = missingRanges,
                channels = channels,
                tuning = tuning,
                streamQueueCapacity = streamQueueCapacity,
                framePayloadCapacity = chunkSize,
                generation = generation,
            )
            awaitStreamChannelsDrainedOrThrow(
                transferId = transferId,
                channels = channels,
                tuning = tuning,
                averageSpeedBytesPerSec = tracker.snapshot().averageBytesPerSec,
                isRelay = session.isRelayConnection
            )
        }
        return Result.failure(IllegalStateException("缺块重传超出上限"))
    }

    private suspend fun retransmitMissingRanges(
        session: PeerSession,
        progressId: String,
        transferId: String,
        name: String,
        totalBytes: Long,
        file: FileSimpleInfo,
        missingRanges: List<WebRtcFileStreamMissingRange>,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        streamQueueCapacity: Int,
        framePayloadCapacity: Int,
        generation: Int,
    ) {
        val recoveryTracker = SpeedTracker(::nowMs).apply { start() }
        sendStripedTransfer(
            session = session,
            progressId = progressId,
            transferId = transferId,
            name = name,
            totalBytes = totalBytes,
            channels = channels,
            tuning = tuning,
            streamQueueCapacity = streamQueueCapacity,
            framePayloadCapacity = framePayloadCapacity,
            generation = generation,
            tracker = recoveryTracker,
            reportProgress = false,
        ) { emit ->
            splitWebRtcFileStreamMissingRanges(missingRanges, framePayloadCapacity).forEach { range ->
                val data = FileUtils.readFileRange(
                    path = file.path,
                    start = range.startOffset,
                    end = range.endOffsetExclusive
                ).getOrElse { error ->
                    throw IllegalStateException(error.message ?: "读取缺块失败")
                }
                emit(OutgoingChunk.Payload(offset = range.startOffset, data = data))
            }
        }
    }

    private suspend fun sendPayloadCompleteFrame(
        session: PeerSession,
        control: WebRtcDataChannel,
        transferId: String,
        round: Int,
    ): Boolean {
        val frame = wrapFrame(
            frameFileStreamControl,
            encodeWebRtcFileStreamControlEnvelope(
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PayloadComplete,
                    transferId = transferId,
                    errorMessage = if (round > 0) "recovery-round-$round" else "",
                )
            )
        )
        val sent = sendFrameWithBackpressure(control, frame)
        if (sent) {
            LogKit.i("发送文件流控制消息成功: remote=${session.remoteId} transferId=$transferId type=PayloadComplete")
        } else {
            LogKit.w("发送文件流控制消息失败: remote=${session.remoteId} transferId=$transferId type=PayloadComplete")
        }
        return sent
    }

    private suspend fun sendRandomPayload(session: PeerSession, sizeBytes: Long) {
        val activeTransferCount = beginOutgoingTransfer(session)
        try {
            session.peerConnection ?: run {
                _lastError.value = "目标设备连接未就绪"
                return
            }
            val control = session.controlChannel?.takeIf { it.state == WebRtcDataChannelState.Open }
                ?: session.primaryChannel()
                ?: run {
                    _lastError.value = "目标设备数据通道未打开"
                    return
                }
            val rawTransferId = 12.randomString(includeSpecial = false)
            val progressId = buildWebRtcTransferProgressId(session.remoteId, rawTransferId)
            val tracker = SpeedTracker(::nowMs)
            val generation = session.generation
            val deliveryMode = resolveStreamDeliveryMode()
            val plan = adaptWebRtcTransferPlanForConcurrency(
                plan = resolveNegotiatedTransferPlan(session, deliveryMode),
                activeTransferCount = activeTransferCount
            )
            val tuning = plan.tuning
            val chunkSize = resolveWebRtcChunkPayloadSize(
                tuning = tuning,
                transferId = rawTransferId,
                striped = true,
                frameLimitBytes = plan.frameLimitBytes
            )
            val streamQueueCapacity = plan.streamQueueCapacity
            val displaySize = sizeBytes.formatFileSize()

            updateTransfer(
                TransferProgress(
                    id = progressId,
                    name = "随机数据 $displaySize",
                    totalBytes = sizeBytes,
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    direction = TransferDirection.Send,
                    status = TransferStatus.InProgress,
                    peerId = session.remoteId,
                    peerName = session.peer.name
                )
            )

            val payloadChannel = ensurePersistentPayloadChannel(
                session = session,
                ordered = deliveryMode.ordered,
                maxRetransmits = deliveryMode.maxRetransmits,
                generation = generation
            )
            if (payloadChannel == null) {
                markTransferFailed(progressId, "数据通道未打开")
                return
            }
            val openChannels = listOf(payloadChannel)
            LogKit.i(
                "Payload channel ready: peer=${session.remoteId} transferId=$rawTransferId " +
                    "label=${payloadChannel.label} open=${openChannels.size} " +
                    "delivery=${deliveryMode.label} profile=${plan.profileLabel} source=${plan.source} " +
                    "chunk=$chunkSize queue=$streamQueueCapacity " +
                    "buffered=${tuning.bufferedAmountLimit}/${tuning.totalBufferedAmountLimit}"
            )

            val meta = FileMeta(
                id = rawTransferId,
                name = "random-$displaySize",
                size = sizeBytes,
                mime = "application/octet-stream",
                streams = openChannels.size,
                chunkSize = chunkSize
            )
            val metaPayload = json.encodeToString(FileMeta.serializer(), meta).encodeToByteArray()
            if (!sendFrameWithBackpressure(control, wrapFrame(frameMeta, metaPayload))) {
                markTransferFailed(progressId, "发送文件信息失败")
                return
            }
            logTransferMeta(TransferDirection.Send, meta, session)

            tracker.start()
            try {
                val sentBytes = sendStripedTransfer(
                    session = session,
                    progressId = progressId,
                    transferId = rawTransferId,
                    name = "随机数据 $displaySize",
                    totalBytes = sizeBytes,
                    channels = openChannels,
                    tuning = tuning,
                streamQueueCapacity = streamQueueCapacity,
                framePayloadCapacity = chunkSize,
                generation = generation,
                tracker = tracker
            ) { emit ->
                    var sent = 0L
                    while (sent < sizeBytes) {
                        val remaining = sizeBytes - sent
                        val chunkBytes = min(chunkSize.toLong(), remaining).toInt()
                        emit(OutgoingChunk.Random(offset = sent, payloadSize = chunkBytes))
                        sent += chunkBytes
                    }
                }
                if (sentBytes >= sizeBytes) {
                    awaitStreamChannelsDrainedOrThrow(
                        rawTransferId, openChannels, tuning,
                        averageSpeedBytesPerSec = tracker.snapshot().averageBytesPerSec,
                        isRelay = session.isRelayConnection
                    )
                    markTransferCompleted(progressId, sentBytes)
                }
            } catch (error: Throwable) {
                if (_transfers.value[progressId]?.status != TransferStatus.Failed) {
                    markTransferFailed(progressId, error.message ?: "发送失败")
                }
            }
        } finally {
            endOutgoingTransfer(session)
        }
    }

    private suspend fun beginOutgoingTransfer(session: PeerSession): Int {
        return session.outgoingTransferMutex.withLock {
            session.activeOutgoingTransferCount += 1
            session.activeOutgoingTransferCount
        }
    }

    private suspend fun endOutgoingTransfer(session: PeerSession) {
        session.outgoingTransferMutex.withLock {
            session.activeOutgoingTransferCount =
                (session.activeOutgoingTransferCount - 1).coerceAtLeast(0)
        }
    }

    private suspend fun sendStripedTransfer(
        session: PeerSession,
        progressId: String,
        transferId: String,
        name: String,
        totalBytes: Long,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        streamQueueCapacity: Int,
        framePayloadCapacity: Int,
        generation: Int,
        tracker: SpeedTracker,
        reportProgress: Boolean = true,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        chunkProducer: suspend (suspend (OutgoingChunk) -> Unit) -> Unit
    ): Long = coroutineScope {
        var sentBytes = 0L
        val sendWindow = WebRtcStripedSendWindow(
            channels = channels,
            tuning = tuning,
            nowMs = ::nowMs
        )
        val transferIdBytes = transferId.encodeToByteArray()
        val progressDeltas = Channel<Long>(Channel.UNLIMITED)
        val progressReporter = launch(Dispatchers.Default) {
            suspend fun flushProgress(delta: Long) {
                if (delta <= 0L) return
                sentBytes += delta
                if (!reportProgress) return
                val buffered = sendWindow.snapshotTotalBuffered()
                val deliveredBytes = (sentBytes - buffered).coerceAtLeast(0L)
                val snapshot = tracker.update(deliveredBytes)
                updateTransfer(
                    TransferProgress(
                        id = progressId,
                        name = name,
                        totalBytes = totalBytes,
                        transferredBytes = deliveredBytes,
                        speedBytesPerSec = snapshot.instantBytesPerSec,
                        direction = TransferDirection.Send,
                        status = TransferStatus.InProgress,
                        averageSpeedBytesPerSec = snapshot.averageBytesPerSec,
                        elapsedMs = snapshot.elapsedMs,
                        peerId = session.remoteId,
                        peerName = session.peer.name
                    )
                )
                onProgress?.invoke(deliveredBytes, totalBytes)
            }

            while (true) {
                val initialDelta = progressDeltas.receiveCatching().getOrNull() ?: break
                var batchedDelta = initialDelta
                val flushDeadline = nowMs() + transferProgressBatchIntervalMs
                while (true) {
                    val remainingMs = flushDeadline - nowMs()
                    if (remainingMs <= 0L) break
                    val next = withTimeoutOrNull(remainingMs) { progressDeltas.receiveCatching() } ?: break
                    if (next.isClosed) {
                        flushProgress(batchedDelta)
                        return@launch
                    }
                    batchedDelta += next.getOrThrow()
                }
                flushProgress(batchedDelta)
            }
        }
        val queues = channels.map { Channel<OutgoingChunk>(streamQueueCapacity) }
        val workers = channels.mapIndexed { index, channel ->
            launch(Dispatchers.Default) {
                val workerRandom = FastPseudoRandom(Random.Default.nextLong())
                val reusableFrame = WebRtcChunkCodec.prepareReusableFramedBuffer(
                    frameType = frameChunk,
                    transferIdBytes = transferIdBytes,
                    streamIndex = index,
                    payloadCapacity = framePayloadCapacity
                )
                var reservedWindowBytes = 0L
                var pendingProgressBytes = 0L
                try {
                    for (chunk in queues[index]) {
                        if (generation != session.generation) {
                            throw IllegalStateException("连接已重置")
                        }
                        val frame = buildStripedFrame(
                            chunk = chunk,
                            transferIdBytes = transferIdBytes,
                            streamIndex = index,
                            reusableFrame = reusableFrame,
                            workerRandom = workerRandom
                        )
                        val frameBytes = frame.size.toLong()
                        if (reservedWindowBytes < frameBytes) {
                            val leaseBytes = acquireStripedSendLease(
                                channel = channel,
                                streamIndex = index,
                                sendWindow = sendWindow,
                                tuning = tuning,
                                minimumBytes = frameBytes
                            )
                            if (leaseBytes == null) {
                                throw IllegalStateException("数据通道已关闭")
                            }
                            reservedWindowBytes += leaseBytes
                        }
                        when (trySendFrame(channel, index, sendWindow, frameBytes, frame)) {
                            FrameSendResult.Sent -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                if (reportProgress) {
                                    pendingProgressBytes += chunk.payloadSize.toLong()
                                    if (pendingProgressBytes >= transferProgressWorkerFlushBytes) {
                                        progressDeltas.trySend(pendingProgressBytes)
                                        pendingProgressBytes = 0L
                                    }
                                }
                            }
                            FrameSendResult.Closed -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                throw IllegalStateException("数据通道已关闭")
                            }
                            FrameSendResult.Failed -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                throw IllegalStateException("发送数据失败")
                            }
                        }
                    }
                } finally {
                    if (reservedWindowBytes > 0L) {
                        sendWindow.release(index, reservedWindowBytes)
                    }
                    if (reportProgress && pendingProgressBytes > 0L) {
                        progressDeltas.trySend(pendingProgressBytes)
                    }
                }
            }
        }
        var nextStream = 0
        try {
            chunkProducer { chunk ->
                val index = enqueueOutgoingChunk(
                    queues = queues,
                    startIndex = nextStream,
                    chunk = chunk
                )
                nextStream = (index + 1) % queues.size
            }
            queues.forEach { it.close() }
            workers.forEach { it.join() }
        } finally {
            queues.forEach { it.close() }
            progressDeltas.close()
            progressReporter.join()
        }
        sentBytes
    }

    private suspend fun enqueueOutgoingChunk(
        queues: List<Channel<OutgoingChunk>>,
        startIndex: Int,
        chunk: OutgoingChunk
    ): Int {
        val initialIndex = startIndex.mod(queues.size)
        var index = initialIndex
        repeat(queues.size) {
            val result = queues[index].trySend(chunk)
            if (result.isSuccess) {
                return index
            }
            index = (index + 1) % queues.size
        }
        queues[initialIndex].send(chunk)
        return initialIndex
    }

    private suspend fun sendFrameWithBackpressure(channel: WebRtcDataChannel, frame: ByteArray): Boolean {
        while (channel.state == WebRtcDataChannelState.Open) {
            val buffered = channel.bufferedAmount
            if (buffered + frame.size < bufferedAmountLimitBytes) {
                return channel.send(frame)
            }
            delay(bufferedAmountDelayMs)
        }
        return false
    }

    private data class ChannelOptions(
        val ordered: Boolean,
        val maxRetransmits: Int?
    )

    private fun resolveControlChannelOptions(config: WebRtcConfig): ChannelOptions {
        return ChannelOptions(ordered = true, maxRetransmits = null)
    }

    private fun resolveStreamDeliveryMode(config: WebRtcConfig? = currentConfig): WebRtcStreamDeliveryMode {
        return if (config?.unreliableMode == true) {
            WebRtcStreamDeliveryMode(
                ordered = false,
                maxRetransmits = 0,
                label = "unreliable-unordered"
            )
        } else {
            WebRtcStreamDeliveryMode(
                ordered = true,
                maxRetransmits = null,
                label = "reliable-ordered"
            )
        }
    }

    private fun createStreamChannels(
        session: PeerSession,
        pc: WebRtcPeerConnection,
        transferId: String,
        streamCount: Int,
        ordered: Boolean,
        maxRetransmits: Int?,
        generation: Int
    ): List<WebRtcDataChannel> {
        val channels = mutableListOf<WebRtcDataChannel>()
        repeat(streamCount) { index ->
            val label = "$streamLabelPrefix$transferId:$index"
            val channel = pc.createDataChannel(
                label = label,
                ordered = ordered,
                maxRetransmits = maxRetransmits
            )
            if (channel != null) {
                attachDataChannel(session, channel, generation, ChannelOrigin.Local)
                channels.add(channel)
            } else {
                LogKit.w("Create stream channel failed: remote=${session.remoteId} label=$label")
            }
        }
        return channels
    }

    private suspend fun awaitChannelsOpen(
        channels: List<WebRtcDataChannel>,
        timeoutMs: Long
    ): List<WebRtcDataChannel> = coroutineScope {
        channels.map { channel ->
            async {
                if (awaitChannelOpen(channel, timeoutMs)) channel else null
            }
        }.awaitAll().filterNotNull()
    }

    private suspend fun awaitChannelOpen(
        channel: WebRtcDataChannel,
        timeoutMs: Long
    ): Boolean {
        if (channel.state == WebRtcDataChannelState.Open) return true
        if (channel.state == WebRtcDataChannelState.Closed) return false
        val deadline = nowMs() + timeoutMs
        while (nowMs() < deadline) {
            val remaining = deadline - nowMs()
            if (remaining <= 0L) break
            val received = withTimeoutOrNull(minOf(remaining, 100L)) {
                channel.onOpen.first()
            }
            if (received != null || channel.state == WebRtcDataChannelState.Open) return true
            if (channel.state == WebRtcDataChannelState.Closed) return false
        }
        return channel.state == WebRtcDataChannelState.Open
    }

    private suspend fun closeChannels(channels: List<WebRtcDataChannel>) {
        channels.forEach { channel ->
            runCatching { channel.close() }
        }
        val deadline = nowMs() + 2000L
        while (nowMs() < deadline) {
            if (channels.all { it.state == WebRtcDataChannelState.Closed }) return
            delay(20L)
        }
    }

    private suspend fun awaitStreamChannelsDrained(
        transferId: String,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        timeoutMs: Long = 15_000L,
        averageSpeedBytesPerSec: Long = 0L,
        isRelay: Boolean = false
    ): Boolean {
        val pollDelayMs = tuning.bufferedAmountDelayMs.coerceAtLeast(5L)
        val totalBufferedInitial = sumWebRtcBufferedAmount(channels)
        val dynamicTimeoutMs = if (averageSpeedBytesPerSec > 0 && totalBufferedInitial > 0) {
            val estimatedDrainSec = totalBufferedInitial.toDouble() / averageSpeedBytesPerSec
            (estimatedDrainSec * 3.0 * 1000).toLong().coerceIn(15_000L, 120_000L)
        } else {
            timeoutMs
        }
        LogKit.i(
            "Drain wait: transferId=$transferId buffered=$totalBufferedInitial " +
                "speed=$averageSpeedBytesPerSec timeout=$dynamicTimeoutMs isRelay=$isRelay"
        )
        val deadline = nowMs() + dynamicTimeoutMs
        while (true) {
            val totalBuffered = sumWebRtcBufferedAmount(channels)
            if (totalBuffered <= 0L) {
                LogKit.i("Stream channels drained: transferId=$transferId channels=${channels.size}")
                return true
            }
            if (nowMs() >= deadline) {
                val channelStates = channels.joinToString { channel ->
                    "${channel.label}:${channel.state}:${channel.bufferedAmount}"
                }
                LogKit.w(
                    "Stream channels drain timeout: transferId=$transferId buffered=$totalBuffered " +
                        "timeout=$dynamicTimeoutMs channels=$channelStates"
                )
                return false
            }
            delay(pollDelayMs)
        }
    }

    private suspend fun awaitStreamChannelsDrainedOrThrow(
        transferId: String,
        channels: List<WebRtcDataChannel>,
        tuning: WebRtcTransferChannelTuning,
        timeoutMs: Long = 15_000L,
        averageSpeedBytesPerSec: Long = 0L,
        isRelay: Boolean = false
    ) {
        if (!awaitStreamChannelsDrained(transferId, channels, tuning, timeoutMs, averageSpeedBytesPerSec, isRelay)) {
            throw IllegalStateException("数据通道排空超时")
        }
    }

    private fun resolveLocalTransportCapabilities(
        isRelay: Boolean = false
    ): WebRtcTransportCapabilities {
        return resolveLocalWebRtcDataChannelProfile(PlatformType.name, isRelay = isRelay)
            .toTransportCapabilities(PlatformType.name)
    }

    private fun resolveImmediateTransferPlan(
        session: PeerSession,
        deliveryMode: WebRtcStreamDeliveryMode = resolveStreamDeliveryMode()
    ): WebRtcNegotiatedTransferPlan {
        val localCapabilities = resolveLocalTransportCapabilities(isRelay = session.isRelayConnection)
        val remoteCapabilities = session.remoteTransportCapabilities
        return if (remoteCapabilities != null) {
            buildNegotiatedWebRtcTransferPlan(
                localCapabilities = localCapabilities,
                remoteCapabilities = remoteCapabilities,
                deliveryMode = deliveryMode,
                source = "capability"
            )
        } else {
            buildFallbackWebRtcTransferPlan(
                localType = PlatformType.name,
                remoteType = resolveRemoteType(session),
                deliveryMode = deliveryMode
            )
        }
    }

    private suspend fun awaitRemoteTransportCapabilities(
        session: PeerSession,
        timeoutMs: Long
    ): WebRtcTransportCapabilities? {
        session.remoteTransportCapabilities?.let { return it }
        val deadline = nowMs() + timeoutMs
        while (nowMs() < deadline) {
            session.remoteTransportCapabilities?.let { return it }
            delay(25L)
        }
        return session.remoteTransportCapabilities
    }

    private suspend fun resolveNegotiatedTransferPlan(
        session: PeerSession,
        deliveryMode: WebRtcStreamDeliveryMode
    ): WebRtcNegotiatedTransferPlan {
        val localCapabilities = resolveLocalTransportCapabilities(isRelay = session.isRelayConnection)
        val remoteCapabilities = awaitRemoteTransportCapabilities(session, transportCapabilityWaitTimeoutMs)
        val plan = if (remoteCapabilities != null) {
            buildNegotiatedWebRtcTransferPlan(
                localCapabilities = localCapabilities,
                remoteCapabilities = remoteCapabilities,
                deliveryMode = deliveryMode,
                source = "capability"
            )
        } else {
            buildFallbackWebRtcTransferPlan(
                localType = PlatformType.name,
                remoteType = resolveRemoteType(session),
                deliveryMode = deliveryMode
            )
        }
        logNegotiatedTransferPlan(session, plan)
        return plan
    }

    private fun logNegotiatedTransferPlan(
        session: PeerSession,
        plan: WebRtcNegotiatedTransferPlan
    ) {
        val remoteLabel = plan.remoteCapabilities?.let {
            "${it.platformType}/${it.profileLabel}"
        } ?: (resolveRemoteType(session) ?: "unknown")
        LogKit.i(
            "Negotiated transfer plan: peer=${session.remoteId} source=${plan.source} " +
                "profile=${plan.profileLabel} delivery=${plan.deliveryMode.label} streams=${plan.streamCount} " +
                "chunk=${plan.tuning.chunkSize} queue=${plan.streamQueueCapacity} " +
                "buffered=${plan.tuning.bufferedAmountLimit}/${plan.tuning.totalBufferedAmountLimit} " +
                "delay=${plan.tuning.bufferedAmountDelayMs}ms frame=${plan.frameLimitBytes} " +
                "local=${plan.localCapabilities.platformType}/${plan.localCapabilities.profileLabel} " +
                "remote=$remoteLabel"
        )
    }

    private fun sendLocalTransportCapabilities(
        session: PeerSession,
        channel: WebRtcDataChannel,
        generation: Int
    ) {
        if (generation != session.generation) return
        if (channel.state != WebRtcDataChannelState.Open) return
        val capabilities = resolveLocalTransportCapabilities()
        val payload = json.encodeToString(WebRtcTransportCapabilities.serializer(), capabilities).encodeToByteArray()
        if (channel.send(wrapFrame(frameTransport, payload))) {
            LogKit.i(
                "Transport capabilities send: peer=${session.remoteId} platform=${capabilities.platformType} " +
                    "profile=${capabilities.profileLabel} streams=${capabilities.maxStreams} " +
                    "chunk=${capabilities.maxChunkPayloadBytes} queue=${capabilities.maxStreamQueueCapacity} " +
                    "buffered=${capabilities.maxBufferedAmountLimit}/${capabilities.maxTotalBufferedAmountLimit} " +
                    "delay=${capabilities.bufferedAmountDelayMs}ms frame=${capabilities.maxFrameBytes}"
            )
        } else {
            LogKit.w(
                "Transport capabilities send failed: peer=${session.remoteId} " +
                    "state=${channel.state} buffered=${channel.bufferedAmount}"
            )
        }
    }

    private fun resolveRemoteType(session: PeerSession): String? {
        session.remoteTransportCapabilities?.platformType?.takeIf { it.isNotBlank() }?.let { return it }
        return _availablePeers.value.firstOrNull { it.id == session.remoteId }?.type ?: session.peer.type
    }

    private fun buildStripedFrame(
        chunk: OutgoingChunk,
        transferIdBytes: ByteArray,
        streamIndex: Int,
        reusableFrame: WebRtcChunkCodec.ReusablePreparedFrame,
        workerRandom: FastPseudoRandom
    ): ByteArray {
        val payloadSize = chunk.payloadSize
        if (payloadSize > reusableFrame.payloadCapacity) {
            val payload = ByteArray(payloadSize)
            when (chunk) {
                is OutgoingChunk.Payload -> chunk.data.copyInto(payload)
                is OutgoingChunk.Random -> fillRandomBytes(workerRandom, payload)
            }
            return WebRtcChunkCodec.encodeFramed(
                frameType = frameChunk,
                transferIdBytes = transferIdBytes,
                streamIndex = streamIndex,
                offset = chunk.offset,
                payload = payload
            )
        }

        WebRtcChunkCodec.updateReusableFrameOffset(reusableFrame, chunk.offset)
        val payloadOffset = reusableFrame.payloadOffset
        val payloadEndExclusive = payloadOffset + payloadSize
        when (chunk) {
            is OutgoingChunk.Payload -> {
                chunk.data.copyInto(
                    reusableFrame.buffer,
                    destinationOffset = payloadOffset,
                    endIndex = payloadSize
                )
            }
            is OutgoingChunk.Random -> {
                fillRandomBytes(workerRandom, reusableFrame.buffer, payloadOffset, payloadEndExclusive)
            }
        }
        return WebRtcChunkCodec.materializeReusableFrame(reusableFrame, payloadSize)
    }

    private suspend fun acquireStripedSendLease(
        channel: WebRtcDataChannel,
        streamIndex: Int,
        sendWindow: WebRtcStripedSendWindow,
        tuning: WebRtcTransferChannelTuning,
        minimumBytes: Long
    ): Long? {
        if (minimumBytes <= 0L) return 0L
        var requestedLeaseBytes = computeStripedSendLeaseBytes(minimumBytes, tuning)
        var triedMinimumLease = requestedLeaseBytes <= minimumBytes
        var spinCount = 0
        while (true) {
            when (sendWindow.tryAcquire(streamIndex, requestedLeaseBytes)) {
                WebRtcSendWindowAcquireResult.Acquired -> return requestedLeaseBytes
                WebRtcSendWindowAcquireResult.Closed -> return null
                WebRtcSendWindowAcquireResult.Wait -> {
                    if (!triedMinimumLease && requestedLeaseBytes > minimumBytes) {
                        requestedLeaseBytes = minimumBytes
                        triedMinimumLease = true
                        continue
                    }
                    if (channel.state != WebRtcDataChannelState.Open) {
                        return null
                    }
                    spinCount = waitForBufferedAmountWindow(spinCount, tuning)
                    requestedLeaseBytes = computeStripedSendLeaseBytes(minimumBytes, tuning)
                    triedMinimumLease = requestedLeaseBytes <= minimumBytes
                }
            }
        }
    }

    private fun computeStripedSendLeaseBytes(
        frameBytes: Long,
        tuning: WebRtcTransferChannelTuning
    ): Long {
        if (frameBytes <= 0L) return 0L
        val desiredLeaseBytes = if (frameBytes >= Long.MAX_VALUE / stripedWindowLeaseFrames) {
            Long.MAX_VALUE
        } else {
            frameBytes * stripedWindowLeaseFrames
        }
        val maxLeaseBytes = maxOf(frameBytes, tuning.bufferedAmountLimit / 2L)
        return desiredLeaseBytes.coerceAtLeast(frameBytes).coerceAtMost(maxLeaseBytes)
    }

    private suspend fun trySendFrame(
        channel: WebRtcDataChannel,
        streamIndex: Int,
        sendWindow: WebRtcStripedSendWindow,
        frameBytes: Long,
        frame: ByteArray
    ): FrameSendResult {
        if (channel.state != WebRtcDataChannelState.Open) {
            sendWindow.release(streamIndex, frameBytes)
            return FrameSendResult.Closed
        }
        return if (channel.send(frame)) {
            FrameSendResult.Sent
        } else {
            sendWindow.release(streamIndex, frameBytes)
            if (channel.state == WebRtcDataChannelState.Closed) {
                FrameSendResult.Closed
            } else {
                FrameSendResult.Failed
            }
        }
    }

    private suspend fun waitForBufferedAmountWindow(
        spinCount: Int,
        tuning: WebRtcTransferChannelTuning
    ): Int {
        return if (spinCount < 8) {
            yield()
            spinCount + 1
        } else {
            delay(tuning.bufferedAmountDelayMs)
            0
        }
    }

    private fun fillRandomBytes(
        random: FastPseudoRandom,
        buffer: ByteArray,
        startIndex: Int = 0,
        endIndexExclusive: Int = buffer.size
    ) {
        random.fillBytes(buffer, startIndex, endIndexExclusive)
    }

    private class FastPseudoRandom(seed: Long) {
        private var state: Long = seed.takeUnless { it == 0L } ?: 0x9E3779B97F4A7C15uL.toLong()

        fun fillBytes(
            buffer: ByteArray,
            startIndex: Int = 0,
            endIndexExclusive: Int = buffer.size
        ) {
            require(startIndex in 0..endIndexExclusive) { "startIndex out of range" }
            require(endIndexExclusive <= buffer.size) { "endIndexExclusive out of range" }
            var index = startIndex
            while (index + 8 <= endIndexExclusive) {
                var bits = nextLong()
                buffer[index++] = bits.toByte()
                buffer[index++] = (bits ushr 8).toByte()
                buffer[index++] = (bits ushr 16).toByte()
                buffer[index++] = (bits ushr 24).toByte()
                buffer[index++] = (bits ushr 32).toByte()
                buffer[index++] = (bits ushr 40).toByte()
                buffer[index++] = (bits ushr 48).toByte()
                buffer[index++] = (bits ushr 56).toByte()
            }
            if (index < endIndexExclusive) {
                var bits = nextLong()
                while (index < endIndexExclusive) {
                    buffer[index++] = bits.toByte()
                    bits = bits ushr 8
                }
            }
        }

        private fun nextLong(): Long {
            var x = state
            x = x xor (x ushr 12)
            x = x xor (x shl 25)
            x = x xor (x ushr 27)
            state = x
            return x * 2685821657736338717L
        }
    }

    private suspend fun sendSignaling(message: SignalingMessage) {
        runCatching {
            val client = signalingClient ?: error("WebRTC信令未连接")
            client.send(message)
        }.onFailure { error ->
            LogKit.w("发送信令失败: type=${message.type} to=${message.to?.id} ${error.message}")
            if (currentConfig?.roomId == message.roomId) {
                handleUnexpectedRoomDisconnect("Send ${message.type} failed")
            }
        }
    }

    private suspend fun awaitPeerAccessToken(remoteId: String): Result<String> {
        peerDeviceAuthTokens[remoteId]
            ?.takeIf { it.isNotBlank() }
            ?.let { token ->
                return Result.success(token)
            }
        val config = currentConfig ?: return Result.failure(IllegalStateException("请先加入房间"))
        val session = peerSessions[remoteId]
            ?.takeIf { it.isConnected() }
            ?: return Result.failure(IllegalStateException("目标设备未连接"))
        val (waiter, created) = pendingPeerAccessTokenRequestMutex.withLock {
            pendingPeerAccessTokenRequests[remoteId]?.let { existing ->
                existing to false
            } ?: run {
                val deferred = CompletableDeferred<Result<String>>()
                pendingPeerAccessTokenRequests[remoteId] = deferred
                deferred to true
            }
        }
        if (created) {
            pendingOutboundApprovalIds += remoteId
            publishPeerSessionStates()
            sendSignaling(
                SignalingMessage(
                    type = "connect-request",
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    ts = nowMs()
                )
            )
        }
        return try {
            withTimeout(accessTokenRequestTimeoutMs) {
                waiter.await()
            }
        } catch (error: TimeoutCancellationException) {
            Result.failure(IllegalStateException("等待远端访问授权超时"))
        } finally {
            if (created) {
                pendingPeerAccessTokenRequestMutex.withLock {
                    if (pendingPeerAccessTokenRequests[remoteId] === waiter) {
                        pendingPeerAccessTokenRequests.remove(remoteId)
                    }
                }
            }
        }
    }

    private suspend fun completePendingPeerAccessTokenRequest(
        remoteId: String,
        result: Result<String>
    ): Boolean {
        val waiter = pendingPeerAccessTokenRequestMutex.withLock {
            pendingPeerAccessTokenRequests.remove(remoteId)
        } ?: return false
        waiter.complete(result)
        return true
    }

    private suspend fun failPendingPeerAccessTokenRequests(reason: String, remoteId: String? = null) {
        val waiters = pendingPeerAccessTokenRequestMutex.withLock {
            if (remoteId == null) {
                pendingPeerAccessTokenRequests.values.toList().also {
                    pendingPeerAccessTokenRequests.clear()
                }
            } else {
                listOfNotNull(pendingPeerAccessTokenRequests.remove(remoteId))
            }
        }
        waiters.forEach { waiter ->
            waiter.complete(Result.failure(IllegalStateException(reason)))
        }
    }

    private suspend fun requestBooleanDeviceRpc(
        remoteId: String,
        method: WebRtcDeviceRpcMethod,
        requestPayload: ByteArray,
    ): Result<Boolean> {
        return requestDeviceRpc(remoteId, method, requestPayload) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                ProtoBuf.decodeFromByteArray<SerializableResult<Boolean>>(envelope.payload).toResult()
            }
        }
    }

    private suspend fun requestBatchBooleanDeviceRpc(
        remoteId: String,
        method: WebRtcDeviceRpcMethod,
        requestPayload: ByteArray,
    ): Result<List<Result<Boolean>>> {
        return requestDeviceRpc(remoteId, method, requestPayload) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<List<SerializableResult<Boolean>>>(envelope.payload)
                        .map { item -> item.toResult() }
                )
            }
        }
    }

    private suspend fun <T> requestDeviceRpc(
        remoteId: String,
        method: WebRtcDeviceRpcMethod,
        requestPayload: ByteArray?,
        decoder: (WebRtcDeviceRpcEnvelope) -> Result<T>,
    ): Result<T> {
        val authToken = awaitPeerAccessToken(remoteId).getOrElse { error ->
            return Result.failure(error)
        }
        val session = peerSessions[remoteId]
            ?.takeIf { it.isConnected() }
            ?: return Result.failure(IllegalStateException("目标设备未连接"))
        val channel = session.primaryChannel()
            ?: return Result.failure(IllegalStateException("目标设备数据通道未打开"))
        val requestId = "device:${method.name}:${12.randomString(includeSpecial = false)}"
        val deferred = CompletableDeferred<WebRtcDeviceRpcEnvelope>()

        pendingDeviceRpcMutex.withLock {
            pendingDeviceRpcRequests[requestId] = deferred
        }

        return try {
            val envelope = WebRtcDeviceRpcEnvelope(
                requestId = requestId,
                method = method,
                isResponse = false,
                authToken = authToken,
                payload = requestPayload ?: byteArrayOf()
            )
            val frame = buildDeviceRpcFrame(envelope).getOrElse { error ->
                return Result.failure(error)
            }
            val sent = sendFrameWithBackpressure(
                channel,
                frame
            )
            if (!sent) {
                return Result.failure(IllegalStateException("数据通道已关闭"))
            }
            val response = withTimeout(deviceRpcTimeoutMs) {
                deferred.await()
            }
            decoder(response)
        } catch (error: Throwable) {
            Result.failure(error)
        } finally {
            pendingDeviceRpcMutex.withLock {
                pendingDeviceRpcRequests.remove(requestId)
            }
        }
    }

    private suspend fun registerPendingFileStreamReady(
        transferId: String,
    ): CompletableDeferred<WebRtcFileStreamControlEnvelope> {
        val deferred = CompletableDeferred<WebRtcFileStreamControlEnvelope>()
        pendingFileStreamReadyMutex.withLock {
            pendingFileStreamReady[transferId] = deferred
        }
        return deferred
    }

    private suspend fun registerPendingFileStreamPayloadReady(
        transferId: String,
    ): CompletableDeferred<WebRtcFileStreamControlEnvelope> {
        val deferred = CompletableDeferred<WebRtcFileStreamControlEnvelope>()
        pendingFileStreamPayloadReadyMutex.withLock {
            pendingFileStreamPayloadReady[transferId] = deferred
        }
        return deferred
    }

    private suspend fun registerPendingFileStreamResult(
        transferId: String,
    ): Channel<WebRtcFileStreamControlEnvelope> {
        val channel = Channel<WebRtcFileStreamControlEnvelope>(Channel.UNLIMITED)
        pendingFileStreamResultMutex.withLock {
            pendingFileStreamResults[transferId] = channel
        }
        return channel
    }

    private fun buildDeviceRpcFrame(envelope: WebRtcDeviceRpcEnvelope): Result<ByteArray> {
        val frame = wrapFrame(frameDeviceRpc, encodeWebRtcDeviceRpcEnvelope(envelope))
        return if (frame.size > WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES) {
            Result.failure(
                IllegalArgumentException(
                    "设备 RPC 帧过大: ${frame.size}B，超过控制通道上限 ${WEB_RTC_MAX_DATA_CHANNEL_FRAME_BYTES}B"
                )
            )
        } else {
            Result.success(frame)
        }
    }

    private fun failPendingDeviceRpcRequests(reason: String) {
        val pending = pendingDeviceRpcRequests.values.toList()
        pendingDeviceRpcRequests.clear()
        pending.forEach { deferred ->
            deferred.completeExceptionally(IllegalStateException(reason))
        }
    }

    private suspend fun failPendingFileStreamWaiters(reason: String) {
        val ready = pendingFileStreamReadyMutex.withLock {
            pendingFileStreamReady.values.toList().also { pendingFileStreamReady.clear() }
        }
        ready.forEach { deferred ->
            deferred.completeExceptionally(IllegalStateException(reason))
        }
        val payloadReady = pendingFileStreamPayloadReadyMutex.withLock {
            pendingFileStreamPayloadReady.values.toList().also { pendingFileStreamPayloadReady.clear() }
        }
        payloadReady.forEach { deferred ->
            deferred.completeExceptionally(IllegalStateException(reason))
        }
        val results = pendingFileStreamResultMutex.withLock {
            pendingFileStreamResults.values.toList().also { pendingFileStreamResults.clear() }
        }
        results.forEach { channel ->
            channel.close(IllegalStateException(reason))
        }
    }

    private suspend fun awaitReceiverTransferResult(
        session: PeerSession,
        transferId: String,
        progressId: String,
        fileSize: Long,
        tracker: SpeedTracker,
        awaitReceiverResult: Channel<WebRtcFileStreamControlEnvelope>,
    ): Result<WebRtcFileStreamControlEnvelope> {
        val resultSnapshot = tracker.snapshot()
        val dynamicResultTimeoutMs = if (session.isRelayConnection && resultSnapshot.averageBytesPerSec > 0) {
            val estimatedRemainingSec = fileSize.toDouble() / resultSnapshot.averageBytesPerSec
            (estimatedRemainingSec * 2.0 * 1000).toLong().coerceIn(fileStreamResultTimeoutMs, 300_000L)
        } else {
            fileStreamResultTimeoutMs
        }
        LogKit.i(
            "Awaiting receiver result: transferId=$transferId timeout=$dynamicResultTimeoutMs " +
                "isRelay=${session.isRelayConnection} avgSpeed=${resultSnapshot.averageBytesPerSec}"
        )
        val receiverResult = try {
            withTimeout(dynamicResultTimeoutMs) {
                val result = awaitReceiverResult.receiveCatching()
                if (result.isClosed) {
                    throw result.exceptionOrNull() ?: IllegalStateException("接收端结果通道已关闭")
                }
                result.getOrThrow()
            }
        } catch (error: Throwable) {
            LogKit.w(
                "Receiver result wait failed: transferId=$transferId timeout=$dynamicResultTimeoutMs " +
                    "control=${session.controlChannel?.state}:${session.controlChannel?.bufferedAmount ?: 0L} " +
                    "legacy=${session.legacyChannel?.state}:${session.legacyChannel?.bufferedAmount ?: 0L} " +
                    "payload=${session.payloadChannel?.state}:${session.payloadChannel?.bufferedAmount ?: 0L} " +
                    "msg=${error.message}"
            )
            return Result.failure(error)
        }
        return Result.success(receiverResult)
    }

    private fun publishPeerSessionStates() {
        val peersById = linkedMapOf<String, SignalingDevice>()
        _availablePeers.value.forEach { peer ->
            peersById[peer.id] = peer
        }
        peerSessions.values.forEach { session ->
            peersById[session.remoteId] = mergeSignalingDevice(peersById[session.remoteId], session.peer)
        }

        val preferred = currentConfig?.remoteDeviceId
        val normalizedTarget = chooseTransferTargetPeerId(
            selectedPeerId = _selectedTransferPeerId.value,
            preferredPeerId = preferred,
            connectedPeerIds = peerSessions.values.filter { it.isConnected() }.mapTo(mutableSetOf()) { it.remoteId },
            availablePeerIds = peersById.keys
        )
        if (normalizedTarget != _selectedTransferPeerId.value) {
            _selectedTransferPeerId.value = normalizedTarget
        }

        _peerSessionStates.value = peersById.values
            .sortedWith(compareBy<SignalingDevice> { it.name ?: it.id }.thenBy { it.id })
            .map { peer ->
                val session = peerSessions[peer.id]
                val isAwaitingApproval = peer.id in pendingOutboundApprovalIds
                val displayStatus = resolveWebRtcPeerSessionDisplayStatus(
                    status = session?.status ?: WebRtcConnectionStatus.Idle,
                    isAwaitingApproval = isAwaitingApproval,
                    peerConnectionState = session?.peerConnectionState,
                    hasPrimaryChannel = session?.primaryChannel() != null
                )
                WebRtcPeerSessionSummary(
                    peer = peer,
                    status = session?.status ?: WebRtcConnectionStatus.Idle,
                    displayStatus = displayStatus,
                    isOfferer = session?.isOfferer ?: (currentConfig?.localDeviceId?.let { it < peer.id } == true),
                    isSelectedTarget = normalizedTarget == peer.id,
                    isPreferredPeer = preferred == peer.id,
                    isAwaitingApproval = isAwaitingApproval
                )
            }
    }

    fun approveConnectRequest(remoteId: String, authToken: String) {
        val config = currentConfig ?: return
        val session = ensureSession(remoteId)
        val isConnected = session.isConnected()
        pendingInboundApprovalIds.remove(remoteId)
        pendingOutboundApprovalIds.remove(remoteId)
        approvedPeerIds.add(remoteId)
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                SignalingMessage(
                    type = "connect-approved",
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    authToken = authToken,
                    ts = nowMs()
                )
            )
        }
        if (!isConnected) {
            connectPeer(remoteId)
        }
    }

    fun rejectConnectRequest(remoteId: String, message: String = "连接请求已被拒绝") {
        val config = currentConfig ?: return
        val session = ensureSession(remoteId)
        val isConnected = session.isConnected()
        pendingInboundApprovalIds.remove(remoteId)
        pendingOutboundApprovalIds.remove(remoteId)
        if (!isConnected) {
            approvedPeerIds.remove(remoteId)
        }
        publishPeerSessionStates()
        scope.launch {
            sendSignaling(
                SignalingMessage(
                    type = "connect-rejected",
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    ts = nowMs(),
                    errorMessage = message
                )
            )
        }
    }

    private fun mergeSignalingDevice(current: SignalingDevice?, incoming: SignalingDevice): SignalingDevice {
        if (current == null) return incoming
        return SignalingDevice(
            id = incoming.id.ifBlank { current.id },
            name = incoming.name?.takeIf { it.isNotBlank() } ?: current.name,
            pathSeparator = incoming.pathSeparator?.takeIf { it.isNotBlank() } ?: current.pathSeparator,
            host = incoming.host?.takeIf { it.isNotBlank() } ?: current.host,
            port = incoming.port ?: current.port,
            type = incoming.type?.takeIf { it.isNotBlank() } ?: current.type,
            connectType = incoming.connectType?.takeIf { it.isNotBlank() } ?: current.connectType
        )
    }

    private fun updatePeers(
        localId: String,
        peers: List<SignalingDevice>,
        appendOnly: Boolean = false,
        removeOnly: Boolean = false
    ) {
        val filtered = peers.filter { it.id.isNotBlank() && it.id != localId }
        if (filtered.isEmpty()) {
            if (!appendOnly && !removeOnly) {
                _availablePeers.value = emptyList()
                publishPeerSessionStates()
            }
            return
        }

        val current = _availablePeers.value.toMutableList()
        when {
            removeOnly -> {
                filtered.forEach { peer -> current.removeAll { it.id == peer.id } }
            }
            appendOnly -> {
                filtered.forEach { peer ->
                    val index = current.indexOfFirst { it.id == peer.id }
                    if (index >= 0) {
                        current[index] = mergeSignalingDevice(current[index], peer)
                    } else {
                        current.add(peer)
                    }
                }
            }
            else -> {
                current.clear()
                filtered
                    .groupBy { it.id }
                    .values
                    .map { peersForId ->
                        peersForId.drop(1).fold(peersForId.first()) { merged, peer ->
                            mergeSignalingDevice(merged, peer)
                        }
                    }
                    .forEach(current::add)
            }
        }

        _availablePeers.value = current
        current.forEach { peer ->
            peerSessions[peer.id]?.peer = mergeSignalingDevice(peerSessions[peer.id]?.peer, peer)
        }
        if (_suggestedRemoteId.value.isNullOrBlank()) {
            _suggestedRemoteId.value = current.firstOrNull()?.id
        }
        publishPeerSessionStates()
    }

    private fun updateTransfer(progress: TransferProgress, force: Boolean = false) {
        latestTransfers[progress.id] = progress
        val now = nowMs()
        val lastPublishedBytes = publishedTransferBytes[progress.id] ?: Long.MIN_VALUE
        val lastPublishedAt = publishedTransferTimeMs[progress.id] ?: 0L
        val bytesDelta = if (lastPublishedBytes == Long.MIN_VALUE) {
            Long.MAX_VALUE
        } else {
            (progress.transferredBytes - lastPublishedBytes).coerceAtLeast(0L)
        }
        val shouldPublish =
            force ||
                progress.status != TransferStatus.InProgress ||
                lastPublishedBytes == Long.MIN_VALUE ||
                progress.transferredBytes >= progress.totalBytes ||
                bytesDelta >= transferPublishStepBytes ||
                now - lastPublishedAt >= transferPublishIntervalMs
        if (shouldPublish) {
            publishedTransferBytes[progress.id] = progress.transferredBytes
            publishedTransferTimeMs[progress.id] = now
            _transfers.update { current ->
                current + (progress.id to progress)
            }
        }
        logTransferProgress(progress)
    }

    private fun markTransferCompleted(id: String, bytes: Long) {
        val current = latestTransfers[id] ?: _transfers.value[id] ?: return
        val completed = current.copy(
            transferredBytes = bytes,
            speedBytesPerSec = current.speedBytesPerSec,
            status = TransferStatus.Completed
        )
        updateTransfer(completed, force = true)
        clearLoggedTransferProgress(completed)
        val totalText = completed.totalBytes.formatFileSize()
        val averageSpeed = completed.averageSpeedBytesPerSec.takeIf { it > 0L } ?: completed.speedBytesPerSec
        LogKit.i(
            "Transfer completed: id=${completed.id} peer=${completed.peerId} name=${completed.name} " +
                "direction=${completed.direction} bytes=${completed.transferredBytes}/${completed.totalBytes}($totalText) " +
                "instant=${completed.speedBytesPerSec.formatFileSize()}/s " +
                "avg=${averageSpeed.formatFileSize()}/s elapsed=${formatElapsed(completed.elapsedMs)}"
        )
    }

    private fun markTransferFailed(id: String, reason: String) {
        val current = latestTransfers[id] ?: _transfers.value[id]
        if (current != null) {
            val failed = current.copy(
                status = TransferStatus.Failed,
                errorMessage = reason
            )
            updateTransfer(failed, force = true)
            clearLoggedTransferProgress(failed)
            LogKit.e(
                "Transfer failed: id=${failed.id} peer=${failed.peerId} name=${failed.name} " +
                    "direction=${failed.direction} bytes=${failed.transferredBytes}/${failed.totalBytes} " +
                    "instant=${failed.speedBytesPerSec.formatFileSize()}/s " +
                    "avg=${failed.averageSpeedBytesPerSec.formatFileSize()}/s " +
                    "elapsed=${formatElapsed(failed.elapsedMs)} reason=$reason"
            )
        } else {
            LogKit.e("Transfer failed: id=$id reason=$reason")
        }
        _lastError.value = reason
    }

    private fun logTransferMeta(
        direction: TransferDirection,
        meta: FileMeta,
        session: PeerSession,
        pendingBytes: Long = 0L
    ) {
        val mode = if (meta.streams != null) "striped" else "legacy"
        val streams = meta.streams ?: 1
        val chunkSize = meta.chunkSize?.toString() ?: "-"
        val mime = meta.mime ?: "-"
        val pendingSuffix = if (direction == TransferDirection.Receive) {
            " pending=$pendingBytes"
        } else {
            ""
        }
        LogKit.i(
            "Transfer ${directionLabel(direction)} meta: peer=${session.remoteId} name=${session.peer.name ?: "-"} " +
                "id=${meta.id} file=${meta.name} size=${meta.size}(${meta.size.formatFileSize()}) " +
                "mime=$mime streams=$streams chunk=$chunkSize mode=$mode$pendingSuffix"
        )
    }

    private fun shouldRefreshTransferProgress(
        lastProgressBytes: Long,
        currentBytes: Long,
        lastProgressAtMs: Long,
        now: Long
    ): Boolean {
        if (currentBytes <= lastProgressBytes) return false
        val bytesDelta = currentBytes - lastProgressBytes
        return bytesDelta >= transferPublishStepBytes || now - lastProgressAtMs >= transferPublishIntervalMs
    }

    private fun logTransferProgress(progress: TransferProgress) {
        if (progress.status != TransferStatus.InProgress) return
        if (progress.transferredBytes <= 0L || progress.totalBytes <= 0L) return
        val key = transferLogKey(progress)
        val cappedBytes = progress.transferredBytes.coerceAtMost(progress.totalBytes)
        val percent = ((cappedBytes * 100) / progress.totalBytes).toInt().coerceIn(0, 100)
        val bucket = (percent / 10) * 10
        val now = nowMs()
        val lastBucket = loggedTransferProgress[key]
        val lastLoggedAt = loggedTransferTimeMs[key] ?: 0L
        val shouldLogBucket = lastBucket == null || bucket > lastBucket
        val shouldLogInterval = now - lastLoggedAt >= transferLogIntervalMs
        if (!shouldLogBucket && !shouldLogInterval) return
        loggedTransferProgress[key] = maxOf(bucket, lastBucket ?: bucket)
        loggedTransferTimeMs[key] = now
        LogKit.d(
            "Transfer progress: id=${progress.id} peer=${progress.peerId} name=${progress.name} " +
                "direction=${progress.direction} bytes=${progress.transferredBytes}/${progress.totalBytes} " +
                "percent=$percent instant=${progress.speedBytesPerSec.formatFileSize()}/s " +
                "avg=${progress.averageSpeedBytesPerSec.formatFileSize()}/s elapsed=${formatElapsed(progress.elapsedMs)}"
        )
    }

    private fun clearLoggedTransferProgress(progress: TransferProgress) {
        val key = transferLogKey(progress)
        loggedTransferProgress.remove(key)
        loggedTransferTimeMs.remove(key)
        latestTransfers.remove(progress.id)
        publishedTransferBytes.remove(progress.id)
        publishedTransferTimeMs.remove(progress.id)
    }

    private fun transferLogKey(progress: TransferProgress): String {
        return "${progress.direction}:${progress.id}"
    }

    private fun formatElapsed(elapsedMs: Long): String {
        val safeElapsedMs = elapsedMs.coerceAtLeast(0L)
        return when {
            safeElapsedMs < 1_000L -> "${safeElapsedMs}ms"
            safeElapsedMs < 60_000L -> {
                val seconds = safeElapsedMs / 1_000L
                val tenths = (safeElapsedMs % 1_000L) / 100L
                "${seconds}.${tenths}s"
            }
            else -> {
                val minutes = safeElapsedMs / 60_000L
                val seconds = (safeElapsedMs % 60_000L) / 1_000L
                "${minutes}m${seconds}s"
            }
        }
    }

    private fun directionLabel(direction: TransferDirection): String {
        return when (direction) {
            TransferDirection.Send -> "send"
            TransferDirection.Receive -> "recv"
        }
    }

    private fun wrapFrame(type: Byte, payload: ByteArray): ByteArray {
        val buffer = ByteArray(payload.size + 1)
        buffer[0] = type
        payload.copyInto(buffer, 1)
        return buffer
    }

    private fun resolveChannelRole(label: String): ChannelRole {
        return when {
            label == controlLabel -> ChannelRole.Control
            label == legacyLabel -> ChannelRole.Legacy
            label == payloadLabel -> ChannelRole.Stream
            label.startsWith(streamLabelPrefix) -> ChannelRole.Stream
            else -> ChannelRole.Stream
        }
    }

    private fun parseStreamLabel(label: String): StreamLabelInfo? {
        if (!label.startsWith(streamLabelPrefix)) return null
        val parts = label.split(":")
        if (parts.size < 3) return null
        val transferId = parts[1]
        val streamIndex = parts[2].toIntOrNull() ?: return null
        return StreamLabelInfo(
            transferId = transferId,
            transferIdBytes = transferId.encodeToByteArray(),
            streamIndex = streamIndex
        )
    }

    private fun resolveLocalDevice(config: WebRtcConfig): SignalingDevice {
        val device = runCatching { getSocketDevice() }.getOrNull()
        return device?.toSignalingDevice(overriddenId = config.localDeviceId)
            ?: run {
                val settings = runCatching { createSettings() }.getOrNull()
                SignalingDevice(
                    id = config.localDeviceId,
                    name = settings?.getString("deviceName", "")?.ifBlank { null } ?: PlatformType.name,
                    pathSeparator = PathUtils.getPathSeparator(),
                    type = PlatformType.name
                )
            }
    }

    private fun updateRelayDetection(session: PeerSession) {
        if (session.remoteIceCandidates.isEmpty()) return
        val hasNonRelay = session.remoteIceCandidates.any { !it.isRelay() }
        val wasRelay = session.isRelayConnection
        session.isRelayConnection = !hasNonRelay
        if (session.isRelayConnection != wasRelay) {
            LogKit.i(
                "Relay detection updated: peer=${session.remoteId} isRelay=${session.isRelayConnection} " +
                    "candidates=${session.remoteIceCandidates.size}"
            )
        }
    }

    @OptIn(ExperimentalTime::class)
    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
}
