package com.folderspan.service.webrtc.controller.core

import com.folderspan.utils.FileAccessPermission
import com.folderspan.PlatformType
import com.folderspan.createSettings
import com.folderspan.currentDeviceName
import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.extensions.formatFileSize
import com.folderspan.getSocketDevice
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.message.DeviceMessageClient
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageLiveEndpoint
import com.folderspan.service.message.DeviceMessageLiveEndpointRegistry
import com.folderspan.service.message.DeviceMessageTransferError
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.service.message.IncomingDeviceMessageCoordinator
import com.folderspan.service.message.newDeviceMessageId
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.WebRtcRoomConnectionProbeClient
import com.folderspan.service.webrtc.models.*
import com.folderspan.service.webrtc.signaling.*
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils.KEY_DEVICE_ID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import strings.AppStrings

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
    val roomId: String,
    val shareNonce: String = "",
    val tlsFingerprintSha256: String = "",
)

internal fun buildWebRtcTransferProgressId(peerId: String, transferId: String): String {
    return "$peerId::$transferId"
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
        connectedPeerIds.isNotEmpty() -> connectedPeerIds.minOf { it }
        !selectedPeerId.isNullOrBlank() && selectedPeerId in availablePeerIds -> selectedPeerId
        !preferredPeerId.isNullOrBlank() && preferredPeerId in availablePeerIds -> preferredPeerId
        availablePeerIds.isNotEmpty() -> availablePeerIds.minOf { it }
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

internal data class HttpSignalingOpenedRoomState(
    val connectionStatus: WebRtcConnectionStatus,
    val activeRoomConfig: WebRtcConfig,
)

internal fun resolveHttpSignalingOpenedRoomState(
    currentConfig: WebRtcConfig?,
    openedConfig: WebRtcConfig,
): HttpSignalingOpenedRoomState? {
    if (currentConfig != openedConfig) return null
    return HttpSignalingOpenedRoomState(
        connectionStatus = WebRtcConnectionStatus.Connected,
        activeRoomConfig = openedConfig,
    )
}

interface IncomingFileChunkWriter {
    suspend fun prepare(path: String, fileSize: Long): Result<Boolean> = Result.success(true)

    suspend fun writeChunk(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean>

    suspend fun commit(path: String, fileSize: Long): Result<Boolean> = Result.success(true)

    fun cleanup(path: String) {}
}

typealias IncomingFileChunkWriterFactory = (
    finalPath: String,
    totalBytes: Long,
    transferId: String,
    onProgress: (suspend (Long, Long) -> Unit)?,
) -> IncomingFileChunkWriter?

object FileSystemIncomingFileChunkWriter : IncomingFileChunkWriter {
    override suspend fun writeChunk(
        path: String,
        fileSize: Long,
        data: ByteArray,
        offset: Long,
    ): Result<Boolean> = FileUtils.writeBytes(FileAccessPermission.Allowed,
        path = path,
        fileSize = fileSize,
        data = data,
        offset = offset,
    )
}

abstract class MultiPeerWebRtcControllerCore(
    protected val scope: CoroutineScope,
    protected val pathService: DevicePathService? = null,
    protected val bookmarkService: DeviceBookmarkService? = null,
    protected val fileService: DeviceFileService? = null,
    protected val fileCopyService: DeviceFileCopyService? = null,
    protected val themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    protected val incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) {
    @Serializable
    internal data class FileMeta(
        val id: String,
        val name: String,
        val size: Long,
        val mime: String? = null,
        val streams: Int? = null,
        val chunkSize: Int? = null
    )

    internal enum class ChannelRole {
        Control,
        Legacy,
        Stream
    }

    internal enum class ChannelOrigin {
        Local,
        Remote
    }

    internal data class StreamLabelInfo(
        val transferId: String,
        val transferIdBytes: ByteArray,
        val streamIndex: Int
    )

    internal data class ReceiveTransferState(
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

    internal data class IncomingFileTarget(
        val transferId: String,
        val finalPath: String,
        val totalBytes: Long,
        val onProgress: (suspend (Long, Long) -> Unit)? = null,
        val localResult: CompletableDeferred<Result<Boolean>>? = null,
        val writer: IncomingFileChunkWriter = FileSystemIncomingFileChunkWriter,
        val writeMutex: Mutex = Mutex(),
    ) {
        suspend fun prepare(): Result<Boolean> = writer.prepare(finalPath, totalBytes)

        suspend fun writeChunk(data: ByteArray, offset: Long): Result<Boolean> =
            writer.writeChunk(
                path = finalPath,
                fileSize = totalBytes,
                data = data,
                offset = offset,
            )

        suspend fun commit(): Result<Boolean> = writer.commit(finalPath, totalBytes)

        fun cleanup() {
            writer.cleanup(finalPath)
        }
    }

    internal data class ReceiveProgressDecision(
        val receivedBytes: Long,
        val snapshot: SpeedSnapshot,
        val addedBytes: Long,
        val shouldPublish: Boolean
    )

    internal data class PayloadCompletionState(
        val receivedBytes: Long,
        val totalBytes: Long,
        val missingRanges: List<WebRtcFileStreamMissingRange>
    )

    internal class FileStreamTransferControlState(
        val transferId: String,
        var remoteId: String,
        var direction: TransferDirection,
        var localSendsPayload: Boolean,
    ) {
        val mutex = Mutex()
        var paused: Boolean = false
        var cancelled: Boolean = false
        var cancelReason: String = AppStrings.message_task_cancelled
    }

    internal sealed class OutgoingChunk {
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

    internal enum class FrameSendResult {
        Sent,
        Closed,
        Failed
    }

    internal inner class PeerSession(initialPeer: SignalingDevice) {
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
        internal val receiveTransfers = mutableMapOf<String, ReceiveTransferState>()
        val pendingIncomingFileTargets = mutableMapOf<String, IncomingFileTarget>()
        internal val pendingStripedRanges = mutableMapOf<String, ReceivedByteRangeTracker>()
        val receiveOrder = ArrayDeque<String>()
        val receiveMutex = Mutex()
        val sendSemaphore = Semaphore(maxConcurrentOutgoingTransfers)
        val outgoingTransferMutex = Mutex()
        var activeOutgoingTransferCount: Int = 0
        internal var remoteTransportCapabilities: WebRtcTransportCapabilities? = null
        val remoteIceCandidates = mutableListOf<WebRtcIceCandidate>()
        var isRelayConnection: Boolean = false
        var messageEndpointIdentity: DeviceMessageEndpointIdentity? = null
        var messageEndpointActive: Boolean = false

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

    protected val json = Json { ignoreUnknownKeys = true }
    private val transferLogIntervalMs = 1000L
    private val transferPublishIntervalMs = 100L
    private val transferPublishStepBytes = 512 * 1024L
    private val controlLabel = "control"
    private val legacyLabel = "file"
    private val payloadLabel = WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL
    protected val streamLabelPrefix = "file:"
    protected val frameKeepAlive: Byte = 0
    protected val frameMeta: Byte = 1
    protected val frameChunk: Byte = 2
    protected val frameTransport: Byte = 3
    protected val frameDeviceRpc: Byte = 4
    protected val frameCopyProgress: Byte = 5
    protected val frameFileStreamControl: Byte = 6
    protected val frameDeviceMessageBody: Byte = 7
    protected val frameArchive: Byte = 8
    protected val keepAliveIntervalMs = 5000L
    protected val bufferedAmountLimitBytes = 4L * 1024L * 1024L
    protected val bufferedAmountDelayMs = 2L
    protected val deviceRpcTimeoutMs = 10_000L
    protected val fileStreamPrepareTimeoutMs = 10_000L
    protected val fileStreamResultTimeoutMs = 60_000L
    protected val fileStreamRecoveryMaxRounds = 4
    private val streamOpenTimeoutMs = 8000L
    protected val transportCapabilityWaitTimeoutMs = 1500L
    protected val transferProgressBatchIntervalMs = 50L
    protected val transferProgressWorkerFlushBytes = transferPublishStepBytes
    protected val stripedWindowLeaseFrames = 4
    private val maxConcurrentOutgoingTransfers = 1
    protected val accessTokenRequestTimeoutMs = 600_000L

    internal val peerSessions = mutableMapOf<String, PeerSession>()
    protected val latestTransfers = mutableMapOf<String, TransferProgress>()
    private val loggedTransferProgress = mutableMapOf<String, Int>()
    private val loggedTransferTimeMs = mutableMapOf<String, Long>()
    private val publishedTransferBytes = mutableMapOf<String, Long>()
    private val publishedTransferTimeMs = mutableMapOf<String, Long>()
    protected val pendingOutboundApprovalIds = mutableSetOf<String>()
    protected val pendingInboundApprovalIds = mutableSetOf<String>()
    protected val approvedPeerIds = mutableSetOf<String>()
    protected val peerDeviceAuthTokens = mutableMapOf<String, String>()
    protected val pendingDeviceRpcRequests = mutableMapOf<String, CompletableDeferred<WebRtcDeviceRpcEnvelope>>()
    protected val pendingDeviceRpcMutex = Mutex()
    protected val archiveFrameChannels = mutableMapOf<String, Channel<WebRtcArchiveFrame>>()
    protected val archiveFrameChannelMutex = Mutex()
    protected val archiveTransferJobs = mutableMapOf<String, Job>()
    protected val archiveTransferJobMutex = Mutex()
    protected val pendingCopyProgressChannels = mutableMapOf<String, Channel<CopyPathProgress>>()
    protected val pendingCopyProgressMutex = Mutex()
    internal val pendingFileStreamReady = mutableMapOf<String, CompletableDeferred<WebRtcFileStreamControlEnvelope>>()
    protected val pendingFileStreamReadyMutex = Mutex()
    internal val pendingFileStreamPayloadReady =
        mutableMapOf<String, CompletableDeferred<WebRtcFileStreamControlEnvelope>>()
    protected val pendingFileStreamPayloadReadyMutex = Mutex()
    internal val pendingFileStreamResults = mutableMapOf<String, Channel<WebRtcFileStreamControlEnvelope>>()
    protected val pendingFileStreamResultMutex = Mutex()
    internal val pendingFileStreamControlResults =
        mutableMapOf<String, CompletableDeferred<WebRtcFileStreamControlEnvelope>>()
    protected val pendingFileStreamControlResultMutex = Mutex()
    internal val fileStreamTransferControls = mutableMapOf<String, FileStreamTransferControlState>()
    protected val fileStreamTransferControlMutex = Mutex()
    protected val pendingPeerAccessTokenRequests = mutableMapOf<String, CompletableDeferred<Result<String>>>()
    protected val pendingPeerAccessTokenRequestMutex = Mutex()
    private var deviceMessageEndpointRegistry: DeviceMessageLiveEndpointRegistry? = null
    private var incomingDeviceMessageCoordinator: IncomingDeviceMessageCoordinator? = null

    protected var signalingClient: WebRtcRoomConnectionProbeClient? = null
    private var signalingJob: Job? = null
    private var signalingOpenedJob: Job? = null
    private var signalingFailureJob: Job? = null
    private var signalingClosedJob: Job? = null
    private var sendJob: Job? = null
    protected var sendScope: CoroutineScope? = null
    protected var currentConfig: WebRtcConfig? = null
    protected var currentLocalDeviceId: String = ""

    internal fun configureDeviceMessaging(
        endpointRegistry: DeviceMessageLiveEndpointRegistry,
        incomingCoordinator: IncomingDeviceMessageCoordinator,
    ) {
        deviceMessageEndpointRegistry = endpointRegistry
        incomingDeviceMessageCoordinator = incomingCoordinator
    }

    internal fun activateDeviceMessageEndpoint(session: PeerSession) {
        val registry = deviceMessageEndpointRegistry ?: return
        if (!isDeviceMessageSessionEligible(session)) return
        if (session.messageEndpointActive && session.messageEndpointIdentity != null) return
        val identity = newDeviceMessageEndpointIdentity(session)
        session.messageEndpointIdentity = identity
        session.messageEndpointActive = true
        val endpoint = buildDeviceMessageEndpoint(session, identity)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            runCatching { registry.register(endpoint) }
                .onFailure {
                    if (session.messageEndpointIdentity == identity) {
                        session.messageEndpointActive = false
                        session.messageEndpointIdentity = null
                    }
                }
        }
    }

    internal fun deactivateDeviceMessageEndpoint(session: PeerSession) {
        val identity = session.messageEndpointIdentity ?: return
        session.messageEndpointActive = false
        session.messageEndpointIdentity = null
        val registry = deviceMessageEndpointRegistry
        val coordinator = incomingDeviceMessageCoordinator
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            registry?.unregister(identity)
            coordinator?.discardEndpoint(identity)
        }
    }

    internal suspend fun requireIncomingDeviceMessageEndpoint(
        session: PeerSession,
    ): Pair<DeviceMessageEndpointIdentity, IncomingDeviceMessageCoordinator> {
        val registry = deviceMessageEndpointRegistry
            ?: throw DeviceMessageTransferException(DeviceMessageTransferError.TransportFailure)
        val coordinator = incomingDeviceMessageCoordinator
            ?: throw DeviceMessageTransferException(DeviceMessageTransferError.TransportFailure)
        if (!isDeviceMessageSessionEligible(session)) {
            throw DeviceMessageTransferException(DeviceMessageTransferError.Unauthorized)
        }
        if (!session.messageEndpointActive || session.messageEndpointIdentity == null) {
            val identity = newDeviceMessageEndpointIdentity(session)
            session.messageEndpointIdentity = identity
            session.messageEndpointActive = true
            runCatching { registry.register(buildDeviceMessageEndpoint(session, identity)) }
                .getOrElse { failure ->
                    session.messageEndpointActive = false
                    session.messageEndpointIdentity = null
                    throw failure
                }
        }
        val identity = session.messageEndpointIdentity
            ?: throw DeviceMessageTransferException(DeviceMessageTransferError.Unauthorized)
        if (!registry.isLiveAndAuthorized(identity)) {
            registry.register(buildDeviceMessageEndpoint(session, identity))
        }
        return identity to coordinator
    }

    private fun newDeviceMessageEndpointIdentity(session: PeerSession) = DeviceMessageEndpointIdentity(
        peerDeviceId = session.remoteId,
        transport = DeviceMessageTransport.WebRtc,
        connectionId = "webrtc:${session.generation}:${newDeviceMessageId()}",
    )

    private fun buildDeviceMessageEndpoint(
        session: PeerSession,
        identity: DeviceMessageEndpointIdentity,
    ): DeviceMessageLiveEndpoint = DeviceMessageLiveEndpoint(
        identity = identity,
        client = createWebRtcDeviceMessageClient(session, identity),
        isAuthorized = { isDeviceMessageEndpointAuthorized(session, identity) },
    )

    private fun isDeviceMessageSessionEligible(session: PeerSession): Boolean =
        peerSessions[session.remoteId] === session &&
            session.remoteId in approvedPeerIds &&
            session.isConnected()

    private fun isDeviceMessageEndpointAuthorized(
        session: PeerSession,
        identity: DeviceMessageEndpointIdentity,
    ): Boolean = session.messageEndpointActive &&
        session.messageEndpointIdentity == identity &&
        isDeviceMessageSessionEligible(session)

    protected val _connectionStatus = MutableStateFlow(WebRtcConnectionStatus.Idle)
    val connectionStatus: StateFlow<WebRtcConnectionStatus> = _connectionStatus.asStateFlow()

    protected val _activeRoomConfig = MutableStateFlow<WebRtcConfig?>(null)
    val activeRoomConfig: StateFlow<WebRtcConfig?> = _activeRoomConfig.asStateFlow()

    protected val _transfers = MutableStateFlow<Map<String, TransferProgress>>(emptyMap())
    val transfers: StateFlow<Map<String, TransferProgress>> = _transfers.asStateFlow()

    protected val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    protected val _availablePeers = MutableStateFlow<List<SignalingDevice>>(emptyList())

    protected val _suggestedRemoteId = MutableStateFlow<String?>(null)
    val suggestedRemoteId: StateFlow<String?> = _suggestedRemoteId.asStateFlow()

    protected val _selectedTransferPeerId = MutableStateFlow<String?>(null)
    val selectedTransferPeerId: StateFlow<String?> = _selectedTransferPeerId.asStateFlow()

    private val _peerSessionStates = MutableStateFlow<List<WebRtcPeerSessionSummary>>(emptyList())
    val peerSessionStates: StateFlow<List<WebRtcPeerSessionSummary>> = _peerSessionStates.asStateFlow()
    private val _connectRequests = MutableSharedFlow<WebRtcConnectRequestEvent>(extraBufferCapacity = 16)
    val connectRequests = _connectRequests

    protected fun isPeerAvailable(remoteId: String): Boolean {
        return _availablePeers.value.any { it.id == remoteId }
    }

    protected fun connectPeerInternal(remoteId: String) {
        currentConfig ?: run {
            _lastError.value = AppStrings.webrtc_join_room_required
            return
        }
        if (remoteId.isBlank()) {
            _lastError.value = AppStrings.ui_remote_device_id_cannot_be_empty
            return
        }
        val session = ensureSession(remoteId)
        session.manualDisconnect = false
        session.connectRequested = true
        session.isOfferer = currentLocalDeviceId < remoteId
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

    protected fun disconnectInternal(clearConfig: Boolean, clearTransfers: Boolean) {
        sendJob?.cancel()
        sendJob = null
        sendScope = null
        closeCurrentSignalingConnection()

        val sessions = peerSessions.values.toList()
        sessions.forEach(::deactivateDeviceMessageEndpoint)
        peerSessions.clear()
        pendingOutboundApprovalIds.clear()
        pendingInboundApprovalIds.clear()
        approvedPeerIds.clear()
        peerDeviceAuthTokens.clear()
        failPendingDeviceRpcRequests(AppStrings.ui_room_connection_is_closed)
        scope.launch {
            failPendingPeerAccessTokenRequests(reason = AppStrings.ui_room_connection_is_closed)
        }
        scope.launch {
            failPendingFileStreamWaiters(AppStrings.ui_room_connection_is_closed)
        }
        scope.launch {
            failAllFileStreamTransferControls(AppStrings.ui_room_connection_is_closed)
        }
        sessions.forEach { session ->
            session.manualDisconnect = true
            session.connectRequested = false
            closeSessionResources(session, reason = AppStrings.ui_room_connection_is_closed)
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
            currentLocalDeviceId = ""
            _activeRoomConfig.value = null
        }
    }

    protected fun resetSendScope() {
        sendJob?.cancel()
        sendJob = SupervisorJob()
        sendScope = CoroutineScope(scope.coroutineContext + sendJob!!)
    }

    protected fun connectSignaling(config: WebRtcConfig) {
        closeCurrentSignalingConnection()
        val signaling = WebRtcSignalingClient(config.wssUrl, config.headers)
        signalingClient = signaling
        signaling.connect(scope)
        signalingJob = signaling.messages.onEach { message ->
            handleSignal(message)
        }.launchIn(scope)
        signalingFailureJob = signaling.failureEvents.onEach { error ->
            if (signalingClient !== signaling) return@onEach
            _lastError.value = error.message ?: AppStrings.ui_http_webrtc_signaling_connection_failed
            _connectionStatus.value = WebRtcConnectionStatus.Error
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

    fun connectBrowserHttpSignalingHost(baseUrl: String) {
        connectBrowserHttpSignaling(
            baseUrl = baseUrl,
            role = HttpWebRtcSignalingRole.Host,
            incompleteMessage = AppStrings.ui_webrtc_connection_parameters_are_incomplete
        )
    }

    fun connectBrowserHttpSignalingClient(baseUrl: String) {
        connectBrowserHttpSignaling(
            baseUrl = baseUrl,
            role = HttpWebRtcSignalingRole.Browser,
            incompleteMessage = AppStrings.ui_webrtc_server_address_cannot_be_empty
        )
    }

    fun setConnectionError(message: String) {
        _lastError.value = message
        _connectionStatus.value = WebRtcConnectionStatus.Error
    }

    private fun connectBrowserHttpSignaling(
        baseUrl: String,
        role: HttpWebRtcSignalingRole,
        incompleteMessage: String
    ) {
        val normalizedBaseUrl = baseUrl.trim()
        val localDeviceId = resolveLocalDeviceId()
        disconnectInternal(clearConfig = true, clearTransfers = true)
        resetSendScope()
        if (normalizedBaseUrl.isBlank() || localDeviceId.isBlank()) {
            _lastError.value = incompleteMessage
            _connectionStatus.value = WebRtcConnectionStatus.Error
            return
        }

        val config = buildBrowserWebRtcConfig(normalizedBaseUrl)
        currentConfig = config
        currentLocalDeviceId = localDeviceId
        _activeRoomConfig.value = null
        _connectionStatus.value = WebRtcConnectionStatus.Connecting
        connectBrowserHttpSignaling(config, role)
    }

    private fun connectBrowserHttpSignaling(
        config: WebRtcConfig,
        role: HttpWebRtcSignalingRole
    ) {
        closeCurrentSignalingConnection()
        val signaling = HttpWebRtcSignalingClient(
            baseUrl = config.wssUrl,
            role = role
        )
        signalingClient = signaling
        signalingJob = signaling.messages.onEach { message ->
            handleSignal(message)
        }.launchIn(scope)
        signalingOpenedJob = signaling.openedEvents.onEach {
            if (signalingClient !== signaling) return@onEach
            val state = resolveHttpSignalingOpenedRoomState(
                currentConfig = currentConfig,
                openedConfig = config,
            ) ?: return@onEach
            _activeRoomConfig.value = state.activeRoomConfig
            _connectionStatus.value = state.connectionStatus
        }.launchIn(scope)
        signalingFailureJob = signaling.failureEvents.onEach { error ->
            if (signalingClient !== signaling) return@onEach
            _lastError.value = error.message ?: AppStrings.ui_http_webrtc_signaling_connection_failed
            _connectionStatus.value = WebRtcConnectionStatus.Error
        }.launchIn(scope)
        signalingClosedJob = signaling.closedEvents.onEach {
            if (signalingClient !== signaling) return@onEach
            signalingClient = null
            signalingJob?.cancel()
            signalingJob = null
            signalingOpenedJob?.cancel()
            signalingOpenedJob = null
            signalingFailureJob?.cancel()
            signalingFailureJob = null
            if (currentConfig == null) return@onEach
            handleUnexpectedRoomDisconnect("HTTP WebRTC signaling disconnected")
        }.launchIn(scope)
        signaling.connect(scope)
    }

    private fun closeCurrentSignalingConnection() {
        signalingClosedJob?.cancel()
        signalingClosedJob = null
        signalingOpenedJob?.cancel()
        signalingOpenedJob = null
        signalingFailureJob?.cancel()
        signalingFailureJob = null
        signalingJob?.cancel()
        signalingJob = null
        val client = signalingClient
        signalingClient = null
        scope.launch {
            client?.close()
        }
    }

    protected fun handleUnexpectedRoomDisconnect(reason: String) {
        if (currentConfig == null) return
        LogKit.w("WebRTC room disconnected: $reason")
        disconnectInternal(clearConfig = false, clearTransfers = true)
        _connectionStatus.value = WebRtcConnectionStatus.Disconnected
        _lastError.value = AppStrings.ui_webrtc_room_connection_is_closed_please_manually_reconnect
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
        _lastError.value =
            AppStrings.ui_the_connection_to_the_device_arg0_has_been_disconnected_please_manually.format(arg0 = (session.peer.name?.takeIf { it.isNotBlank() } ?: session.remoteId))
        publishPeerSessionStates()
    }

    private fun handleSignal(message: SignalingMessage) {
        val config = currentConfig ?: return
        LogKit.d(
            "Signal recv: type=${message.type} from=${message.from?.id} to=${message.to?.id} room=${message.roomId}"
        )
        message.from?.let { updatePeers(currentLocalDeviceId, listOf(it), appendOnly = true) }
        when (message.type) {
            "joined" -> {
                val peers = message.peers.orEmpty()
                _connectionStatus.value = WebRtcConnectionStatus.Connected
                updatePeers(currentLocalDeviceId, peers)
            }

            "peer-joined" -> {
                message.from?.let { peer ->
                    updatePeers(currentLocalDeviceId, listOf(peer), appendOnly = true)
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
                        roomId = message.roomId ?: config.roomId,
                        shareNonce = message.shareNonce.orEmpty(),
                        tlsFingerprintSha256 = message.tlsFingerprintSha256.orEmpty(),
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
                if (isConnected) {
                    activateDeviceMessageEndpoint(session)
                }
                scope.launch {
                    val pendingAccessTokenRequest = completePendingPeerAccessTokenRequest(
                        remoteId = remote.id,
                        result = authToken
                            ?.let { Result.success(it) }
                            ?: Result.failure(IllegalStateException(AppStrings.ui_remote_access_token_not_issued))
                    )
                    publishPeerSessionStates()
                    if (shouldReconnectAfterConnectApproved(isConnected, pendingAccessTokenRequest)) {
                        connectPeerInternal(remote.id)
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
                        result = Result.failure(IllegalStateException(message.errorMessage ?: AppStrings.ui_remote_reject_issuing_access_token))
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
                    _lastError.value = message.errorMessage ?: AppStrings.ui_remote_rejected_connection_request
                }
            }

            "offer" -> {
                val sdp = message.sdp ?: return
                val remote = message.from ?: return
                if (remote.id !in approvedPeerIds) {
                    _lastError.value = AppStrings.ui_unauthorised_webrtc_connection_request
                    LogKit.w(AppStrings.ui_ignore_unauthorized_offer_remote_arg0.format(arg0 = (remote.id)))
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
                        _lastError.value = error.message ?: AppStrings.ui_process_offer_failure
                        LogKit.w(AppStrings.ui_handling_webrtc_offer_failure_remote_arg0_arg1.format(arg0 = (session.remoteId), arg1 = (error.message).toString()))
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
                        _lastError.value = error.message ?: AppStrings.ui_processing_answer_failed
                        LogKit.w(AppStrings.ui_processing_webrtc_answer_failure_remote_arg0_arg1.format(arg0 = (session.remoteId), arg1 = (error.message).toString()))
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
                        LogKit.w(AppStrings.ui_add_ice_failure_remote_arg0_arg1.format(arg0 = (session.remoteId), arg1 = (error.message).toString()))
                    }
                }
            }

            "peer-left" -> {
                val remoteId = message.from?.id ?: return
                updatePeers(currentLocalDeviceId, listOf(SignalingDevice(id = remoteId)), removeOnly = true)
                pendingOutboundApprovalIds.remove(remoteId)
                pendingInboundApprovalIds.remove(remoteId)
                approvedPeerIds.remove(remoteId)
                peerDeviceAuthTokens.remove(remoteId)
                scope.launch {
                    failPendingPeerAccessTokenRequests(remoteId = remoteId, reason = AppStrings.ui_remote_is_offline)
                }
                peerSessions.remove(remoteId)?.let { session ->
                    session.manualDisconnect = true
                    session.connectRequested = false
                    failActiveTransfersForPeer(remoteId, AppStrings.ui_remote_is_offline)
                    closeSessionResources(session, reason = AppStrings.ui_remote_is_offline)
                }
                publishPeerSessionStates()
            }

            "error" -> {
                _lastError.value = message.errorMessage ?: message.code ?: AppStrings.webrtc_signaling_error
                _connectionStatus.value = WebRtcConnectionStatus.Error
            }
        }
    }

    internal fun ensureSession(remoteId: String, incomingPeer: SignalingDevice? = null): PeerSession {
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
        session.isOfferer = currentLocalDeviceId < remoteId
        peerSessions[remoteId] = session
        publishPeerSessionStates()
        return session
    }

    internal fun setupPeerConnection(session: PeerSession) {
        closeSessionPeerConnection(session)
        val config = currentConfig ?: return
        val pc = createPeerConnection(config.iceServers, session.remoteId).getOrElse { error ->
            session.peerConnection = null
            session.status = WebRtcConnectionStatus.Error
            publishPeerSessionStates()
            _lastError.value = AppStrings.ui_peerconnection_failed_arg0.format(arg0 = (error.message ?: "unknown"))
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

    internal fun startOfferIfNeeded(session: PeerSession) {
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
                _lastError.value = error.message ?: AppStrings.ui_create_offer_failure
                LogKit.w(AppStrings.ui_creating_webrtc_offer_failed_remote_arg0_arg1.format(arg0 = (session.remoteId), arg1 = (error.message).toString()))
            }
        }
    }

    internal fun attachDataChannel(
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

        fun handleOpenEvent() {
            if (generation != session.generation) return
            if (role == ChannelRole.Control || (role == ChannelRole.Legacy && session.controlChannel == null)) {
                session.status = WebRtcConnectionStatus.Connected
                publishPeerSessionStates()
                activateDeviceMessageEndpoint(session)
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
                deactivateDeviceMessageEndpoint(session)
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

    internal suspend fun ensurePersistentPayloadChannel(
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
            delay(20.milliseconds)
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
            if (!shouldRecreateWebRtcPersistentPayloadChannel(
                    session.payloadChannel?.label,
                    session.payloadChannel?.state
                )
            ) {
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

    internal abstract suspend fun handleIncomingData(
        session: PeerSession,
        payload: ByteArray,
        role: ChannelRole,
        label: String,
        streamInfo: StreamLabelInfo?
    )

    internal abstract fun createWebRtcDeviceMessageClient(
        session: PeerSession,
        identity: DeviceMessageEndpointIdentity,
    ): DeviceMessageClient

    internal abstract fun startKeepAlive(session: PeerSession, channel: WebRtcDataChannel, generation: Int)

    internal abstract fun stopKeepAlive(session: PeerSession)

    internal abstract suspend fun handleStreamClosed(
        session: PeerSession,
        label: String,
        isPersistentPayloadChannel: Boolean,
    )

    internal abstract fun closeSessionResources(session: PeerSession, reason: String)

    internal abstract fun closeSessionPeerConnection(session: PeerSession)

    internal abstract suspend fun sendFileStreamControlEnvelope(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ): Boolean

    internal abstract fun prepareIncomingFileTarget(
        finalPath: String,
        totalBytes: Long,
        transferId: String,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        localResult: CompletableDeferred<Result<Boolean>>? = null,
        writer: IncomingFileChunkWriter = FileSystemIncomingFileChunkWriter,
    ): IncomingFileTarget

    internal abstract fun cleanupIncomingFileTarget(target: IncomingFileTarget)

    protected abstract fun failActiveTransfersForPeer(peerId: String, reason: String)

    internal data class ChannelOptions(
        val ordered: Boolean,
        val maxRetransmits: Int?
    )

    internal abstract fun resolveControlChannelOptions(config: WebRtcConfig): ChannelOptions

    internal abstract fun resolveStreamDeliveryMode(config: WebRtcConfig? = currentConfig): WebRtcStreamDeliveryMode

    internal abstract suspend fun awaitChannelOpen(
        channel: WebRtcDataChannel,
        timeoutMs: Long = streamOpenTimeoutMs
    ): Boolean

    internal abstract fun sendLocalTransportCapabilities(
        session: PeerSession,
        channel: WebRtcDataChannel,
        generation: Int,
    )

    protected abstract suspend fun sendSignaling(message: SignalingMessage)

    protected abstract suspend fun completePendingPeerAccessTokenRequest(
        remoteId: String,
        result: Result<String>
    ): Boolean

    protected abstract suspend fun failPendingPeerAccessTokenRequests(reason: String, remoteId: String? = null)

    protected abstract fun failPendingDeviceRpcRequests(reason: String)

    protected abstract suspend fun failPendingFileStreamWaiters(reason: String)

    internal suspend fun registerFileStreamTransferControl(
        transferId: String,
        remoteId: String,
        direction: TransferDirection,
        localSendsPayload: Boolean,
    ): FileStreamTransferControlState {
        return fileStreamTransferControlMutex.withLock {
            fileStreamTransferControls[transferId]?.also { control ->
                control.remoteId = remoteId
                control.direction = direction
                control.localSendsPayload = localSendsPayload
            } ?: FileStreamTransferControlState(
                transferId = transferId,
                remoteId = remoteId,
                direction = direction,
                localSendsPayload = localSendsPayload,
            ).also { control ->
                fileStreamTransferControls[transferId] = control
            }
        }
    }

    internal suspend fun getFileStreamTransferControl(
        transferId: String,
    ): FileStreamTransferControlState? {
        return fileStreamTransferControlMutex.withLock { fileStreamTransferControls[transferId] }
    }

    internal suspend fun unregisterFileStreamTransferControl(
        transferId: String,
    ): FileStreamTransferControlState? {
        return fileStreamTransferControlMutex.withLock { fileStreamTransferControls.remove(transferId) }
    }

    internal suspend fun setFileStreamTransferPaused(
        transferId: String,
        paused: Boolean,
    ): Boolean {
        val control = getFileStreamTransferControl(transferId) ?: return false
        control.mutex.withLock {
            if (!control.cancelled) {
                control.paused = paused
            }
        }
        return true
    }

    internal suspend fun cancelFileStreamTransferControl(
        transferId: String,
        reason: String,
    ): Boolean {
        val control = getFileStreamTransferControl(transferId) ?: return false
        control.mutex.withLock {
            control.cancelled = true
            control.paused = false
            if (reason.isNotBlank()) {
                control.cancelReason = reason
            }
        }
        return true
    }

    internal suspend fun isFileStreamTransferCancelled(
        transferId: String,
    ): Boolean {
        val control = getFileStreamTransferControl(transferId) ?: return false
        return control.mutex.withLock { control.cancelled }
    }

    internal suspend fun isFileStreamTransferPaused(
        control: FileStreamTransferControlState?,
    ): Boolean {
        return control != null && control.mutex.withLock { control.paused && !control.cancelled }
    }

    internal suspend fun throwIfFileStreamTransferCancelled(
        control: FileStreamTransferControlState?,
    ) {
        if (control == null) return
        val reason = control.mutex.withLock {
            if (control.cancelled) control.cancelReason else null
        } ?: return
        throw CancellationException(reason.ifBlank { AppStrings.message_task_cancelled })
    }

    internal suspend fun awaitFileStreamTransferRunning(
        control: FileStreamTransferControlState?,
    ) {
        while (true) {
            throwIfFileStreamTransferCancelled(control)
            if (!isFileStreamTransferPaused(control)) {
                return
            }
            delay(50.milliseconds)
        }
    }

    internal suspend fun failFileStreamTransferControlsForPeer(
        remoteId: String,
        reason: String,
    ) {
        val controls = fileStreamTransferControlMutex.withLock {
            fileStreamTransferControls.values.filter { it.remoteId == remoteId }
        }
        controls.forEach { control ->
            control.mutex.withLock {
                control.cancelled = true
                control.paused = false
                control.cancelReason = reason
            }
        }
    }

    internal suspend fun failAllFileStreamTransferControls(
        reason: String,
    ) {
        val controls = fileStreamTransferControlMutex.withLock { fileStreamTransferControls.values.toList() }
        controls.forEach { control ->
            control.mutex.withLock {
                control.cancelled = true
                control.paused = false
                control.cancelReason = reason
            }
        }
    }

    protected fun publishPeerSessionStates() {
        val peersById = linkedMapOf<String, SignalingDevice>()
        _availablePeers.value.forEach { peer ->
            peersById[peer.id] = peer
        }
        peerSessions.values.forEach { session ->
            peersById[session.remoteId] = mergeSignalingDevice(peersById[session.remoteId], session.peer)
        }

        val preferred = _suggestedRemoteId.value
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
                    isOfferer = session?.isOfferer ?: (currentLocalDeviceId < peer.id),
                    isSelectedTarget = normalizedTarget == peer.id,
                    isPreferredPeer = preferred == peer.id,
                    isAwaitingApproval = isAwaitingApproval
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

    protected fun updateTransfer(progress: TransferProgress, force: Boolean = false) {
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

    protected fun markTransferCompleted(id: String, bytes: Long) {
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

    protected fun markTransferFailed(id: String, reason: String) {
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

    internal fun logTransferMeta(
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

    protected fun shouldRefreshTransferProgress(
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

    protected fun wrapFrame(type: Byte, payload: ByteArray): ByteArray {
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

    internal fun parseStreamLabel(label: String): StreamLabelInfo? {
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

    protected fun resolveLocalDeviceId(): String {
        return runCatching { createSettings().getString(KEY_DEVICE_ID, "") }.getOrDefault("")
    }

    protected fun resolveLocalDevice(config: WebRtcConfig): SignalingDevice {
        val localDeviceId = resolveLocalDeviceId()
        val device = runCatching { getSocketDevice() }.getOrNull()
        return device?.toSignalingDevice(overriddenId = localDeviceId)
            ?: run {
                SignalingDevice(
                    id = localDeviceId,
                    name = runCatching { currentDeviceName() }.getOrNull()
                        ?.ifBlank { null }
                        ?: PlatformType.name,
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

    protected fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
}
