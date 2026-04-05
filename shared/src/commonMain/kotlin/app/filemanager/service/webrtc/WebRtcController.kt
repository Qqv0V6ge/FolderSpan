package app.filemanager.service.webrtc

import app.filemanager.PlatformType
import app.filemanager.createSettings
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.randomString
import app.filemanager.extensions.formatFileSize
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.getSocketDevice
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class WebRtcConfig(
    val wssUrl: String,
    val roomId: String,
    val localDeviceId: String,
    val remoteDeviceId: String,
    val iceServers: List<WebRtcIceServerConfig>,
    val unreliableMode: Boolean
)

enum class WebRtcConnectionStatus {
    Idle,
    Connecting,
    Connected,
    Disconnected,
    Error
}

enum class TransferDirection {
    Send,
    Receive
}

enum class TransferStatus {
    Pending,
    InProgress,
    Completed,
    Failed
}

data class TransferProgress(
    val id: String,
    val name: String,
    val totalBytes: Long,
    val transferredBytes: Long,
    val speedBytesPerSec: Long,
    val direction: TransferDirection,
    val status: TransferStatus,
    val errorMessage: String? = null,
    val averageSpeedBytesPerSec: Long = 0L,
    val elapsedMs: Long = 0L,
    val peerId: String? = null,
    val peerName: String? = null
)

@Serializable
private data class FileMeta(
    val id: String,
    val name: String,
    val size: Long,
    val mime: String? = null,
    val streams: Int? = null,
    val chunkSize: Int? = null
)

@Serializable
private data class TransportCapabilities(
    val version: Int = 1,
    val platformType: String,
    val profileLabel: String,
    val maxStreams: Int,
    val maxChunkPayloadBytes: Int,
    val maxStreamQueueCapacity: Int,
    val maxBufferedAmountLimit: Long,
    val maxTotalBufferedAmountLimit: Long,
    val bufferedAmountDelayMs: Long,
    val maxFrameBytes: Int
)

internal class ReceivedByteRangeTracker {
    private data class ByteRange(
        var start: Long,
        var endExclusive: Long
    )

    private val ranges = mutableListOf<ByteRange>()
    private var limitBytes: Long? = null

    var totalBytes: Long = 0L
        private set

    fun add(offset: Long, size: Int): Long = add(offset, size.toLong())

    fun add(offset: Long, size: Long): Long {
        if (size <= 0L) return 0L
        var start = offset.coerceAtLeast(0L)
        var end = safeAdd(start, size)
        val limit = limitBytes
        if (limit != null) {
            if (start >= limit) return 0L
            end = minOf(end, limit)
        }
        if (end <= start) return 0L

        val previousTotal = totalBytes
        var insertIndex = 0
        while (insertIndex < ranges.size && ranges[insertIndex].endExclusive < start) {
            insertIndex += 1
        }
        var removeIndex = insertIndex
        while (removeIndex < ranges.size && ranges[removeIndex].start <= end) {
            val range = ranges[removeIndex]
            start = minOf(start, range.start)
            end = maxOf(end, range.endExclusive)
            totalBytes -= range.endExclusive - range.start
            removeIndex += 1
        }
        if (removeIndex > insertIndex) {
            ranges.subList(insertIndex, removeIndex).clear()
        }
        ranges.add(insertIndex, ByteRange(start = start, endExclusive = end))
        totalBytes += end - start
        return (totalBytes - previousTotal).coerceAtLeast(0L)
    }

    fun clampTo(totalBytes: Long) {
        val safeLimit = totalBytes.coerceAtLeast(0L)
        limitBytes = safeLimit
        if (ranges.isEmpty()) {
            this.totalBytes = 0L
            return
        }

        var mergedTotal = 0L
        val iterator = ranges.listIterator()
        while (iterator.hasNext()) {
            val range = iterator.next()
            when {
                range.start >= safeLimit -> iterator.remove()
                range.endExclusive > safeLimit -> {
                    range.endExclusive = safeLimit
                    mergedTotal += range.endExclusive - range.start
                }
                else -> mergedTotal += range.endExclusive - range.start
            }
        }
        this.totalBytes = mergedTotal.coerceAtLeast(0L)
    }

    fun missingRanges(totalBytes: Long): List<Pair<Long, Long>> {
        val safeTotal = totalBytes.coerceAtLeast(0L)
        if (safeTotal == 0L) return emptyList()
        if (ranges.isEmpty()) return listOf(0L to safeTotal)

        val missing = mutableListOf<Pair<Long, Long>>()
        var cursor = 0L
        ranges.forEach { range ->
            val start = range.start.coerceAtLeast(0L)
            val end = range.endExclusive.coerceAtMost(safeTotal)
            if (cursor < start) {
                missing += cursor to start
            }
            cursor = maxOf(cursor, end)
        }
        if (cursor < safeTotal) {
            missing += cursor to safeTotal
        }
        return missing
    }

    private fun safeAdd(start: Long, size: Long): Long {
        val end = start + size
        return if (end < start) Long.MAX_VALUE else end
    }
}

