package app.filemanager.service.webrtc

import app.filemanager.PlatformType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.randomString
import app.filemanager.extensions.formatFileSize
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.getSocketDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class WebRtcTestConfig(
    val wssUrl: String,
    val roomId: String,
    val localDeviceId: String,
    val remoteDeviceId: String,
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
    val errorMessage: String? = null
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

class WebRtcTestController(private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private val receiveOrder = ArrayDeque<String>()
    private val receiveTransfers = mutableMapOf<String, ReceiveTransferState>()
    private val pendingReceiveBytes = mutableMapOf<String, Long>()
    private val inboundStreamChannels = mutableMapOf<String, MutableList<WebRtcDataChannel>>()
    private val loggedTransferProgress = mutableMapOf<String, Int>()
    private val receiveMutex = Mutex()
    private val activeChannels = mutableSetOf<WebRtcDataChannel>()
    private val maxConcurrentFiles = 3
    private val minParallelStreams = 1
    private val maxParallelStreams = 4
    private val streamOpenTimeoutMs = 8000L
    private val streamQueueCapacity = 1
    private val controlLabel = "control"
    private val legacyLabel = "file"
    private val streamLabelPrefix = "file:"
    private val sendSemaphore = Semaphore(maxConcurrentFiles)
    private val frameKeepAlive: Byte = 0
    private val frameMeta: Byte = 1
    private val frameChunk: Byte = 2
    private val performanceTuning = ChannelTuning(
        chunkSize = 128 * 1024L,
        bufferedAmountLimit = 4 * 1024 * 1024L,
        totalBufferedAmountLimit = 16 * 1024 * 1024L,
        bufferedAmountDelayMs = 2L
    )
    private val safeTuning = ChannelTuning(
        chunkSize = 64 * 1024L,
        bufferedAmountLimit = 2 * 1024 * 1024L,
        totalBufferedAmountLimit = 4 * 1024 * 1024L,
        bufferedAmountDelayMs = 5L
    )
    private val maxDataChannelFrameBytes = 256 * 1024

    private var peerConnection: WebRtcPeerConnection? = null
    private var controlChannel: WebRtcDataChannel? = null
    private var legacyChannel: WebRtcDataChannel? = null
    private var signalingClient: WebRtcSignalingClient? = null
    private var signalingJob: Job? = null
    private var sendJob: Job? = null
    private var sendScope: CoroutineScope? = null
    private var currentConfig: WebRtcTestConfig? = null
    private var isOfferer = false
    private var started = false
    private var activeRemoteId: String? = null
    private var connectionGeneration: Int = 0
    private var reconnectAttempts: Int = 0
    private var reconnectJob: Job? = null
    private var keepAliveJob: Job? = null
    private var manualDisconnect: Boolean = false

    private data class ChannelTuning(
        val chunkSize: Long,
        val bufferedAmountLimit: Long,
        val totalBufferedAmountLimit: Long,
        val bufferedAmountDelayMs: Long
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
        val streamIndex: Int
    )

    private data class OutgoingChunk(
        val offset: Long,
        val data: ByteArray
    )

    private enum class FrameSendResult {
        Sent,
        Closed,
        Failed
    }

    private data class ReceiveTransferState(
        val id: String,
        val name: String,
        val totalBytes: Long,
        val tracker: SpeedTracker,
        val striped: Boolean,
        var receivedBytes: Long = 0L,
        val mutex: Mutex = Mutex()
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

    fun connect(config: WebRtcTestConfig) {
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
                "local=${config.localDeviceId} remote=${config.remoteDeviceId} unreliable=${config.unreliableMode}"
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

    private fun setupPeerConnection(config: WebRtcTestConfig) {
        val pc = WebRtcPeerConnection()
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
        loggedTransferProgress.clear()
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
        val pc = peerConnection ?: return
        val control = controlChannel
        if (control == null || control.state != WebRtcDataChannelState.Open || generation != connectionGeneration) {
            _lastError.value = "控制通道未就绪"
            return
        }

        val transferId = 12.randomString(includeSpecial = false)
        val tracker = SpeedTracker(::nowMs)
        val lock = Mutex()
        val tuning = resolveTuning()
        val chunkSize = resolveChunkPayloadSize(
            tuning = tuning,
            transferId = transferId,
            striped = true
        )
        val streamCount = resolveStreamCount()
        val ordered = !config.unreliableMode
        val maxRetransmits = if (config.unreliableMode) 0 else null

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

        val channels = createStreamChannels(
            pc = pc,
            transferId = transferId,
            streamCount = streamCount,
            ordered = ordered,
            maxRetransmits = maxRetransmits,
            generation = generation
        )
        if (channels.isEmpty()) {
            markTransferFailed(transferId, "创建数据通道失败")
            return
        }
        val openChannels = awaitChannelsOpen(channels, streamOpenTimeoutMs)
        LogKit.i(
            "Stream channels ready: transferId=$transferId requested=$streamCount open=${openChannels.size}"
        )
        if (openChannels.size < minParallelStreams) {
            closeChannels(channels)
            markTransferFailed(transferId, "数据通道未打开")
            return
        }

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
            closeChannels(channels)
            markTransferFailed(transferId, "发送文件信息失败")
            return
        }

        logTransferMeta(TransferDirection.Send, meta)

        if (file.size == 0L) {
            closeChannels(channels)
            markTransferCompleted(transferId, 0L)
            return
        }

        try {
            val sentBytes = sendStripedTransfer(
                transferId = transferId,
                name = file.name,
                totalBytes = file.size,
                channels = openChannels,
                tuning = tuning,
                generation = generation,
                tracker = tracker,
                lock = lock
            ) { emit ->
                val chunks = FileUtils.readFileChunks(file.path, chunkSize.toLong())
                chunks.collect { result ->
                    if (result.isFailure) {
                        throw IllegalStateException("读取文件失败")
                    }
                    val (index, data) = result.getOrNull() ?: return@collect
                    val offset = index * chunkSize.toLong()
                    emit(offset, data)
                }
            }
            if (sentBytes >= file.size) {
                awaitStreamChannelsDrained(transferId, openChannels, tuning)
                markTransferCompleted(transferId, sentBytes)
            }
        } catch (e: Throwable) {
            if (_transfers.value[transferId]?.status != TransferStatus.Failed) {
                markTransferFailed(transferId, e.message ?: "发送失败")
            }
        } finally {
            closeChannels(channels)
        }
    }

    private suspend fun sendRandomPayloadParallel(sizeBytes: Long, generation: Int) {
        val config = currentConfig ?: return
        val pc = peerConnection ?: return
        val control = controlChannel
        if (control == null || control.state != WebRtcDataChannelState.Open || generation != connectionGeneration) {
            _lastError.value = "控制通道未就绪"
            return
        }

        val transferId = 12.randomString(includeSpecial = false)
        val tracker = SpeedTracker(::nowMs)
        val lock = Mutex()
        val tuning = resolveTuning()
        val chunkSize = resolveChunkPayloadSize(
            tuning = tuning,
            transferId = transferId,
            striped = true
        )
        val streamCount = resolveStreamCount()
        val ordered = !config.unreliableMode
        val maxRetransmits = if (config.unreliableMode) 0 else null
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

        val channels = createStreamChannels(
            pc = pc,
            transferId = transferId,
            streamCount = streamCount,
            ordered = ordered,
            maxRetransmits = maxRetransmits,
            generation = generation
        )
        if (channels.isEmpty()) {
            markTransferFailed(transferId, "创建数据通道失败")
            return
        }
        val openChannels = awaitChannelsOpen(channels, streamOpenTimeoutMs)
        LogKit.i(
            "Stream channels ready: transferId=$transferId requested=$streamCount open=${openChannels.size}"
        )
        if (openChannels.size < minParallelStreams) {
            closeChannels(channels)
            markTransferFailed(transferId, "数据通道未打开")
            return
        }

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
            closeChannels(channels)
            markTransferFailed(transferId, "发送文件信息失败")
            return
        }

        logTransferMeta(TransferDirection.Send, meta)

        if (sizeBytes == 0L) {
            closeChannels(channels)
            markTransferCompleted(transferId, 0L)
            return
        }

        try {
            val random = Random.Default
            val sentBytes = sendStripedTransfer(
                transferId = transferId,
                name = "随机数据 $displaySize",
                totalBytes = sizeBytes,
                channels = openChannels,
                tuning = tuning,
                generation = generation,
                tracker = tracker,
                lock = lock
            ) { emit ->
                var sent = 0L
                while (sent < sizeBytes) {
                    val remaining = sizeBytes - sent
                    val chunkBytes = min(chunkSize.toLong(), remaining).toInt()
                    val payload = ByteArray(chunkBytes)
                    random.nextBytes(payload)
                    emit(sent, payload)
                    sent += chunkBytes
                }
            }
            if (sentBytes >= sizeBytes) {
                awaitStreamChannelsDrained(transferId, openChannels, tuning)
                markTransferCompleted(transferId, sentBytes)
            }
        } catch (e: Throwable) {
            if (_transfers.value[transferId]?.status != TransferStatus.Failed) {
                markTransferFailed(transferId, e.message ?: "发送失败")
            }
        } finally {
            closeChannels(channels)
        }
    }

    private suspend fun sendStripedTransfer(
        transferId: String,
        name: String,
        totalBytes: Long,
        channels: List<WebRtcDataChannel>,
        tuning: ChannelTuning,
        generation: Int,
        tracker: SpeedTracker,
        lock: Mutex,
        chunkProducer: suspend (suspend (Long, ByteArray) -> Unit) -> Unit
    ): Long = coroutineScope {
        var sentBytes = 0L
        val admissionMutex = Mutex()
        val queues = channels.map { Channel<OutgoingChunk>(streamQueueCapacity) }
        val workers = channels.mapIndexed { index, channel ->
            launch(Dispatchers.Default) {
                for (chunk in queues[index]) {
                    if (generation != connectionGeneration) {
                        throw IllegalStateException("连接已重置")
                    }
                    val payload = WebRtcChunkCodec.encode(
                        transferId = transferId,
                        streamIndex = index,
                        offset = chunk.offset,
                        payload = chunk.data
                    )
                    val frame = wrapFrame(frameChunk, payload)
                    when (
                        sendFrameWithBackpressure(
                            channel = channel,
                            channels = channels,
                            tuning = tuning,
                            frame = frame,
                            gate = admissionMutex
                        )
                    ) {
                        FrameSendResult.Sent -> Unit
                        FrameSendResult.Closed -> {
                            LogKit.w(
                                "Striped channel closed: transferId=$transferId stream=$index offset=${chunk.offset} " +
                                    "chunk=${chunk.data.size} frame=${frame.size} state=${channel.state} " +
                                    "buffered=${channel.bufferedAmount} totalBuffered=${sumBufferedAmount(channels)} " +
                                    "pc=${_connectionStatus.value}"
                            )
                            throw IllegalStateException("数据通道已关闭")
                        }
                        FrameSendResult.Failed -> {
                            LogKit.w(
                                "Striped send failed: transferId=$transferId stream=$index offset=${chunk.offset} " +
                                    "chunk=${chunk.data.size} frame=${frame.size} state=${channel.state} " +
                                    "buffered=${channel.bufferedAmount} totalBuffered=${sumBufferedAmount(channels)} " +
                                    "pc=${_connectionStatus.value}"
                            )
                            throw IllegalStateException("发送数据失败")
                        }
                    }
                    val (currentBytes, speed) = lock.withLock {
                        sentBytes += chunk.data.size
                        val rate = tracker.update(sentBytes)
                        sentBytes to rate
                    }
                    updateTransfer(
                        TransferProgress(
                            id = transferId,
                            name = name,
                            totalBytes = totalBytes,
                            transferredBytes = currentBytes,
                            speedBytesPerSec = speed,
                            direction = TransferDirection.Send,
                            status = TransferStatus.InProgress
                        )
                    )
                }
            }
        }
        var nextStream = 0
        try {
            chunkProducer { offset, data ->
                val index = nextStream
                nextStream = (nextStream + 1) % queues.size
                queues[index].send(OutgoingChunk(offset, data))
            }
        } finally {
            queues.forEach { it.close() }
        }
        workers.forEach { it.join() }
        sentBytes
    }

    private fun resolveStreamCount(): Int {
        val preferred = if (shouldUseSafeDataChannelMode()) minParallelStreams else maxParallelStreams
        return preferred.coerceIn(minParallelStreams, maxParallelStreams)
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
    ): List<WebRtcDataChannel> {
        val openChannels = mutableListOf<WebRtcDataChannel>()
        for (channel in channels) {
            val opened = awaitChannelOpen(channel, timeoutMs)
            if (opened) {
                openChannels.add(channel)
            }
        }
        return openChannels
    }

    private suspend fun awaitChannelOpen(
        channel: WebRtcDataChannel,
        timeoutMs: Long
    ): Boolean {
        if (channel.state == WebRtcDataChannelState.Open) return true
        val opened = withTimeoutOrNull(timeoutMs) {
            channel.onOpen.first()
            true
        } ?: false
        return opened && channel.state == WebRtcDataChannelState.Open
    }

    private fun closeChannels(channels: List<WebRtcDataChannel>) {
        channels.forEach { channel ->
            runCatching { channel.close() }
        }
    }

    private suspend fun awaitStreamChannelsDrained(
        transferId: String,
        channels: List<WebRtcDataChannel>,
        tuning: ChannelTuning,
        timeoutMs: Long = 15000L
    ): Boolean {
        val pollDelayMs = tuning.bufferedAmountDelayMs.coerceAtLeast(5L)
        val deadline = nowMs() + timeoutMs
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
                        "channels=$channelStates"
                )
                return false
            }
            kotlinx.coroutines.delay(pollDelayMs)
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

        logTransferMeta(TransferDirection.Send, meta)

        if (file.size == 0L) {
            markTransferCompleted(transferId, 0L)
            return
        }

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
                val speed = tracker.update(sentBytes)
                updateTransfer(
                    TransferProgress(
                        id = transferId,
                        name = file.name,
                        totalBytes = file.size,
                        transferredBytes = sentBytes,
                        speedBytesPerSec = speed,
                        direction = TransferDirection.Send,
                        status = TransferStatus.InProgress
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
        logTransferMeta(TransferDirection.Send, meta)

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
            val speed = tracker.update(sentBytes)
            updateTransfer(
                TransferProgress(
                    id = transferId,
                    name = "随机数据 $displaySize",
                    totalBytes = sizeBytes,
                    transferredBytes = sentBytes,
                    speedBytesPerSec = speed,
                    direction = TransferDirection.Send,
                    status = TransferStatus.InProgress
                )
            )
        }

        markTransferCompleted(transferId, sentBytes)
    }

    private fun attachDataChannel(channel: WebRtcDataChannel, generation: Int, origin: ChannelOrigin) {
        val channelLabel = channel.label
        val role = resolveChannelRole(channelLabel)
        if (role == ChannelRole.Control) {
            if (controlChannel != null && controlChannel != channel) {
                LogKit.w("Duplicate control channel ignored: label=$channelLabel")
                runCatching { channel.close() }
                return
            }
            controlChannel = channel
        } else if (role == ChannelRole.Legacy) {
            legacyChannel = channel
        } else if (role == ChannelRole.Stream && origin == ChannelOrigin.Remote) {
            val info = parseStreamLabel(channelLabel)
            if (info != null) {
                inboundStreamChannels.getOrPut(info.transferId) { mutableListOf() }.add(channel)
            }
        }
        activeChannels.add(channel)
        LogKit.i("DataChannel attached: label=$channelLabel role=$role origin=$origin state=${channel.state}")
        channel.onOpen.onEach {
            if (generation != connectionGeneration) return@onEach
            val tuning = resolveTuning()
            LogKit.i(
                "DataChannel open: label=$channelLabel role=$role buffered=${channel.bufferedAmount}"
            )
            if (role == ChannelRole.Control || (role == ChannelRole.Legacy && controlChannel == null)) {
                LogKit.i(
                    "DataChannel tuning: chunk=${tuning.chunkSize} " +
                        "bufferedLimit=${tuning.bufferedAmountLimit} " +
                        "totalBufferedLimit=${tuning.totalBufferedAmountLimit} " +
                        "delay=${tuning.bufferedAmountDelayMs}ms " +
                        "mode=${if (shouldUseSafeDataChannelMode()) "safe" else "performance"} " +
                        "local=${PlatformType.name} remote=${resolveRemoteType() ?: "unknown"}"
                )
                reconnectAttempts = 0
                _connectionStatus.value = WebRtcConnectionStatus.Connected
                startKeepAlive(channel, generation)
            }
        }.launchIn(scope)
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
                handleStreamClosed(channelLabel)
            }
            LogKit.w(
                "DataChannel closed: label=$channelLabel role=$role buffered=${channel.bufferedAmount} " +
                    "pc=${_connectionStatus.value} remote=${activeRemoteId ?: currentConfig?.remoteDeviceId}"
            )
            if (role == ChannelRole.Control || (role == ChannelRole.Legacy && controlChannel == null)) {
                _connectionStatus.value = WebRtcConnectionStatus.Disconnected
                stopKeepAlive()
                scheduleReconnect("DataChannel closed")
            }
        }.launchIn(scope)
        channel.onMessage.onEach { data ->
            if (generation != connectionGeneration) return@onEach
            handleIncomingData(data, role, channelLabel)
        }.launchIn(scope)
    }

    private suspend fun handleIncomingData(payload: ByteArray, role: ChannelRole, label: String) {
        if (payload.isEmpty()) return
        val type = payload[0]
        when (type) {
            frameKeepAlive -> return
            frameMeta -> handleMetaFrame(payload)
            frameChunk -> handleChunkFrame(payload, role, label)
        }
    }

    private suspend fun handleMetaFrame(payload: ByteArray) {
        val body = payload.copyOfRange(1, payload.size)
        val meta = runCatching {
            json.decodeFromString(FileMeta.serializer(), body.decodeToString())
        }.getOrNull() ?: return
        val state = receiveMutex.withLock {
            if (receiveTransfers.containsKey(meta.id)) {
                return@withLock null
            }
            val tracker = SpeedTracker(::nowMs)
            val striped = meta.streams != null
            val pending = pendingReceiveBytes.remove(meta.id) ?: 0L
            val receivedBytes = pending.coerceAtMost(meta.size)
            val newState = ReceiveTransferState(
                id = meta.id,
                name = meta.name,
                totalBytes = meta.size,
                tracker = tracker,
                striped = striped,
                receivedBytes = receivedBytes
            )
            receiveTransfers[meta.id] = newState
            if (!striped) {
                receiveOrder.add(meta.id)
            }
            newState
        } ?: return
        val (receivedBytes, speed) = state.mutex.withLock {
            val rate = state.tracker.update(state.receivedBytes)
            state.receivedBytes to rate
        }
        logTransferMeta(TransferDirection.Receive, meta, pendingBytes = receivedBytes)
        updateTransfer(
            TransferProgress(
                id = meta.id,
                name = meta.name,
                totalBytes = meta.size,
                transferredBytes = receivedBytes,
                speedBytesPerSec = speed,
                direction = TransferDirection.Receive,
                status = TransferStatus.InProgress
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

    private suspend fun handleChunkFrame(payload: ByteArray, role: ChannelRole, label: String) {
        val body = payload.copyOfRange(1, payload.size)
        val decoded = WebRtcChunkCodec.decode(body)
        val knownTransfer = if (decoded != null) {
            receiveMutex.withLock {
                receiveTransfers.containsKey(decoded.transferId) || pendingReceiveBytes.containsKey(decoded.transferId)
            }
        } else {
            false
        }
        if (decoded != null && (role == ChannelRole.Stream || knownTransfer)) {
            handleStripedChunk(decoded)
            return
        }
        if (role == ChannelRole.Stream) {
            LogKit.w("Striped chunk decode failed: label=$label")
            return
        }
        handleLegacyChunk(body.size)
    }

    private suspend fun handleStripedChunk(chunk: WebRtcChunkCodec.DecodedChunk) {
        val state = receiveMutex.withLock { receiveTransfers[chunk.transferId] }
        if (state == null) {
            receiveMutex.withLock {
                val pending = pendingReceiveBytes[chunk.transferId] ?: 0L
                pendingReceiveBytes[chunk.transferId] = pending + chunk.payload.size
            }
            return
        }
        val (receivedBytes, speed) = state.mutex.withLock {
            state.receivedBytes += chunk.payload.size
            val rate = state.tracker.update(state.receivedBytes)
            state.receivedBytes to rate
        }
        updateTransfer(
            TransferProgress(
                id = state.id,
                name = state.name,
                totalBytes = state.totalBytes,
                transferredBytes = receivedBytes,
                speedBytesPerSec = speed,
                direction = TransferDirection.Receive,
                status = TransferStatus.InProgress
            )
        )
        if (receivedBytes >= state.totalBytes) {
            markTransferCompleted(state.id, receivedBytes)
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
        val (receivedBytes, speed) = state.mutex.withLock {
            state.receivedBytes += bodySize
            val rate = state.tracker.update(state.receivedBytes)
            state.receivedBytes to rate
        }
        updateTransfer(
            TransferProgress(
                id = state.id,
                name = state.name,
                totalBytes = state.totalBytes,
                transferredBytes = receivedBytes,
                speedBytesPerSec = speed,
                direction = TransferDirection.Receive,
                status = TransferStatus.InProgress
            )
        )
        if (receivedBytes >= state.totalBytes) {
            markTransferCompleted(state.id, receivedBytes)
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
        return StreamLabelInfo(transferId = transferId, streamIndex = streamIndex)
    }

    private suspend fun handleStreamClosed(label: String) {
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
                scope.launch {
                    runCatching {
                        peerConnection?.addIceCandidate(
                            WebRtcIceCandidate(
                                sdpMid = candidate.sdpMid,
                                sdpMLineIndex = candidate.sdpMLineIndex,
                                candidate = candidate.candidate
                            )
                        )
                    }.onFailure { error ->
                        LogKit.w("添加 ICE 失败: ${error.message}")
                    }
                }
            }

            "peer-left" -> {
                message.from?.id?.let { fromId ->
                    updatePeers(config.localDeviceId, listOf(SignalingDevice(id = fromId)), removeOnly = true)
                    if (fromId == activeRemoteId || fromId == config.remoteDeviceId) {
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
        activeRemoteId = remoteId
        if (config.remoteDeviceId != remoteId) {
            currentConfig = config.copy(remoteDeviceId = remoteId)
        }
        isOfferer = remoteId.isNotBlank() && config.localDeviceId < remoteId
        if (emitSuggestion) {
            _suggestedRemoteId.value = remoteId
        }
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
                    if (current.none { it.id == peer.id }) current.add(peer)
                }
            }
            else -> {
                current.clear()
                current.addAll(filtered.distinctBy { it.id })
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
        val channels = activeChannels.toList()
        val pc = peerConnection
        controlChannel = null
        legacyChannel = null
        peerConnection = null
        activeChannels.clear()
        inboundStreamChannels.clear()
        receiveOrder.clear()
        receiveTransfers.clear()
        pendingReceiveBytes.clear()
        loggedTransferProgress.clear()
        channels.forEach { channel -> runCatching { channel.close() } }
        pc?.close()
        connectionGeneration += 1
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

    private fun updateTransfer(progress: TransferProgress) {
        _transfers.update { current ->
            current + (progress.id to progress)
        }
        logTransferProgress(progress)
    }

    private fun markTransferCompleted(id: String, bytes: Long) {
        val current = _transfers.value[id] ?: return
        val completed = current.copy(
            transferredBytes = bytes,
            speedBytesPerSec = current.speedBytesPerSec,
            status = TransferStatus.Completed
        )
        updateTransfer(completed)
        clearLoggedTransferProgress(completed)
        val totalText = completed.totalBytes.formatFileSize()
        LogKit.i(
            "Transfer completed: id=${completed.id} name=${completed.name} direction=${completed.direction} " +
                "bytes=${completed.transferredBytes}/${completed.totalBytes}(${totalText}) " +
                "speed=${completed.speedBytesPerSec.formatFileSize()}/s"
        )
    }

    private fun markTransferFailed(id: String, reason: String) {
        val current = _transfers.value[id]
        if (current != null) {
            val failed = current.copy(
                status = TransferStatus.Failed,
                errorMessage = reason
            )
            updateTransfer(failed)
            clearLoggedTransferProgress(failed)
            LogKit.e(
                "Transfer failed: id=${failed.id} name=${failed.name} direction=${failed.direction} " +
                    "bytes=${failed.transferredBytes}/${failed.totalBytes} reason=$reason"
            )
        } else {
            LogKit.e("Transfer failed: id=$id reason=$reason")
        }
        _lastError.value = reason
    }

    private fun logTransferMeta(
        direction: TransferDirection,
        meta: FileMeta,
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
            "Transfer ${directionLabel(direction)} meta: id=${meta.id} name=${meta.name} " +
                "size=${meta.size}(${meta.size.formatFileSize()}) mime=$mime " +
                "streams=$streams chunk=$chunkSize mode=$mode$pendingSuffix"
        )
    }

    private fun logTransferProgress(progress: TransferProgress) {
        if (progress.status != TransferStatus.InProgress) return
        if (progress.transferredBytes <= 0L || progress.totalBytes <= 0L) return
        val key = transferLogKey(progress)
        val cappedBytes = progress.transferredBytes.coerceAtMost(progress.totalBytes)
        val percent = ((cappedBytes * 100) / progress.totalBytes).toInt().coerceIn(0, 100)
        val bucket = (percent / 10) * 10
        val lastBucket = loggedTransferProgress[key]
        if (lastBucket != null && bucket <= lastBucket) return
        loggedTransferProgress[key] = bucket
        LogKit.d(
            "Transfer progress: id=${progress.id} name=${progress.name} direction=${progress.direction} " +
                "bytes=${progress.transferredBytes}/${progress.totalBytes} percent=$percent " +
                "speed=${progress.speedBytesPerSec.formatFileSize()}/s"
        )
    }

    private fun clearLoggedTransferProgress(progress: TransferProgress) {
        loggedTransferProgress.remove(transferLogKey(progress))
    }

    private fun transferLogKey(progress: TransferProgress): String {
        return "${progress.direction}:${progress.id}"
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

    private suspend fun sendFrameWithBackpressure(
        channel: WebRtcDataChannel,
        channels: List<WebRtcDataChannel>,
        tuning: ChannelTuning,
        frame: ByteArray,
        gate: Mutex? = null
    ): FrameSendResult {
        val frameBytes = frame.size.toLong()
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
            kotlinx.coroutines.delay(tuning.bufferedAmountDelayMs)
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

    private fun sumBufferedAmount(channels: List<WebRtcDataChannel>): Long {
        return channels.sumOf { channel ->
            when (channel.state) {
                WebRtcDataChannelState.Closed -> 0L
                else -> channel.bufferedAmount
            }
        }
    }

    private fun resolveTuning(): ChannelTuning {
        return if (shouldUseSafeDataChannelMode()) safeTuning else performanceTuning
    }

    private fun shouldUseSafeDataChannelMode(): Boolean {
        val localType = PlatformType.name
        val remoteType = resolveRemoteType()
        return remoteType.isNullOrBlank() ||
            isSafeDataChannelType(localType) ||
            isSafeDataChannelType(remoteType)
    }

    private fun isSafeDataChannelType(type: String?): Boolean {
        return type.equals("Android", true) ||
            type.equals("IOS", true) ||
            type.equals("JS", true)
    }

    private fun resolveChunkPayloadSize(
        tuning: ChannelTuning,
        transferId: String,
        striped: Boolean
    ): Int {
        val requested = tuning.chunkSize.toInt().coerceAtLeast(1)
        val overhead = if (striped) {
            val transferIdBytes = transferId.encodeToByteArray().size
            1 + 1 + 1 + transferIdBytes + 1 + 8
        } else {
            1
        }
        val maxPayload = (maxDataChannelFrameBytes - overhead).coerceAtLeast(1)
        val actual = requested.coerceAtMost(maxPayload)
        if (actual < requested) {
            LogKit.i(
                "DataChannel chunk capped: transferId=$transferId striped=$striped " +
                    "requested=$requested actual=$actual overhead=$overhead limit=$maxDataChannelFrameBytes"
            )
        }
        return actual
    }

    private fun resolveRemoteType(): String? {
        val remoteId = activeRemoteId ?: currentConfig?.remoteDeviceId
        if (remoteId.isNullOrBlank()) return null
        return _availablePeers.value.firstOrNull { it.id == remoteId }?.type
    }

    private fun resolveLocalDevice(config: WebRtcTestConfig): SignalingDevice {
        val device = runCatching { getSocketDevice() }.getOrNull()
        return device?.toSignalingDevice(overriddenId = config.localDeviceId)
            ?: SignalingDevice(id = config.localDeviceId)
    }

    @OptIn(ExperimentalTime::class)
    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
}

internal class SpeedTracker(private val nowMs: () -> Long) {
    private var lastBytes: Long = 0
    private var lastTime: Long = nowMs()

    fun update(totalBytes: Long): Long {
        val now = nowMs()
        val elapsed = (now - lastTime).coerceAtLeast(1)
        val delta = (totalBytes - lastBytes).coerceAtLeast(0)
        lastTime = now
        lastBytes = totalBytes
        return (delta * 1000L / elapsed)
    }
}
