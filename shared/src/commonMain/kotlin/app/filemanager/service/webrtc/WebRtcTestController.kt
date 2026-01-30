package app.filemanager.service.webrtc

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.randomString
import app.filemanager.extensions.formatFileSize
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.getSocketDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    val mime: String? = null
)

class WebRtcTestController(private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private val transferTrackers = mutableMapOf<String, SpeedTracker>()
    private val receiveOrder = ArrayDeque<String>()
    private val frameMeta: Byte = 1
    private val frameChunk: Byte = 2
    private val chunkSize = 256 * 1024L
    private val bufferedAmountLimit = 16 * 1024 * 1024L
    private val bufferedAmountDelayMs = 2L

    private var peerConnection: WebRtcPeerConnection? = null
    private var dataChannel: WebRtcDataChannel? = null
    private var signalingClient: WebRtcSignalingClient? = null
    private var signalingJob: Job? = null
    private var currentConfig: WebRtcTestConfig? = null
    private var isOfferer = false
    private var started = false
    private var activeRemoteId: String? = null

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
        disconnect()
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

        _connectionStatus.value = WebRtcConnectionStatus.Connecting
        isOfferer = config.remoteDeviceId.isNotBlank() && config.localDeviceId < config.remoteDeviceId
        started = false
        activeRemoteId = config.remoteDeviceId.takeIf { it.isNotBlank() }

        val pc = WebRtcPeerConnection()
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
            attachDataChannel(channel)
        }.launchIn(scope)

        pc.onConnectionStateChange.onEach { state ->
            _connectionStatus.value = when (state) {
                WebRtcPeerConnectionState.New,
                WebRtcPeerConnectionState.Connecting -> WebRtcConnectionStatus.Connecting
                WebRtcPeerConnectionState.Connected -> WebRtcConnectionStatus.Connected
                WebRtcPeerConnectionState.Disconnected -> WebRtcConnectionStatus.Disconnected
                WebRtcPeerConnectionState.Failed -> WebRtcConnectionStatus.Error
                WebRtcPeerConnectionState.Closed -> WebRtcConnectionStatus.Disconnected
            }
        }.launchIn(scope)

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
        signalingJob?.cancel()
        signalingJob = null
        val client = signalingClient
        val channel = dataChannel
        val pc = peerConnection
        signalingClient = null
        dataChannel = null
        peerConnection = null
        scope.launch {
            client?.close()
        }
        channel?.close()
        pc?.close()
        receiveOrder.clear()
        transferTrackers.clear()
        _transfers.value = emptyMap()
        _lastError.value = null
        currentConfig = null
        started = false
        activeRemoteId = null
        _availablePeers.value = emptyList()
        _suggestedRemoteId.value = null
        _connectionStatus.value = WebRtcConnectionStatus.Idle
    }

    fun sendFiles(files: List<FileSimpleInfo>) {
        if (files.isEmpty()) return
        val channel = dataChannel
        if (channel == null || channel.state != WebRtcDataChannelState.Open) {
            _lastError.value = "数据通道未打开"
            return
        }

        scope.launch(Dispatchers.Default) {
            files.forEach { file ->
                sendFile(channel, file)
            }
        }
    }

    fun sendRandomData(sizeBytes: Long) {
        if (sizeBytes <= 0L) return
        val channel = dataChannel
        if (channel == null || channel.state != WebRtcDataChannelState.Open) {
            _lastError.value = "数据通道未打开"
            return
        }

        scope.launch(Dispatchers.Default) {
            sendRandomPayload(channel, sizeBytes)
        }
    }

    private suspend fun sendFile(channel: WebRtcDataChannel, file: FileSimpleInfo) {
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
        transferTrackers[transferId] = tracker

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
            return
        }

        if (file.size == 0L) {
            markTransferCompleted(transferId, 0L)
            return
        }

        var sentBytes = 0L
        val chunks = FileUtils.readFileChunks(file.path, chunkSize)
        try {
            chunks.collect { result ->
                if (result.isFailure) {
                    markTransferFailed(transferId, "读取文件失败")
                    throw IllegalStateException("读取文件失败")
                }
                val (_, data) = result.getOrNull() ?: return@collect
                waitForBufferedAmount(channel)
                if (channel.state != WebRtcDataChannelState.Open) {
                    markTransferFailed(transferId, "数据通道已关闭")
                    throw IllegalStateException("数据通道已关闭")
                }
                if (!channel.send(wrapFrame(frameChunk, data))) {
                    markTransferFailed(transferId, "发送数据失败")
                    throw IllegalStateException("发送数据失败")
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

    private suspend fun sendRandomPayload(channel: WebRtcDataChannel, sizeBytes: Long) {
        val transferId = 12.randomString(includeSpecial = false)
        val tracker = SpeedTracker(::nowMs)
        transferTrackers[transferId] = tracker
        val random = Random.Default
        val buffer = ByteArray(chunkSize.toInt())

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

        var sentBytes = 0L
        while (sentBytes < sizeBytes) {
            val remaining = sizeBytes - sentBytes
            val chunkBytes = min(chunkSize, remaining).toInt()
            val payload = if (chunkBytes == buffer.size) {
                random.nextBytes(buffer)
                buffer
            } else {
                val tail = ByteArray(chunkBytes)
                random.nextBytes(tail)
                tail
            }
            waitForBufferedAmount(channel)
            if (channel.state != WebRtcDataChannelState.Open) {
                markTransferFailed(transferId, "数据通道已关闭")
                return
            }
            if (!channel.send(wrapFrame(frameChunk, payload))) {
                markTransferFailed(transferId, "发送数据失败")
                return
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

    private fun attachDataChannel(channel: WebRtcDataChannel) {
        dataChannel = channel
        channel.onOpen.onEach {
            _connectionStatus.value = WebRtcConnectionStatus.Connected
        }.launchIn(scope)
        channel.onClose.onEach {
            _connectionStatus.value = WebRtcConnectionStatus.Disconnected
        }.launchIn(scope)
        channel.onMessage.onEach { data ->
            handleIncomingData(data)
        }.launchIn(scope)
    }

    private fun handleIncomingData(payload: ByteArray) {
        if (payload.isEmpty()) return
        val type = payload[0]
        when (type) {
            frameMeta -> {
                val body = payload.copyOfRange(1, payload.size)
                val meta = runCatching {
                    json.decodeFromString(FileMeta.serializer(), body.decodeToString())
                }.getOrNull() ?: return
                transferTrackers[meta.id] = SpeedTracker(::nowMs)
                receiveOrder.add(meta.id)
                updateTransfer(
                    TransferProgress(
                        id = meta.id,
                        name = meta.name,
                        totalBytes = meta.size,
                        transferredBytes = 0L,
                        speedBytesPerSec = 0L,
                        direction = TransferDirection.Receive,
                        status = TransferStatus.InProgress
                    )
                )
                if (meta.size == 0L) {
                    markTransferCompleted(meta.id, 0L)
                    receiveOrder.remove(meta.id)
                }
            }

            frameChunk -> {
                val bodySize = payload.size - 1
                if (bodySize <= 0) return
                val currentId = receiveOrder.firstOrNull() ?: return
                val current = _transfers.value[currentId] ?: return
                val receivedBytes = current.transferredBytes + bodySize
                val speed = transferTrackers[currentId]?.update(receivedBytes) ?: 0L
                updateTransfer(
                    current.copy(
                        transferredBytes = receivedBytes,
                        speedBytesPerSec = speed,
                        status = TransferStatus.InProgress
                    )
                )
                if (receivedBytes >= current.totalBytes) {
                    markTransferCompleted(currentId, receivedBytes)
                    if (receiveOrder.isNotEmpty()) {
                        receiveOrder.removeFirst()
                    }
                }
            }
        }
    }

    private fun handleSignal(message: SignalingMessage) {
        val config = currentConfig ?: return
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
        val useUnreliable = config.unreliableMode
        val channel = pc.createDataChannel(
            label = "file",
            ordered = !useUnreliable,
            maxRetransmits = if (useUnreliable) 0 else null
        )
        if (channel != null) {
            attachDataChannel(channel)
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
            LogKit.w("发送信令失败: ${error.message}")
        }
    }

    private fun updateTransfer(progress: TransferProgress) {
        _transfers.update { current ->
            current + (progress.id to progress)
        }
    }

    private fun markTransferCompleted(id: String, bytes: Long) {
        val current = _transfers.value[id] ?: return
        updateTransfer(
            current.copy(
                transferredBytes = bytes,
                speedBytesPerSec = current.speedBytesPerSec,
                status = TransferStatus.Completed
            )
        )
    }

    private fun markTransferFailed(id: String, reason: String) {
        val current = _transfers.value[id]
        if (current != null) {
            updateTransfer(
                current.copy(
                    status = TransferStatus.Failed,
                    errorMessage = reason
                )
            )
        }
        _lastError.value = reason
    }

    private fun wrapFrame(type: Byte, payload: ByteArray): ByteArray {
        val buffer = ByteArray(payload.size + 1)
        buffer[0] = type
        payload.copyInto(buffer, 1)
        return buffer
    }

    private suspend fun waitForBufferedAmount(channel: WebRtcDataChannel) {
        while (channel.state == WebRtcDataChannelState.Open &&
            channel.bufferedAmount > bufferedAmountLimit
        ) {
            kotlinx.coroutines.delay(bufferedAmountDelayMs)
        }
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