class WebRtcController(private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private val receiveOrder = ArrayDeque<String>()
    private val receiveTransfers = mutableMapOf<String, ReceiveTransferState>()
    private val pendingReceiveBytes = mutableMapOf<String, Long>()
    private val pendingStripedRanges = mutableMapOf<String, ReceivedByteRangeTracker>()
    private val inboundStreamChannels = mutableMapOf<String, MutableList<WebRtcDataChannel>>()
    private val latestTransfers = mutableMapOf<String, TransferProgress>()
    private val loggedTransferProgress = mutableMapOf<String, Int>()
    private val loggedTransferTimeMs = mutableMapOf<String, Long>()
    private val publishedTransferBytes = mutableMapOf<String, Long>()
    private val publishedTransferTimeMs = mutableMapOf<String, Long>()
    private val receiveMutex = Mutex()
    private val activeChannels = mutableSetOf<WebRtcDataChannel>()
    private val maxConcurrentFiles = 1
    private val minParallelStreams = 1
    private val maxParallelStreams = 12
    private val streamOpenTimeoutMs = 8000L
    private val transferLogIntervalMs = 1000L
    private val transferPublishIntervalMs = 100L
    private val transferPublishStepBytes = 512 * 1024L
    private val transferProgressBatchIntervalMs = 50L
    private val transferProgressWorkerFlushBytes = transferPublishStepBytes
    private val controlLabel = "control"
    private val legacyLabel = "file"
    private val payloadLabel = WEB_RTC_PERSISTENT_PAYLOAD_CHANNEL_LABEL
    private val streamLabelPrefix = "file:"
    private val sendSemaphore = Semaphore(maxConcurrentFiles)
    private val frameKeepAlive: Byte = 0
    private val frameMeta: Byte = 1
    private val frameChunk: Byte = 2
    private val frameTransport: Byte = 3
    private val transportCapabilityWaitTimeoutMs = 1500L
    private val minDataChannelChunkBytes = 16 * 1024
    private val maxDataChannelQueueCapacity = 32
    private val maxTransportBufferedAmountBytes = 256L * 1024L * 1024L
    private val minTransportFrameBytes = 32 * 1024
    private val webTuning = ChannelTuning(
        chunkSize = 96 * 1024L,
        bufferedAmountLimit = 2 * 1024 * 1024L,
        totalBufferedAmountLimit = 8 * 1024 * 1024L,
        bufferedAmountDelayMs = 3L
    )
    private val nativeTuning = ChannelTuning(
        chunkSize = 160 * 1024L,
        bufferedAmountLimit = 4 * 1024 * 1024L,
        totalBufferedAmountLimit = 24 * 1024 * 1024L,
        bufferedAmountDelayMs = 2L
    )
    private val desktopTurboTuning = ChannelTuning(
        chunkSize = 248 * 1024L,
        bufferedAmountLimit = 8 * 1024 * 1024L,
        totalBufferedAmountLimit = 64 * 1024 * 1024L,
        bufferedAmountDelayMs = 1L
    )
    private val webDataChannelProfile = DataChannelProfile(
        label = "web",
        streamCount = 4,
        streamQueueCapacity = 4,
        tuning = webTuning
    )
    private val nativeDataChannelProfile = DataChannelProfile(
        label = "native",
        streamCount = 6,
        streamQueueCapacity = 6,
        tuning = nativeTuning
    )
    private val desktopTurboDataChannelProfile = DataChannelProfile(
        label = "desktop-turbo",
        streamCount = maxParallelStreams,
        streamQueueCapacity = 12,
        tuning = desktopTurboTuning
    )
    private val relayTuning = ChannelTuning(
        chunkSize = 64 * 1024L,
        bufferedAmountLimit = 1 * 1024 * 1024L,
        totalBufferedAmountLimit = 4 * 1024 * 1024L,
        bufferedAmountDelayMs = 5L
    )
    private val relayDataChannelProfile = DataChannelProfile(
        label = "relay",
        streamCount = 3,
        streamQueueCapacity = 3,
        tuning = relayTuning
    )
    private val maxDataChannelFrameBytes = 256 * 1024
    private val stripedWindowRefreshIntervalMs = 4L
    private val stripedWindowRefreshReservationThreshold = 8
    private val stripedWindowLeaseFrames = 4

    private var peerConnection: WebRtcPeerConnection? = null
    private var controlChannel: WebRtcDataChannel? = null
    private var legacyChannel: WebRtcDataChannel? = null
    private var payloadChannel: WebRtcDataChannel? = null
    private var signalingClient: WebRtcSignalingClient? = null
    private var signalingJob: Job? = null
    private var sendJob: Job? = null
    private var sendScope: CoroutineScope? = null
    private var currentConfig: WebRtcConfig? = null
    private var isOfferer = false
    private var started = false
    private var activeRemoteId: String? = null
    private var connectionGeneration: Int = 0
    private var reconnectAttempts: Int = 0
    private var reconnectJob: Job? = null
    private var keepAliveJob: Job? = null
    private var manualDisconnect: Boolean = false
    private val remoteIceCandidates = mutableListOf<WebRtcIceCandidate>()
    private var isRelayConnection: Boolean = false

    private data class ChannelTuning(
        val chunkSize: Long,
        val bufferedAmountLimit: Long,
        val totalBufferedAmountLimit: Long,
        val bufferedAmountDelayMs: Long
    )

    private data class DataChannelProfile(
        val label: String,
        val streamCount: Int,
        val streamQueueCapacity: Int,
        val tuning: ChannelTuning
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

    private data class StreamDeliveryMode(
        val ordered: Boolean,
        val maxRetransmits: Int?,
        val label: String
    )

    private data class NegotiatedTransferPlan(
        val profileLabel: String,
        val streamCount: Int,
        val streamQueueCapacity: Int,
        val tuning: ChannelTuning,
        val frameLimitBytes: Int,
        val deliveryMode: StreamDeliveryMode,
        val localCapabilities: TransportCapabilities,
        val remoteCapabilities: TransportCapabilities?,
        val source: String
    )

    private data class StreamWindowState(
        var estimatedBufferedBytes: Long = 0L
    )

    private enum class FrameSendResult {
        Sent,
        Closed,
        Failed
    }

    private enum class SendWindowAcquireResult {
        Acquired,
        Closed,
        Wait
    }

    private inner class StripedSendWindow(
        private val channels: List<WebRtcDataChannel>,
        private val tuning: ChannelTuning
    ) {
        private val states = MutableList(channels.size) { StreamWindowState() }
        private val mutex = Mutex()
        private var totalEstimatedBufferedBytes = 0L
        private var lastRefreshAtMs = 0L
        private var reservationsSinceRefresh = 0

        suspend fun tryAcquire(streamIndex: Int, frameBytes: Long): SendWindowAcquireResult {
            if (frameBytes <= 0L) return SendWindowAcquireResult.Acquired
            if (streamIndex !in channels.indices) return SendWindowAcquireResult.Closed
            return mutex.withLock {
                if (channels[streamIndex].state != WebRtcDataChannelState.Open) {
                    return@withLock SendWindowAcquireResult.Closed
                }
                refreshLocked(force = shouldRefreshLocked(streamIndex, frameBytes))
                val state = states[streamIndex]
                if (channels[streamIndex].state != WebRtcDataChannelState.Open) {
                    return@withLock SendWindowAcquireResult.Closed
                }
                if (safeAdd(state.estimatedBufferedBytes, frameBytes) >= tuning.bufferedAmountLimit ||
                    safeAdd(totalEstimatedBufferedBytes, frameBytes) >= tuning.totalBufferedAmountLimit
                ) {
                    return@withLock SendWindowAcquireResult.Wait
                }
                state.estimatedBufferedBytes = safeAdd(state.estimatedBufferedBytes, frameBytes)
                totalEstimatedBufferedBytes = safeAdd(totalEstimatedBufferedBytes, frameBytes)
                reservationsSinceRefresh += 1
                SendWindowAcquireResult.Acquired
            }
        }

        suspend fun release(streamIndex: Int, frameBytes: Long) {
            if (frameBytes <= 0L || streamIndex !in states.indices) return
            mutex.withLock {
                val state = states[streamIndex]
                state.estimatedBufferedBytes =
                    (state.estimatedBufferedBytes - frameBytes).coerceAtLeast(0L)
                totalEstimatedBufferedBytes =
                    (totalEstimatedBufferedBytes - frameBytes).coerceAtLeast(0L)
            }
        }

        suspend fun snapshotTotalBuffered(forceRefresh: Boolean = false): Long {
            return mutex.withLock {
                refreshLocked(force = forceRefresh)
                totalEstimatedBufferedBytes
            }
        }

        private fun shouldRefreshLocked(streamIndex: Int, frameBytes: Long): Boolean {
            if (lastRefreshAtMs <= 0L) return true
            if (
                reservationsSinceRefresh >= maxOf(
                    channels.size * 4,
                    stripedWindowRefreshReservationThreshold
                )
            ) {
                return true
            }
            if (nowMs() - lastRefreshAtMs >= stripedWindowRefreshIntervalMs) return true
            val state = states[streamIndex]
            return safeAdd(state.estimatedBufferedBytes, frameBytes) >= tuning.bufferedAmountLimit ||
                safeAdd(totalEstimatedBufferedBytes, frameBytes) >= tuning.totalBufferedAmountLimit
        }

        private fun refreshLocked(force: Boolean) {
            if (!force && reservationsSinceRefresh <= 0) return
            var total = 0L
            states.forEachIndexed { index, state ->
                val estimated = when (channels[index].state) {
                    WebRtcDataChannelState.Closed -> 0L
                    else -> channels[index].bufferedAmount.coerceAtLeast(0L)
                }
                state.estimatedBufferedBytes = estimated
                total = safeAdd(total, estimated)
            }
            totalEstimatedBufferedBytes = total
            lastRefreshAtMs = nowMs()
            reservationsSinceRefresh = 0
        }

        private fun safeAdd(left: Long, right: Long): Long {
            val sum = left + right
            return if (sum < left) Long.MAX_VALUE else sum
        }
    }

    private data class ReceiveTransferState(
        val id: String,
        val name: String,
        val totalBytes: Long,
        val tracker: SpeedTracker,
        val striped: Boolean,
        val receivedRangeTracker: ReceivedByteRangeTracker? = null,
        var receivedBytes: Long = 0L,
        var lastProgressBytes: Long = 0L,
        var lastProgressAtMs: Long = 0L,
        val mutex: Mutex = Mutex()
    )

    private data class ReceiveProgressDecision(
        val receivedBytes: Long,
        val snapshot: SpeedSnapshot,
        val addedBytes: Long,
        val shouldPublish: Boolean
    )

    private val _connectionStatus = MutableStateFlow(WebRtcConnectionStatus.Idle)
    val connectionStatus: StateFlow<WebRtcConnectionStatus> = _connectionStatus.asStateFlow()

    private val _transfers = MutableStateFlow<Map<String, TransferProgress>>(emptyMap())
    val transfers: StateFlow<Map<String, TransferProgress>> = _transfers.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _availablePeers = MutableStateFlow<List<SignalingDevice>>(emptyList())
    val availablePeers: StateFlow<List<SignalingDevice>> = _availablePeers.asStateFlow()

    private val _suggestedRemoteId = MutableStateFlow<String?>(null)
    val suggestedRemoteId: StateFlow<String?> = _suggestedRemoteId.asStateFlow()

    private val remoteTransportCapabilities = MutableStateFlow<TransportCapabilities?>(null)

    fun connect(config: WebRtcConfig) {
        connectionGeneration += 1
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempts = 0
        manualDisconnect = false
        disconnectInternal(clearConfig = true)
        resetSendScope()
        currentConfig = config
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
        LogKit.i(
            "WebRTC connect: wss=${config.wssUrl} room=${config.roomId} " +
                "local=${config.localDeviceId} remote=${config.remoteDeviceId} " +
                "ice=${config.iceServers.flatMap { it.urls }} unreliable=${config.unreliableMode}"
        )

        _connectionStatus.value = WebRtcConnectionStatus.Connecting
        isOfferer = config.remoteDeviceId.isNotBlank() && config.localDeviceId < config.remoteDeviceId
        started = false
        activeRemoteId = config.remoteDeviceId.takeIf { it.isNotBlank() }

        setupPeerConnection(config)

        val signaling = WebRtcSignalingClient(config.wssUrl)
        signalingClient = signaling
        signaling.connect(scope)

        signalingJob = signaling.messages.onEach { message ->
            handleSignal(message)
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

    fun disconnect() {
        manualDisconnect = true
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempts = 0
        connectionGeneration += 1
        disconnectInternal(clearConfig = true)
    }

    private fun setupPeerConnection(config: WebRtcConfig) {
        val pc = createPeerConnection(config.iceServers, peerLabel = config.remoteDeviceId).getOrElse { error ->
            _lastError.value = "创建 PeerConnection 失败: ${error.message ?: "unknown"}"
            _connectionStatus.value = WebRtcConnectionStatus.Error
            return
        }
        val generation = connectionGeneration
        peerConnection = pc

        pc.onIceCandidate.onEach { candidate ->
            if (candidate.candidate.isBlank()) {
                return@onEach
            }
            val targetId = activeRemoteId?.takeIf { it.isNotBlank() }
                ?: config.remoteDeviceId.takeIf { it.isNotBlank() }
            if (targetId.isNullOrBlank()) {
                LogKit.w("ICE 发送失败：远端 Device ID 为空")
                return@onEach
            }
            val local = resolveLocalDevice(config)
            sendSignaling(
                SignalingMessage(
                    type = "ice",
                    roomId = config.roomId,
                    from = local,
                    to = SignalingDevice(id = targetId),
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
            if (generation != connectionGeneration) return@onEach
            attachDataChannel(channel, generation, ChannelOrigin.Remote)
        }.launchIn(scope)

        pc.onConnectionStateChange.onEach { state ->
            if (generation != connectionGeneration) return@onEach
            if (state == WebRtcPeerConnectionState.Disconnected ||
                state == WebRtcPeerConnectionState.Failed ||
                state == WebRtcPeerConnectionState.Closed
            ) {
                LogKit.w(
                    "WebRTC PeerConnection state: $state " +
                        "remote=${activeRemoteId ?: config.remoteDeviceId} " +
                        "dc=${controlChannel?.state ?: legacyChannel?.state}"
                )
            } else {
                LogKit.i("WebRTC PeerConnection state: $state")
            }
            _connectionStatus.value = when (state) {
                WebRtcPeerConnectionState.New,
                WebRtcPeerConnectionState.Connecting -> WebRtcConnectionStatus.Connecting
                WebRtcPeerConnectionState.Connected -> WebRtcConnectionStatus.Connected
                WebRtcPeerConnectionState.Disconnected -> WebRtcConnectionStatus.Disconnected
                WebRtcPeerConnectionState.Failed -> WebRtcConnectionStatus.Error
                WebRtcPeerConnectionState.Closed -> WebRtcConnectionStatus.Disconnected
            }
        }.launchIn(scope)
    }

    private fun createPeerConnection(
        iceServers: List<WebRtcIceServerConfig>,
        peerLabel: String
    ): Result<WebRtcPeerConnection> {
        var lastError: Throwable? = null
        buildWebRtcIceServerAttempts(iceServers).forEach { attempt ->
            val result = runCatching { WebRtcPeerConnection(attempt.iceServers) }
            if (result.isSuccess) {
                if (attempt.label != "configured") {
                    LogKit.w(
                        "PeerConnection created with fallback: peer=$peerLabel " +
                            "attempt=${attempt.label} ice=${attempt.iceServers.toDebugSummary()}"
                    )
                }
                return result
            }
            lastError = result.exceptionOrNull()
            LogKit.w(
                "PeerConnection create failed: peer=$peerLabel " +
                    "attempt=${attempt.label} ice=${attempt.iceServers.toDebugSummary()} " +
                    "reason=${lastError?.message}",
                lastError
            )
        }
        return Result.failure(lastError ?: IllegalStateException("Creating PeerConnection failed"))
    }

    private fun disconnectInternal(clearConfig: Boolean) {
        signalingJob?.cancel()
        signalingJob = null
        keepAliveJob?.cancel()
        keepAliveJob = null
        sendJob?.cancel()
        sendJob = null
        sendScope = null
        val client = signalingClient
        val pc = peerConnection
        val channels = activeChannels.toList()
        signalingClient = null
        controlChannel = null
        legacyChannel = null
        payloadChannel = null
        peerConnection = null
        activeChannels.clear()
        inboundStreamChannels.clear()
        scope.launch {
            client?.close()
        }
        channels.forEach { channel -> runCatching { channel.close() } }
        pc?.close()
        receiveOrder.clear()
        receiveTransfers.clear()
        pendingReceiveBytes.clear()
        pendingStripedRanges.clear()
        remoteTransportCapabilities.value = null
        remoteIceCandidates.clear()
        isRelayConnection = false
        latestTransfers.clear()
        loggedTransferProgress.clear()
        loggedTransferTimeMs.clear()
        publishedTransferBytes.clear()
        publishedTransferTimeMs.clear()
        _transfers.value = emptyMap()
        _lastError.value = null
        if (clearConfig) {
            currentConfig = null
        }
        started = false
        activeRemoteId = null
        _availablePeers.value = emptyList()
        _suggestedRemoteId.value = null
        _connectionStatus.value = WebRtcConnectionStatus.Idle
    }

    private fun resetSendScope() {
        sendJob?.cancel()
        sendJob = SupervisorJob()
        sendScope = CoroutineScope(scope.coroutineContext + sendJob!!)
    }

    fun sendFiles(files: List<FileSimpleInfo>) {
        if (files.isEmpty()) return
        val control = controlChannel
        val legacy = legacyChannel
        val generation = connectionGeneration
        val senderScope = sendScope
        if (senderScope == null) {
            _lastError.value = "连接未就绪"
            return
        }
        when {
            control != null && control.state == WebRtcDataChannelState.Open -> {
                files.forEach { file ->
                    if (sendSemaphore.availablePermits == 0) {
                        LogKit.w("Queue transfer: ${file.name} (concurrency limit)")
                    }
                    senderScope.launch(Dispatchers.Default) {
                        sendSemaphore.withPermit {
                            sendFileParallel(file, generation)
                        }
                    }
                }
            }
            legacy != null && legacy.state == WebRtcDataChannelState.Open -> {
                senderScope.launch(Dispatchers.Default) {
                    files.forEach { file ->
                        sendFileLegacy(legacy, file)
                    }
                }
            }
            else -> {
                _lastError.value = "数据通道未打开"
                LogKit.w(
                    "Send files blocked: control=${control?.state} legacy=${legacy?.state} " +
                        "pc=${_connectionStatus.value}"
                )
            }
        }
    }

    fun sendRandomData(sizeBytes: Long) {
        if (sizeBytes <= 0L) return
        val control = controlChannel
        val legacy = legacyChannel
        val generation = connectionGeneration
        val senderScope = sendScope
        if (senderScope == null) {
            _lastError.value = "连接未就绪"
            return
        }
        when {
            control != null && control.state == WebRtcDataChannelState.Open -> {
                if (sendSemaphore.availablePermits == 0) {
                    LogKit.w("Queue transfer: random-$sizeBytes (concurrency limit)")
                }
                senderScope.launch(Dispatchers.Default) {
                    sendSemaphore.withPermit {
                        sendRandomPayloadParallel(sizeBytes, generation)
                    }
                }
            }
            legacy != null && legacy.state == WebRtcDataChannelState.Open -> {
                senderScope.launch(Dispatchers.Default) {
                    sendRandomPayloadLegacy(legacy, sizeBytes)
                }
            }
            else -> {
                _lastError.value = "数据通道未打开"
            }
        }
    }

    private suspend fun sendFileParallel(file: FileSimpleInfo, generation: Int) {
        if (file.isDirectory) {
            updateTransfer(
                TransferProgress(
                    id = "${file.path}-${nowMs()}",
                    name = file.name,
                    totalBytes = 0L,
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    direction = TransferDirection.Send,
                    status = TransferStatus.Failed,
                    errorMessage = "暂不支持目录发送"
                )
            )
            return
        }
        val config = currentConfig ?: return
        peerConnection ?: return
        val control = controlChannel
        if (control == null || control.state != WebRtcDataChannelState.Open || generation != connectionGeneration) {
            _lastError.value = "控制通道未就绪"
            return
        }

        val transferId = 12.randomString(includeSpecial = false)
        val tracker = SpeedTracker(::nowMs)
        val deliveryMode = resolveStreamDeliveryMode(config)
        val plan = resolveNegotiatedTransferPlan(generation, deliveryMode)
        val tuning = plan.tuning
        val chunkSize = resolveChunkPayloadSize(
            tuning = tuning,
            transferId = transferId,
            striped = true,
            frameLimitBytes = plan.frameLimitBytes
        )
        val streamCount = plan.streamCount
        val streamQueueCapacity = plan.streamQueueCapacity

        updateTransfer(
            TransferProgress(
                id = transferId,
                name = file.name,
                totalBytes = file.size,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                direction = TransferDirection.Send,
                status = TransferStatus.InProgress
            )
        )

        val payloadChannel = ensurePersistentPayloadChannel(
            ordered = deliveryMode.ordered,
            maxRetransmits = deliveryMode.maxRetransmits,
            generation = generation
        )
        if (payloadChannel == null) {
            markTransferFailed(transferId, "数据通道未打开")
            return
        }
        val openChannels = listOf(payloadChannel)
        LogKit.i(
            "Payload channel ready: transferId=$transferId label=${payloadChannel.label} open=${openChannels.size} " +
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
        if (!control.send(wrapFrame(frameMeta, metaPayload))) {
            markTransferFailed(transferId, "发送文件信息失败")
            return
        }

        logTransferMeta(TransferDirection.Send, meta, streamDelivery = deliveryMode.label)

        if (file.size == 0L) {
            markTransferCompleted(transferId, 0L)
            return
        }

        tracker.start()
        try {
            val sentBytes = sendStripedTransfer(
                transferId = transferId,
                name = file.name,
                totalBytes = file.size,
                channels = openChannels,
                tuning = tuning,
                streamQueueCapacity = streamQueueCapacity,
                framePayloadCapacity = chunkSize,
                generation = generation,
                tracker = tracker
            ) { emit ->
                val chunks = FileUtils.readFileChunks(file.path, chunkSize.toLong())
                chunks.collect { result ->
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
                    averageSpeedBytesPerSec = tracker.snapshot().averageBytesPerSec
                )
                markTransferCompleted(transferId, sentBytes)
            }
        } catch (e: Throwable) {
            if (_transfers.value[transferId]?.status != TransferStatus.Failed) {
                markTransferFailed(transferId, e.message ?: "发送失败")
            }
        }
    }

    private suspend fun sendRandomPayloadParallel(sizeBytes: Long, generation: Int) {
        val config = currentConfig ?: return
        peerConnection ?: return
        val control = controlChannel
        if (control == null || control.state != WebRtcDataChannelState.Open || generation != connectionGeneration) {
            _lastError.value = "控制通道未就绪"
            return
        }

        val transferId = 12.randomString(includeSpecial = false)
        val tracker = SpeedTracker(::nowMs)
        val deliveryMode = resolveStreamDeliveryMode(config)
        val plan = resolveNegotiatedTransferPlan(generation, deliveryMode)
        val tuning = plan.tuning
        val chunkSize = resolveChunkPayloadSize(
            tuning = tuning,
            transferId = transferId,
            striped = true,
            frameLimitBytes = plan.frameLimitBytes
        )
        val streamCount = plan.streamCount
        val streamQueueCapacity = plan.streamQueueCapacity
        val displaySize = sizeBytes.formatFileSize()

        updateTransfer(
            TransferProgress(
                id = transferId,
                name = "随机数据 $displaySize",
                totalBytes = sizeBytes,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                direction = TransferDirection.Send,
                status = TransferStatus.InProgress
            )
        )

        val payloadChannel = ensurePersistentPayloadChannel(
            ordered = deliveryMode.ordered,
            maxRetransmits = deliveryMode.maxRetransmits,
            generation = generation
        )
        if (payloadChannel == null) {
            markTransferFailed(transferId, "数据通道未打开")
            return
        }
        val openChannels = listOf(payloadChannel)
        LogKit.i(
            "Payload channel ready: transferId=$transferId label=${payloadChannel.label} open=${openChannels.size} " +
                "delivery=${deliveryMode.label} profile=${plan.profileLabel} source=${plan.source} " +
                "chunk=$chunkSize queue=$streamQueueCapacity " +
                "buffered=${tuning.bufferedAmountLimit}/${tuning.totalBufferedAmountLimit}"
        )

        val meta = FileMeta(
            id = transferId,
            name = "random-$displaySize",
            size = sizeBytes,
            mime = "application/octet-stream",
            streams = openChannels.size,
            chunkSize = chunkSize
        )
        val metaPayload = json.encodeToString(FileMeta.serializer(), meta).encodeToByteArray()
        if (!control.send(wrapFrame(frameMeta, metaPayload))) {
            markTransferFailed(transferId, "发送文件信息失败")
            return
        }

        logTransferMeta(TransferDirection.Send, meta, streamDelivery = deliveryMode.label)

        if (sizeBytes == 0L) {
            markTransferCompleted(transferId, 0L)
            return
        }

        tracker.start()
        try {
            LogKit.i(
                "Random transfer fast-path: id=$transferId profile=${plan.profileLabel} source=${plan.source} " +
                    "streams=${openChannels.size} chunk=$chunkSize queue=$streamQueueCapacity directFrame=true"
            )
            val sentBytes = sendStripedTransfer(
                transferId = transferId,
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
                    transferId, openChannels, tuning,
                    averageSpeedBytesPerSec = tracker.snapshot().averageBytesPerSec
                )
                markTransferCompleted(transferId, sentBytes)
            }
        } catch (e: Throwable) {
            if (_transfers.value[transferId]?.status != TransferStatus.Failed) {
                markTransferFailed(transferId, e.message ?: "发送失败")
            }
        }
    }

    private suspend fun sendStripedTransfer(
        transferId: String,
        name: String,
        totalBytes: Long,
        channels: List<WebRtcDataChannel>,
        tuning: ChannelTuning,
        streamQueueCapacity: Int,
        framePayloadCapacity: Int,
        generation: Int,
        tracker: SpeedTracker,
        chunkProducer: suspend (suspend (OutgoingChunk) -> Unit) -> Unit
    ): Long = coroutineScope {
        var sentBytes = 0L
        val sendWindow = StripedSendWindow(channels, tuning)
        val transferIdBytes = transferId.encodeToByteArray()
        val progressDeltas = Channel<Long>(Channel.UNLIMITED)
        val progressReporter = launch(Dispatchers.Default) {
            suspend fun flushProgress(delta: Long) {
                if (delta <= 0L) return
                sentBytes += delta
                val buffered = sendWindow.snapshotTotalBuffered()
                val deliveredBytes = (sentBytes - buffered).coerceAtLeast(0L)
                val snapshot = tracker.update(deliveredBytes)
                updateTransfer(
                    TransferProgress(
                        id = transferId,
                        name = name,
                        totalBytes = totalBytes,
                        transferredBytes = deliveredBytes,
                        speedBytesPerSec = snapshot.instantBytesPerSec,
                        direction = TransferDirection.Send,
                        status = TransferStatus.InProgress,
                        averageSpeedBytesPerSec = snapshot.averageBytesPerSec,
                        elapsedMs = snapshot.elapsedMs
                    )
                )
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
                        if (generation != connectionGeneration) {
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
                                val totalBuffered = sendWindow.snapshotTotalBuffered(forceRefresh = true)
                                LogKit.w(
                                    "Striped channel closed before send: transferId=$transferId stream=$index offset=${chunk.offset} " +
                                        "chunk=${chunk.payloadSize} frame=${frame.size} state=${channel.state} " +
                                        "buffered=${channel.bufferedAmount} totalBuffered=$totalBuffered " +
                                        "pc=${_connectionStatus.value}"
                                )
                                throw IllegalStateException("数据通道已关闭")
                            }
                            reservedWindowBytes += leaseBytes
                        }
                        when (trySendFrame(channel, index, sendWindow, frameBytes, frame)) {
                            FrameSendResult.Sent -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                pendingProgressBytes += chunk.payloadSize.toLong()
                                if (pendingProgressBytes >= transferProgressWorkerFlushBytes) {
                                    progressDeltas.trySend(pendingProgressBytes)
                                    pendingProgressBytes = 0L
                                }
                            }
                            FrameSendResult.Closed -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                val totalBuffered = sendWindow.snapshotTotalBuffered(forceRefresh = true)
                                LogKit.w(
                                    "Striped channel closed: transferId=$transferId stream=$index offset=${chunk.offset} " +
                                        "chunk=${chunk.payloadSize} frame=${frame.size} state=${channel.state} " +
                                        "buffered=${channel.bufferedAmount} totalBuffered=$totalBuffered " +
                                        "pc=${_connectionStatus.value}"
                                )
                                throw IllegalStateException("数据通道已关闭")
                            }
                            FrameSendResult.Failed -> {
                                reservedWindowBytes = (reservedWindowBytes - frameBytes).coerceAtLeast(0L)
                                val totalBuffered = sendWindow.snapshotTotalBuffered(forceRefresh = true)
                                LogKit.w(
                                    "Striped send failed: transferId=$transferId stream=$index offset=${chunk.offset} " +
                                        "chunk=${chunk.payloadSize} frame=${frame.size} state=${channel.state} " +
                                        "buffered=${channel.bufferedAmount} totalBuffered=$totalBuffered " +
                                        "pc=${_connectionStatus.value}"
                                )
                                throw IllegalStateException("发送数据失败")
                            }
                        }
                    }
                } finally {
                    if (reservedWindowBytes > 0L) {
                        sendWindow.release(index, reservedWindowBytes)
                    }
                    if (pendingProgressBytes > 0L) {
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

    private fun resolveStreamCount(): Int {
        return resolveImmediateTransferPlan().streamCount
    }

    private fun resolveStreamQueueCapacity(): Int {
        return resolveImmediateTransferPlan().streamQueueCapacity
    }

    private fun resolveStreamDeliveryMode(config: WebRtcConfig? = currentConfig): StreamDeliveryMode {
        return if (config?.unreliableMode == true) {
            StreamDeliveryMode(
                ordered = false,
                maxRetransmits = 0,
                label = "unreliable-unordered"
            )
        } else {
            StreamDeliveryMode(
                ordered = true,
                maxRetransmits = null,
                label = "reliable-ordered"
            )
        }
    }

    private fun createPersistentPayloadChannel(
        pc: WebRtcPeerConnection,
        ordered: Boolean,
        maxRetransmits: Int?,
        generation: Int
    ): WebRtcDataChannel? {
        val existing = payloadChannel
        if (!shouldRecreateWebRtcPersistentPayloadChannel(existing?.label, existing?.state)) {
            return existing
        }
        val channel = pc.createDataChannel(
            label = payloadLabel,
            ordered = ordered,
            maxRetransmits = maxRetransmits
        )
        if (channel != null) {
            attachDataChannel(channel, generation, ChannelOrigin.Local)
        }
        return channel
    }

    private suspend fun ensurePersistentPayloadChannel(
        ordered: Boolean,
        maxRetransmits: Int?,
        generation: Int,
        timeoutMs: Long = streamOpenTimeoutMs
    ): WebRtcDataChannel? {
        if (generation != connectionGeneration) return null
        val current = payloadChannel
        if (!shouldRecreateWebRtcPersistentPayloadChannel(current?.label, current?.state)) {
            return if (awaitChannelOpen(current!!, timeoutMs)) current else null
        }

        if (isOfferer) {
            val pc = peerConnection ?: return null
            createPersistentPayloadChannel(
                pc = pc,
                ordered = ordered,
                maxRetransmits = maxRetransmits,
                generation = generation
            )
        }

        val deadline = nowMs() + timeoutMs
        while (nowMs() < deadline) {
            if (generation != connectionGeneration) return null
            val channel = payloadChannel
            if (!shouldRecreateWebRtcPersistentPayloadChannel(channel?.label, channel?.state)) {
                val remaining = (deadline - nowMs()).coerceAtLeast(1L)
                if (awaitChannelOpen(channel!!, remaining)) {
                    return channel
                }
            }
            delay(20L)
        }

        val channel = payloadChannel
        return channel?.takeIf {
            !shouldRecreateWebRtcPersistentPayloadChannel(it.label, it.state) &&
                it.state == WebRtcDataChannelState.Open
        }
    }

    private fun recreatePersistentPayloadChannelAsync(generation: Int) {
        val config = currentConfig ?: return
        val pc = peerConnection ?: return
        if (!isOfferer || generation != connectionGeneration) return
        val deliveryMode = resolveStreamDeliveryMode(config)
        scope.launch(Dispatchers.Default) {
            if (generation != connectionGeneration) return@launch
            if (!shouldRecreateWebRtcPersistentPayloadChannel(payloadChannel?.label, payloadChannel?.state)) {
                return@launch
            }
            val recreated = createPersistentPayloadChannel(
                pc = pc,
                ordered = deliveryMode.ordered,
                maxRetransmits = deliveryMode.maxRetransmits,
                generation = generation
            )
            if (recreated == null) {
                LogKit.w("Recreate persistent payload channel failed")
            }
        }
    }

    private fun createStreamChannels(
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
                LogKit.d("Create stream channel: label=$label")
                attachDataChannel(channel, generation, ChannelOrigin.Local)
                channels.add(channel)
            } else {
                LogKit.w("Create stream channel failed: label=$label")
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
        tuning: ChannelTuning,
        timeoutMs: Long = 15_000L,
        averageSpeedBytesPerSec: Long = 0L
    ): Boolean {
        val pollDelayMs = tuning.bufferedAmountDelayMs.coerceAtLeast(5L)
        val totalBufferedInitial = sumBufferedAmount(channels)
        val dynamicTimeoutMs = if (averageSpeedBytesPerSec > 0 && totalBufferedInitial > 0) {
            val estimatedDrainSec = totalBufferedInitial.toDouble() / averageSpeedBytesPerSec
            (estimatedDrainSec * 3.0 * 1000).toLong().coerceIn(15_000L, 120_000L)
        } else {
            timeoutMs
        }
        LogKit.i(
            "Drain wait: transferId=$transferId buffered=$totalBufferedInitial " +
                "speed=$averageSpeedBytesPerSec timeout=$dynamicTimeoutMs isRelay=$isRelayConnection"
        )
        val deadline = nowMs() + dynamicTimeoutMs
        while (true) {
            val totalBuffered = sumBufferedAmount(channels)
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
            kotlinx.coroutines.delay(pollDelayMs)
        }
    }

    private suspend fun awaitStreamChannelsDrainedOrThrow(
        transferId: String,
        channels: List<WebRtcDataChannel>,
        tuning: ChannelTuning,
        timeoutMs: Long = 15_000L,
        averageSpeedBytesPerSec: Long = 0L
    ) {
        if (!awaitStreamChannelsDrained(transferId, channels, tuning, timeoutMs, averageSpeedBytesPerSec)) {
            throw IllegalStateException("数据通道排空超时")
        }
    }

    private suspend fun sendFileLegacy(channel: WebRtcDataChannel, file: FileSimpleInfo) {
        if (file.isDirectory) {
            updateTransfer(
                TransferProgress(
                    id = "${file.path}-${nowMs()}",
                    name = file.name,
                    totalBytes = 0L,
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    direction = TransferDirection.Send,
                    status = TransferStatus.Failed,
                    errorMessage = "暂不支持目录发送"
                )
            )
            return
        }

        val transferId = 12.randomString(includeSpecial = false)
        val tracker = SpeedTracker(::nowMs)

        updateTransfer(
            TransferProgress(
                id = transferId,
                name = file.name,
                totalBytes = file.size,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                direction = TransferDirection.Send,
                status = TransferStatus.InProgress
            )
        )

        val meta = FileMeta(
            id = transferId,
            name = file.name,
            size = file.size,
            mime = file.mineType
        )
        val metaPayload = json.encodeToString(FileMeta.serializer(), meta).encodeToByteArray()
        if (!channel.send(wrapFrame(frameMeta, metaPayload))) {
            markTransferFailed(transferId, "发送文件信息失败")
            LogKit.w(
                "Send meta failed: transferId=$transferId file=${file.name} " +
                    "state=${channel.state} buffered=${channel.bufferedAmount} pc=${_connectionStatus.value}"
            )
            return
        }

        logTransferMeta(TransferDirection.Send, meta, streamDelivery = "ordered-reliable")

        if (file.size == 0L) {
            markTransferCompleted(transferId, 0L)
            return
        }

        tracker.start()
        var sentBytes = 0L
        val tuning = resolveTuning()
        val chunkSize = resolveChunkPayloadSize(
            tuning = tuning,
            transferId = transferId,
            striped = false
        )
        val chunks = FileUtils.readFileChunks(file.path, chunkSize.toLong())
        try {
            chunks.collect { result ->
                if (result.isFailure) {
                    markTransferFailed(transferId, "读取文件失败")
                    throw IllegalStateException("读取文件失败")
                }
                val (_, data) = result.getOrNull() ?: return@collect
                val frame = wrapFrame(frameChunk, data)
                when (sendFrameWithBackpressure(channel, listOf(channel), tuning, frame)) {
                    FrameSendResult.Sent -> Unit
                    FrameSendResult.Closed -> {
                        markTransferFailed(transferId, "数据通道已关闭")
                        LogKit.w(
                            "Channel closed during send: transferId=$transferId sent=$sentBytes/${file.size} " +
                                "frame=${frame.size} state=${channel.state} buffered=${channel.bufferedAmount} " +
                                "pc=${_connectionStatus.value}"
                        )
                        throw IllegalStateException("数据通道已关闭")
                    }
                    FrameSendResult.Failed -> {
                        markTransferFailed(transferId, "发送数据失败")
                        LogKit.w(
                            "Send chunk failed: transferId=$transferId sent=$sentBytes/${file.size} " +
                                "chunk=${data.size} frame=${frame.size} state=${channel.state} " +
                                "buffered=${channel.bufferedAmount} pc=${_connectionStatus.value}"
                        )
                        throw IllegalStateException("发送数据失败")
                    }
                }
                sentBytes += data.size
                val snapshot = tracker.update(sentBytes)
                updateTransfer(
                    TransferProgress(
                        id = transferId,
                        name = file.name,
                        totalBytes = file.size,
                        transferredBytes = sentBytes,
                        speedBytesPerSec = snapshot.instantBytesPerSec,
                        direction = TransferDirection.Send,
                        status = TransferStatus.InProgress,
                        averageSpeedBytesPerSec = snapshot.averageBytesPerSec,
                        elapsedMs = snapshot.elapsedMs
                    )
                )
            }
        } catch (_: Throwable) {
            return
        }

        if (sentBytes >= file.size) {
            markTransferCompleted(transferId, sentBytes)
        }
    }

    private suspend fun sendRandomPayloadLegacy(channel: WebRtcDataChannel, sizeBytes: Long) {
        val transferId = 12.randomString(includeSpecial = false)
        val tracker = SpeedTracker(::nowMs)
        val random = Random.Default
        val tuning = resolveTuning()
        val chunkSize = resolveChunkPayloadSize(
            tuning = tuning,
            transferId = transferId,
            striped = false
        )
        val buffer = ByteArray(chunkSize)

        val displaySize = sizeBytes.formatFileSize()
        updateTransfer(
            TransferProgress(
                id = transferId,
                name = "随机数据 $displaySize",
                totalBytes = sizeBytes,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                direction = TransferDirection.Send,
                status = TransferStatus.InProgress
            )
        )

        val meta = FileMeta(
            id = transferId,
            name = "random-$displaySize",
            size = sizeBytes,
            mime = "application/octet-stream"
        )
        val metaPayload = json.encodeToString(FileMeta.serializer(), meta).encodeToByteArray()
        if (!channel.send(wrapFrame(frameMeta, metaPayload))) {
            markTransferFailed(transferId, "发送文件信息失败")
            return
        }
        logTransferMeta(TransferDirection.Send, meta, streamDelivery = "ordered-reliable")

        tracker.start()
        var sentBytes = 0L
        while (sentBytes < sizeBytes) {
            val remaining = sizeBytes - sentBytes
            val chunkBytes = min(chunkSize.toLong(), remaining).toInt()
            val payload = if (chunkBytes == buffer.size) {
                random.nextBytes(buffer)
                buffer
            } else {
                val tail = ByteArray(chunkBytes)
                random.nextBytes(tail)
                tail
            }
            val frame = wrapFrame(frameChunk, payload)
            when (sendFrameWithBackpressure(channel, listOf(channel), tuning, frame)) {
                FrameSendResult.Sent -> Unit
                FrameSendResult.Closed -> {
                    markTransferFailed(transferId, "数据通道已关闭")
                    return
                }
                FrameSendResult.Failed -> {
                    markTransferFailed(transferId, "发送数据失败")
                    return
                }
            }
            sentBytes += chunkBytes
            val snapshot = tracker.update(sentBytes)
            updateTransfer(
                TransferProgress(
                    id = transferId,
                    name = "随机数据 $displaySize",
                    totalBytes = sizeBytes,
                    transferredBytes = sentBytes,
                    speedBytesPerSec = snapshot.instantBytesPerSec,
                    direction = TransferDirection.Send,
                    status = TransferStatus.InProgress,
                    averageSpeedBytesPerSec = snapshot.averageBytesPerSec,
                    elapsedMs = snapshot.elapsedMs
                )
            )
        }

        markTransferCompleted(transferId, sentBytes)
    }

    private fun attachDataChannel(channel: WebRtcDataChannel, generation: Int, origin: ChannelOrigin) {
        val channelLabel = channel.label
        val role = resolveChannelRole(channelLabel)
        val isPersistentPayloadChannel = isWebRtcPersistentPayloadChannelLabel(channelLabel)
        val streamInfo = if (role == ChannelRole.Stream) parseStreamLabel(channelLabel) else null
        if (role == ChannelRole.Control) {
            if (controlChannel != null && controlChannel != channel) {
                LogKit.w("Duplicate control channel ignored: label=$channelLabel")
                runCatching { channel.close() }
                return
            }
            controlChannel = channel
        } else if (role == ChannelRole.Legacy) {
            legacyChannel = channel
        } else if (role == ChannelRole.Stream) {
            if (isPersistentPayloadChannel) {
                val existing = payloadChannel
                if (
                    existing != null &&
                    existing != channel &&
                    !shouldRecreateWebRtcPersistentPayloadChannel(existing.label, existing.state)
                ) {
                    LogKit.w("Duplicate payload channel ignored: label=$channelLabel origin=$origin")
                    runCatching { channel.close() }
                    return
                }
                payloadChannel = channel
            } else if (origin == ChannelOrigin.Remote && streamInfo != null) {
                inboundStreamChannels.getOrPut(streamInfo.transferId) { mutableListOf() }.add(channel)
            }
        }
        activeChannels.add(channel)
        LogKit.i("DataChannel attached: label=$channelLabel role=$role origin=$origin state=${channel.state}")
        suspend fun handleOpenEvent() {
            if (generation != connectionGeneration) return
            val tuning = resolveTuning()
            LogKit.i(
                "DataChannel open: label=$channelLabel role=$role buffered=${channel.bufferedAmount}"
            )
            if (role == ChannelRole.Control || (role == ChannelRole.Legacy && controlChannel == null)) {
                LogKit.i(
                    "DataChannel tuning: chunk=${tuning.chunkSize} " +
                        "bufferedLimit=${tuning.bufferedAmountLimit} " +
                        "totalBufferedLimit=${tuning.totalBufferedAmountLimit} " +
                        "delay=${tuning.bufferedAmountDelayMs}ms queue=${resolveStreamQueueCapacity()} " +
                        "publish=${transferPublishStepBytes.formatFileSize()}/${transferPublishIntervalMs}ms " +
                        "mode=${resolveTuningMode()} streams=${resolveStreamCount()} " +
                        "window=${stripedWindowRefreshIntervalMs}ms/${stripedWindowRefreshReservationThreshold} " +
                        "streamDelivery=${resolveStreamDeliveryMode().label} " +
                        "local=${PlatformType.name} remote=${resolveRemoteType() ?: "unknown"}"
                )
                reconnectAttempts = 0
                _connectionStatus.value = WebRtcConnectionStatus.Connected
                startKeepAlive(channel, generation)
                sendLocalTransportCapabilities(channel, generation)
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
            if (generation != connectionGeneration) return@onEach
            activeChannels.remove(channel)
            if (role == ChannelRole.Control && controlChannel == channel) {
                controlChannel = null
            }
            if (role == ChannelRole.Legacy && legacyChannel == channel) {
                legacyChannel = null
            }
            if (role == ChannelRole.Stream) {
                if (isPersistentPayloadChannel && payloadChannel == channel) {
                    payloadChannel = null
                }
                handleStreamClosed(channelLabel, isPersistentPayloadChannel)
            }
            LogKit.w(
                "DataChannel closed: label=$channelLabel role=$role buffered=${channel.bufferedAmount} " +
                    "pc=${_connectionStatus.value} remote=${activeRemoteId ?: currentConfig?.remoteDeviceId}"
            )
            if (
                isPersistentPayloadChannel &&
                isOfferer &&
                !manualDisconnect &&
                controlChannel?.state == WebRtcDataChannelState.Open
            ) {
                recreatePersistentPayloadChannelAsync(generation)
            }
            if (role == ChannelRole.Control || (role == ChannelRole.Legacy && controlChannel == null)) {
                remoteTransportCapabilities.value = null
                _connectionStatus.value = WebRtcConnectionStatus.Disconnected
                stopKeepAlive()
                scheduleReconnect("DataChannel closed")
            }
        }.launchIn(scope)
        scope.launch(Dispatchers.Default) {
            channel.onMessage.collect { data ->
                if (generation != connectionGeneration) return@collect
                handleIncomingData(data, role, channelLabel, streamInfo)
            }
        }
    }

    private suspend fun handleIncomingData(
        payload: ByteArray,
        role: ChannelRole,
        label: String,
        streamInfo: StreamLabelInfo?
    ) {
        if (payload.isEmpty()) return
        val type = payload[0]
        when (type) {
            frameKeepAlive -> return
            frameMeta -> handleMetaFrame(payload)
            frameChunk -> handleChunkFrame(payload, role, label, streamInfo)
            frameTransport -> handleTransportFrame(payload, role, label)
        }
    }

    private suspend fun handleTransportFrame(
        payload: ByteArray,
        role: ChannelRole,
        label: String
    ) {
        if (role != ChannelRole.Control && role != ChannelRole.Legacy) {
            LogKit.w("Ignore transport frame on non-control channel: label=$label role=$role")
            return
        }
        val capabilities = runCatching {
            json.decodeFromString(
                TransportCapabilities.serializer(),
                payload.decodeToString(startIndex = 1, endIndex = payload.size)
            )
        }.getOrNull()
        if (capabilities == null) {
            LogKit.w("Ignore invalid transport frame: label=$label role=$role size=${payload.size}")
            return
        }
        val sanitized = sanitizeTransportCapabilities(capabilities)
        remoteTransportCapabilities.value = sanitized
        LogKit.i(
            "Transport capabilities recv: platform=${sanitized.platformType} profile=${sanitized.profileLabel} " +
                "streams=${sanitized.maxStreams} chunk=${sanitized.maxChunkPayloadBytes} " +
                "queue=${sanitized.maxStreamQueueCapacity} buffered=${sanitized.maxBufferedAmountLimit}/" +
                "${sanitized.maxTotalBufferedAmountLimit} delay=${sanitized.bufferedAmountDelayMs}ms " +
                "frame=${sanitized.maxFrameBytes} label=$label role=$role"
        )
    }

    private suspend fun handleMetaFrame(payload: ByteArray) {
        val meta = runCatching {
            json.decodeFromString(
                FileMeta.serializer(),
                payload.decodeToString(startIndex = 1, endIndex = payload.size)
            )
        }.getOrNull() ?: return
        val state = receiveMutex.withLock {
            if (receiveTransfers.containsKey(meta.id)) {
                return@withLock null
            }
            val tracker = SpeedTracker(::nowMs)
            val striped = meta.streams != null
            val rangeTracker = if (striped) {
                pendingStripedRanges.remove(meta.id)?.also { it.clampTo(meta.size) }
                    ?: ReceivedByteRangeTracker().apply { clampTo(meta.size) }
            } else {
                null
            }
            val pending = if (striped) {
                rangeTracker?.totalBytes ?: 0L
            } else {
                pendingReceiveBytes.remove(meta.id) ?: 0L
            }
            val receivedBytes = pending.coerceAtMost(meta.size)
            tracker.start(receivedBytes)
            val newState = ReceiveTransferState(
                id = meta.id,
                name = meta.name,
                totalBytes = meta.size,
                tracker = tracker,
                striped = striped,
                receivedRangeTracker = rangeTracker,
                receivedBytes = receivedBytes,
                lastProgressBytes = receivedBytes,
                lastProgressAtMs = nowMs()
            )
            receiveTransfers[meta.id] = newState
            if (!striped) {
                receiveOrder.add(meta.id)
            }
            newState
        } ?: return
        val (receivedBytes, snapshot) = state.mutex.withLock {
            state.receivedBytes to state.tracker.snapshot()
        }
        logTransferMeta(TransferDirection.Receive, meta, pendingBytes = receivedBytes)
        updateTransfer(
            TransferProgress(
                id = meta.id,
                name = meta.name,
                totalBytes = meta.size,
                transferredBytes = receivedBytes,
                speedBytesPerSec = snapshot.instantBytesPerSec,
                direction = TransferDirection.Receive,
                status = TransferStatus.InProgress,
                averageSpeedBytesPerSec = snapshot.averageBytesPerSec,
                elapsedMs = snapshot.elapsedMs
            )
        )
        if (meta.size == 0L || receivedBytes >= meta.size) {
            markTransferCompleted(meta.id, receivedBytes)
            closeInboundStreams(meta.id)
            receiveMutex.withLock {
                receiveTransfers.remove(meta.id)
                receiveOrder.remove(meta.id)
            }
        }
    }

    private suspend fun handleChunkFrame(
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
                    handleStripedChunk(decoded)
                    return
                }
                LogKit.w("Striped chunk decode failed: label=$label")
                return
            }
            if (isWebRtcPersistentPayloadChannelLabel(label)) {
                val decoded = WebRtcChunkCodec.decodeView(payload, startIndex = 1)
                if (decoded != null) {
                    handleStripedChunk(decoded)
                } else {
                    LogKit.w("Persistent payload chunk decode failed: label=$label")
                }
                return
            }
        }
        val decoded = WebRtcChunkCodec.decodeView(payload, startIndex = 1)
        val knownTransfer = if (decoded != null) {
            receiveMutex.withLock {
                receiveTransfers.containsKey(decoded.transferId) ||
                    pendingReceiveBytes.containsKey(decoded.transferId) ||
                    pendingStripedRanges.containsKey(decoded.transferId)
            }
        } else {
            false
        }
        if (decoded != null && knownTransfer) {
            handleStripedChunk(decoded)
            return
        }
        handleLegacyChunk((payload.size - 1).coerceAtLeast(0))
    }

    private suspend fun handleStripedChunk(chunk: WebRtcChunkCodec.DecodedChunkView) {
        val payloadSize = chunk.payloadSize.toLong()
        if (payloadSize <= 0L) return
        val state = receiveMutex.withLock { receiveTransfers[chunk.transferId] }
        if (state == null) {
            receiveMutex.withLock {
                pendingStripedRanges.getOrPut(chunk.transferId) { ReceivedByteRangeTracker() }
                    .add(chunk.offset, payloadSize)
            }
            return
        }
        val rangeTracker = state.receivedRangeTracker ?: return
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
        if (decision.addedBytes <= 0L) {
            return
        }
        if (decision.shouldPublish) {
            updateTransfer(
                TransferProgress(
                    id = state.id,
                    name = state.name,
                    totalBytes = state.totalBytes,
                    transferredBytes = decision.receivedBytes,
                    speedBytesPerSec = decision.snapshot.instantBytesPerSec,
                    direction = TransferDirection.Receive,
                    status = TransferStatus.InProgress,
                    averageSpeedBytesPerSec = decision.snapshot.averageBytesPerSec,
                    elapsedMs = decision.snapshot.elapsedMs
                )
            )
        }
        if (decision.receivedBytes >= state.totalBytes) {
            markTransferCompleted(state.id, decision.receivedBytes)
            closeInboundStreams(state.id)
            receiveMutex.withLock {
                receiveTransfers.remove(state.id)
                receiveOrder.remove(state.id)
            }
        }
    }

    private suspend fun handleLegacyChunk(bodySize: Int) {
        if (bodySize <= 0) return
        val currentId = receiveMutex.withLock { receiveOrder.firstOrNull() } ?: return
        val state = receiveMutex.withLock { receiveTransfers[currentId] } ?: return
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
                    id = state.id,
                    name = state.name,
                    totalBytes = state.totalBytes,
                    transferredBytes = decision.receivedBytes,
                    speedBytesPerSec = decision.snapshot.instantBytesPerSec,
                    direction = TransferDirection.Receive,
                    status = TransferStatus.InProgress,
                    averageSpeedBytesPerSec = decision.snapshot.averageBytesPerSec,
                    elapsedMs = decision.snapshot.elapsedMs
                )
            )
        }
        if (decision.receivedBytes >= state.totalBytes) {
            markTransferCompleted(state.id, decision.receivedBytes)
            receiveMutex.withLock {
                receiveTransfers.remove(state.id)
                if (receiveOrder.isNotEmpty()) {
                    receiveOrder.removeFirst()
                }
            }
        }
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

    private suspend fun handleStreamClosed(
        label: String,
        isPersistentPayloadChannel: Boolean = false
    ) {
        if (isPersistentPayloadChannel) {
            val activeTransferIds = receiveMutex.withLock {
                receiveTransfers.values.filter { it.striped }.map { it.id }
            }
            activeTransferIds.forEach { transferId ->
                val state = receiveMutex.withLock { receiveTransfers[transferId] } ?: return@forEach
                repeat(3) {
                    yield()
                    delay(50L)
                    val done = state.mutex.withLock { state.receivedBytes >= state.totalBytes }
                    if (done) return@forEach
                }
                val stillTracked = receiveMutex.withLock { receiveTransfers.containsKey(transferId) }
                if (!stillTracked) return@forEach
                val incomplete = state.mutex.withLock { state.receivedBytes < state.totalBytes }
                if (incomplete) {
                    markTransferFailed(transferId, "数据通道已关闭")
                    receiveMutex.withLock {
                        receiveTransfers.remove(transferId)
                        receiveOrder.remove(transferId)
                    }
                }
            }
            return
        }
        val info = parseStreamLabel(label) ?: return
        receiveMutex.withLock {
            inboundStreamChannels[info.transferId]?.let { list ->
                list.removeAll { it.label == label }
                if (list.isEmpty()) {
                    inboundStreamChannels.remove(info.transferId)
                }
            }
        }
        val state = receiveMutex.withLock { receiveTransfers[info.transferId] } ?: return
        val incomplete = state.mutex.withLock { state.receivedBytes < state.totalBytes }
        if (incomplete) {
            markTransferFailed(info.transferId, "数据通道已关闭")
            receiveMutex.withLock {
                receiveTransfers.remove(info.transferId)
                receiveOrder.remove(info.transferId)
            }
            closeInboundStreams(info.transferId)
        }
    }

    private suspend fun closeInboundStreams(transferId: String) {
        val channels = receiveMutex.withLock { inboundStreamChannels.remove(transferId) } ?: return
        channels.forEach { channel ->
            runCatching { channel.close() }
        }
        val deadline = nowMs() + 2000L
        while (nowMs() < deadline) {
            if (channels.all { it.state == WebRtcDataChannelState.Closed }) return
            delay(20L)
        }
    }

    private fun startKeepAlive(channel: WebRtcDataChannel, generation: Int) {
        stopKeepAlive()
        keepAliveJob = scope.launch(Dispatchers.Default) {
            val ping = byteArrayOf(frameKeepAlive)
            while (generation == connectionGeneration && channel.state == WebRtcDataChannelState.Open) {
                channel.send(ping)
                kotlinx.coroutines.delay(5000L)
            }
        }
    }

    private fun stopKeepAlive() {
        keepAliveJob?.cancel()
        keepAliveJob = null
    }

    private fun handleSignal(message: SignalingMessage) {
        val config = currentConfig ?: return
        LogKit.d(
            "Signal recv: type=${message.type} from=${message.from?.id} to=${message.to?.id} " +
                "room=${message.roomId}"
        )
        message.from?.let { updatePeers(config.localDeviceId, listOf(it), appendOnly = true) }
        when (message.type) {
            "joined" -> {
                val peers = message.peers.orEmpty()
                updatePeers(config.localDeviceId, peers)
                if (isOfferer && config.remoteDeviceId.isNotBlank() && peers.any { it.id == config.remoteDeviceId }) {
                    startOfferIfNeeded()
                }
            }

            "peer-joined" -> {
                message.from?.let { peer ->
                    updatePeers(config.localDeviceId, listOf(peer), appendOnly = true)
                }
                if (isOfferer && config.remoteDeviceId.isNotBlank() && message.from?.id == config.remoteDeviceId) {
                    startOfferIfNeeded()
                }
            }

            "offer" -> {
                val sdp = message.sdp ?: return
                val fromId = message.from?.id ?: return
                if (!matchesRemote(fromId)) return
                ensureRemoteSelected(fromId)
                scope.launch {
                    val pc = peerConnection ?: return@launch
                    pc.setRemoteDescription(WebRtcSessionDescription(WebRtcSdpType.Offer, sdp))
                    val answer = pc.createAnswer()
                    pc.setLocalDescription(answer)
                    sendSignaling(
                        SignalingMessage(
                            type = "answer",
                            roomId = config.roomId,
                            from = resolveLocalDevice(config),
                            to = SignalingDevice(id = fromId),
                            sdp = answer.sdp,
                            ts = nowMs()
                        )
                    )
                }
            }

            "answer" -> {
                val sdp = message.sdp ?: return
                message.from?.id?.let { fromId ->
                    if (!matchesRemote(fromId)) return
                    ensureRemoteSelected(fromId)
                }
                scope.launch {
                    peerConnection?.setRemoteDescription(WebRtcSessionDescription(WebRtcSdpType.Answer, sdp))
                }
            }

            "ice" -> {
                val candidate = message.candidate ?: return
                if (candidate.candidate.isBlank()) return
                message.from?.id?.let { fromId ->
                    if (!matchesRemote(fromId)) return
                    ensureRemoteSelected(fromId)
                }
                val iceCandidate = WebRtcIceCandidate(
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex,
                    candidate = candidate.candidate
                )
                remoteIceCandidates.add(iceCandidate)
                updateRelayDetection()
                scope.launch {
                    runCatching {
                        peerConnection?.addIceCandidate(iceCandidate)
                    }.onFailure { error ->
                        LogKit.w("添加 ICE 失败: ${error.message}")
                    }
                }
            }

            "peer-left" -> {
                message.from?.id?.let { fromId ->
                    updatePeers(config.localDeviceId, listOf(SignalingDevice(id = fromId)), removeOnly = true)
                    if (fromId == activeRemoteId || fromId == config.remoteDeviceId) {
                        remoteTransportCapabilities.value = null
                        _connectionStatus.value = WebRtcConnectionStatus.Disconnected
                        stopKeepAlive()
                    }
                }
            }

            "error" -> {
                _lastError.value = message.errorMessage ?: message.code ?: "信令错误"
                _connectionStatus.value = WebRtcConnectionStatus.Error
            }
        }
    }

    fun updateRemoteDeviceId(remoteId: String) {
        applyRemoteSelection(remoteId)
        if (remoteId.isNotBlank() && isOfferer && _availablePeers.value.any { it.id == remoteId }) {
            startOfferIfNeeded()
        }
    }

    private fun matchesRemote(remoteId: String): Boolean {
        val active = activeRemoteId
        val configId = currentConfig?.remoteDeviceId.orEmpty()
        return active.isNullOrBlank() || active == remoteId || configId.isBlank() || configId == remoteId
    }

    private fun ensureRemoteSelected(remoteId: String) {
        if (remoteId.isBlank()) return
        applyRemoteSelection(remoteId, emitSuggestion = true)
    }

    private fun applyRemoteSelection(remoteId: String, emitSuggestion: Boolean = false) {
        val config = currentConfig ?: return
        if (activeRemoteId != remoteId) {
            remoteTransportCapabilities.value = null
        }
        activeRemoteId = remoteId
        if (config.remoteDeviceId != remoteId) {
            currentConfig = config.copy(remoteDeviceId = remoteId)
        }
        isOfferer = remoteId.isNotBlank() && config.localDeviceId < remoteId
        if (emitSuggestion) {
            _suggestedRemoteId.value = remoteId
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
                    val existingIndex = current.indexOfFirst { it.id == peer.id }
                    if (existingIndex >= 0) {
                        current[existingIndex] = mergeSignalingDevice(current[existingIndex], peer)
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
    }

    private fun startOfferIfNeeded() {
        if (started) return
        val config = currentConfig ?: return
        started = true
        val pc = peerConnection ?: return
        val generation = connectionGeneration
        val channel = pc.createDataChannel(
            label = controlLabel,
            ordered = true,
            maxRetransmits = null
        )
        if (channel != null) {
            attachDataChannel(channel, generation, ChannelOrigin.Local)
        } else {
            LogKit.w("Create control channel failed")
        }
        val deliveryMode = resolveStreamDeliveryMode(config)
        if (
            createPersistentPayloadChannel(
                pc = pc,
                ordered = deliveryMode.ordered,
                maxRetransmits = deliveryMode.maxRetransmits,
                generation = generation
            ) == null
        ) {
            LogKit.w("Create persistent payload channel failed")
        }
        scope.launch {
            val offer = pc.createOffer()
            pc.setLocalDescription(offer)
            sendSignaling(
                SignalingMessage(
                    type = "offer",
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = SignalingDevice(id = config.remoteDeviceId),
                    sdp = offer.sdp,
                    ts = nowMs()
                )
            )
        }
    }

    private suspend fun sendSignaling(message: SignalingMessage) {
        runCatching {
            signalingClient?.send(message)
        }.onFailure { error ->
            LogKit.w("发送信令失败: type=${message.type} to=${message.to?.id} ${error.message}")
        }
    }

    private fun softReconnect(reason: String) {
        if (manualDisconnect) return
        val config = currentConfig ?: return
        stopKeepAlive()
        sendJob?.cancel()
        sendJob = null
        sendScope = null
        // 先推进代际，再关闭旧连接，避免旧 onClose/onConnectionStateChange 事件干扰重连后的新会话。
        connectionGeneration += 1
        val channels = activeChannels.toList()
        val pc = peerConnection
        controlChannel = null
        legacyChannel = null
        payloadChannel = null
        peerConnection = null
        activeChannels.clear()
        inboundStreamChannels.clear()
        receiveOrder.clear()
        receiveTransfers.clear()
        pendingReceiveBytes.clear()
        pendingStripedRanges.clear()
        remoteTransportCapabilities.value = null
        latestTransfers.clear()
        loggedTransferProgress.clear()
        loggedTransferTimeMs.clear()
        publishedTransferBytes.clear()
        publishedTransferTimeMs.clear()
        channels.forEach { channel -> runCatching { channel.close() } }
        pc?.close()
        started = false
        activeRemoteId = config.remoteDeviceId.takeIf { it.isNotBlank() }
        isOfferer = config.remoteDeviceId.isNotBlank() && config.localDeviceId < config.remoteDeviceId
        _connectionStatus.value = WebRtcConnectionStatus.Connecting
        LogKit.i("WebRTC soft reconnect: $reason")
        setupPeerConnection(config)
        resetSendScope()
        if (isOfferer && isRemoteAvailable()) {
            startOfferIfNeeded()
        }
    }

    private fun isRemoteAvailable(): Boolean {
        val config = currentConfig ?: return false
        val remoteId = config.remoteDeviceId.takeIf { it.isNotBlank() } ?: activeRemoteId
        if (remoteId.isNullOrBlank()) return true
        return _availablePeers.value.any { it.id == remoteId }
    }

    private fun scheduleReconnect(reason: String) {
        if (manualDisconnect) return
        if (reconnectJob?.isActive == true) return
        val attempt = reconnectAttempts + 1
        val delayMs = (1000L shl reconnectAttempts.coerceAtMost(5)).coerceAtMost(30000L)
        reconnectAttempts = attempt.coerceAtMost(10)
        LogKit.w("Schedule WebRTC reconnect in ${delayMs}ms (attempt=$attempt): $reason")
        reconnectJob = scope.launch {
            kotlinx.coroutines.delay(delayMs)
            if (manualDisconnect) return@launch
            if (!isRemoteAvailable()) {
                LogKit.w("Skip WebRTC reconnect: remote not available")
                return@launch
            }
            LogKit.i("WebRTC reconnecting (attempt=$attempt)")
            softReconnect(reason)
        }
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
            "Transfer completed: id=${completed.id} name=${completed.name} direction=${completed.direction} " +
                "bytes=${completed.transferredBytes}/${completed.totalBytes}(${totalText}) " +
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
                "Transfer failed: id=${failed.id} name=${failed.name} direction=${failed.direction} " +
                    "bytes=${failed.transferredBytes}/${failed.totalBytes} " +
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
        pendingBytes: Long = 0L,
        streamDelivery: String? = null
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
        val deliverySuffix = streamDelivery?.let { " delivery=$it" } ?: ""
        LogKit.i(
            "Transfer ${directionLabel(direction)} meta: id=${meta.id} name=${meta.name} " +
                "size=${meta.size}(${meta.size.formatFileSize()}) mime=$mime " +
                "streams=$streams chunk=$chunkSize mode=$mode$deliverySuffix$pendingSuffix"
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
            "Transfer progress: id=${progress.id} name=${progress.name} direction=${progress.direction} " +
                "bytes=${progress.transferredBytes}/${progress.totalBytes} percent=$percent " +
                "instant=${progress.speedBytesPerSec.formatFileSize()}/s " +
                "avg=${progress.averageSpeedBytesPerSec.formatFileSize()}/s " +
                "elapsed=${formatElapsed(progress.elapsedMs)}"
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
        sendWindow: StripedSendWindow,
        tuning: ChannelTuning,
        minimumBytes: Long
    ): Long? {
        if (minimumBytes <= 0L) return 0L
        var requestedLeaseBytes = computeStripedSendLeaseBytes(minimumBytes, tuning)
        var triedMinimumLease = requestedLeaseBytes <= minimumBytes
        var spinCount = 0
        while (true) {
            when (sendWindow.tryAcquire(streamIndex, requestedLeaseBytes)) {
                SendWindowAcquireResult.Acquired -> return requestedLeaseBytes
                SendWindowAcquireResult.Closed -> return null
                SendWindowAcquireResult.Wait -> {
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

    private fun computeStripedSendLeaseBytes(frameBytes: Long, tuning: ChannelTuning): Long {
        if (frameBytes <= 0L) return 0L
        val desiredLeaseBytes = if (frameBytes >= Long.MAX_VALUE / stripedWindowLeaseFrames) {
            Long.MAX_VALUE
        } else {
            frameBytes * stripedWindowLeaseFrames
        }
        val maxLeaseBytes = maxOf(frameBytes, tuning.bufferedAmountLimit / 2L)
        return desiredLeaseBytes.coerceAtLeast(frameBytes).coerceAtMost(maxLeaseBytes)
    }

    private suspend fun sendFrameWithBackpressure(
        channel: WebRtcDataChannel,
        channels: List<WebRtcDataChannel>,
        tuning: ChannelTuning,
        frame: ByteArray,
        gate: Mutex? = null
    ): FrameSendResult {
        val frameBytes = frame.size.toLong()
        var spinCount = 0
        while (true) {
            val result = if (gate != null) {
                gate.withLock {
                    trySendFrame(channel, channels, tuning, frameBytes, frame)
                }
            } else {
                trySendFrame(channel, channels, tuning, frameBytes, frame)
            }
            if (result != null) {
                return result
            }
            spinCount = waitForBufferedAmountWindow(spinCount, tuning)
        }
    }

    private suspend fun sendFrameWithBackpressure(
        channel: WebRtcDataChannel,
        streamIndex: Int,
        sendWindow: StripedSendWindow,
        tuning: ChannelTuning,
        frame: ByteArray
    ): FrameSendResult {
        val frameBytes = frame.size.toLong()
        var spinCount = 0
        while (true) {
            when (sendWindow.tryAcquire(streamIndex, frameBytes)) {
                SendWindowAcquireResult.Acquired -> {
                    return trySendFrame(channel, streamIndex, sendWindow, frameBytes, frame)
                }
                SendWindowAcquireResult.Closed -> return FrameSendResult.Closed
                SendWindowAcquireResult.Wait -> {
                    spinCount = waitForBufferedAmountWindow(spinCount, tuning)
                }
            }
        }
    }

    private fun trySendFrame(
        channel: WebRtcDataChannel,
        channels: List<WebRtcDataChannel>,
        tuning: ChannelTuning,
        frameBytes: Long,
        frame: ByteArray
    ): FrameSendResult? {
        if (channel.state != WebRtcDataChannelState.Open) {
            return FrameSendResult.Closed
        }
        val channelBuffered = channel.bufferedAmount
        val totalBuffered = sumBufferedAmount(channels)
        if (channelBuffered + frameBytes >= tuning.bufferedAmountLimit ||
            totalBuffered + frameBytes >= tuning.totalBufferedAmountLimit
        ) {
            return null
        }
        return if (channel.send(frame)) {
            FrameSendResult.Sent
        } else {
            FrameSendResult.Failed
        }
    }

    private suspend fun trySendFrame(
        channel: WebRtcDataChannel,
        streamIndex: Int,
        sendWindow: StripedSendWindow,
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
        tuning: ChannelTuning
    ): Int {
        return if (spinCount < 8) {
            yield()
            spinCount + 1
        } else {
            kotlinx.coroutines.delay(tuning.bufferedAmountDelayMs)
            0
        }
    }

    private fun sumBufferedAmount(channels: List<WebRtcDataChannel>): Long {
        return channels.sumOf { channel ->
            when (channel.state) {
                WebRtcDataChannelState.Closed -> 0L
                else -> channel.bufferedAmount
            }
        }
    }

    private fun fillRandomBytes(
        random: Random,
        buffer: ByteArray,
        startIndex: Int = 0,
        endIndexExclusive: Int = buffer.size
    ) {
        require(startIndex in 0..endIndexExclusive) { "startIndex out of range" }
        require(endIndexExclusive <= buffer.size) { "endIndexExclusive out of range" }
        random.nextBytes(buffer, startIndex, endIndexExclusive)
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

    private fun resolveLocalDataChannelProfile(): DataChannelProfile {
        if (isRelayConnection) return relayDataChannelProfile
        val localType = PlatformType.name
        return when {
            isWebDataChannelType(localType) -> webDataChannelProfile
            localType.equals("JVM", ignoreCase = true) -> desktopTurboDataChannelProfile
            else -> nativeDataChannelProfile
        }
    }

    private fun resolveDataChannelProfile(): DataChannelProfile {
        if (isRelayConnection) return relayDataChannelProfile
        val localType = PlatformType.name
        val remoteType = resolveRemoteType()
        return when {
            isWebDataChannelType(localType) || isWebDataChannelType(remoteType) -> webDataChannelProfile
            isDesktopTurboDataChannelPair(localType, remoteType) -> desktopTurboDataChannelProfile
            else -> nativeDataChannelProfile
        }
    }

    private fun DataChannelProfile.toTransportCapabilities(platformType: String): TransportCapabilities {
        return TransportCapabilities(
            platformType = platformType,
            profileLabel = label,
            maxStreams = streamCount.coerceIn(minParallelStreams, maxParallelStreams),
            maxChunkPayloadBytes = tuning.chunkSize.toInt().coerceAtLeast(1),
            maxStreamQueueCapacity = streamQueueCapacity.coerceIn(1, maxDataChannelQueueCapacity),
            maxBufferedAmountLimit = tuning.bufferedAmountLimit.coerceAtLeast(1L),
            maxTotalBufferedAmountLimit = tuning.totalBufferedAmountLimit.coerceAtLeast(tuning.bufferedAmountLimit),
            bufferedAmountDelayMs = tuning.bufferedAmountDelayMs.coerceAtLeast(1L),
            maxFrameBytes = maxDataChannelFrameBytes
        )
    }

    private fun sanitizeTransportCapabilities(capabilities: TransportCapabilities): TransportCapabilities {
        val safeFrameBytes = capabilities.maxFrameBytes.coerceIn(minTransportFrameBytes, maxDataChannelFrameBytes)
        val safeChunkBytes = capabilities.maxChunkPayloadBytes.coerceIn(minDataChannelChunkBytes, safeFrameBytes)
        val safeBufferedAmountLimit = capabilities.maxBufferedAmountLimit.coerceIn(
            safeChunkBytes.toLong(),
            maxTransportBufferedAmountBytes
        )
        val safeTotalBufferedAmountLimit = capabilities.maxTotalBufferedAmountLimit.coerceIn(
            safeBufferedAmountLimit,
            maxTransportBufferedAmountBytes
        )
        return capabilities.copy(
            version = capabilities.version.coerceAtLeast(1),
            platformType = capabilities.platformType.ifBlank { "unknown" },
            profileLabel = capabilities.profileLabel.ifBlank { "unknown" },
            maxStreams = capabilities.maxStreams.coerceIn(minParallelStreams, maxParallelStreams),
            maxChunkPayloadBytes = safeChunkBytes,
            maxStreamQueueCapacity = capabilities.maxStreamQueueCapacity.coerceIn(1, maxDataChannelQueueCapacity),
            maxBufferedAmountLimit = safeBufferedAmountLimit,
            maxTotalBufferedAmountLimit = safeTotalBufferedAmountLimit,
            bufferedAmountDelayMs = capabilities.bufferedAmountDelayMs.coerceIn(1L, 20L),
            maxFrameBytes = safeFrameBytes
        )
    }

    private fun buildFallbackTransferPlan(deliveryMode: StreamDeliveryMode): NegotiatedTransferPlan {
        val fallbackProfile = resolveDataChannelProfile()
        val fallbackCapabilities = fallbackProfile.toTransportCapabilities(PlatformType.name)
        return NegotiatedTransferPlan(
            profileLabel = fallbackProfile.label,
            streamCount = fallbackCapabilities.maxStreams.coerceIn(minParallelStreams, maxParallelStreams),
            streamQueueCapacity = fallbackCapabilities.maxStreamQueueCapacity.coerceIn(1, maxDataChannelQueueCapacity),
            tuning = fallbackProfile.tuning,
            frameLimitBytes = fallbackCapabilities.maxFrameBytes.coerceIn(minTransportFrameBytes, maxDataChannelFrameBytes),
            deliveryMode = deliveryMode,
            localCapabilities = fallbackCapabilities,
            remoteCapabilities = null,
            source = "fallback"
        )
    }

    private fun buildNegotiatedTransferPlan(
        localCapabilities: TransportCapabilities,
        remoteCapabilities: TransportCapabilities,
        deliveryMode: StreamDeliveryMode,
        source: String
    ): NegotiatedTransferPlan {
        val frameLimitBytes = minOf(
            maxDataChannelFrameBytes,
            localCapabilities.maxFrameBytes,
            remoteCapabilities.maxFrameBytes
        ).coerceIn(minTransportFrameBytes, maxDataChannelFrameBytes)
        val chunkSize = minOf(
            localCapabilities.maxChunkPayloadBytes,
            remoteCapabilities.maxChunkPayloadBytes,
            frameLimitBytes
        ).coerceIn(minDataChannelChunkBytes, frameLimitBytes)
        val bufferedAmountLimit = minOf(
            localCapabilities.maxBufferedAmountLimit,
            remoteCapabilities.maxBufferedAmountLimit
        ).coerceAtLeast(chunkSize.toLong())
        val totalBufferedAmountLimit = minOf(
            localCapabilities.maxTotalBufferedAmountLimit,
            remoteCapabilities.maxTotalBufferedAmountLimit
        ).coerceAtLeast(bufferedAmountLimit)
        val streamCount = minOf(localCapabilities.maxStreams, remoteCapabilities.maxStreams)
            .coerceIn(minParallelStreams, maxParallelStreams)
        val streamQueueCapacity = minOf(
            localCapabilities.maxStreamQueueCapacity,
            remoteCapabilities.maxStreamQueueCapacity
        ).coerceIn(1, maxDataChannelQueueCapacity)
        val negotiatedProfileLabel = if (
            localCapabilities.profileLabel.equals(remoteCapabilities.profileLabel, ignoreCase = true)
        ) {
            localCapabilities.profileLabel
        } else {
            "${localCapabilities.profileLabel}/${remoteCapabilities.profileLabel}"
        }
        return NegotiatedTransferPlan(
            profileLabel = negotiatedProfileLabel,
            streamCount = streamCount,
            streamQueueCapacity = streamQueueCapacity,
            tuning = ChannelTuning(
                chunkSize = chunkSize.toLong(),
                bufferedAmountLimit = bufferedAmountLimit,
                totalBufferedAmountLimit = totalBufferedAmountLimit,
                bufferedAmountDelayMs = maxOf(
                    localCapabilities.bufferedAmountDelayMs,
                    remoteCapabilities.bufferedAmountDelayMs
                ).coerceAtLeast(1L)
            ),
            frameLimitBytes = frameLimitBytes,
            deliveryMode = deliveryMode,
            localCapabilities = localCapabilities,
            remoteCapabilities = remoteCapabilities,
            source = source
        )
    }

    private fun resolveImmediateTransferPlan(
        deliveryMode: StreamDeliveryMode = resolveStreamDeliveryMode()
    ): NegotiatedTransferPlan {
        val localCapabilities = resolveLocalDataChannelProfile().toTransportCapabilities(PlatformType.name)
        val remoteCapabilities = remoteTransportCapabilities.value
        return if (remoteCapabilities != null) {
            buildNegotiatedTransferPlan(
                localCapabilities = localCapabilities,
                remoteCapabilities = remoteCapabilities,
                deliveryMode = deliveryMode,
                source = "capability"
            )
        } else {
            buildFallbackTransferPlan(deliveryMode)
        }
    }

    private suspend fun awaitRemoteTransportCapabilities(timeoutMs: Long): TransportCapabilities? {
        remoteTransportCapabilities.value?.let { return it }
        return withTimeoutOrNull(timeoutMs) {
            remoteTransportCapabilities.first { it != null }
        }
    }

    private suspend fun resolveNegotiatedTransferPlan(
        generation: Int,
        deliveryMode: StreamDeliveryMode
    ): NegotiatedTransferPlan {
        val localCapabilities = resolveLocalDataChannelProfile().toTransportCapabilities(PlatformType.name)
        val remoteCapabilities = if (generation == connectionGeneration) {
            awaitRemoteTransportCapabilities(transportCapabilityWaitTimeoutMs)
        } else {
            null
        }
        val plan = if (remoteCapabilities != null) {
            buildNegotiatedTransferPlan(
                localCapabilities = localCapabilities,
                remoteCapabilities = remoteCapabilities,
                deliveryMode = deliveryMode,
                source = "capability"
            )
        } else {
            val fallbackPlan = buildFallbackTransferPlan(deliveryMode)
            LogKit.w(
                "Transfer plan fallback: local=${fallbackPlan.localCapabilities.platformType}/${fallbackPlan.localCapabilities.profileLabel} " +
                    "remote=${resolveRemoteType() ?: "unknown"} timeout=${transportCapabilityWaitTimeoutMs}ms " +
                    "streams=${fallbackPlan.streamCount} chunk=${fallbackPlan.tuning.chunkSize} " +
                    "queue=${fallbackPlan.streamQueueCapacity} " +
                    "buffered=${fallbackPlan.tuning.bufferedAmountLimit}/${fallbackPlan.tuning.totalBufferedAmountLimit} " +
                    "delay=${fallbackPlan.tuning.bufferedAmountDelayMs}ms delivery=${deliveryMode.label}"
            )
            fallbackPlan
        }
        logNegotiatedTransferPlan(plan)
        return plan
    }

    private fun logNegotiatedTransferPlan(plan: NegotiatedTransferPlan) {
        val remoteLabel = plan.remoteCapabilities?.let {
            "${it.platformType}/${it.profileLabel}"
        } ?: (resolveRemoteType() ?: "unknown")
        LogKit.i(
            "Negotiated transfer plan: source=${plan.source} profile=${plan.profileLabel} " +
                "delivery=${plan.deliveryMode.label} streams=${plan.streamCount} " +
                "chunk=${plan.tuning.chunkSize} queue=${plan.streamQueueCapacity} " +
                "buffered=${plan.tuning.bufferedAmountLimit}/${plan.tuning.totalBufferedAmountLimit} " +
                "delay=${plan.tuning.bufferedAmountDelayMs}ms frame=${plan.frameLimitBytes} " +
                "local=${plan.localCapabilities.platformType}/${plan.localCapabilities.profileLabel} " +
                "remote=$remoteLabel"
        )
    }

    private fun sendLocalTransportCapabilities(channel: WebRtcDataChannel, generation: Int) {
        if (generation != connectionGeneration) return
        if (channel.state != WebRtcDataChannelState.Open) return
        val capabilities = resolveLocalDataChannelProfile().toTransportCapabilities(PlatformType.name)
        val payload = json.encodeToString(TransportCapabilities.serializer(), capabilities).encodeToByteArray()
        if (channel.send(wrapFrame(frameTransport, payload))) {
            LogKit.i(
                "Transport capabilities send: platform=${capabilities.platformType} profile=${capabilities.profileLabel} " +
                    "streams=${capabilities.maxStreams} chunk=${capabilities.maxChunkPayloadBytes} " +
                    "queue=${capabilities.maxStreamQueueCapacity} " +
                    "buffered=${capabilities.maxBufferedAmountLimit}/${capabilities.maxTotalBufferedAmountLimit} " +
                    "delay=${capabilities.bufferedAmountDelayMs}ms frame=${capabilities.maxFrameBytes}"
            )
        } else {
            LogKit.w(
                "Transport capabilities send failed: platform=${capabilities.platformType} profile=${capabilities.profileLabel} " +
                    "state=${channel.state} buffered=${channel.bufferedAmount}"
            )
        }
    }

    private fun resolveTuning(): ChannelTuning = resolveImmediateTransferPlan().tuning

    private fun resolveTuningMode(): String = resolveImmediateTransferPlan().profileLabel

    private fun isDesktopTurboDataChannelPair(localType: String?, remoteType: String?): Boolean {
        return localType.equals("JVM", true) && remoteType.equals("JVM", true)
    }

    private fun isWebDataChannelType(type: String?): Boolean {
        return type.equals("JS", true)
    }

    private fun resolveChunkPayloadSize(
        tuning: ChannelTuning,
        transferId: String,
        striped: Boolean,
        frameLimitBytes: Int = maxDataChannelFrameBytes
    ): Int {
        val requested = tuning.chunkSize.toInt().coerceAtLeast(1)
        val safeFrameLimitBytes = frameLimitBytes.coerceIn(1, maxDataChannelFrameBytes)
        val overhead = if (striped) {
            val transferIdBytes = transferId.encodeToByteArray().size
            1 + 1 + 1 + transferIdBytes + 1 + 8
        } else {
            1
        }
        val maxPayload = (safeFrameLimitBytes - overhead).coerceAtLeast(1)
        val actual = requested.coerceAtMost(maxPayload)
        if (actual < requested) {
            LogKit.i(
                "DataChannel chunk capped: transferId=$transferId striped=$striped " +
                    "requested=$requested actual=$actual overhead=$overhead limit=$safeFrameLimitBytes"
            )
        }
        return actual
    }

    private fun resolveRemoteType(): String? {
        remoteTransportCapabilities.value?.platformType?.takeIf { it.isNotBlank() }?.let { return it }
        val remoteId = activeRemoteId ?: currentConfig?.remoteDeviceId
        if (remoteId.isNullOrBlank()) return null
        return _availablePeers.value.firstOrNull { it.id == remoteId }?.type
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

    private fun updateRelayDetection() {
        if (remoteIceCandidates.isEmpty()) return
        val hasNonRelay = remoteIceCandidates.any { !it.isRelay() }
        val wasRelay = isRelayConnection
        isRelayConnection = !hasNonRelay
        if (isRelayConnection != wasRelay) {
            LogKit.i("Relay detection updated: isRelay=$isRelayConnection candidates=${remoteIceCandidates.size}")
        }
    }

    @OptIn(ExperimentalTime::class)
    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
}

internal data class SpeedSnapshot(
    val instantBytesPerSec: Long,
    val averageBytesPerSec: Long,
    val elapsedMs: Long
)

internal class SpeedTracker(private val nowMs: () -> Long) {
    private var startedAt: Long? = null
    private var baseBytes: Long = 0L
    private var lastBytes: Long = 0L
    private var lastTime: Long = 0L

    fun start(initialBytes: Long = 0L) {
        val now = nowMs()
        val safeInitialBytes = initialBytes.coerceAtLeast(0L)
        startedAt = now
        baseBytes = safeInitialBytes
        lastTime = now
        lastBytes = safeInitialBytes
    }

    fun update(totalBytes: Long): SpeedSnapshot {
        val baseline = startedAt
        if (baseline == null) {
            start(totalBytes)
            return snapshot(totalBytes)
        }
        val now = nowMs()
        val elapsedSinceLast = (now - lastTime).coerceAtLeast(1L)
        val safeTotalBytes = totalBytes.coerceAtLeast(baseBytes)
        val delta = (safeTotalBytes - lastBytes).coerceAtLeast(0L)
        val instant = delta * 1000L / elapsedSinceLast
        lastTime = now
        lastBytes = safeTotalBytes
        return snapshot(safeTotalBytes, now, instant)
    }

    fun snapshot(totalBytes: Long = lastBytes): SpeedSnapshot {
        val safeTotalBytes = totalBytes.coerceAtLeast(baseBytes)
        val baseline = startedAt ?: return SpeedSnapshot(0L, 0L, 0L)
        return snapshot(safeTotalBytes, nowMs(), 0L, baseline)
    }

    private fun snapshot(
        totalBytes: Long,
        now: Long = nowMs(),
        instantBytesPerSec: Long = 0L,
        baseline: Long = startedAt ?: now
    ): SpeedSnapshot {
        val elapsed = (now - baseline).coerceAtLeast(0L)
        val averageBytes = (totalBytes - baseBytes).coerceAtLeast(0L)
        val average = if (elapsed > 0L) {
            averageBytes * 1000L / elapsed
        } else {
            0L
        }
        return SpeedSnapshot(
            instantBytesPerSec = instantBytesPerSec.coerceAtLeast(0L),
            averageBytesPerSec = average.coerceAtLeast(0L),
            elapsedMs = elapsed
        )
    }
}
