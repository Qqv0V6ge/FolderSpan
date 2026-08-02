package com.folderspan.service.webrtc.controller.core

import com.folderspan.PlatformType
import com.folderspan.createSettings
import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.extensions.formatFileSize
import com.folderspan.getSocketDevice
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.WebRtcRoomConnectionProbeClient
import com.folderspan.service.webrtc.models.*
import com.folderspan.service.webrtc.signaling.*
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.security.constantTimeTextEquals
import com.folderspan.security.ContainedDestination
import com.folderspan.security.secureRandomToken
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils.KEY_DEVICE_ID
import com.folderspan.utils.SettingsUtils.KEY_DEVICE_NAME
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.atomicfu.locks.reentrantLock
import kotlinx.atomicfu.locks.withLock as withReentrantLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndUpdate
import kotlin.concurrent.atomics.update
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

private const val MIN_SIGNALING_SESSION_ID_LENGTH = 22
private const val MAX_SIGNALING_SESSION_ID_LENGTH = 128
private const val MAX_AVAILABLE_PEERS = 256
private const val MAX_PEER_SESSIONS = 64
private const val MIN_SIGNALING_REQUEST_ID_LENGTH = 22
private const val MAX_SIGNALING_REQUEST_ID_LENGTH = 128

private fun isValidPeerConnectionNegotiationId(value: String?): Boolean {
    if (value == null) return false
    return value.length in MIN_SIGNALING_REQUEST_ID_LENGTH..MAX_SIGNALING_REQUEST_ID_LENGTH &&
        value.encodeToByteArray().size <= MAX_SIGNALING_REQUEST_ID_LENGTH
}

data class WebRtcPeerSessionSummary(
    val peer: SignalingDevice,
    val status: WebRtcConnectionStatus,
    val displayStatus: WebRtcPeerSessionDisplayStatus,
    val isOfferer: Boolean,
    val isSelectedTarget: Boolean,
    val isPreferredPeer: Boolean,
    val isAwaitingApproval: Boolean
)

data class WebRtcConnectRequestOwner(
    val signalingContextEpoch: Long,
    val localSignalingSessionId: String,
    val remoteId: String,
    val remoteSignalingSessionId: String,
    val requestId: String,
)

data class WebRtcConnectRequestEvent(
    val peer: SignalingDevice,
    val roomId: String,
    val owner: WebRtcConnectRequestOwner,
    val replacedExistingAuthorization: Boolean = false,
)

internal fun buildWebRtcTransferProgressId(peerId: String, transferId: String): String {
    return "$peerId::$transferId"
}

internal fun buildWebRtcTransferProgressId(
    peerId: String,
    transferId: String,
    generation: Int,
    sessionInstanceId: String,
): String {
    return "$peerId::$generation::$sessionInstanceId::$transferId"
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

internal fun shouldResetApprovalOnInboundConnectRequest(
    isConnected: Boolean,
    isSameAuthorizedRemoteSession: Boolean = true,
): Boolean {
    return !isConnected || !isSameAuthorizedRemoteSession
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

internal data class WebRtcSessionBoundAccessToken(
    val remoteId: String,
    val signalingSessionId: String,
    val token: String,
    val owner: WebRtcPeerAccessTokenOwner? = null,
)

internal data class WebRtcPeerAccessTokenOwner(
    val remoteId: String,
    val generation: Int,
    val sessionInstanceId: String,
    val authorizationEpoch: Long,
    val contextEpoch: Long,
)

internal data class WebRtcPeerAccessTokenLease(
    val owner: WebRtcPeerAccessTokenOwner,
    val token: String,
)

@OptIn(ExperimentalAtomicApi::class)
internal class WebRtcFilePublishLease(
    val remoteId: String,
    val generation: Int,
    val sessionInstanceId: String,
    val fileStreamAuthorizationEpoch: Long,
    val peerAccessTokenOwner: WebRtcPeerAccessTokenOwner?,
) {
    private val released = AtomicBoolean(false)

    internal fun markReleased(): Boolean = released.compareAndSet(false, true)
}

private data class AuthorizedPeerSessionBinding(
    val remoteId: String,
    val remoteSignalingSessionId: String,
    val sessionInstanceId: String,
    val contextEpoch: Long,
)

internal data class WebRtcSignalingContextSnapshot(
    val contextEpoch: Long,
    val localSignalingSessionId: String,
    val client: WebRtcRoomConnectionProbeClient?,
)

private data class PeerSessionLifecycleState(
    val generation: Int = 0,
    val fileStreamAuthorizationEpoch: Long = 0L,
    val peerAccessTokenAuthorizationEpoch: Long = 0L,
    val activeFilePublishReservations: Int = 0,
    val activeDataPlaneSendReservations: Int = 0,
    val dataPlaneClosing: Boolean = false,
)

private data class PeerConnectionOwner(
    val generation: Int,
    val peerConnection: WebRtcPeerConnection,
    val negotiationId: String,
)

internal data class RetiredPeerConnectionLifecycle(
    val closedGeneration: Int,
    val nextGeneration: Int,
    val fileStreamOwner: MultiPeerWebRtcControllerCore.FileStreamTransferControlOwner,
    val peerAccessTokenOwner: WebRtcPeerAccessTokenOwner,
)

internal data class RetiredPeerConnectionResources(
    val lifecycle: RetiredPeerConnectionLifecycle,
    val peerConnection: WebRtcPeerConnection?,
    val channels: List<WebRtcDataChannel>,
)

internal data class KeepAliveInstallResult(
    val installed: Boolean,
    val previousJob: Job?,
)

internal enum class ActiveChannelClaimResult {
    Accepted,
    Duplicate,
    Stale,
}

internal data class ActiveChannelReleaseResult(
    val removed: Boolean,
    val ownedRole: Boolean,
    val closedPrimaryChannel: Boolean = false,
)

internal data class ActiveChannelClaimOutcome(
    val result: ActiveChannelClaimResult,
    val supersededChannels: List<WebRtcDataChannel> = emptyList(),
    val retiredFileStreamOwner:
        MultiPeerWebRtcControllerCore.FileStreamTransferControlOwner? = null,
)

internal enum class RemoteIceCandidateAdmissionStatus {
    Accepted,
    LimitExceeded,
    Stale,
}

internal data class RemoteIceCandidateAdmission(
    val status: RemoteIceCandidateAdmissionStatus,
    val relayChanged: Boolean = false,
    val isRelay: Boolean = false,
    val candidateCount: Int = 0,
)

internal data class PendingPeerConnectionCloseRequest(
    val reason: String,
    val expectedGeneration: Int,
    val expectedPeerConnection: WebRtcPeerConnection?,
)

internal fun matchesWebRtcSessionBoundAccessToken(
    binding: WebRtcSessionBoundAccessToken?,
    remoteId: String,
    signalingSessionId: String,
    presentedToken: String,
    expectedOwner: WebRtcPeerAccessTokenOwner? = null,
): Boolean {
    if (
        binding == null ||
        remoteId.isBlank() ||
        signalingSessionId.isBlank() ||
        presentedToken.isBlank() ||
        binding.remoteId != remoteId ||
        binding.signalingSessionId != signalingSessionId ||
        (expectedOwner != null && binding.owner != expectedOwner)
    ) {
        return false
    }
    return constantTimeTextEquals(binding.token, presentedToken)
}

internal fun matchesWebRtcTransferOwner(
    ownerRemoteId: String,
    ownerGeneration: Int,
    remoteId: String,
    generation: Int,
): Boolean {
    return ownerRemoteId == remoteId && ownerGeneration == generation
}

internal data class WebRtcFileStreamTransferKey(
    val remoteId: String,
    val generation: Int,
    val transferId: String,
    val sessionInstanceId: String = "",
)

internal data class WebRtcFileStreamControlResultWaiterKey(
    val transfer: WebRtcFileStreamTransferKey,
    val resultType: WebRtcFileStreamControlType,
)

/*
 * 退役记录到期或达到容量时只能从“按 ID 拒绝”升级为“整代拒绝”，绝不能重新进入允许状态。
 * 只有明确的 session/generation 清理可以解除整代拒绝；因此活跃 generation 内的 TTL 到期仍为 fail-closed。
 */
internal class WebRtcTransferIdTombstoneRegistry(
    private val ttlMs: Long = NetworkSecurityDefaults.networkWork.maxDurationMs,
    private val maxRecordsPerSession: Int =
        NetworkSecurityDefaults.networkWork.maxRetainedEvents,
    private val maxRecords: Int =
        NetworkSecurityDefaults.networkWork.maxPeerSessions *
            NetworkSecurityDefaults.networkWork.maxRetainedEvents,
    private val maxSaturatedSessions: Int =
        NetworkSecurityDefaults.networkWork.maxPeerSessions *
            NetworkSecurityDefaults.networkWork.maxPendingActions,
) {
    private data class SessionKey(
        val remoteId: String,
        val generation: Int,
        val sessionInstanceId: String,
    )

    private val expiresAtByTransfer = linkedMapOf<WebRtcFileStreamTransferKey, Long>()
    private val saturatedSessions = mutableSetOf<SessionKey>()
    private var globallySaturated = false

    init {
        require(ttlMs > 0L)
        require(maxRecordsPerSession > 0)
        require(maxRecords > 0)
        require(maxSaturatedSessions > 0)
    }

    val size: Int
        get() = expiresAtByTransfer.size

    fun contains(key: WebRtcFileStreamTransferKey, nowMs: Long): Boolean {
        saturateExpiredSessions(nowMs)
        return globallySaturated ||
            key.sessionKey() in saturatedSessions ||
            key in expiresAtByTransfer
    }

    fun retire(key: WebRtcFileStreamTransferKey, nowMs: Long) {
        saturateExpiredSessions(nowMs)
        if (globallySaturated || key.sessionKey() in saturatedSessions) return
        expiresAtByTransfer.remove(key)
        val sessionKey = key.sessionKey()
        val nextSessionSize = expiresAtByTransfer.keys.count { candidate ->
            candidate.sessionKey() == sessionKey
        } + 1
        if (
            nextSessionSize >= maxRecordsPerSession ||
            expiresAtByTransfer.size + 1 >= maxRecords
        ) {
            saturate(sessionKey)
            return
        }
        expiresAtByTransfer[key] = safeDeadline(nowMs)
    }

    fun clearSession(
        remoteId: String,
        generation: Int? = null,
        sessionInstanceId: String? = null,
    ) {
        expiresAtByTransfer.keys.removeAll { key ->
            key.remoteId == remoteId &&
                (generation == null || key.generation == generation) &&
                (sessionInstanceId == null || key.sessionInstanceId == sessionInstanceId)
        }
        saturatedSessions.removeAll { key ->
            key.remoteId == remoteId &&
                (generation == null || key.generation == generation) &&
                (sessionInstanceId == null || key.sessionInstanceId == sessionInstanceId)
        }
    }

    fun clear() {
        expiresAtByTransfer.clear()
        saturatedSessions.clear()
        globallySaturated = false
    }

    private fun saturateExpiredSessions(nowMs: Long) {
        val expiredSessions = expiresAtByTransfer
            .filterValues { expiresAt -> expiresAt <= nowMs }
            .keys
            .mapTo(mutableSetOf()) { key -> key.sessionKey() }
        expiredSessions.forEach(::saturate)
    }

    private fun saturate(sessionKey: SessionKey) {
        expiresAtByTransfer.keys.removeAll { key -> key.sessionKey() == sessionKey }
        if (!saturatedSessions.add(sessionKey)) return
        if (saturatedSessions.size > maxSaturatedSessions) {
            expiresAtByTransfer.clear()
            saturatedSessions.clear()
            globallySaturated = true
        }
    }

    private fun safeDeadline(nowMs: Long): Long {
        return if (nowMs > Long.MAX_VALUE - ttlMs) Long.MAX_VALUE else nowMs + ttlMs
    }

    private fun WebRtcFileStreamTransferKey.sessionKey(): SessionKey {
        return SessionKey(
            remoteId = remoteId,
            generation = generation,
            sessionInstanceId = sessionInstanceId,
        )
    }
}

/*
 * 协商 ID 的退役范围必须覆盖 PeerSession 实例替换。否则同一远端信令会话在
 * manual disconnect -> reconnect 后可以把旧 offer 重放给新 PeerConnection。
 * 这里使用不可回退的饱和状态：容量耗尽时拒绝该信令会话（或全部会话），
 * 而不是清空墓碑后重新接受旧 ID。
 */
@OptIn(ExperimentalAtomicApi::class)
private class WebRtcNegotiationIdTombstoneRegistry(
    private val maxRecordsPerSession: Int =
        NetworkSecurityDefaults.networkWork.maxRetainedEvents,
    private val maxSessions: Int =
        NetworkSecurityDefaults.networkWork.maxPeerSessions *
            NetworkSecurityDefaults.networkWork.maxPendingActions,
) {
    private data class SessionKey(
        val remoteId: String,
        val remoteSignalingSessionId: String,
    )

    private data class State(
        val idsBySession: Map<SessionKey, Set<String>> = emptyMap(),
        val saturatedSessions: Set<SessionKey> = emptySet(),
        val globallySaturated: Boolean = false,
    )

    private val state = AtomicReference(State())

    init {
        require(maxRecordsPerSession > 0)
        require(maxSessions > 0)
    }

    fun contains(
        remoteId: String,
        remoteSignalingSessionId: String,
        negotiationId: String,
    ): Boolean {
        val current = state.load()
        val key = SessionKey(remoteId, remoteSignalingSessionId)
        return current.globallySaturated ||
            key in current.saturatedSessions ||
            negotiationId in current.idsBySession[key].orEmpty()
    }

    fun isSaturated(
        remoteId: String,
        remoteSignalingSessionId: String,
    ): Boolean {
        val current = state.load()
        val key = SessionKey(remoteId, remoteSignalingSessionId)
        return current.globallySaturated || key in current.saturatedSessions
    }

    fun retire(
        remoteId: String,
        remoteSignalingSessionId: String,
        negotiationId: String,
    ) {
        val key = SessionKey(remoteId, remoteSignalingSessionId)
        while (true) {
            val current = state.load()
            if (
                current.globallySaturated ||
                key in current.saturatedSessions ||
                negotiationId in current.idsBySession[key].orEmpty()
            ) {
                return
            }
            val existingIds = current.idsBySession[key].orEmpty()
            val next = when {
                existingIds.size >= maxRecordsPerSession - 1 -> {
                    val saturated = current.saturatedSessions + key
                    if (saturated.size > maxSessions) {
                        State(globallySaturated = true)
                    } else {
                        current.copy(
                            idsBySession = current.idsBySession - key,
                            saturatedSessions = saturated,
                        )
                    }
                }

                key !in current.idsBySession &&
                    current.idsBySession.size + current.saturatedSessions.size >= maxSessions -> {
                    State(globallySaturated = true)
                }

                else -> current.copy(
                    idsBySession = current.idsBySession +
                        (key to (existingIds + negotiationId)),
                )
            }
            if (state.compareAndSet(current, next)) return
        }
    }
}

internal data class WebRtcDeviceRpcRequestKey(
    val requestId: String,
    val remoteId: String,
    val generation: Int,
    val sessionInstanceId: String,
    val method: WebRtcDeviceRpcMethod,
)

internal data class WebRtcCopyProgressRequestKey(
    val requestId: String,
    val remoteId: String,
    val generation: Int,
    val sessionInstanceId: String,
    val authorizationEpoch: Long = 0L,
    val contextEpoch: Long = 0L,
)

internal class PendingWebRtcDeviceRpcRequest(
    val key: WebRtcDeviceRpcRequestKey,
    val deferred: CompletableDeferred<WebRtcDeviceRpcEnvelope> = CompletableDeferred(),
)

internal class WebRtcPeerAccessTokenDeliveryStore {
    private data class Delivery(
        val owner: WebRtcPeerAccessTokenOwner?,
        val token: String,
    )

    private val pendingTokens = mutableMapOf<String, Delivery>()

    fun issue(peerId: String, token: String): Boolean {
        if (peerId.isBlank() || token.isBlank()) return false
        pendingTokens[peerId] = Delivery(owner = null, token = token)
        return true
    }

    fun issue(owner: WebRtcPeerAccessTokenOwner, token: String): Boolean {
        if (owner.remoteId.isBlank() || token.isBlank()) return false
        pendingTokens[owner.remoteId] = Delivery(owner = owner, token = token)
        return true
    }

    fun consume(peerId: String): String? = pendingTokens.remove(peerId)?.token

    fun consume(owner: WebRtcPeerAccessTokenOwner): String? {
        val delivery = pendingTokens[owner.remoteId] ?: return null
        if (delivery.owner != owner) return null
        return pendingTokens.remove(owner.remoteId)?.token
    }

    fun remove(peerId: String) {
        pendingTokens.remove(peerId)
    }

    fun clear() {
        pendingTokens.clear()
    }
}

internal fun canAllocatePeerConnection(activeConnections: Int, limit: Int): Boolean {
    return activeConnections in 0 until limit
}

internal fun shouldRetainRemoteIceCandidate(currentCount: Int, limit: Int): Boolean {
    return currentCount in 0 until limit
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

    fun requestCleanup(path: String) {}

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
    ): Result<Boolean> = FileUtils.writeBytes(
        path = path,
        fileSize = fileSize,
        data = data,
        offset = offset,
    )
}

@OptIn(ExperimentalAtomicApi::class)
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

    internal data class InboundStreamChannelBinding(
        val channel: WebRtcDataChannel,
        val transferId: String,
        val ownerGeneration: Int,
        var receiveTransferState: ReceiveTransferState?,
    )

    internal data class ReceiveTransferState(
        val progressId: String,
        val rawTransferId: String,
        val ownerGeneration: Int,
        val name: String,
        val totalBytes: Long,
        val tracker: SpeedTracker,
        val striped: Boolean,
        val incomingFileTarget: IncomingFileTarget? = null,
        val transferControlState: FileStreamTransferControlState? = null,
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
        val transferControlState: FileStreamTransferControlState? = null,
        val ownerGeneration: Int? = null,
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

        fun requestCleanup() {
            writer.requestCleanup(finalPath)
        }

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

    internal data class FileStreamTransferControlOwner(
        val remoteId: String,
        val sessionInstanceId: String,
        val generation: Int,
        val authorizationEpoch: Long,
    )

    internal class FileStreamTransferControlState(
        val transferId: String,
        val remoteId: String,
        val sessionInstanceId: String,
        val generation: Int,
        val authorizationEpoch: Long,
        val peerAccessTokenOwner: WebRtcPeerAccessTokenOwner?,
        val locallyIssuedAuthToken: String?,
        val peerIssuedAuthToken: String?,
        val direction: TransferDirection,
        val localSendsPayload: Boolean,
        val ownerChannel: WebRtcDataChannel?,
        private val ownerSession: PeerSession?,
    ) {
        val ownerKey = WebRtcFileStreamTransferKey(
            remoteId = remoteId,
            generation = generation,
            transferId = transferId,
            sessionInstanceId = sessionInstanceId,
        )
        val cleanupOwner = FileStreamTransferControlOwner(
            remoteId = remoteId,
            sessionInstanceId = sessionInstanceId,
            generation = generation,
            authorizationEpoch = authorizationEpoch,
        )
        val mutex = Mutex()
        private val retiredState = AtomicInt(0)
        var paused: Boolean = false
        var cancelled: Boolean = false
        var cancelReason: String = "任务已取消"
        // 仅在 fileStreamTransferControlMutex 下读取或写入。
        var incomingMetadataClaimed: Boolean = false

        fun markRetiredAtomically() {
            val session = ownerSession
            if (session == null) {
                retiredState.store(1)
            } else {
                session.withConnectionLifecycleOperation {
                    retiredState.store(1)
                }
            }
        }

        fun isRetired(): Boolean = retiredState.load() != 0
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

    @OptIn(ExperimentalAtomicApi::class)
    internal inner class PeerSession(initialPeer: SignalingDevice) {
        var peer: SignalingDevice = initialPeer
        val sessionInstanceId: String = secureRandomToken(16)
        private val lifecycleState = AtomicReference(PeerSessionLifecycleState())
        val fileStreamAuthorizationEpoch: Long
            get() = lifecycleState.load().fileStreamAuthorizationEpoch
        val peerAccessTokenAuthorizationEpoch: Long
            get() = lifecycleState.load().peerAccessTokenAuthorizationEpoch
        var remoteSignalingSessionId: String? = null
        var status: WebRtcConnectionStatus = WebRtcConnectionStatus.Idle
        var isOfferer: Boolean = false
        var connectRequested: Boolean = false
        var manualDisconnect: Boolean = false
        var started: Boolean = false
        var generation: Int
            get() = lifecycleState.load().generation
            set(value) {
                lifecycleState.update { current ->
                    current.copy(generation = value)
                }
            }
        private val receiveStateGenerationState = AtomicInt(generation)
        internal var receiveStateGeneration: Int
            get() = receiveStateGenerationState.load()
            set(value) {
                receiveStateGenerationState.store(value)
            }
        var keepAliveJob: Job? = null
        var keepAliveGeneration: Int? = null
        private val connectionLifecycleOperation = reentrantLock()
        private val peerConnectionOwner = AtomicReference<PeerConnectionOwner?>(null)
        private var controlClaimedGeneration: Int? = null
        private var pendingConnectionCloseRequest: PendingPeerConnectionCloseRequest? = null
        val peerConnection: WebRtcPeerConnection?
            get() = peerConnectionOwner.load()?.peerConnection
        var peerConnectionState: WebRtcPeerConnectionState? = null
        var controlChannel: WebRtcDataChannel? = null
        var legacyChannel: WebRtcDataChannel? = null
        var payloadChannel: WebRtcDataChannel? = null
        val activeChannels = mutableSetOf<WebRtcDataChannel>()
        val activeChannelGenerations = mutableMapOf<WebRtcDataChannel, Int>()
        val inboundStreamChannels =
            mutableMapOf<String, MutableList<InboundStreamChannelBinding>>()
        internal val receiveTransfers = mutableMapOf<String, ReceiveTransferState>()
        val pendingIncomingFileTargets = mutableMapOf<String, IncomingFileTarget>()
        internal val pendingStripedRanges = mutableMapOf<String, ReceivedByteRangeTracker>()
        internal val receiveTransferBudget = WebRtcReceiveTransferBudget()
        internal val receiveDeadlines = WebRtcReceiveDeadlineRegistry()
        internal var receiveStateCleanupJob: Job? = null
        internal var receiveStateCleanupGeneration: Int? = null
        internal val remoteRequestedSendBudget = WebRtcReceiveTransferBudget()
        internal var remoteRequestedSendBudgetGeneration: Int = generation
        internal val ownerBoundRpcJobs =
            mutableMapOf<WebRtcPeerAccessTokenOwner, MutableSet<Job>>()
        internal val ownerBoundRpcJobMutex = Mutex()
        val receiveOrder = ArrayDeque<String>()
        val receiveMutex = Mutex()
        val receiveStateResetMutex = Mutex()
        val sendSemaphore = Semaphore(maxConcurrentOutgoingTransfers)
        val outgoingTransferMutex = Mutex()
        var activeOutgoingTransferCount: Int = 0
        private val remoteTransportCapabilitiesState =
            AtomicReference<WebRtcTransportCapabilities?>(null)
        internal var remoteTransportCapabilities: WebRtcTransportCapabilities?
            get() = remoteTransportCapabilitiesState.load()
            private set(value) {
                remoteTransportCapabilitiesState.store(value)
            }
        val remoteIceCandidates = mutableListOf<WebRtcIceCandidate>()
        private val relayConnectionState = AtomicBoolean(false)
        var isRelayConnection: Boolean
            get() = relayConnectionState.load()
            private set(value) {
                relayConnectionState.store(value)
            }

        val remoteId: String
            get() = peer.id

        internal fun <T> withConnectionLifecycleOperation(block: () -> T): T {
            return connectionLifecycleOperation.withReentrantLock(block)
        }

        fun isConnectionGenerationActive(expectedGeneration: Int): Boolean {
            val lifecycle = lifecycleState.load()
            return lifecycle.generation == expectedGeneration &&
                !lifecycle.dataPlaneClosing
        }

        private fun markDataPlaneClosing(expectedGeneration: Int): Boolean {
            while (true) {
                val current = lifecycleState.load()
                if (current.generation != expectedGeneration) return false
                if (current.dataPlaneClosing) return true
                if (
                    lifecycleState.compareAndSet(
                        current,
                        current.copy(dataPlaneClosing = true),
                    )
                ) {
                    return true
                }
            }
        }

        fun primaryChannel(): WebRtcDataChannel? {
            return withConnectionLifecycleOperation {
                val lifecycle = lifecycleState.load()
                if (lifecycle.dataPlaneClosing) {
                    return@withConnectionLifecycleOperation null
                }
                controlChannel?.takeIf { it.state == WebRtcDataChannelState.Open }
                    ?: legacyChannel?.takeIf {
                        controlClaimedGeneration != lifecycle.generation &&
                            it.state == WebRtcDataChannelState.Open
                    }
            }
        }

        fun isConnected(): Boolean {
            return status == WebRtcConnectionStatus.Connected && primaryChannel() != null
        }

        fun peerAccessTokenOwner(): WebRtcPeerAccessTokenOwner {
            val lifecycle = lifecycleState.load()
            return WebRtcPeerAccessTokenOwner(
                remoteId = remoteId,
                generation = lifecycle.generation,
                sessionInstanceId = sessionInstanceId,
                authorizationEpoch = lifecycle.peerAccessTokenAuthorizationEpoch,
                contextEpoch = peerAccessTokenContextEpoch,
            )
        }

        fun retirePeerAccessTokenOwner(
            expectedOwner: WebRtcPeerAccessTokenOwner? = null,
        ): WebRtcPeerAccessTokenOwner? {
            while (true) {
                val retired = lifecycleState.load()
                if (
                    expectedOwner != null &&
                    (
                        expectedOwner.remoteId != remoteId ||
                            expectedOwner.generation != retired.generation ||
                            expectedOwner.sessionInstanceId != sessionInstanceId ||
                            expectedOwner.authorizationEpoch !=
                                retired.peerAccessTokenAuthorizationEpoch ||
                            expectedOwner.contextEpoch != peerAccessTokenContextEpoch
                        )
                ) {
                    return null
                }
                check(retired.peerAccessTokenAuthorizationEpoch < Long.MAX_VALUE) {
                    "WebRTC 对端访问令牌授权代次已耗尽"
                }
                val next = retired.copy(
                    peerAccessTokenAuthorizationEpoch =
                        retired.peerAccessTokenAuthorizationEpoch + 1L,
                )
                if (lifecycleState.compareAndSet(retired, next)) {
                    return WebRtcPeerAccessTokenOwner(
                        remoteId = remoteId,
                        generation = retired.generation,
                        sessionInstanceId = sessionInstanceId,
                        authorizationEpoch = retired.peerAccessTokenAuthorizationEpoch,
                        contextEpoch = peerAccessTokenContextEpoch,
                    )
                }
            }
        }

        private fun retireFileStreamTransferOwnerLocked():
            FileStreamTransferControlOwner {
            val retired = lifecycleState.fetchAndUpdate { current ->
                check(current.fileStreamAuthorizationEpoch < Long.MAX_VALUE) {
                    "WebRTC 文件流授权代次已耗尽"
                }
                current.copy(
                    fileStreamAuthorizationEpoch =
                        current.fileStreamAuthorizationEpoch + 1L,
                )
            }
            return FileStreamTransferControlOwner(
                remoteId = remoteId,
                sessionInstanceId = sessionInstanceId,
                generation = retired.generation,
                authorizationEpoch = retired.fileStreamAuthorizationEpoch,
            )
        }

        fun retireFileStreamTransferOwner(): FileStreamTransferControlOwner {
            return withConnectionLifecycleOperation {
                retireFileStreamTransferOwnerLocked()
            }
        }

        fun retireConnectionLifecycle(
            expectedGeneration: Int? = null,
        ): RetiredPeerConnectionLifecycle? {
            while (true) {
                val retired = lifecycleState.load()
                if (
                    expectedGeneration != null &&
                    retired.generation != expectedGeneration
                ) {
                    return null
                }
                check(retired.generation < Int.MAX_VALUE) {
                    "WebRTC 连接代际已耗尽"
                }
                check(retired.fileStreamAuthorizationEpoch < Long.MAX_VALUE) {
                    "WebRTC 文件流授权代次已耗尽"
                }
                check(retired.peerAccessTokenAuthorizationEpoch < Long.MAX_VALUE) {
                    "WebRTC 对端访问令牌授权代次已耗尽"
                }
                val next = retired.copy(
                    generation = retired.generation + 1,
                    fileStreamAuthorizationEpoch =
                        retired.fileStreamAuthorizationEpoch + 1L,
                    peerAccessTokenAuthorizationEpoch =
                        retired.peerAccessTokenAuthorizationEpoch + 1L,
                    activeFilePublishReservations = 0,
                    activeDataPlaneSendReservations = 0,
                    dataPlaneClosing = false,
                )
                if (lifecycleState.compareAndSet(retired, next)) {
                    return RetiredPeerConnectionLifecycle(
                        closedGeneration = retired.generation,
                        nextGeneration = next.generation,
                        fileStreamOwner = FileStreamTransferControlOwner(
                            remoteId = remoteId,
                            sessionInstanceId = sessionInstanceId,
                            generation = retired.generation,
                            authorizationEpoch = retired.fileStreamAuthorizationEpoch,
                        ),
                        peerAccessTokenOwner = WebRtcPeerAccessTokenOwner(
                            remoteId = remoteId,
                            generation = retired.generation,
                            sessionInstanceId = sessionInstanceId,
                            authorizationEpoch = retired.peerAccessTokenAuthorizationEpoch,
                            contextEpoch = peerAccessTokenContextEpoch,
                        ),
                    )
                }
            }
        }

        private fun ownsPrimaryChannelLocked(
            expectedGeneration: Int,
            channel: WebRtcDataChannel?,
        ): Boolean {
            return channel != null &&
                (
                    controlChannel === channel ||
                        (
                            controlClaimedGeneration != expectedGeneration &&
                                controlChannel == null &&
                                legacyChannel === channel
                            )
                    )
        }

        private fun isFileStreamTransferControlCurrentLocked(
            lifecycle: PeerSessionLifecycleState,
            expectedGeneration: Int,
            control: FileStreamTransferControlState,
        ): Boolean {
            val ownerChannel = control.ownerChannel
            val tokenOwner = control.peerAccessTokenOwner
            val hasAmbiguousTokenProof =
                control.locallyIssuedAuthToken != null &&
                    control.peerIssuedAuthToken != null
            val tokenOwnerMatches = tokenOwner == null ||
                (
                    tokenOwner.remoteId == remoteId &&
                        tokenOwner.sessionInstanceId == sessionInstanceId &&
                        tokenOwner.generation == lifecycle.generation &&
                        tokenOwner.authorizationEpoch ==
                            lifecycle.peerAccessTokenAuthorizationEpoch &&
                        tokenOwner.contextEpoch == peerAccessTokenContextEpoch
                    )
            val locallyIssuedProofMatches =
                control.locallyIssuedAuthToken == null ||
                    (
                        tokenOwner != null &&
                            matchesWebRtcSessionBoundAccessToken(
                                binding = issuedPeerAccessTokens[remoteId],
                                remoteId = remoteId,
                                signalingSessionId = activeSignalingSessionId,
                                presentedToken = control.locallyIssuedAuthToken,
                                expectedOwner = tokenOwner,
                            )
                        )
            val peerIssuedProofMatches =
                control.peerIssuedAuthToken == null ||
                    (
                        tokenOwner != null &&
                            matchesPeerDeviceAccessTokenLocked(
                                owner = tokenOwner,
                                token = control.peerIssuedAuthToken,
                            )
                        )
            return !hasAmbiguousTokenProof &&
                !control.isRetired() &&
                control.remoteId == remoteId &&
                control.sessionInstanceId == sessionInstanceId &&
                control.generation == lifecycle.generation &&
                control.generation == expectedGeneration &&
                control.authorizationEpoch == lifecycle.fileStreamAuthorizationEpoch &&
                tokenOwnerMatches &&
                locallyIssuedProofMatches &&
                peerIssuedProofMatches &&
                ownerChannel?.state == WebRtcDataChannelState.Open &&
                ownsPrimaryChannelLocked(expectedGeneration, ownerChannel)
        }

        fun isFileStreamTransferControlCurrent(
            expectedGeneration: Int,
            control: FileStreamTransferControlState,
        ): Boolean {
            return withConnectionLifecycleOperation {
                withDataPlaneAuthorizationOperation {
                    val lifecycle = lifecycleState.load()
                    lifecycle.generation == expectedGeneration &&
                        !lifecycle.dataPlaneClosing &&
                        receiveStateGeneration == expectedGeneration &&
                        peerSessions[remoteId] === this &&
                        isPeerSessionAuthorizedLocked(this) &&
                        isFileStreamTransferControlCurrentLocked(
                            lifecycle = lifecycle,
                            expectedGeneration = expectedGeneration,
                            control = control,
                        )
                }
            }
        }

        fun tryAcquireFilePublishLease(
            expectedGeneration: Int,
            expectedFileStreamControl: FileStreamTransferControlState,
        ): WebRtcFilePublishLease? {
            return withConnectionLifecycleOperation {
                withDataPlaneAuthorizationOperation authorization@{
                    var didReserve = false
                    var reservedLifecycle: PeerSessionLifecycleState? = null
                    while (!didReserve) {
                        val current = lifecycleState.load()
                        if (
                            current.generation != expectedGeneration ||
                            current.dataPlaneClosing ||
                            receiveStateGeneration != expectedGeneration ||
                            peerSessions[remoteId] !== this ||
                            !isPeerSessionAuthorizedLocked(this) ||
                            !isFileStreamTransferControlCurrentLocked(
                                lifecycle = current,
                                expectedGeneration = expectedGeneration,
                                control = expectedFileStreamControl,
                            )
                        ) {
                            return@authorization null
                        }
                        check(current.activeFilePublishReservations < Int.MAX_VALUE) {
                            "WebRTC 文件发布保留计数已耗尽"
                        }
                        val next = current.copy(
                            activeFilePublishReservations =
                                current.activeFilePublishReservations + 1,
                        )
                        didReserve = lifecycleState.compareAndSet(current, next)
                        if (didReserve) {
                            reservedLifecycle = current
                        }
                    }
                    val lifecycle = checkNotNull(reservedLifecycle)
                    WebRtcFilePublishLease(
                        remoteId = remoteId,
                        generation = lifecycle.generation,
                        sessionInstanceId = sessionInstanceId,
                        fileStreamAuthorizationEpoch =
                            lifecycle.fileStreamAuthorizationEpoch,
                        peerAccessTokenOwner =
                            expectedFileStreamControl.peerAccessTokenOwner,
                    )
                }
            }
        }

        fun releaseFilePublishLease(lease: WebRtcFilePublishLease): Boolean {
            require(
                lease.remoteId == remoteId &&
                    lease.sessionInstanceId == sessionInstanceId
            ) {
                "WebRTC 文件发布租约不属于当前会话"
            }
            check(lease.markReleased()) {
                "WebRTC 文件发布租约不能重复释放"
            }
            while (true) {
                val current = lifecycleState.load()
                check(current.activeFilePublishReservations > 0) {
                    "WebRTC 文件发布保留计数不平衡"
                }
                val released = current.copy(
                    activeFilePublishReservations =
                        current.activeFilePublishReservations - 1,
                )
                if (lifecycleState.compareAndSet(current, released)) {
                    return released.activeFilePublishReservations == 0 &&
                        released.activeDataPlaneSendReservations == 0 &&
                        released.dataPlaneClosing
                }
            }
        }

        fun tryReserveDataPlaneSend(expectedGeneration: Int): Boolean {
            while (true) {
                val current = lifecycleState.load()
                if (
                    current.generation != expectedGeneration ||
                    current.dataPlaneClosing
                ) {
                    return false
                }
                check(current.activeDataPlaneSendReservations < Int.MAX_VALUE) {
                    "WebRTC 数据面发送保留计数已耗尽"
                }
                val reserved = current.copy(
                    activeDataPlaneSendReservations =
                        current.activeDataPlaneSendReservations + 1,
                )
                if (lifecycleState.compareAndSet(current, reserved)) return true
            }
        }

        fun releaseDataPlaneSendReservation(): Boolean {
            while (true) {
                val current = lifecycleState.load()
                check(current.activeDataPlaneSendReservations > 0) {
                    "WebRTC 数据面发送保留计数不平衡"
                }
                val released = current.copy(
                    activeDataPlaneSendReservations =
                        current.activeDataPlaneSendReservations - 1,
                )
                if (lifecycleState.compareAndSet(current, released)) {
                    return released.activeDataPlaneSendReservations == 0 &&
                        released.activeFilePublishReservations == 0 &&
                        released.dataPlaneClosing
                }
            }
        }

        fun pendingConnectionCloseRequestIfReady(): PendingPeerConnectionCloseRequest? {
            return withConnectionLifecycleOperation {
                val lifecycle = lifecycleState.load()
                pendingConnectionCloseRequest?.takeIf { request ->
                    lifecycle.dataPlaneClosing &&
                        lifecycle.activeFilePublishReservations == 0 &&
                        lifecycle.activeDataPlaneSendReservations == 0 &&
                        lifecycle.generation == request.expectedGeneration
                }
            }
        }

        fun installPeerConnection(
            expectedGeneration: Int,
            connection: WebRtcPeerConnection,
        ): Boolean {
            return withConnectionLifecycleOperation {
                val remoteSessionId = withDataPlaneAuthorizationOperation {
                    remoteSignalingSessionId.orEmpty()
                }
                if (
                    !isConnectionGenerationActive(expectedGeneration) ||
                    retiredPeerConnectionNegotiationIds.isSaturated(
                        remoteId = remoteId,
                        remoteSignalingSessionId = remoteSessionId,
                    )
                ) {
                    return@withConnectionLifecycleOperation false
                }
                val negotiationId = generateSequence {
                    secureRandomToken(16)
                }.take(4).firstOrNull { candidate ->
                    !retiredPeerConnectionNegotiationIds.contains(
                        remoteId = remoteId,
                        remoteSignalingSessionId = remoteSessionId,
                        negotiationId = candidate,
                    )
                } ?: return@withConnectionLifecycleOperation false
                val owner = PeerConnectionOwner(
                    generation = expectedGeneration,
                    peerConnection = connection,
                    negotiationId = negotiationId,
                )
                if (!peerConnectionOwner.compareAndSet(null, owner)) {
                    return@withConnectionLifecycleOperation false
                }
                if (generation != expectedGeneration) {
                    peerConnectionOwner.compareAndSet(owner, null)
                    return@withConnectionLifecycleOperation false
                }
                peerConnectionState = WebRtcPeerConnectionState.New
                remoteTransportCapabilities = null
                status = WebRtcConnectionStatus.Connecting
                started = false
                true
            }
        }

        fun isPeerConnectionOwner(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection,
        ): Boolean {
            val owner = peerConnectionOwner.load() ?: return false
            return owner.generation == expectedGeneration &&
                owner.peerConnection === expectedConnection
        }

        fun peerConnectionNegotiationId(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection,
        ): String? {
            val owner = peerConnectionOwner.load() ?: return null
            return owner.negotiationId.takeIf {
                isConnectionGenerationActive(expectedGeneration) &&
                    owner.generation == expectedGeneration &&
                    owner.peerConnection === expectedConnection
            }
        }

        fun isPeerConnectionNegotiationOwner(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection,
            negotiationId: String,
        ): Boolean {
            val owner = peerConnectionOwner.load() ?: return false
            return isConnectionGenerationActive(expectedGeneration) &&
                owner.generation == expectedGeneration &&
                owner.peerConnection === expectedConnection &&
                owner.negotiationId == negotiationId
        }

        fun tryAdmitRemoteIceCandidate(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection,
            negotiationId: String,
            candidate: WebRtcIceCandidate,
            limit: Int,
        ): RemoteIceCandidateAdmission {
            return withConnectionLifecycleOperation {
                withDataPlaneAuthorizationOperation {
                    val owner = peerConnectionOwner.load()
                    if (
                        owner == null ||
                        !isConnectionGenerationActive(expectedGeneration) ||
                        peerSessions[remoteId] !== this ||
                        !isPeerSessionAuthorizedLocked(this) ||
                        owner.generation != expectedGeneration ||
                        owner.peerConnection !== expectedConnection ||
                        owner.negotiationId != negotiationId
                    ) {
                        return@withDataPlaneAuthorizationOperation RemoteIceCandidateAdmission(
                            RemoteIceCandidateAdmissionStatus.Stale
                        )
                    }
                    if (
                        !shouldRetainRemoteIceCandidate(
                            remoteIceCandidates.size,
                            limit,
                        )
                    ) {
                        return@withDataPlaneAuthorizationOperation RemoteIceCandidateAdmission(
                            RemoteIceCandidateAdmissionStatus.LimitExceeded
                        )
                    }
                    remoteIceCandidates.add(candidate)
                    val wasRelay = isRelayConnection
                    isRelayConnection =
                        remoteIceCandidates.none { retained -> !retained.isRelay() }
                    RemoteIceCandidateAdmission(
                        status = RemoteIceCandidateAdmissionStatus.Accepted,
                        relayChanged = isRelayConnection != wasRelay,
                        isRelay = isRelayConnection,
                        candidateCount = remoteIceCandidates.size,
                    )
                }
            }
        }

        fun bindPeerConnectionNegotiationId(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection,
            negotiationId: String,
        ): Boolean {
            if (!isValidPeerConnectionNegotiationId(negotiationId)) return false
            return withConnectionLifecycleOperation {
                val owner = peerConnectionOwner.load()
                    ?: return@withConnectionLifecycleOperation false
                val remoteSessionId = withDataPlaneAuthorizationOperation {
                    remoteSignalingSessionId.orEmpty()
                }
                if (
                    owner.generation != expectedGeneration ||
                    owner.peerConnection !== expectedConnection ||
                    started ||
                    !isConnectionGenerationActive(expectedGeneration) ||
                    retiredPeerConnectionNegotiationIds.contains(
                        remoteId = remoteId,
                        remoteSignalingSessionId = remoteSessionId,
                        negotiationId = negotiationId,
                    )
                ) {
                    return@withConnectionLifecycleOperation false
                }
                val bound = peerConnectionOwner.compareAndSet(
                    owner,
                    owner.copy(negotiationId = negotiationId),
                )
                if (bound) started = true
                bound
            }
        }

        fun detachPeerConnection(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection? = null,
        ): WebRtcPeerConnection? {
            while (true) {
                val owner = peerConnectionOwner.load() ?: return null
                if (
                    owner.generation != expectedGeneration ||
                    (
                        expectedConnection != null &&
                            owner.peerConnection !== expectedConnection
                        )
                ) {
                    return null
                }
                if (peerConnectionOwner.compareAndSet(owner, null)) {
                    return owner.peerConnection
                }
            }
        }

        fun registerActiveChannel(
            expectedGeneration: Int,
            channel: WebRtcDataChannel,
        ): Boolean {
            return withConnectionLifecycleOperation {
                if (
                    !isConnectionGenerationActive(expectedGeneration) ||
                    receiveStateGeneration != expectedGeneration ||
                    peerConnectionOwner.load()?.generation?.let { ownerGeneration ->
                        ownerGeneration != expectedGeneration
                    } == true
                ) {
                    return@withConnectionLifecycleOperation false
                }
                activeChannels.add(channel)
                activeChannelGenerations[channel] = expectedGeneration
                true
            }
        }

        fun claimActiveChannel(
            expectedGeneration: Int,
            channel: WebRtcDataChannel,
            role: ChannelRole,
            isPersistentPayloadChannel: Boolean,
        ): ActiveChannelClaimOutcome {
            return withConnectionLifecycleOperation {
                if (
                    !isConnectionGenerationActive(expectedGeneration) ||
                    receiveStateGeneration != expectedGeneration ||
                    peerConnectionOwner.load()?.generation?.let { ownerGeneration ->
                        ownerGeneration != expectedGeneration
                    } == true
                ) {
                    return@withConnectionLifecycleOperation ActiveChannelClaimOutcome(
                        ActiveChannelClaimResult.Stale
                    )
                }
                val supersededChannels = mutableListOf<WebRtcDataChannel>()
                var retiredFileStreamOwner: FileStreamTransferControlOwner? = null
                when (role) {
                    ChannelRole.Control -> {
                        val existing = controlChannel
                        if (existing != null && existing !== channel) {
                            return@withConnectionLifecycleOperation ActiveChannelClaimOutcome(
                                ActiveChannelClaimResult.Duplicate
                            )
                        }
                        controlChannel = channel
                        controlClaimedGeneration = expectedGeneration
                        legacyChannel?.takeIf { legacy -> legacy !== channel }?.let { legacy ->
                            retiredFileStreamOwner =
                                retireFileStreamTransferOwnerLocked()
                            legacyChannel = null
                            activeChannelGenerations.remove(legacy)
                            activeChannels.remove(legacy)
                            supersededChannels += legacy
                        }
                    }

                    ChannelRole.Legacy -> {
                        if (controlClaimedGeneration == expectedGeneration) {
                            return@withConnectionLifecycleOperation ActiveChannelClaimOutcome(
                                ActiveChannelClaimResult.Stale
                            )
                        }
                        val existing = legacyChannel
                        if (existing != null && existing !== channel) {
                            return@withConnectionLifecycleOperation ActiveChannelClaimOutcome(
                                ActiveChannelClaimResult.Duplicate
                            )
                        }
                        legacyChannel = channel
                    }

                    ChannelRole.Stream -> {
                        if (isPersistentPayloadChannel) {
                            val existing = payloadChannel
                            if (
                                existing != null &&
                                existing !== channel &&
                                !shouldRecreateWebRtcPersistentPayloadChannel(
                                    existing.label,
                                    existing.state,
                                )
                            ) {
                                return@withConnectionLifecycleOperation ActiveChannelClaimOutcome(
                                    ActiveChannelClaimResult.Duplicate
                                )
                            }
                            payloadChannel = channel
                        }
                    }
                }
                activeChannels.add(channel)
                activeChannelGenerations[channel] = expectedGeneration
                ActiveChannelClaimOutcome(
                    result = ActiveChannelClaimResult.Accepted,
                    supersededChannels = supersededChannels,
                    retiredFileStreamOwner = retiredFileStreamOwner,
                )
            }
        }

        fun ownsActiveChannel(
            expectedGeneration: Int,
            channel: WebRtcDataChannel,
            role: ChannelRole,
            isPersistentPayloadChannel: Boolean,
        ): Boolean {
            return withConnectionLifecycleOperation {
                if (
                    !isConnectionGenerationActive(expectedGeneration) ||
                    activeChannelGenerations[channel] != expectedGeneration
                ) {
                    return@withConnectionLifecycleOperation false
                }
                when (role) {
                    ChannelRole.Control -> controlChannel === channel
                    ChannelRole.Legacy ->
                        controlClaimedGeneration != expectedGeneration &&
                            legacyChannel === channel
                    ChannelRole.Stream -> {
                        if (isPersistentPayloadChannel) {
                            payloadChannel === channel
                        } else {
                            true
                        }
                    }
                }
            }
        }

        fun sendDataPlaneFrameAtomically(
            expectedGeneration: Int,
            channel: WebRtcDataChannel,
            frame: ByteArray,
            requirePrimaryChannel: Boolean,
            expectedPeerAccessTokenOwner: WebRtcPeerAccessTokenOwner? = null,
            expectedAuthToken: String? = null,
            expectedPeerIssuedAuthToken: String? = null,
            expectedFileStreamControl: FileStreamTransferControlState? = null,
            requireFileStreamControlChannel: Boolean = true,
        ): Boolean {
            return withConnectionLifecycleOperation {
                withDataPlaneAuthorizationOperation authorization@{
                    val lifecycle = lifecycleState.load()
                    val ownsPrimaryChannel =
                        ownsPrimaryChannelLocked(expectedGeneration, channel)
                    val ownsActiveChannel =
                        activeChannelGenerations[channel] == expectedGeneration &&
                            (
                                ownsPrimaryChannel ||
                                    payloadChannel === channel ||
                                    channel in activeChannels
                                )
                    if (
                        lifecycle.generation != expectedGeneration ||
                        lifecycle.dataPlaneClosing ||
                        lifecycle.activeDataPlaneSendReservations <= 0 ||
                        receiveStateGeneration != expectedGeneration ||
                        peerSessions[remoteId] !== this ||
                        !isPeerSessionAuthorizedLocked(this) ||
                        !ownsActiveChannel ||
                        (requirePrimaryChannel && !ownsPrimaryChannel) ||
                        channel.state != WebRtcDataChannelState.Open
                    ) {
                        return@authorization false
                    }
                    if (expectedPeerAccessTokenOwner != null) {
                        if (
                            expectedPeerAccessTokenOwner.remoteId != remoteId ||
                            expectedPeerAccessTokenOwner.sessionInstanceId != sessionInstanceId ||
                            expectedPeerAccessTokenOwner.generation != lifecycle.generation ||
                            expectedPeerAccessTokenOwner.authorizationEpoch !=
                                lifecycle.peerAccessTokenAuthorizationEpoch ||
                            expectedPeerAccessTokenOwner.contextEpoch !=
                                peerAccessTokenContextEpoch
                        ) {
                            return@authorization false
                        }
                        if (
                            expectedAuthToken != null &&
                            !matchesWebRtcSessionBoundAccessToken(
                                binding = issuedPeerAccessTokens[remoteId],
                                remoteId = remoteId,
                                signalingSessionId = activeSignalingSessionId,
                                presentedToken = expectedAuthToken,
                                expectedOwner = expectedPeerAccessTokenOwner,
                            )
                        ) {
                            return@authorization false
                        }
                        if (
                            expectedPeerIssuedAuthToken != null &&
                            !matchesPeerDeviceAccessTokenLocked(
                                owner = expectedPeerAccessTokenOwner,
                                token = expectedPeerIssuedAuthToken,
                            )
                        ) {
                            return@authorization false
                        }
                    } else if (
                        expectedAuthToken != null ||
                        expectedPeerIssuedAuthToken != null
                    ) {
                        return@authorization false
                    }
                    if (
                        expectedAuthToken != null &&
                        expectedPeerIssuedAuthToken != null
                    ) {
                        return@authorization false
                    }
                    if (expectedFileStreamControl != null) {
                        if (
                            !isFileStreamTransferControlCurrentLocked(
                                lifecycle = lifecycle,
                                expectedGeneration = expectedGeneration,
                                control = expectedFileStreamControl,
                            ) ||
                            (
                                requireFileStreamControlChannel &&
                                    expectedFileStreamControl.ownerChannel !== channel
                                )
                        ) {
                            return@authorization false
                        }
                    }
                    /*
                     * 两把同步锁均可重入：同线程的底层同步回调不会自旋死锁，
                     * 其他线程上的授权、owner 或通道切换必须等到 send 返回。
                     */
                    channel.send(frame)
                }
            }
        }

        fun updateRemoteTransportCapabilitiesAtomically(
            expectedGeneration: Int,
            channel: WebRtcDataChannel,
            capabilities: WebRtcTransportCapabilities,
            expectedPeerAccessTokenOwner: WebRtcPeerAccessTokenOwner,
        ): Boolean {
            return withConnectionLifecycleOperation {
                withDataPlaneAuthorizationOperation {
                    val lifecycle = lifecycleState.load()
                    if (
                        lifecycle.generation != expectedGeneration ||
                        lifecycle.dataPlaneClosing ||
                        receiveStateGeneration != expectedGeneration ||
                        peerSessions[remoteId] !== this ||
                        !isPeerSessionAuthorizedLocked(this) ||
                        !isCurrentPeerAccessTokenOwnerLocked(
                            session = this,
                            owner = expectedPeerAccessTokenOwner,
                            requireConnectedAndAuthorized = false,
                        ) ||
                        !ownsPrimaryChannelLocked(expectedGeneration, channel) ||
                        channel.state != WebRtcDataChannelState.Open
                    ) {
                        false
                    } else {
                        remoteTransportCapabilities = capabilities
                        true
                    }
                }
            }
        }

        fun removeActiveChannel(
            expectedGeneration: Int,
            channel: WebRtcDataChannel,
        ): Boolean {
            return withConnectionLifecycleOperation {
                if (activeChannelGenerations[channel] != expectedGeneration) {
                    return@withConnectionLifecycleOperation false
                }
                activeChannelGenerations.remove(channel)
                activeChannels.remove(channel)
                true
            }
        }

        fun releaseActiveChannel(
            expectedGeneration: Int,
            channel: WebRtcDataChannel,
            role: ChannelRole,
            isPersistentPayloadChannel: Boolean,
        ): ActiveChannelReleaseResult {
            return withConnectionLifecycleOperation {
                if (activeChannelGenerations[channel] != expectedGeneration) {
                    return@withConnectionLifecycleOperation ActiveChannelReleaseResult(
                        removed = false,
                        ownedRole = false,
                    )
                }
                activeChannelGenerations.remove(channel)
                activeChannels.remove(channel)
                val ownedRole = when (role) {
                    ChannelRole.Control -> {
                        (controlChannel === channel).also { owned ->
                            if (owned) controlChannel = null
                        }
                    }

                    ChannelRole.Legacy -> {
                        (legacyChannel === channel).also { owned ->
                            if (owned) legacyChannel = null
                        }
                    }

                    ChannelRole.Stream -> {
                        if (isPersistentPayloadChannel) {
                            (payloadChannel === channel).also { owned ->
                                if (owned) payloadChannel = null
                            }
                        } else {
                            true
                        }
                    }
                }
                val closedPrimaryChannel =
                    ownedRole &&
                        (
                            role == ChannelRole.Control ||
                                (
                                    role == ChannelRole.Legacy &&
                                        controlClaimedGeneration != expectedGeneration
                                    )
                            )
                if (closedPrimaryChannel) {
                    markDataPlaneClosing(expectedGeneration)
                }
                ActiveChannelReleaseResult(
                    removed = true,
                    ownedRole = ownedRole,
                    closedPrimaryChannel = closedPrimaryChannel,
                )
            }
        }

        fun markPrimaryChannelConnected(
            expectedGeneration: Int,
            channel: WebRtcDataChannel,
        ): Boolean {
            return withConnectionLifecycleOperation {
                val ownsPrimaryChannel =
                    controlChannel === channel ||
                        (
                            controlClaimedGeneration != expectedGeneration &&
                                controlChannel == null &&
                                legacyChannel === channel
                            )
                if (
                    !isConnectionGenerationActive(expectedGeneration) ||
                    activeChannelGenerations[channel] != expectedGeneration ||
                    !ownsPrimaryChannel
                ) {
                    return@withConnectionLifecycleOperation false
                }
                status = WebRtcConnectionStatus.Connected
                true
            }
        }

        fun installKeepAliveJob(
            expectedGeneration: Int,
            channel: WebRtcDataChannel,
            job: Job,
        ): KeepAliveInstallResult {
            return withConnectionLifecycleOperation {
                val ownsPrimaryChannel =
                    controlChannel === channel ||
                        (
                            controlClaimedGeneration != expectedGeneration &&
                                controlChannel == null &&
                                legacyChannel === channel
                            )
                if (
                    !isConnectionGenerationActive(expectedGeneration) ||
                    activeChannelGenerations[channel] != expectedGeneration ||
                    !ownsPrimaryChannel
                ) {
                    return@withConnectionLifecycleOperation KeepAliveInstallResult(
                        installed = false,
                        previousJob = null,
                    )
                }
                val previous = keepAliveJob
                keepAliveJob = job
                keepAliveGeneration = expectedGeneration
                KeepAliveInstallResult(
                    installed = true,
                    previousJob = previous,
                )
            }
        }

        fun detachKeepAliveJob(expectedGeneration: Int? = null): Job? {
            return withConnectionLifecycleOperation {
                if (
                    expectedGeneration != null &&
                    keepAliveGeneration != expectedGeneration
                ) {
                    return@withConnectionLifecycleOperation null
                }
                val job = keepAliveJob
                keepAliveJob = null
                keepAliveGeneration = null
                job
            }
        }

        fun updatePeerConnectionState(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection,
            state: WebRtcPeerConnectionState,
            connectionStatus: WebRtcConnectionStatus,
        ): Boolean {
            return withConnectionLifecycleOperation {
                if (!isPeerConnectionOwner(expectedGeneration, expectedConnection)) {
                    return@withConnectionLifecycleOperation false
                }
                val terminal =
                    state == WebRtcPeerConnectionState.Disconnected ||
                        state == WebRtcPeerConnectionState.Failed ||
                        state == WebRtcPeerConnectionState.Closed
                if (terminal) {
                    if (
                        !isConnectionGenerationActive(expectedGeneration) ||
                        !markDataPlaneClosing(expectedGeneration)
                    ) {
                        return@withConnectionLifecycleOperation false
                    }
                } else if (!isConnectionGenerationActive(expectedGeneration)) {
                    return@withConnectionLifecycleOperation false
                }
                peerConnectionState = state
                status = connectionStatus
                true
            }
        }

        fun claimPeerConnectionStart(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection,
        ): Boolean {
            return withConnectionLifecycleOperation {
                if (
                    started ||
                    !isConnectionGenerationActive(expectedGeneration) ||
                    !isPeerConnectionOwner(expectedGeneration, expectedConnection)
                ) {
                    return@withConnectionLifecycleOperation false
                }
                started = true
                true
            }
        }

        fun markPeerConnectionStartFailed(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection,
        ): Boolean {
            return withConnectionLifecycleOperation {
                if (
                    !isConnectionGenerationActive(expectedGeneration) ||
                    !isPeerConnectionOwner(expectedGeneration, expectedConnection)
                ) {
                    return@withConnectionLifecycleOperation false
                }
                started = false
                status = WebRtcConnectionStatus.Error
                true
            }
        }

        fun markDisconnectedForOwner(
            owner: WebRtcPeerAccessTokenOwner,
            connectionStatus: WebRtcConnectionStatus,
        ): Boolean {
            return withConnectionLifecycleOperation {
                val lifecycle = lifecycleState.load()
                if (
                    owner.remoteId != remoteId ||
                    owner.sessionInstanceId != sessionInstanceId ||
                    owner.generation != lifecycle.generation ||
                    owner.authorizationEpoch !=
                        lifecycle.peerAccessTokenAuthorizationEpoch ||
                    owner.contextEpoch != peerAccessTokenContextEpoch ||
                    peerConnectionOwner.load() != null
                ) {
                    return@withConnectionLifecycleOperation false
                }
                connectRequested = false
                status = connectionStatus
                true
            }
        }

        fun markClosingDisconnectedForOwner(
            owner: WebRtcPeerAccessTokenOwner,
            connectionStatus: WebRtcConnectionStatus,
        ): Boolean {
            return withConnectionLifecycleOperation {
                val lifecycle = lifecycleState.load()
                if (
                    !lifecycle.dataPlaneClosing ||
                    owner.remoteId != remoteId ||
                    owner.sessionInstanceId != sessionInstanceId ||
                    owner.generation != lifecycle.generation ||
                    owner.authorizationEpoch !=
                        lifecycle.peerAccessTokenAuthorizationEpoch ||
                    owner.contextEpoch != peerAccessTokenContextEpoch
                ) {
                    return@withConnectionLifecycleOperation false
                }
                connectRequested = false
                status = connectionStatus
                true
            }
        }

        fun retireConnectionResources(
            expectedGeneration: Int,
            expectedConnection: WebRtcPeerConnection? = null,
            reason: String,
        ): RetiredPeerConnectionResources? {
            return withConnectionLifecycleOperation {
                if (
                    expectedConnection != null &&
                    !isPeerConnectionOwner(expectedGeneration, expectedConnection)
                ) {
                    return@withConnectionLifecycleOperation null
                }
                while (true) {
                    val lifecycle = lifecycleState.load()
                    if (lifecycle.generation != expectedGeneration) {
                        return@withConnectionLifecycleOperation null
                    }
                    if (!lifecycle.dataPlaneClosing) {
                        if (
                            (
                                lifecycle.activeFilePublishReservations > 0 ||
                                    lifecycle.activeDataPlaneSendReservations > 0
                                ) &&
                            pendingConnectionCloseRequest == null
                        ) {
                            pendingConnectionCloseRequest =
                                PendingPeerConnectionCloseRequest(
                                    reason = reason,
                                    expectedGeneration = expectedGeneration,
                                    expectedPeerConnection = expectedConnection,
                                )
                        }
                        if (!markDataPlaneClosing(expectedGeneration)) {
                            return@withConnectionLifecycleOperation null
                        }
                        continue
                    }
                    if (
                        lifecycle.activeFilePublishReservations <= 0 &&
                        lifecycle.activeDataPlaneSendReservations <= 0
                    ) {
                        break
                    }
                    if (pendingConnectionCloseRequest == null) {
                        pendingConnectionCloseRequest = PendingPeerConnectionCloseRequest(
                            reason = reason,
                            expectedGeneration = expectedGeneration,
                            expectedPeerConnection = expectedConnection,
                        )
                    }
                    /*
                     * closing 标志先关闭新 reservation 的入口；最后一个既有
                     * reservation 释放后会按 pending request 重新进入这里完成退休。
                     */
                    val closingLifecycle = lifecycleState.load()
                    if (
                        closingLifecycle.activeFilePublishReservations > 0 ||
                        closingLifecycle.activeDataPlaneSendReservations > 0
                    ) {
                        return@withConnectionLifecycleOperation null
                    }
                }
                val retiringConnectionOwner = peerConnectionOwner.load()
                val retiredLifecycle =
                    retireConnectionLifecycle(expectedGeneration)
                        ?: return@withConnectionLifecycleOperation null
                pendingConnectionCloseRequest = null
                val closedGeneration = retiredLifecycle.closedGeneration
                val channels = activeChannelGenerations
                    .filterValues { channelGeneration ->
                        channelGeneration == closedGeneration
                    }
                    .keys
                    .toList()
                if (sessionChannelIn(sessionChannel = controlChannel, channels = channels)) {
                    controlChannel = null
                }
                if (sessionChannelIn(sessionChannel = legacyChannel, channels = channels)) {
                    legacyChannel = null
                }
                if (sessionChannelIn(sessionChannel = payloadChannel, channels = channels)) {
                    payloadChannel = null
                }
                channels.forEach { channel ->
                    activeChannelGenerations.remove(channel)
                    activeChannels.remove(channel)
                }
                peerConnectionState = null
                remoteTransportCapabilities = null
                remoteIceCandidates.clear()
                isRelayConnection = false
                started = false
                controlClaimedGeneration = null
                retiringConnectionOwner?.negotiationId?.let { negotiationId ->
                    val retiredRemoteSignalingSessionId =
                        withDataPlaneAuthorizationOperation {
                            remoteSignalingSessionId.orEmpty()
                        }
                    retiredPeerConnectionNegotiationIds.retire(
                        remoteId = remoteId,
                        remoteSignalingSessionId = retiredRemoteSignalingSessionId,
                        negotiationId = negotiationId,
                    )
                }
                RetiredPeerConnectionResources(
                    lifecycle = retiredLifecycle,
                    peerConnection = detachPeerConnection(
                        expectedGeneration = closedGeneration,
                        expectedConnection = expectedConnection,
                    ),
                    channels = channels,
                )
            }
        }

        private fun sessionChannelIn(
            sessionChannel: WebRtcDataChannel?,
            channels: List<WebRtcDataChannel>,
        ): Boolean {
            return sessionChannel != null && channels.any { channel -> channel === sessionChannel }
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
    private val retiredPeerConnectionNegotiationIds =
        WebRtcNegotiationIdTombstoneRegistry()
    protected val latestTransfers = mutableMapOf<String, TransferProgress>()
    private val loggedTransferProgress = mutableMapOf<String, Int>()
    private val loggedTransferTimeMs = mutableMapOf<String, Long>()
    private val publishedTransferBytes = mutableMapOf<String, Long>()
    private val publishedTransferTimeMs = mutableMapOf<String, Long>()
    private val transferProgressOperation = reentrantLock()
    protected val pendingOutboundApprovalIds = mutableSetOf<String>()
    protected val pendingInboundApprovalIds = mutableSetOf<String>()
    protected val approvedPeerIds = mutableSetOf<String>()
    protected val authorizedRemoteSignalingSessionIds = mutableMapOf<String, String>()
    private val dataPlaneAuthorizationOperation = reentrantLock()
    private val authorizedPeerSessionBindings =
        mutableMapOf<String, AuthorizedPeerSessionBinding>()
    protected val approvalStore = CorrelatedWebRtcApprovalStore(nowMs = { nowMs() })
    internal val peerDeviceAuthTokens = mutableMapOf<WebRtcPeerAccessTokenOwner, String>()
    private val peerDeviceAuthTokenSnapshot =
        AtomicReference<Map<WebRtcPeerAccessTokenOwner, String>>(emptyMap())
    internal val peerAccessTokenDeliveries = WebRtcPeerAccessTokenDeliveryStore()
    internal val issuedPeerAccessTokens = mutableMapOf<String, WebRtcSessionBoundAccessToken>()
    internal val pendingDeviceRpcRequests =
        mutableMapOf<WebRtcDeviceRpcRequestKey, PendingWebRtcDeviceRpcRequest>()
    protected val pendingDeviceRpcMutex = Mutex()
    internal val pendingCopyProgressChannels =
        mutableMapOf<WebRtcCopyProgressRequestKey, Channel<CopyPathProgress>>()
    internal val pendingCopyProgressMutex = Mutex()
    internal val pendingFileStreamReady =
        mutableMapOf<WebRtcFileStreamTransferKey, CompletableDeferred<WebRtcFileStreamControlEnvelope>>()
    protected val pendingFileStreamReadyMutex = Mutex()
    internal val pendingFileStreamPayloadReady =
        mutableMapOf<WebRtcFileStreamTransferKey, CompletableDeferred<WebRtcFileStreamControlEnvelope>>()
    protected val pendingFileStreamPayloadReadyMutex = Mutex()
    internal val pendingFileStreamResults =
        mutableMapOf<WebRtcFileStreamTransferKey, Channel<WebRtcFileStreamControlEnvelope>>()
    protected val pendingFileStreamResultMutex = Mutex()
    internal val pendingFileStreamControlResults =
        mutableMapOf<WebRtcFileStreamControlResultWaiterKey, CompletableDeferred<WebRtcFileStreamControlEnvelope>>()
    protected val pendingFileStreamControlResultMutex = Mutex()
    internal val fileStreamTransferControls = mutableMapOf<String, FileStreamTransferControlState>()
    // 与 fileStreamTransferControls 共用同一把锁，保证注销与加入重放保护原子完成。
    internal val retiredFileStreamTransferIds = WebRtcTransferIdTombstoneRegistry()
    protected val fileStreamTransferControlMutex = Mutex()
    internal val pendingPeerAccessTokenRequests =
        mutableMapOf<WebRtcPeerAccessTokenOwner, CompletableDeferred<Result<WebRtcPeerAccessTokenLease>>>()
    internal val pendingPeerAccessTokenRequestMutex = Mutex()

    protected var signalingClient: WebRtcRoomConnectionProbeClient? = null
    private var signalingJob: Job? = null
    private var signalingOpenedJob: Job? = null
    private var signalingFailureJob: Job? = null
    private var signalingClosedJob: Job? = null
    private var sendJob: Job? = null
    protected var sendScope: CoroutineScope? = null
    protected var currentConfig: WebRtcConfig? = null
    protected var currentLocalDeviceId: String = ""
    protected var activeSignalingSessionId: String = ""
    private val peerAccessTokenContextEpochState = AtomicLong(0L)
    protected val peerAccessTokenContextEpoch: Long
        get() = peerAccessTokenContextEpochState.load()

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

    internal fun isConnectRequestEventCurrent(
        event: WebRtcConnectRequestEvent,
    ): Boolean {
        if (event.peer.id != event.owner.remoteId) return false
        return isConnectRequestOwnerCurrent(event.owner, expectedRoomId = event.roomId)
    }

    internal fun isConnectRequestOwnerCurrent(
        owner: WebRtcConnectRequestOwner,
        expectedRoomId: String? = null,
    ): Boolean {
        return withDataPlaneAuthorizationOperation {
            if (
                owner.signalingContextEpoch != peerAccessTokenContextEpoch ||
                owner.localSignalingSessionId != activeSignalingSessionId ||
                (expectedRoomId != null && expectedRoomId != currentConfig?.roomId)
            ) {
                return@withDataPlaneAuthorizationOperation false
            }
            val session = peerSessions[owner.remoteId]
                ?: return@withDataPlaneAuthorizationOperation false
            if (session.remoteSignalingSessionId != owner.remoteSignalingSessionId) {
                return@withDataPlaneAuthorizationOperation false
            }
            approvalStore.pendingInbound(
                signalingSessionId = owner.localSignalingSessionId,
                localPeerId = currentLocalDeviceId,
                remotePeerId = owner.remoteId,
            )?.requestId == owner.requestId
        }
    }

    protected fun isPeerAvailable(remoteId: String): Boolean {
        return _availablePeers.value.any { it.id == remoteId }
    }

    internal fun <T> withDataPlaneAuthorizationOperation(block: () -> T): T {
        return dataPlaneAuthorizationOperation.withReentrantLock(block)
    }

    internal fun currentPeerSession(remoteId: String): PeerSession? {
        return withDataPlaneAuthorizationOperation {
            peerSessions[remoteId]
        }
    }

    internal fun currentPeerSessionsSnapshot(): List<PeerSession> {
        return withDataPlaneAuthorizationOperation {
            peerSessions.values.toList()
        }
    }

    private fun isSignalingContextCurrentLocked(
        snapshot: WebRtcSignalingContextSnapshot,
    ): Boolean {
        return snapshot.contextEpoch == peerAccessTokenContextEpoch &&
            snapshot.localSignalingSessionId == activeSignalingSessionId &&
            signalingClient === snapshot.client
    }

    internal fun captureSignalingContext(
        expectedClient: WebRtcRoomConnectionProbeClient? = null,
    ): WebRtcSignalingContextSnapshot? {
        return withDataPlaneAuthorizationOperation {
            if (expectedClient != null && signalingClient !== expectedClient) {
                return@withDataPlaneAuthorizationOperation null
            }
            WebRtcSignalingContextSnapshot(
                contextEpoch = peerAccessTokenContextEpoch,
                localSignalingSessionId = activeSignalingSessionId,
                client = expectedClient ?: signalingClient,
            )
        }
    }

    internal fun isSignalingContextCurrent(
        snapshot: WebRtcSignalingContextSnapshot,
    ): Boolean {
        return withDataPlaneAuthorizationOperation {
            isSignalingContextCurrentLocked(snapshot)
        }
    }

    private fun mutateSignalingStateIfCurrent(
        snapshot: WebRtcSignalingContextSnapshot,
        mutation: () -> Unit,
    ): Boolean {
        return withDataPlaneAuthorizationOperation {
            if (!isSignalingContextCurrentLocked(snapshot)) {
                false
            } else {
                mutation()
                true
            }
        }
    }

    private fun publishSignalingErrorIfCurrent(
        snapshot: WebRtcSignalingContextSnapshot,
        message: String,
    ): Boolean {
        return mutateSignalingStateIfCurrent(snapshot) {
            _lastError.value = message
        }
    }

    private fun isPeerSessionAuthorizedLocked(session: PeerSession): Boolean {
        val remoteSessionId = session.remoteSignalingSessionId ?: return false
        val binding = authorizedPeerSessionBindings[session.remoteId] ?: return false
        return peerSessions[session.remoteId] === session &&
            binding.remoteId == session.remoteId &&
            binding.remoteSignalingSessionId == remoteSessionId &&
            binding.sessionInstanceId == session.sessionInstanceId &&
            binding.contextEpoch == peerAccessTokenContextEpoch &&
            session.remoteId in approvedPeerIds &&
            authorizedRemoteSignalingSessionIds[session.remoteId] == remoteSessionId
    }

    internal fun isPeerSessionAuthorized(session: PeerSession): Boolean {
        return withDataPlaneAuthorizationOperation {
            isPeerSessionAuthorizedLocked(session)
        }
    }

    internal fun isCurrentPeerAccessTokenOwner(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        requireConnectedAndAuthorized: Boolean = true,
    ): Boolean {
        return session.withConnectionLifecycleOperation {
            withDataPlaneAuthorizationOperation {
                isCurrentPeerAccessTokenOwnerLocked(
                    session = session,
                    owner = owner,
                    requireConnectedAndAuthorized = requireConnectedAndAuthorized,
                )
            }
        }
    }

    private fun captureAuthorizedDataChannelOwner(
        session: PeerSession,
        generation: Int,
        channel: WebRtcDataChannel,
        role: ChannelRole,
        isPersistentPayloadChannel: Boolean,
    ): WebRtcPeerAccessTokenOwner? {
        return session.withConnectionLifecycleOperation {
            withDataPlaneAuthorizationOperation {
                if (
                    !isPeerSessionAuthorizedLocked(session) ||
                    !session.isConnectionGenerationActive(generation) ||
                    session.receiveStateGeneration != generation ||
                    !session.ownsActiveChannel(
                        expectedGeneration = generation,
                        channel = channel,
                        role = role,
                        isPersistentPayloadChannel = isPersistentPayloadChannel,
                    )
                ) {
                    null
                } else {
                    session.peerAccessTokenOwner()
                }
            }
        }
    }

    private fun isCurrentPeerAccessTokenOwnerLocked(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        requireConnectedAndAuthorized: Boolean,
    ): Boolean {
        return peerSessions[owner.remoteId] === session &&
            session.remoteId == owner.remoteId &&
            session.isConnectionGenerationActive(owner.generation) &&
            session.sessionInstanceId == owner.sessionInstanceId &&
            session.peerAccessTokenAuthorizationEpoch == owner.authorizationEpoch &&
            peerAccessTokenContextEpoch == owner.contextEpoch &&
            (
                !requireConnectedAndAuthorized ||
                    (session.isConnected() && isPeerSessionAuthorized(session))
                )
    }

    internal fun issuePeerAccessTokenForOwner(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        token: String,
    ): Boolean {
        return session.withConnectionLifecycleOperation {
            withDataPlaneAuthorizationOperation authorization@{
                if (
                    !isPeerSessionAuthorizedLocked(session) ||
                    session.peerAccessTokenOwner() != owner ||
                    activeSignalingSessionId.isBlank()
                ) {
                    return@authorization false
                }
                peerAccessTokenDeliveries.issue(owner, token)
                issuedPeerAccessTokens[session.remoteId] = WebRtcSessionBoundAccessToken(
                    remoteId = session.remoteId,
                    signalingSessionId = activeSignalingSessionId,
                    token = token,
                    owner = owner,
                )
                true
            }
        }
    }

    internal fun consumePeerAccessTokenDeliveryForOwner(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        expectedGeneration: Int,
        expectedChannel: WebRtcDataChannel,
    ): String? {
        return session.withConnectionLifecycleOperation {
            withDataPlaneAuthorizationOperation {
                if (
                    !isCurrentPeerAccessTokenOwnerLocked(
                        session = session,
                        owner = owner,
                        requireConnectedAndAuthorized = true,
                    ) ||
                    session.generation != expectedGeneration ||
                    session.receiveStateGeneration != expectedGeneration ||
                    session.primaryChannel() !== expectedChannel
                ) {
                    return@withDataPlaneAuthorizationOperation null
                }
                peerAccessTokenDeliveries.consume(owner)
            }
        }
    }

    private fun matchesPeerDeviceAccessTokenLocked(
        owner: WebRtcPeerAccessTokenOwner,
        token: String,
    ): Boolean {
        return peerDeviceAuthTokenSnapshot.load()[owner]?.let { cached ->
            constantTimeTextEquals(cached, token)
        } == true
    }

    internal fun <T> mutatePeerDeviceAuthTokens(
        block: MutableMap<WebRtcPeerAccessTokenOwner, String>.() -> T,
    ): T {
        return withDataPlaneAuthorizationOperation {
            val result = peerDeviceAuthTokens.block()
            peerDeviceAuthTokenSnapshot.store(peerDeviceAuthTokens.toMap())
            result
        }
    }

    internal fun refreshPeerDeviceAuthTokenSnapshot() {
        withDataPlaneAuthorizationOperation {
            peerDeviceAuthTokenSnapshot.store(peerDeviceAuthTokens.toMap())
        }
    }

    internal fun isPeerDeviceAccessTokenValid(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        token: String,
    ): Boolean {
        return session.withConnectionLifecycleOperation {
            withDataPlaneAuthorizationOperation {
                isPeerSessionAuthorizedLocked(session) &&
                    session.peerAccessTokenOwner() == owner &&
                    matchesPeerDeviceAccessTokenLocked(owner, token)
            }
        }
    }

    internal suspend fun registerOwnerBoundRpcJob(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        job: Job,
    ): Boolean {
        return session.ownerBoundRpcJobMutex.withLock {
            if (!isCurrentPeerAccessTokenOwner(session, owner)) {
                false
            } else {
                session.ownerBoundRpcJobs
                    .getOrPut(owner) { mutableSetOf() }
                    .add(job)
            }
        }
    }

    internal suspend fun unregisterOwnerBoundRpcJob(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        job: Job,
    ) {
        session.ownerBoundRpcJobMutex.withLock {
            val jobs = session.ownerBoundRpcJobs[owner] ?: return@withLock
            jobs.remove(job)
            if (jobs.isEmpty()) {
                session.ownerBoundRpcJobs.remove(owner)
            }
        }
    }

    internal suspend fun cancelOwnerBoundRpcJobs(
        session: PeerSession,
        owner: WebRtcPeerAccessTokenOwner,
        reason: String,
    ) {
        val jobs = session.ownerBoundRpcJobMutex.withLock {
            session.ownerBoundRpcJobs.remove(owner)?.toList().orEmpty()
        }
        jobs.forEach { job ->
            job.cancel(CancellationException(reason))
        }
    }

    internal suspend fun cancelOwnerBoundRpcJobsForContext(
        contextEpoch: Long,
        reason: String,
    ) {
        currentPeerSessionsSnapshot().toSet().forEach { session ->
            val jobs = session.ownerBoundRpcJobMutex.withLock {
                val retiredOwners = session.ownerBoundRpcJobs.keys
                    .filter { owner -> owner.contextEpoch == contextEpoch }
                retiredOwners.flatMap { owner ->
                    session.ownerBoundRpcJobs.remove(owner)?.toList().orEmpty()
                }
            }
            jobs.forEach { job ->
                job.cancel(CancellationException(reason))
            }
        }
    }

    internal suspend fun registerPendingCopyProgressRequest(
        session: PeerSession,
        requestId: String,
        channel: Channel<CopyPathProgress>,
        owner: WebRtcPeerAccessTokenOwner = session.peerAccessTokenOwner(),
    ): WebRtcCopyProgressRequestKey? {
        if (requestId.isBlank()) return null
        val key = WebRtcCopyProgressRequestKey(
            requestId = requestId,
            remoteId = owner.remoteId,
            generation = owner.generation,
            sessionInstanceId = owner.sessionInstanceId,
            authorizationEpoch = owner.authorizationEpoch,
            contextEpoch = owner.contextEpoch,
        )
        return pendingCopyProgressMutex.withLock {
            if (
                !isCurrentPeerAccessTokenOwner(session, owner) ||
                key in pendingCopyProgressChannels
            ) {
                return@withLock null
            }
            pendingCopyProgressChannels[key] = channel
            key
        }
    }

    internal suspend fun unregisterPendingCopyProgressRequest(
        key: WebRtcCopyProgressRequestKey,
        channel: Channel<CopyPathProgress>,
    ): Boolean {
        return pendingCopyProgressMutex.withLock {
            if (pendingCopyProgressChannels[key] === channel) {
                pendingCopyProgressChannels.remove(key)
                true
            } else {
                false
            }
        }
    }

    internal suspend fun failPendingCopyProgressRequests(
        owner: WebRtcPeerAccessTokenOwner,
        reason: String,
    ) {
        val channels = pendingCopyProgressMutex.withLock {
            pendingCopyProgressChannels.entries
                .filter { (key, _) ->
                    key.remoteId == owner.remoteId &&
                        key.generation == owner.generation &&
                        key.sessionInstanceId == owner.sessionInstanceId &&
                        key.authorizationEpoch == owner.authorizationEpoch &&
                        key.contextEpoch == owner.contextEpoch
                }
                .map { it.key to it.value }
                .also { matching ->
                    matching.forEach { (key, channel) ->
                        if (pendingCopyProgressChannels[key] === channel) {
                            pendingCopyProgressChannels.remove(key)
                        }
                    }
                }
                .map { it.second }
        }
        channels.forEach { channel ->
            channel.close(IllegalStateException(reason))
        }
    }

    internal suspend fun failPendingCopyProgressRequestsForContext(
        contextEpoch: Long,
        reason: String,
    ) {
        val channels = pendingCopyProgressMutex.withLock {
            pendingCopyProgressChannels.entries
                .filter { (key, _) -> key.contextEpoch == contextEpoch }
                .map { it.key to it.value }
                .also { matching ->
                    matching.forEach { (key, channel) ->
                        if (pendingCopyProgressChannels[key] === channel) {
                            pendingCopyProgressChannels.remove(key)
                        }
                    }
                }
                .map { it.second }
        }
        channels.forEach { channel ->
            channel.close(IllegalStateException(reason))
        }
    }

    private fun isSignalFromAuthorizedPeerSession(
        session: PeerSession,
        senderSessionId: String,
    ): Boolean {
        return withDataPlaneAuthorizationOperation {
            session.remoteSignalingSessionId == senderSessionId &&
                isPeerSessionAuthorizedLocked(session)
        }
    }

    private fun normalizedSenderSessionId(message: SignalingMessage): String? {
        val rawSessionId = message.senderSessionId ?: return null
        val sessionId = rawSessionId.trim()
        return sessionId.takeIf { value ->
            rawSessionId == value &&
            value.length in MIN_SIGNALING_SESSION_ID_LENGTH..MAX_SIGNALING_SESSION_ID_LENGTH &&
                value.encodeToByteArray().size <= MAX_SIGNALING_SESSION_ID_LENGTH
        }
    }

    private fun requireSenderSessionId(
        message: SignalingMessage,
        remoteId: String,
        signalingContext: WebRtcSignalingContextSnapshot,
    ): String? {
        return normalizedSenderSessionId(message) ?: run {
            publishSignalingErrorIfCurrent(
                signalingContext,
                "忽略缺少有效会话身份的 WebRTC 信令",
            )
            LogKit.w("忽略无会话身份信令: type=${message.type} remote=$remoteId")
            null
        }
    }

    internal fun bindPeerAuthorization(
        session: PeerSession,
        expectedSignalingContext: WebRtcSignalingContextSnapshot? = null,
    ): Boolean {
        val retiredOwner = session.withConnectionLifecycleOperation {
            val remoteSessionId = withDataPlaneAuthorizationOperation {
                if (
                    peerSessions[session.remoteId] !== session ||
                    (
                        expectedSignalingContext != null &&
                            !isSignalingContextCurrentLocked(expectedSignalingContext)
                        )
                ) {
                    null
                } else {
                    session.remoteSignalingSessionId
                }
            } ?: return@withConnectionLifecycleOperation null
            if (
                !session.isConnectionGenerationActive(session.generation)
            ) {
                return@withConnectionLifecycleOperation null
            }
            val retired = session.retirePeerAccessTokenOwner()
                ?: return@withConnectionLifecycleOperation null
            val bound = withDataPlaneAuthorizationOperation {
                if (
                    peerSessions[session.remoteId] !== session ||
                    session.remoteSignalingSessionId != remoteSessionId ||
                    (
                        expectedSignalingContext != null &&
                            !isSignalingContextCurrentLocked(expectedSignalingContext)
                        )
                ) {
                    return@withDataPlaneAuthorizationOperation false
                }
                val binding = AuthorizedPeerSessionBinding(
                    remoteId = session.remoteId,
                    remoteSignalingSessionId = remoteSessionId,
                    sessionInstanceId = session.sessionInstanceId,
                    contextEpoch = peerAccessTokenContextEpoch,
                )
                authorizedPeerSessionBindings[session.remoteId] = binding
                approvedPeerIds.add(session.remoteId)
                authorizedRemoteSignalingSessionIds[session.remoteId] = remoteSessionId
                true
            }
            if (!bound) return@withConnectionLifecycleOperation null
            retired
        } ?: return false
        scope.launch {
            cancelOwnerBoundRpcJobs(
                session = session,
                owner = retiredOwner,
                reason = "对端授权已更新",
            )
            failPendingPeerAccessTokenRequests(
                reason = "对端授权已更新",
                owner = retiredOwner,
            )
            failPendingCopyProgressRequests(
                owner = retiredOwner,
                reason = "对端授权已更新",
            )
        }
        return true
    }

    internal fun revokePeerAuthorization(
        remoteId: String,
        reason: String,
        ownerSession: PeerSession?,
        expectedOwner: WebRtcPeerAccessTokenOwner? = null,
    ): WebRtcPeerAccessTokenOwner? {
        if (ownerSession != null && ownerSession.remoteId != remoteId) return null
        val retiredTokenOwner = if (ownerSession != null) {
            ownerSession.withConnectionLifecycleOperation {
                val retired = ownerSession.retirePeerAccessTokenOwner(expectedOwner)
                    ?: return@withConnectionLifecycleOperation null
                withDataPlaneAuthorizationOperation {
                    val binding = authorizedPeerSessionBindings[remoteId]
                    val ownsBinding =
                        binding != null &&
                            binding.sessionInstanceId == ownerSession.sessionInstanceId &&
                            binding.remoteSignalingSessionId ==
                            ownerSession.remoteSignalingSessionId
                    if (ownsBinding) {
                        authorizedPeerSessionBindings.remove(remoteId)
                    }
                    val currentSession = peerSessions[remoteId]
                    val ownsUnboundRemoteState =
                        binding == null &&
                            (
                                currentSession === ownerSession ||
                                    currentSession == null
                                )
                    if (ownsBinding || ownsUnboundRemoteState) {
                        approvedPeerIds.remove(remoteId)
                        authorizedRemoteSignalingSessionIds.remove(remoteId)
                        pendingOutboundApprovalIds.remove(remoteId)
                        pendingInboundApprovalIds.remove(remoteId)
                        approvalStore.removePeer(remoteId)
                        peerAccessTokenDeliveries.remove(remoteId)
                        val issued = issuedPeerAccessTokens[remoteId]
                        if (
                            issued == null ||
                            issued.owner?.sessionInstanceId == ownerSession.sessionInstanceId
                        ) {
                            issuedPeerAccessTokens.remove(remoteId)
                        }
                    }
                }
                retired
            }
        } else {
            if (expectedOwner != null) return null
            withDataPlaneAuthorizationOperation {
                authorizedPeerSessionBindings.remove(remoteId)
                approvedPeerIds.remove(remoteId)
                authorizedRemoteSignalingSessionIds.remove(remoteId)
                pendingOutboundApprovalIds.remove(remoteId)
                pendingInboundApprovalIds.remove(remoteId)
                approvalStore.removePeer(remoteId)
                peerAccessTokenDeliveries.remove(remoteId)
                issuedPeerAccessTokens.remove(remoteId)
            }
            null
        }
        if (ownerSession != null && retiredTokenOwner == null) return null
        retiredTokenOwner?.let { owner ->
            scope.launch {
                ownerSession?.let { session ->
                    cancelOwnerBoundRpcJobs(
                        session = session,
                        owner = owner,
                        reason = reason,
                    )
                }
                failPendingPeerAccessTokenRequests(
                    reason = reason,
                    owner = owner,
                )
                failPendingCopyProgressRequests(
                    owner = owner,
                    reason = reason,
                )
            }
        }
        return retiredTokenOwner
    }

    private fun retirePeerAccessTokenContextLocked(): Long {
        return peerAccessTokenContextEpochState.fetchAndUpdate { current ->
            check(current < Long.MAX_VALUE) {
                "WebRTC 对端访问令牌上下文代次已耗尽"
            }
            current + 1L
        }
    }

    private fun notifyRetiredPeerAccessTokenContext(
        reason: String,
        retiredContextEpoch: Long,
    ) {
        scope.launch {
            failPendingPeerAccessTokenRequests(
                reason = reason,
                contextEpoch = retiredContextEpoch,
            )
            failPendingCopyProgressRequestsForContext(
                contextEpoch = retiredContextEpoch,
                reason = reason,
            )
            cancelOwnerBoundRpcJobsForContext(
                contextEpoch = retiredContextEpoch,
                reason = reason,
            )
        }
    }

    internal fun retirePeerAccessTokenContext(reason: String): Long {
        val retiredContextEpoch = withDataPlaneAuthorizationOperation {
            retirePeerAccessTokenContextLocked()
        }
        notifyRetiredPeerAccessTokenContext(reason, retiredContextEpoch)
        return retiredContextEpoch
    }

    private fun ensureSessionForRemoteSignalingIdentity(
        remote: SignalingDevice,
        senderSessionId: String,
        expectedSignalingContext: WebRtcSignalingContextSnapshot,
    ): Pair<PeerSession, Boolean>? {
        while (true) {
            var contextIsCurrent = false
            val existing = withDataPlaneAuthorizationOperation {
                contextIsCurrent =
                    isSignalingContextCurrentLocked(expectedSignalingContext)
                if (contextIsCurrent) peerSessions[remote.id] else null
            }
            if (!contextIsCurrent) return null

            if (existing == null) {
                val hasSessionCapacity = withDataPlaneAuthorizationOperation {
                    isSignalingContextCurrentLocked(expectedSignalingContext) &&
                        peerSessions.size < MAX_PEER_SESSIONS
                }
                if (!hasSessionCapacity) {
                    LogKit.w("拒绝超过会话上限的 WebRTC 对端: remote=${remote.id}")
                    return null
                }
                val created = PeerSession(remote).also { session ->
                    session.isOfferer = currentLocalDeviceId < remote.id
                    session.remoteSignalingSessionId = senderSessionId
                }
                val installed = withDataPlaneAuthorizationOperation {
                    if (
                        isSignalingContextCurrentLocked(expectedSignalingContext) &&
                        peerSessions[remote.id] == null &&
                        peerSessions.size < MAX_PEER_SESSIONS
                    ) {
                        peerSessions[remote.id] = created
                        true
                    } else {
                        false
                    }
                }
                if (installed) {
                    publishPeerSessionStates()
                    return created to false
                }
                if (!isSignalingContextCurrent(expectedSignalingContext)) return null
                continue
            }

            val reused = withDataPlaneAuthorizationOperation {
                if (
                    isSignalingContextCurrentLocked(expectedSignalingContext) &&
                    peerSessions[remote.id] === existing &&
                    existing.remoteSignalingSessionId == senderSessionId
                ) {
                    existing.peer = mergeSignalingDevice(existing.peer, remote)
                    true
                } else {
                    false
                }
            }
            if (reused) {
                publishPeerSessionStates()
                return existing to false
            }
            if (!isSignalingContextCurrent(expectedSignalingContext)) return null

            val initiallyBound = existing.withConnectionLifecycleOperation {
                withDataPlaneAuthorizationOperation {
                    if (
                        isSignalingContextCurrentLocked(expectedSignalingContext) &&
                        peerSessions[remote.id] === existing &&
                        existing.remoteSignalingSessionId == null &&
                        !existing.isConnected() &&
                        existing.peerConnection == null &&
                        existing.remoteId !in approvedPeerIds &&
                        existing.remoteId !in authorizedRemoteSignalingSessionIds &&
                        existing.remoteId !in issuedPeerAccessTokens
                    ) {
                        existing.peer = mergeSignalingDevice(existing.peer, remote)
                        existing.remoteSignalingSessionId = senderSessionId
                        true
                    } else {
                        false
                    }
                }
            }
            if (initiallyBound) {
                publishPeerSessionStates()
                return existing to false
            }
            if (!isSignalingContextCurrent(expectedSignalingContext)) return null

            val protectsExistingAuthorization = withDataPlaneAuthorizationOperation {
                isSignalingContextCurrentLocked(expectedSignalingContext) &&
                    peerSessions[remote.id] === existing &&
                    existing.remoteSignalingSessionId != senderSessionId &&
                    (existing.isConnected() ||
                        existing.remoteId in approvedPeerIds ||
                        existing.remoteId in authorizedRemoteSignalingSessionIds ||
                        existing.remoteId in issuedPeerAccessTokens)
            }
            if (protectsExistingAuthorization) {
                LogKit.w(
                    "拒绝以碰撞 peer ID 替换已授权 WebRTC 会话: remote=${remote.id}"
                )
                return null
            }

            var replacedExistingAuthorization = false
            val removed = existing.withConnectionLifecycleOperation {
                withDataPlaneAuthorizationOperation {
                    if (
                        !isSignalingContextCurrentLocked(expectedSignalingContext) ||
                        peerSessions[remote.id] !== existing
                    ) {
                        false
                    } else {
                        replacedExistingAuthorization =
                            existing.isConnected() ||
                                existing.remoteId in approvedPeerIds ||
                                existing.remoteId in authorizedRemoteSignalingSessionIds ||
                                existing.remoteId in issuedPeerAccessTokens
                        peerSessions.remove(remote.id)
                        pendingOutboundApprovalIds.remove(remote.id)
                        pendingInboundApprovalIds.remove(remote.id)
                        approvalStore.removePeer(remote.id)
                        true
                    }
                }
            }
            if (!removed) {
                if (!isSignalingContextCurrent(expectedSignalingContext)) return null
                continue
            }

            val remoteId = existing.remoteId
            val remoteGeneration = existing.generation
            val remoteSessionInstanceId = existing.sessionInstanceId
            existing.manualDisconnect = true
            existing.connectRequested = false
            revokePeerAuthorization(
                remoteId = remoteId,
                reason = "远端信令会话身份已替换",
                ownerSession = existing,
            )
            failActiveTransfersForPeer(
                peerId = remoteId,
                reason = "远端信令会话身份已替换",
                generation = remoteGeneration,
                sessionInstanceId = remoteSessionInstanceId,
            )
            scope.launch {
                failPendingDeviceRpcRequests(
                    reason = "远端信令会话身份已替换",
                    remoteId = remoteId,
                    generation = remoteGeneration,
                    sessionInstanceId = remoteSessionInstanceId,
                )
            }
            closeSessionResources(existing, reason = "远端信令会话身份已替换")

            val replacement = PeerSession(remote).also { session ->
                session.isOfferer = currentLocalDeviceId < remote.id
                session.remoteSignalingSessionId = senderSessionId
            }
            val installed = withDataPlaneAuthorizationOperation {
                if (
                    isSignalingContextCurrentLocked(expectedSignalingContext) &&
                    peerSessions[remote.id] == null
                ) {
                    peerSessions[remote.id] = replacement
                    true
                } else {
                    false
                }
            }
            if (installed) {
                publishPeerSessionStates()
                return replacement to replacedExistingAuthorization
            }
            if (!isSignalingContextCurrent(expectedSignalingContext)) return null
        }
    }

    protected fun connectPeerInternal(remoteId: String) {
        currentConfig ?: run {
            _lastError.value = "请先加入房间"
            return
        }
        if (remoteId.isBlank()) {
            _lastError.value = "远端 Device ID 不能为空"
            return
        }
        val session = withDataPlaneAuthorizationOperation {
            peerSessions[remoteId]
        }
        if (session == null) {
            _lastError.value = "该设备尚未通过本地连接审批"
            return
        }
        connectPeerInternal(session)
    }

    internal fun connectPeerInternal(
        session: PeerSession,
        expectedSignalingContext: WebRtcSignalingContextSnapshot? = null,
    ) {
        val remoteId = session.remoteId
        val ownsAuthorization = session.withConnectionLifecycleOperation {
            withDataPlaneAuthorizationOperation {
                peerSessions[remoteId] === session &&
                    isPeerSessionAuthorizedLocked(session) &&
                    (
                        expectedSignalingContext == null ||
                            isSignalingContextCurrentLocked(expectedSignalingContext)
                        )
            }
        }
        if (!ownsAuthorization) {
            _lastError.value = "该设备尚未通过本地连接审批"
            return
        }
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
        retirePeerAccessTokenContext("房间连接已关闭")
        sendJob?.cancel()
        sendJob = null
        sendScope = null
        closeCurrentSignalingConnection()

        val sessions = withDataPlaneAuthorizationOperation {
            val currentSessions = peerSessions.values.toList()
            peerSessions.clear()
            pendingOutboundApprovalIds.clear()
            pendingInboundApprovalIds.clear()
            approvedPeerIds.clear()
            authorizedRemoteSignalingSessionIds.clear()
            authorizedPeerSessionBindings.clear()
            approvalStore.clear()
            activeSignalingSessionId = ""
            peerAccessTokenDeliveries.clear()
            issuedPeerAccessTokens.clear()
            currentSessions
        }
        scope.launch {
            failPendingDeviceRpcRequests("房间连接已关闭")
        }
        scope.launch {
            failPendingFileStreamWaiters("房间连接已关闭")
        }
        scope.launch {
            failAllFileStreamTransferControls("房间连接已关闭")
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
            transferProgressOperation.withReentrantLock {
                latestTransfers.clear()
                loggedTransferProgress.clear()
                loggedTransferTimeMs.clear()
                publishedTransferBytes.clear()
                publishedTransferTimeMs.clear()
                _transfers.value = emptyMap()
            }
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
        withDataPlaneAuthorizationOperation {
            activeSignalingSessionId = ""
            signalingClient = signaling
        }
        signaling.connect(scope)
        signalingJob = signaling.messages.onEach { message ->
            if (captureSignalingContext(signaling) == null) return@onEach
            if (!acceptAuthoritativeWssSignalingMessage(message, signaling)) {
                handleUnexpectedRoomDisconnect("Signaling server did not provide authoritative session identity")
                return@onEach
            }
            val signalingContext =
                captureSignalingContext(signaling) ?: return@onEach
            handleSignal(message, signalingContext)
        }.launchIn(scope)
        signalingFailureJob = signaling.failureEvents.onEach { error ->
            if (signalingClient !== signaling) return@onEach
            _lastError.value = error.message ?: "HTTP WebRTC 信令连接失败"
            _connectionStatus.value = WebRtcConnectionStatus.Error
        }.launchIn(scope)
        signalingClosedJob = signaling.closedEvents.onEach {
            if (signalingClient !== signaling) return@onEach
            withDataPlaneAuthorizationOperation {
                if (signalingClient === signaling) {
                    signalingClient = null
                }
            }
            signalingJob?.cancel()
            signalingJob = null
            if (currentConfig == null) return@onEach
            handleUnexpectedRoomDisconnect("Signaling WebSocket disconnected")
        }.launchIn(scope)

        val joinSignalingContext = captureSignalingContext(signaling) ?: return
        scope.launch {
            sendSignaling(
                message = SignalingMessage(
                    type = "join",
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    ts = nowMs()
                ),
                expectedSignalingContext = joinSignalingContext,
            )
        }
    }

    internal fun acceptAuthoritativeWssSignalingMessage(
        message: SignalingMessage,
        expectedClient: WebRtcRoomConnectionProbeClient? = null,
    ): Boolean {
        var rejectionMessage: String? = null
        var validationContextEpoch: Long? = null
        val accepted = withDataPlaneAuthorizationOperation {
            if (expectedClient != null && signalingClient !== expectedClient) {
                return@withDataPlaneAuthorizationOperation false
            }
            validationContextEpoch = peerAccessTokenContextEpoch
            if (message.type == "joined") {
                val config = currentConfig
                if (
                    config == null ||
                    message.roomId != config.roomId ||
                    message.from?.id != currentLocalDeviceId
                ) {
                    rejectionMessage = "WSS joined 消息与当前房间或本机身份不匹配"
                    return@withDataPlaneAuthorizationOperation false
                }
                val serverAssignedSessionId = normalizedSenderSessionId(message)
                if (serverAssignedSessionId == null) {
                    rejectionMessage = "WSS 信令服务器未提供有效的权威会话身份"
                    return@withDataPlaneAuthorizationOperation false
                }
                if (
                    activeSignalingSessionId.isNotBlank() &&
                    activeSignalingSessionId != serverAssignedSessionId
                ) {
                    rejectionMessage = "WSS 信令服务器在同一连接中更换了会话身份"
                    return@withDataPlaneAuthorizationOperation false
                }
                activeSignalingSessionId = serverAssignedSessionId
                return@withDataPlaneAuthorizationOperation true
            }
            if (message.roomId != currentConfig?.roomId) {
                rejectionMessage = "WSS 信令消息与当前房间不匹配"
                return@withDataPlaneAuthorizationOperation false
            }
            if (activeSignalingSessionId.isBlank()) {
                rejectionMessage = "WSS 信令服务器尚未确认权威会话身份"
                return@withDataPlaneAuthorizationOperation false
            }
            true
        }
        val error = rejectionMessage
        if (
            !accepted &&
            error != null &&
            withDataPlaneAuthorizationOperation {
                validationContextEpoch == peerAccessTokenContextEpoch &&
                    (expectedClient == null || signalingClient === expectedClient)
            }
        ) {
            _lastError.value = error
        }
        return accepted
    }

    fun connectBrowserHttpSignalingHost(baseUrl: String) {
        connectBrowserHttpSignaling(
            baseUrl = baseUrl,
            role = HttpWebRtcSignalingRole.Host,
            incompleteMessage = "浏览器 WebRTC 连接参数不完整"
        )
    }

    fun connectBrowserHttpSignalingClient(baseUrl: String) {
        connectBrowserHttpSignaling(
            baseUrl = baseUrl,
            role = HttpWebRtcSignalingRole.Browser,
            incompleteMessage = "浏览器 WebRTC 服务器地址不能为空"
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
        withDataPlaneAuthorizationOperation {
            activeSignalingSessionId = secureRandomToken(16)
            signalingClient = signaling
        }
        signalingJob = signaling.messages.onEach { message ->
            if (signalingClient !== signaling) return@onEach
            activateHttpSignalingSession(signaling.sessionId, signaling)
            val signalingContext =
                captureSignalingContext(signaling) ?: return@onEach
            handleSignal(message, signalingContext)
        }.launchIn(scope)
        signalingOpenedJob = signaling.openedEvents.onEach {
            if (signalingClient !== signaling) return@onEach
            activateHttpSignalingSession(signaling.sessionId, signaling)
            val state = resolveHttpSignalingOpenedRoomState(
                currentConfig = currentConfig,
                openedConfig = config,
            ) ?: return@onEach
            _activeRoomConfig.value = state.activeRoomConfig
            _connectionStatus.value = state.connectionStatus
        }.launchIn(scope)
        signalingFailureJob = signaling.failureEvents.onEach { error ->
            if (signalingClient !== signaling) return@onEach
            _lastError.value = error.message ?: "HTTP WebRTC 信令连接失败"
            _connectionStatus.value = WebRtcConnectionStatus.Error
        }.launchIn(scope)
        signalingClosedJob = signaling.closedEvents.onEach {
            if (signalingClient !== signaling) return@onEach
            withDataPlaneAuthorizationOperation {
                if (signalingClient === signaling) {
                    signalingClient = null
                }
            }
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

    private fun activateHttpSignalingSession(
        sessionId: String,
        expectedClient: WebRtcRoomConnectionProbeClient? = null,
    ) {
        if (sessionId.isBlank()) return
        val activation = withDataPlaneAuthorizationOperation {
            if (expectedClient != null && signalingClient !== expectedClient) {
                return@withDataPlaneAuthorizationOperation null
            }
            if (activeSignalingSessionId == sessionId) {
                return@withDataPlaneAuthorizationOperation null
            }
            val retiredContextEpoch = retirePeerAccessTokenContextLocked()
            activeSignalingSessionId = sessionId
            pendingOutboundApprovalIds.clear()
            pendingInboundApprovalIds.clear()
            approvedPeerIds.clear()
            authorizedRemoteSignalingSessionIds.clear()
            authorizedPeerSessionBindings.clear()
            approvalStore.clear()
            peerAccessTokenDeliveries.clear()
            issuedPeerAccessTokens.clear()
            val sessions = peerSessions.values.toList()
            peerSessions.clear()
            retiredContextEpoch to sessions
        } ?: return
        notifyRetiredPeerAccessTokenContext(
            reason = "HTTP 信令会话已切换",
            retiredContextEpoch = activation.first,
        )
        activation.second.forEach { session ->
            val generation = session.generation
            val peerConnection = session.peerConnection
            session.manualDisconnect = true
            session.connectRequested = false
            failActiveTransfersForPeer(
                peerId = session.remoteId,
                reason = "HTTP 信令会话已切换",
                generation = generation,
                sessionInstanceId = session.sessionInstanceId,
            )
            scope.launch {
                failPendingDeviceRpcRequests(
                    reason = "HTTP 信令会话已切换",
                    remoteId = session.remoteId,
                    generation = generation,
                    sessionInstanceId = session.sessionInstanceId,
                )
            }
            closeSessionResources(
                session = session,
                reason = "HTTP 信令会话已切换",
                expectedGeneration = generation,
                expectedPeerConnection = peerConnection,
            )
        }
        publishPeerSessionStates()
        scope.launch {
            failPendingFileStreamWaiters("HTTP 信令会话已切换")
        }
        scope.launch {
            failAllFileStreamTransferControls("HTTP 信令会话已切换")
        }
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
        val client = withDataPlaneAuthorizationOperation {
            signalingClient.also {
                signalingClient = null
            }
        }
        scope.launch {
            client?.close()
        }
    }

    protected fun handleUnexpectedRoomDisconnect(reason: String) {
        if (currentConfig == null) return
        LogKit.w("WebRTC room disconnected: $reason")
        disconnectInternal(clearConfig = false, clearTransfers = true)
        _connectionStatus.value = WebRtcConnectionStatus.Disconnected
        _lastError.value = "WebRTC 房间连接已关闭，请手动重新连接"
    }

    private fun handleUnexpectedPeerDisconnect(
        session: PeerSession,
        reason: String,
        status: WebRtcConnectionStatus = WebRtcConnectionStatus.Disconnected,
        expectedGeneration: Int,
        expectedPeerConnection: WebRtcPeerConnection? = null,
    ) {
        if (session.manualDisconnect) return
        val closingOwner = session.peerAccessTokenOwner()
        val nextGeneration = closeSessionResources(
            session = session,
            reason = reason,
            expectedGeneration = expectedGeneration,
            expectedPeerConnection = expectedPeerConnection,
        )
        if (nextGeneration == null) {
            if (
                session.generation != expectedGeneration ||
                session.isConnectionGenerationActive(expectedGeneration)
            ) {
                return
            }
            if (
                revokePeerAuthorization(
                    remoteId = session.remoteId,
                    reason = reason,
                    ownerSession = session,
                    expectedOwner = closingOwner,
                ) == null
            ) {
                return
            }
            val revokedOwner = session.peerAccessTokenOwner()
            if (!session.markClosingDisconnectedForOwner(revokedOwner, status)) return
            failActiveTransfersForPeer(
                peerId = session.remoteId,
                reason = reason,
                generation = expectedGeneration,
                sessionInstanceId = session.sessionInstanceId,
            )
            _lastError.value =
                "与设备 ${session.peer.name?.takeIf { it.isNotBlank() } ?: session.remoteId} 的连接已断开，请手动重新连接"
            publishPeerSessionStates()
            return
        }
        val cleanupOwner = session.withConnectionLifecycleOperation {
            withDataPlaneAuthorizationOperation {
                if (
                    peerSessions[session.remoteId] !== session ||
                    session.generation != nextGeneration ||
                    session.peerConnection != null
                ) {
                    null
                } else {
                    session.peerAccessTokenOwner()
                }
            }
        } ?: return
        if (
            revokePeerAuthorization(
                remoteId = session.remoteId,
                reason = reason,
                ownerSession = session,
                expectedOwner = cleanupOwner,
            ) == null
        ) {
            return
        }
        val revokedOwner = session.peerAccessTokenOwner()
        if (!session.markDisconnectedForOwner(revokedOwner, status)) return
        failActiveTransfersForPeer(
            peerId = session.remoteId,
            reason = reason,
            generation = expectedGeneration,
            sessionInstanceId = session.sessionInstanceId,
        )
        _lastError.value =
            "与设备 ${session.peer.name?.takeIf { it.isNotBlank() } ?: session.remoteId} 的连接已断开，请手动重新连接"
        publishPeerSessionStates()
    }

    protected fun handleSignal(message: SignalingMessage) {
        val signalingContext = captureSignalingContext() ?: return
        handleSignal(message, signalingContext)
    }

    private fun handleSignal(
        message: SignalingMessage,
        signalingContext: WebRtcSignalingContextSnapshot,
    ) {
        val signalingIdentity = withDataPlaneAuthorizationOperation {
            if (!isSignalingContextCurrentLocked(signalingContext)) {
                null
            } else {
                currentConfig?.let { config -> config to currentLocalDeviceId }
            }
        } ?: return
        val (config, localDeviceId) = signalingIdentity
        if (message.roomId != null && message.roomId != config.roomId) {
            publishSignalingErrorIfCurrent(
                signalingContext,
                "忽略来自其他房间的 WebRTC 信令",
            )
            return
        }
        LogKit.d(
            "Signal recv: type=${message.type} from=${message.from?.id} " +
                "senderSession=${message.senderSessionId} to=${message.to?.id} room=${message.roomId}"
        )
        if (message.type != "peer-left") {
            message.from?.let {
                updatePeers(
                    localId = localDeviceId,
                    peers = listOf(it),
                    appendOnly = true,
                    expectedSignalingContext = signalingContext,
                )
            }
        }
        when (message.type) {
            "joined" -> {
                val peers = message.peers.orEmpty()
                mutateSignalingStateIfCurrent(signalingContext) {
                    _connectionStatus.value = WebRtcConnectionStatus.Connected
                }
                updatePeers(
                    localId = localDeviceId,
                    peers = peers,
                    expectedSignalingContext = signalingContext,
                )
            }

            "peer-joined" -> {
                message.from?.let { peer ->
                    updatePeers(
                        localId = localDeviceId,
                        peers = listOf(peer),
                        appendOnly = true,
                        expectedSignalingContext = signalingContext,
                    )
                }
            }

            "connect-request" -> {
                val remote = message.from ?: return
                val senderSessionId = requireSenderSessionId(
                    message = message,
                    remoteId = remote.id,
                    signalingContext = signalingContext,
                ) ?: return
                val requestId = message.requestId?.takeIf { id ->
                    id.length in MIN_SIGNALING_REQUEST_ID_LENGTH..MAX_SIGNALING_REQUEST_ID_LENGTH &&
                        id.encodeToByteArray().size <= MAX_SIGNALING_REQUEST_ID_LENGTH
                } ?: run {
                    publishSignalingErrorIfCurrent(
                        signalingContext,
                        "连接请求缺少关联 ID",
                    )
                    return
                }
                val signalingSessionId =
                    signalingContext.localSignalingSessionId
                        .takeIf { it.isNotBlank() } ?: return
                val (session, replacedExistingAuthorization) =
                    ensureSessionForRemoteSignalingIdentity(
                        remote = remote,
                        senderSessionId = senderSessionId,
                        expectedSignalingContext = signalingContext,
                    ) ?: return
                val shouldResetExistingAuthorization =
                    shouldResetApprovalOnInboundConnectRequest(
                        isConnected = session.isConnected(),
                        isSameAuthorizedRemoteSession =
                            isSignalFromAuthorizedPeerSession(session, senderSessionId),
                    )
                if (shouldResetExistingAuthorization) {
                    val revokedTransferOwner = session.retireFileStreamTransferOwner()
                    revokePeerAuthorization(
                        remoteId = remote.id,
                        reason = "连接请求已使原访问令牌授权失效",
                        ownerSession = session,
                    )
                    scope.launch {
                        failFileStreamTransferControlsForOwner(
                            owner = revokedTransferOwner,
                            reason = "连接请求已使原文件流授权失效",
                        )
                    }
                }
                val registered = withDataPlaneAuthorizationOperation {
                    if (
                        !isSignalingContextCurrentLocked(signalingContext) ||
                        peerSessions[remote.id] !== session ||
                        session.remoteSignalingSessionId != senderSessionId
                    ) {
                        false
                    } else {
                        runCatching {
                            approvalStore.registerInbound(
                                signalingSessionId = signalingSessionId,
                                localPeerId = localDeviceId,
                                remotePeerId = remote.id,
                                requestId = requestId,
                            )
                            pendingInboundApprovalIds += remote.id
                        }.isSuccess
                    }
                }
                if (!registered) {
                    val removedUnapprovedSession = withDataPlaneAuthorizationOperation {
                        if (
                            isSignalingContextCurrentLocked(signalingContext) &&
                            peerSessions[remote.id] === session &&
                            !session.isConnected() &&
                            remote.id !in approvedPeerIds &&
                            remote.id !in authorizedRemoteSignalingSessionIds &&
                            remote.id !in issuedPeerAccessTokens &&
                            remote.id !in pendingInboundApprovalIds &&
                            remote.id !in pendingOutboundApprovalIds
                        ) {
                            peerSessions.remove(remote.id)
                            true
                        } else {
                            false
                        }
                    }
                    if (removedUnapprovedSession) {
                        closeSessionResources(session, reason = "连接请求未通过准入限制")
                    }
                    publishSignalingErrorIfCurrent(
                        signalingContext,
                        "连接请求关联无效",
                    )
                    return
                }
                publishPeerSessionStates()
                val requestOwner = WebRtcConnectRequestOwner(
                    signalingContextEpoch = signalingContext.contextEpoch,
                    localSignalingSessionId = signalingSessionId,
                    remoteId = remote.id,
                    remoteSignalingSessionId = senderSessionId,
                    requestId = requestId,
                )
                if (
                    isConnectRequestOwnerCurrent(
                        owner = requestOwner,
                        expectedRoomId = config.roomId,
                    )
                ) {
                    _connectRequests.tryEmit(
                        WebRtcConnectRequestEvent(
                            peer = remote,
                            roomId = config.roomId,
                            owner = requestOwner,
                            replacedExistingAuthorization =
                                replacedExistingAuthorization ||
                                    shouldResetExistingAuthorization,
                        )
                    )
                }
            }

            "connect-approved" -> {
                val remote = message.from ?: return
                val senderSessionId = requireSenderSessionId(
                    message = message,
                    remoteId = remote.id,
                    signalingContext = signalingContext,
                ) ?: return
                val requestId = message.requestId.orEmpty()
                val signalingSessionId =
                    signalingContext.localSignalingSessionId
                        .takeIf { it.isNotBlank() } ?: return
                val completed = withDataPlaneAuthorizationOperation {
                    isSignalingContextCurrentLocked(signalingContext) &&
                        approvalStore.complete(
                            signalingSessionId = signalingSessionId,
                            localPeerId = localDeviceId,
                            remotePeerId = remote.id,
                            requestId = requestId,
                            direction = WebRtcApprovalDirection.Outbound,
                            terminalState = WebRtcApprovalState.Approved,
                        )
                }
                if (!completed) {
                    publishSignalingErrorIfCurrent(
                        signalingContext,
                        "忽略未关联或已消费的连接批准",
                    )
                    LogKit.w("忽略未关联连接批准: remote=${remote.id}")
                    return
                }
                val session = ensureSessionForRemoteSignalingIdentity(
                    remote = remote,
                    senderSessionId = senderSessionId,
                    expectedSignalingContext = signalingContext,
                )?.first ?: return
                val previousPeerConnection = session.peerConnection
                withDataPlaneAuthorizationOperation {
                    if (isSignalingContextCurrentLocked(signalingContext)) {
                        pendingOutboundApprovalIds.remove(remote.id)
                        pendingInboundApprovalIds.remove(remote.id)
                    }
                }
                if (
                    !bindPeerAuthorization(
                        session = session,
                        expectedSignalingContext = signalingContext,
                    )
                ) {
                    publishSignalingErrorIfCurrent(
                        signalingContext,
                        "连接批准缺少远端会话身份",
                    )
                    return
                }
                setupPeerConnection(session)
                if (
                    session.peerConnection == null ||
                    (
                        previousPeerConnection != null &&
                            session.peerConnection === previousPeerConnection
                        )
                ) {
                    revokePeerAuthorization(
                        remoteId = session.remoteId,
                        reason = "无法为重新批准的会话替换数据面",
                        ownerSession = session,
                    )
                    publishSignalingErrorIfCurrent(
                        signalingContext,
                        "重新批准连接时无法替换旧数据面",
                    )
                    return
                }
                publishPeerSessionStates()
                connectPeerInternal(
                    session = session,
                    expectedSignalingContext = signalingContext,
                )
            }

            "connect-rejected" -> {
                val remote = message.from ?: return
                val senderSessionId = requireSenderSessionId(
                    message = message,
                    remoteId = remote.id,
                    signalingContext = signalingContext,
                ) ?: return
                val requestId = message.requestId.orEmpty()
                val signalingSessionId =
                    signalingContext.localSignalingSessionId
                        .takeIf { it.isNotBlank() } ?: return
                val completed = withDataPlaneAuthorizationOperation {
                    isSignalingContextCurrentLocked(signalingContext) &&
                        approvalStore.complete(
                            signalingSessionId = signalingSessionId,
                            localPeerId = localDeviceId,
                            remotePeerId = remote.id,
                            requestId = requestId,
                            direction = WebRtcApprovalDirection.Outbound,
                            terminalState = WebRtcApprovalState.Rejected,
                        )
                }
                if (!completed) {
                    publishSignalingErrorIfCurrent(
                        signalingContext,
                        "忽略未关联或已消费的连接拒绝",
                    )
                    LogKit.w("忽略未关联连接拒绝: remote=${remote.id}")
                    return
                }
                val session = ensureSessionForRemoteSignalingIdentity(
                    remote = remote,
                    senderSessionId = senderSessionId,
                    expectedSignalingContext = signalingContext,
                )?.first ?: return
                val canPreserveConnectedSession =
                    session.isConnected() &&
                        isSignalFromAuthorizedPeerSession(session, senderSessionId)
                withDataPlaneAuthorizationOperation {
                    if (isSignalingContextCurrentLocked(signalingContext)) {
                        pendingOutboundApprovalIds.remove(remote.id)
                        pendingInboundApprovalIds.remove(remote.id)
                    }
                }
                if (
                    shouldDisconnectOnConnectRejected(
                        isConnected = canPreserveConnectedSession,
                        hasPendingAccessTokenRequest = false,
                    )
                ) {
                    revokePeerAuthorization(
                        remoteId = remote.id,
                        reason = "远端已拒绝连接请求",
                        ownerSession = session,
                    )
                    session.connectRequested = false
                    session.status = WebRtcConnectionStatus.Error
                    session.manualDisconnect = true
                    closeSessionPeerConnection(session)
                }
                publishPeerSessionStates()
                publishSignalingErrorIfCurrent(
                    signalingContext,
                    message.errorMessage ?: "远端拒绝了连接请求",
                )
            }

            "offer" -> {
                val sdp = message.sdp ?: return
                val remote = message.from ?: return
                val negotiationId = message.requestId
                    ?.takeIf(::isValidPeerConnectionNegotiationId)
                    ?: run {
                        publishSignalingErrorIfCurrent(
                            signalingContext,
                            "忽略缺少有效协商标识的 WebRTC offer",
                        )
                        return
                    }
                val senderSessionId = requireSenderSessionId(
                    message = message,
                    remoteId = remote.id,
                    signalingContext = signalingContext,
                ) ?: return
                val session = peerSessionForSignalingContext(
                    remoteId = remote.id,
                    signalingContext = signalingContext,
                )
                if (
                    session == null ||
                    !isSignalFromAuthorizedPeerSession(session, senderSessionId)
                ) {
                    publishSignalingErrorIfCurrent(
                        signalingContext,
                        "未获授权的 WebRTC 连接请求",
                    )
                    LogKit.w(
                        "忽略未授权 offer: remote=${remote.id} senderSession=$senderSessionId"
                    )
                    return
                }
                val prepared = withDataPlaneAuthorizationOperation {
                    if (
                        !isSignalingContextCurrentLocked(signalingContext) ||
                        peerSessions[remote.id] !== session ||
                        session.remoteSignalingSessionId != senderSessionId ||
                        !isPeerSessionAuthorizedLocked(session)
                    ) {
                        false
                    } else {
                        session.peer = mergeSignalingDevice(session.peer, remote)
                        session.manualDisconnect = false
                        session.connectRequested = true
                        session.isOfferer = false
                        _suggestedRemoteId.value = remote.id
                        if (_selectedTransferPeerId.value.isNullOrBlank()) {
                            _selectedTransferPeerId.value = remote.id
                        }
                        true
                    }
                }
                if (!prepared) return
                if (session.peerConnection == null) {
                    setupPeerConnection(session)
                }
                val pc = session.peerConnection ?: return
                val generation = session.generation
                if (
                    !session.bindPeerConnectionNegotiationId(
                        expectedGeneration = generation,
                        expectedConnection = pc,
                        negotiationId = negotiationId,
                    )
                ) {
                    return
                }
                scope.launch {
                    runCatching {
                        if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                            throw CancellationException("PeerConnection 已替换")
                        }
                        pc.setRemoteDescription(WebRtcSessionDescription(WebRtcSdpType.Offer, sdp))
                        if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                            throw CancellationException("PeerConnection 已替换")
                        }
                        val answer = pc.createAnswer()
                        if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                            throw CancellationException("PeerConnection 已替换")
                        }
                        pc.setLocalDescription(answer)
                        if (
                            !session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId) ||
                            !isPeerSessionAuthorized(session)
                        ) {
                            throw CancellationException("PeerConnection 授权已失效")
                        }
                        sendSignaling(
                            message = SignalingMessage(
                                type = "answer",
                                requestId = negotiationId,
                                roomId = config.roomId,
                                from = resolveLocalDevice(config),
                                to = session.peer.asTargetDevice(),
                                sdp = answer.sdp,
                                ts = nowMs()
                            ),
                            expectedSignalingContext = signalingContext,
                        )
                    }.onFailure { error ->
                        if (error is CancellationException) return@onFailure
                        if (
                            !session.updatePeerConnectionState(
                                expectedGeneration = generation,
                                expectedConnection = pc,
                                state = session.peerConnectionState
                                    ?: WebRtcPeerConnectionState.New,
                                connectionStatus = WebRtcConnectionStatus.Error,
                            )
                        ) {
                            return@onFailure
                        }
                        publishPeerSessionStates()
                        publishSignalingErrorIfCurrent(
                            signalingContext,
                            error.message ?: "处理 offer 失败",
                        )
                        LogKit.w("处理 WebRTC offer 失败: remote=${session.remoteId} ${error.message}")
                    }
                }
            }

            "answer" -> {
                val sdp = message.sdp ?: return
                val remote = message.from ?: return
                val negotiationId = message.requestId
                    ?.takeIf(::isValidPeerConnectionNegotiationId)
                    ?: return
                val senderSessionId = requireSenderSessionId(
                    message = message,
                    remoteId = remote.id,
                    signalingContext = signalingContext,
                ) ?: return
                val session = peerSessionForSignalingContext(
                    remoteId = remote.id,
                    signalingContext = signalingContext,
                )
                if (
                    session == null ||
                    !isSignalFromAuthorizedPeerSession(session, senderSessionId)
                ) {
                    publishSignalingErrorIfCurrent(
                        signalingContext,
                        "忽略未授权的 WebRTC answer",
                    )
                    return
                }
                val answerOwnerCurrent = withDataPlaneAuthorizationOperation {
                    if (
                        !isSignalingContextCurrentLocked(signalingContext) ||
                        peerSessions[remote.id] !== session ||
                        session.remoteSignalingSessionId != senderSessionId ||
                        !isPeerSessionAuthorizedLocked(session)
                    ) {
                        false
                    } else {
                        session.peer = mergeSignalingDevice(session.peer, remote)
                        true
                    }
                }
                if (!answerOwnerCurrent) return
                val pc = session.peerConnection ?: return
                val generation = session.generation
                if (
                    session.peerConnectionNegotiationId(generation, pc) != negotiationId
                ) {
                    LogKit.w("忽略不属于当前协商的 WebRTC answer: remote=${session.remoteId}")
                    return
                }
                scope.launch {
                    runCatching {
                        if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                            throw CancellationException("PeerConnection 已替换")
                        }
                        pc.setRemoteDescription(
                            WebRtcSessionDescription(WebRtcSdpType.Answer, sdp)
                        )
                        if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                            throw CancellationException("PeerConnection 已替换")
                        }
                    }.onFailure { error ->
                        if (error is CancellationException) return@onFailure
                        if (
                            !session.updatePeerConnectionState(
                                expectedGeneration = generation,
                                expectedConnection = pc,
                                state = session.peerConnectionState
                                    ?: WebRtcPeerConnectionState.New,
                                connectionStatus = WebRtcConnectionStatus.Error,
                            )
                        ) {
                            return@onFailure
                        }
                        publishPeerSessionStates()
                        publishSignalingErrorIfCurrent(
                            signalingContext,
                            error.message ?: "处理 answer 失败",
                        )
                        LogKit.w("处理 WebRTC answer 失败: remote=${session.remoteId} ${error.message}")
                    }
                }
            }

            "ice" -> {
                val candidate = message.candidate ?: return
                val remote = message.from ?: return
                val negotiationId = message.requestId
                    ?.takeIf(::isValidPeerConnectionNegotiationId)
                    ?: return
                val senderSessionId = requireSenderSessionId(
                    message = message,
                    remoteId = remote.id,
                    signalingContext = signalingContext,
                ) ?: return
                val session = peerSessionForSignalingContext(
                    remoteId = remote.id,
                    signalingContext = signalingContext,
                )
                if (
                    session == null ||
                    !isSignalFromAuthorizedPeerSession(session, senderSessionId)
                ) {
                    publishSignalingErrorIfCurrent(
                        signalingContext,
                        "忽略未授权的 WebRTC ICE",
                    )
                    return
                }
                val iceOwnerCurrent = withDataPlaneAuthorizationOperation {
                    if (
                        !isSignalingContextCurrentLocked(signalingContext) ||
                        peerSessions[remote.id] !== session ||
                        session.remoteSignalingSessionId != senderSessionId ||
                        !isPeerSessionAuthorizedLocked(session)
                    ) {
                        false
                    } else {
                        session.peer = mergeSignalingDevice(session.peer, remote)
                        true
                    }
                }
                if (!iceOwnerCurrent) return
                if (session.peerConnection == null) {
                    setupPeerConnection(session)
                }
                val pc = session.peerConnection ?: return
                val generation = session.generation
                val iceCandidate = WebRtcIceCandidate(
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex,
                    candidate = candidate.candidate
                )
                val admission = session.tryAdmitRemoteIceCandidate(
                    expectedGeneration = generation,
                    expectedConnection = pc,
                    negotiationId = negotiationId,
                    candidate = iceCandidate,
                    limit = NetworkSecurityDefaults.networkWork.maxQueueFrames,
                )
                when (admission.status) {
                    RemoteIceCandidateAdmissionStatus.Stale -> {
                        LogKit.w(
                            "忽略不属于当前协商的 WebRTC ICE: remote=${session.remoteId}"
                        )
                        return
                    }
                    RemoteIceCandidateAdmissionStatus.LimitExceeded -> {
                        publishSignalingErrorIfCurrent(
                            signalingContext,
                            "远端 ICE 候选数量超过安全上限",
                        )
                        return
                    }
                    RemoteIceCandidateAdmissionStatus.Accepted -> Unit
                }
                if (admission.relayChanged) {
                    LogKit.i(
                        "Relay detection updated: peer=${session.remoteId} " +
                            "isRelay=${admission.isRelay} " +
                            "candidates=${admission.candidateCount}"
                    )
                }
                scope.launch {
                    runCatching {
                        if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                            throw CancellationException("PeerConnection 已替换")
                        }
                        pc.addIceCandidate(iceCandidate)
                        if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                            throw CancellationException("PeerConnection 已替换")
                        }
                    }.onFailure { error ->
                        if (error is CancellationException) return@onFailure
                        LogKit.w("添加 ICE 失败: remote=${session.remoteId} ${error.message}")
                    }
                }
            }

            "peer-left" -> {
                val remote = message.from ?: return
                val remoteId = remote.id
                val senderSessionId = requireSenderSessionId(
                    message = message,
                    remoteId = remoteId,
                    signalingContext = signalingContext,
                ) ?: return
                val existingSession = withDataPlaneAuthorizationOperation {
                    if (isSignalingContextCurrentLocked(signalingContext)) {
                        peerSessions[remoteId]?.takeIf { session ->
                            session.remoteSignalingSessionId == senderSessionId
                        }
                    } else {
                        null
                    }
                }
                if (existingSession == null) {
                    LogKit.w(
                        "忽略不匹配当前远端会话的离线事件: " +
                            "remote=$remoteId senderSession=$senderSessionId"
                    )
                    return
                }
                val remoteGeneration = existingSession.generation
                val remoteSessionInstanceId = existingSession.sessionInstanceId
                updatePeers(
                    localId = localDeviceId,
                    peers = listOf(SignalingDevice(id = remoteId)),
                    removeOnly = true,
                    expectedSignalingContext = signalingContext,
                )
                val removedSession = withDataPlaneAuthorizationOperation {
                    if (
                        isSignalingContextCurrentLocked(signalingContext) &&
                        peerSessions[remoteId] === existingSession &&
                        existingSession.remoteSignalingSessionId == senderSessionId
                    ) {
                        pendingOutboundApprovalIds.remove(remoteId)
                        pendingInboundApprovalIds.remove(remoteId)
                        approvalStore.removePeer(remoteId)
                        peerSessions.remove(remoteId)
                    } else {
                        null
                    }
                } ?: return
                revokePeerAuthorization(
                    remoteId = remoteId,
                    reason = "远端已离线",
                    ownerSession = removedSession,
                )
                scope.launch {
                    failPendingDeviceRpcRequests(
                        reason = "远端已离线",
                        remoteId = remoteId,
                        generation = remoteGeneration,
                        sessionInstanceId = remoteSessionInstanceId,
                    )
                }
                removedSession.let { session ->
                    session.manualDisconnect = true
                    session.connectRequested = false
                    failActiveTransfersForPeer(
                        peerId = remoteId,
                        reason = "远端已离线",
                        generation = remoteGeneration,
                        sessionInstanceId = remoteSessionInstanceId,
                    )
                    closeSessionResources(session, reason = "远端已离线")
                }
                publishPeerSessionStates()
            }

            "error" -> {
                mutateSignalingStateIfCurrent(signalingContext) {
                    _lastError.value = message.errorMessage ?: message.code ?: "信令错误"
                    _connectionStatus.value = WebRtcConnectionStatus.Error
                }
            }
        }
    }

    private fun peerSessionForSignalingContext(
        remoteId: String,
        signalingContext: WebRtcSignalingContextSnapshot,
    ): PeerSession? {
        return withDataPlaneAuthorizationOperation {
            if (isSignalingContextCurrentLocked(signalingContext)) {
                peerSessions[remoteId]
            } else {
                null
            }
        }
    }

    private fun ensureSessionLocked(
        remoteId: String,
        discoveredPeer: SignalingDevice?,
    ): PeerSession {
        return peerSessions[remoteId]?.also { existing ->
            if (discoveredPeer != null) {
                existing.peer = mergeSignalingDevice(existing.peer, discoveredPeer)
            }
        } ?: PeerSession(discoveredPeer ?: SignalingDevice(id = remoteId)).also { created ->
            created.isOfferer = currentLocalDeviceId < remoteId
            peerSessions[remoteId] = created
        }
    }

    internal fun ensureSession(remoteId: String, incomingPeer: SignalingDevice? = null): PeerSession {
        val discoveredPeer =
            incomingPeer ?: _availablePeers.value.firstOrNull { it.id == remoteId }
        val session = withDataPlaneAuthorizationOperation {
            ensureSessionLocked(remoteId, discoveredPeer)
        }
        publishPeerSessionStates()
        return session
    }

    internal fun ensureSessionForSignalingContext(
        remoteId: String,
        expectedSignalingContext: WebRtcSignalingContextSnapshot,
        incomingPeer: SignalingDevice? = null,
    ): PeerSession? {
        val discoveredPeer =
            incomingPeer ?: _availablePeers.value.firstOrNull { it.id == remoteId }
        val session = withDataPlaneAuthorizationOperation {
            if (!isSignalingContextCurrentLocked(expectedSignalingContext)) {
                null
            } else {
                ensureSessionLocked(remoteId, discoveredPeer)
            }
        }
        if (session != null) {
            publishPeerSessionStates()
        }
        return session
    }

    internal fun setupPeerConnection(session: PeerSession) {
        val config = currentConfig ?: return
        if (config.requiresTurnCredentialRefresh()) {
            scope.launch {
                val refreshedIceServers = config.resolveIceServersForPeer().getOrElse { error ->
                    if (currentConfig === config && isPeerSessionAuthorized(session)) {
                        session.status = WebRtcConnectionStatus.Error
                        publishPeerSessionStates()
                        _lastError.value =
                            "获取 TURN 临时凭据失败: ${error.message ?: "unknown"}"
                    }
                    return@launch
                }
                setupPeerConnectionWithIceServers(session, config, refreshedIceServers)
            }
            return
        }
        setupPeerConnectionWithIceServers(session, config, config.iceServers)
    }

    private fun setupPeerConnectionWithIceServers(
        session: PeerSession,
        config: WebRtcConfig,
        iceServers: List<WebRtcIceServerConfig>,
    ) {
        if (!isPeerSessionAuthorized(session)) {
            _lastError.value = "拒绝为未审批设备创建 PeerConnection"
            return
        }
        if (currentConfig !== config) return
        val signalingContext = captureSignalingContext() ?: return
        val otherActiveConnections = currentPeerSessionsSnapshot().count { candidate ->
            candidate !== session &&
                candidate.withConnectionLifecycleOperation {
                    candidate.peerConnection != null
                }
        }
        if (
            !canAllocatePeerConnection(
                otherActiveConnections,
                NetworkSecurityDefaults.networkWork.maxPeerSessions,
            )
        ) {
            _lastError.value = "WebRTC PeerConnection 数量超过安全上限"
            return
        }
        val generation = closeSessionPeerConnection(session) ?: return
        if (session.receiveStateGeneration != generation) {
            publishSignalingErrorIfCurrent(
                signalingContext,
                "旧接收状态仍在清理，请重试连接",
            )
            return
        }
        val pc = createPeerConnection(iceServers, session.remoteId).getOrElse { error ->
            if (
                session.generation == generation &&
                session.peerConnection == null
            ) {
                session.status = WebRtcConnectionStatus.Error
                publishPeerSessionStates()
            }
            _lastError.value = "创建 PeerConnection 失败: ${error.message ?: "unknown"}"
            return
        }
        val installed = session.withConnectionLifecycleOperation {
            withDataPlaneAuthorizationOperation {
                peerSessions[session.remoteId] === session &&
                    currentConfig === config &&
                    isSignalingContextCurrentLocked(signalingContext) &&
                    isPeerSessionAuthorizedLocked(session) &&
                    session.receiveStateGeneration == generation &&
                    session.installPeerConnection(generation, pc)
            }
        }
        if (!installed) {
            runCatching { pc.close() }
            return
        }
        publishPeerSessionStates()

        pc.onIceCandidate.onEach { candidate ->
            if (!session.isPeerConnectionOwner(generation, pc)) return@onEach
            if (!isPeerSessionAuthorized(session)) return@onEach
            if (candidate.candidate.isBlank()) return@onEach
            val negotiationId =
                session.peerConnectionNegotiationId(generation, pc) ?: return@onEach
            if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                return@onEach
            }
            sendSignaling(
                message = SignalingMessage(
                    type = "ice",
                    requestId = negotiationId,
                    roomId = config.roomId,
                    from = resolveLocalDevice(config),
                    to = session.peer.asTargetDevice(),
                    candidate = SignalingIceCandidate(
                        sdpMid = candidate.sdpMid,
                        sdpMLineIndex = candidate.sdpMLineIndex,
                        candidate = candidate.candidate
                    ),
                    ts = nowMs()
                ),
                expectedSignalingContext = signalingContext,
            )
        }.launchIn(scope)

        pc.onDataChannel.onEach { channel ->
            if (!session.isPeerConnectionOwner(generation, pc)) {
                runCatching { channel.close() }
                return@onEach
            }
            attachDataChannel(session, channel, generation, ChannelOrigin.Remote)
        }.launchIn(scope)

        pc.onConnectionStateChange.onEach { state ->
            if (!session.isPeerConnectionOwner(generation, pc)) return@onEach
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
            if (
                !session.updatePeerConnectionState(
                    expectedGeneration = generation,
                    expectedConnection = pc,
                    state = state,
                    connectionStatus = mapped,
                )
            ) {
                return@onEach
            }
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
                        },
                        expectedGeneration = generation,
                        expectedPeerConnection = pc,
                    )
                } else {
                    closeSessionResources(
                        session = session,
                        reason = "PeerConnection $state",
                        expectedGeneration = generation,
                        expectedPeerConnection = pc,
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
        if (!isPeerSessionAuthorized(session)) return
        val signalingContext = captureSignalingContext() ?: return
        if (!session.isOfferer) return
        val pc = session.peerConnection ?: return
        val generation = session.generation
        if (!session.claimPeerConnectionStart(generation, pc)) return
        val negotiationId =
            session.peerConnectionNegotiationId(generation, pc) ?: return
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
                if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                    throw CancellationException("PeerConnection 已替换")
                }
                val offer = pc.createOffer()
                if (!session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId)) {
                    throw CancellationException("PeerConnection 已替换")
                }
                pc.setLocalDescription(offer)
                if (
                    !session.isPeerConnectionNegotiationOwner(generation, pc, negotiationId) ||
                    !isPeerSessionAuthorized(session)
                ) {
                    throw CancellationException("PeerConnection 授权已失效")
                }
                sendSignaling(
                    message = SignalingMessage(
                        type = "offer",
                        requestId = negotiationId,
                        roomId = config.roomId,
                        from = resolveLocalDevice(config),
                        to = session.peer.asTargetDevice(),
                        sdp = offer.sdp,
                        ts = nowMs()
                    ),
                    expectedSignalingContext = signalingContext,
                )
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                if (!session.markPeerConnectionStartFailed(generation, pc)) {
                    return@onFailure
                }
                publishPeerSessionStates()
                _lastError.value = error.message ?: "创建 offer 失败"
                LogKit.w("创建 WebRTC offer 失败: remote=${session.remoteId} ${error.message}")
            }
        }
    }

    internal fun attachDataChannel(
        session: PeerSession,
        channel: WebRtcDataChannel,
        generation: Int,
        origin: ChannelOrigin
    ) {
        if (
            !session.isConnectionGenerationActive(generation) ||
            generation != session.receiveStateGeneration
        ) {
            runCatching { channel.close() }
            return
        }
        if (!isPeerSessionAuthorized(session)) {
            LogKit.w("拒绝未审批设备的数据通道: remote=${session.remoteId}")
            runCatching { channel.close() }
            return
        }
        val ownerPeerConnection = session.peerConnection
        if (
            ownerPeerConnection != null &&
            !session.isPeerConnectionOwner(generation, ownerPeerConnection)
        ) {
            runCatching { channel.close() }
            return
        }
        val channelLabel = channel.label
        val role = resolveChannelRole(channelLabel)
        val isPersistentPayloadChannel = isWebRtcPersistentPayloadChannelLabel(channelLabel)
        val streamInfo = if (role == ChannelRole.Stream) parseStreamLabel(channelLabel) else null
        when (role) {
            ChannelRole.Control,
            ChannelRole.Legacy -> Unit

            ChannelRole.Stream -> {
                if (!isPersistentPayloadChannel && origin == ChannelOrigin.Remote) {
                    if (streamInfo == null) {
                        LogKit.w(
                            "Malformed inbound stream channel ignored: remote=${session.remoteId} label=$channelLabel"
                        )
                        runCatching { channel.close() }
                        return
                    }
                    if (!session.receiveMutex.tryLock()) {
                        LogKit.w(
                            "Inbound stream admission busy: remote=${session.remoteId} label=$channelLabel"
                        )
                        runCatching { channel.close() }
                        return
                    }
                    var rejectionReason: String? = null
                    try {
                        val existingChannels = session.inboundStreamChannels[streamInfo.transferId]
                        when {
                            !session.isConnectionGenerationActive(generation) ||
                                generation != session.receiveStateGeneration -> {
                                rejectionReason = "stale-generation"
                            }
                            existingChannels == null &&
                                session.inboundStreamChannels.size >=
                                WebRtcReceiveStatePolicy.MAX_TRANSFERS_PER_PEER -> {
                                rejectionReason = "inbound-transfer-budget"
                            }
                            existingChannels != null &&
                                (
                                    existingChannels.size >= WebRtcReceiveStatePolicy.MAX_STREAMS_PER_TRANSFER ||
                                        existingChannels.any { it.channel.label == channelLabel }
                                    ) -> {
                                rejectionReason = "inbound-stream-budget"
                            }
                            !session.receiveTransferBudget.tryAdmit(streamInfo.transferId) -> {
                                rejectionReason = "shared-receive-transfer-budget"
                            }
                            else -> {
                                if (!session.receiveTransfers.containsKey(streamInfo.transferId)) {
                                    session.receiveDeadlines.track(
                                        transferId = streamInfo.transferId,
                                        createdAtMs = nowMs(),
                                    )
                                }
                                session.inboundStreamChannels
                                    .getOrPut(streamInfo.transferId) { mutableListOf() }
                                    .add(
                                        InboundStreamChannelBinding(
                                            channel = channel,
                                            transferId = streamInfo.transferId,
                                            ownerGeneration = generation,
                                            receiveTransferState =
                                                session.receiveTransfers[streamInfo.transferId]
                                                    ?.takeIf { state ->
                                                        state.ownerGeneration == generation
                                                    },
                                        )
                                    )
                            }
                        }
                    } finally {
                        session.receiveMutex.unlock()
                    }
                    if (rejectionReason != null) {
                        LogKit.w(
                            "Inbound stream channel rejected: remote=${session.remoteId} " +
                                "label=$channelLabel reason=$rejectionReason"
                        )
                        runCatching { channel.close() }
                        return
                    }
                    onInboundStreamChannelAttached(
                        session = session,
                        transferId = streamInfo.transferId,
                        attachedAtMs = nowMs(),
                        generation = generation,
                    )
                }
            }
        }
        val channelClaim = session.claimActiveChannel(
            expectedGeneration = generation,
            channel = channel,
            role = role,
            isPersistentPayloadChannel = isPersistentPayloadChannel,
        )
        when (channelClaim.result) {
            ActiveChannelClaimResult.Accepted -> Unit
            ActiveChannelClaimResult.Duplicate -> {
                LogKit.w(
                    "Duplicate data channel ignored: remote=${session.remoteId} " +
                        "label=$channelLabel role=$role origin=$origin"
                )
                runCatching { channel.close() }
                return
            }
            ActiveChannelClaimResult.Stale -> {
                runCatching { channel.close() }
                return
            }
        }
        val channelAuthorizationOwner = captureAuthorizedDataChannelOwner(
            session = session,
            generation = generation,
            channel = channel,
            role = role,
            isPersistentPayloadChannel = isPersistentPayloadChannel,
        ) ?: run {
            session.releaseActiveChannel(
                expectedGeneration = generation,
                channel = channel,
                role = role,
                isPersistentPayloadChannel = isPersistentPayloadChannel,
            )
            runCatching { channel.close() }
            return
        }
        channelClaim.retiredFileStreamOwner?.let { retiredOwner ->
            scope.launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                cleanupRetiredFileStreamTransferOwner(
                    session = session,
                    owner = retiredOwner,
                    reason = "Control 数据通道已接管 Legacy",
                )
            }
        }
        channelClaim.supersededChannels.forEach { superseded ->
            runCatching { superseded.close() }
        }
        LogKit.i(
            "DataChannel attached: remote=${session.remoteId} label=$channelLabel role=$role origin=$origin state=${channel.state}"
        )

        fun ownsCurrentRoleChannel(): Boolean {
            return session.ownsActiveChannel(
                expectedGeneration = generation,
                channel = channel,
                role = role,
                isPersistentPayloadChannel = isPersistentPayloadChannel,
            )
        }

        fun handleOpenEvent() {
            if (
                !session.isConnectionGenerationActive(generation) ||
                generation != session.receiveStateGeneration ||
                !isPeerSessionAuthorized(session) ||
                !ownsCurrentRoleChannel() ||
                (role == ChannelRole.Legacy && session.controlChannel != null)
            ) {
                return
            }
            if (role == ChannelRole.Control || (role == ChannelRole.Legacy && session.controlChannel == null)) {
                if (!session.markPrimaryChannelConnected(generation, channel)) return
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
            if (
                generation != session.generation ||
                generation != session.receiveStateGeneration
            ) {
                return@onEach
            }
            val release = session.releaseActiveChannel(
                expectedGeneration = generation,
                channel = channel,
                role = role,
                isPersistentPayloadChannel = isPersistentPayloadChannel,
            )
            if (!release.removed) {
                return@onEach
            }
            val ownsCurrentChannel = release.ownedRole
            if (role == ChannelRole.Stream) {
                if (ownsCurrentChannel) {
                    handleStreamClosed(
                        session = session,
                        channel = channel,
                        label = channelLabel,
                        isPersistentPayloadChannel = isPersistentPayloadChannel,
                        generation = generation,
                    )
                }
            }
            LogKit.w(
                "DataChannel closed: remote=${session.remoteId} label=$channelLabel role=$role buffered=${channel.bufferedAmount}"
            )
            if (
                ownsCurrentChannel &&
                isPersistentPayloadChannel &&
                session.isOfferer &&
                !session.manualDisconnect &&
                session.connectRequested &&
                session.primaryChannel() != null
            ) {
                recreatePersistentPayloadChannelAsync(session, generation)
            }
            if (release.closedPrimaryChannel) {
                stopKeepAlive(session, expectedGeneration = generation)
                if (!session.manualDisconnect && session.connectRequested) {
                    handleUnexpectedPeerDisconnect(
                        session = session,
                        reason = "DataChannel closed",
                        expectedGeneration = generation,
                        expectedPeerConnection = ownerPeerConnection,
                    )
                } else {
                    closeSessionResources(
                        session = session,
                        reason = "DataChannel closed",
                        expectedGeneration = generation,
                        expectedPeerConnection = ownerPeerConnection,
                    )
                }
            }
        }.launchIn(scope)

        scope.launch(Dispatchers.Default) {
            channel.onMessage.collect { data ->
                if (
                    !session.isConnectionGenerationActive(generation) ||
                    generation != session.receiveStateGeneration ||
                    !isPeerSessionAuthorized(session) ||
                    !isCurrentPeerAccessTokenOwner(
                        session = session,
                        owner = channelAuthorizationOwner,
                        requireConnectedAndAuthorized = false,
                    ) ||
                    !ownsCurrentRoleChannel() ||
                    (role == ChannelRole.Legacy && session.controlChannel != null)
                ) {
                    return@collect
                }
                handleIncomingData(
                    session,
                    data,
                    generation,
                    role,
                    channelLabel,
                    streamInfo,
                    sourceChannel = channel,
                    ingressPeerAccessTokenOwner = channelAuthorizationOwner,
                )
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
        generation: Int,
        role: ChannelRole,
        label: String,
        streamInfo: StreamLabelInfo?,
        sourceChannel: WebRtcDataChannel? = null,
        ingressPeerAccessTokenOwner: WebRtcPeerAccessTokenOwner,
    )

    internal abstract fun startKeepAlive(session: PeerSession, channel: WebRtcDataChannel, generation: Int)

    internal abstract fun stopKeepAlive(
        session: PeerSession,
        expectedGeneration: Int? = null,
    )

    internal abstract suspend fun handleStreamClosed(
        session: PeerSession,
        channel: WebRtcDataChannel,
        label: String,
        isPersistentPayloadChannel: Boolean,
        generation: Int,
    )

    internal abstract fun onInboundStreamChannelAttached(
        session: PeerSession,
        transferId: String,
        attachedAtMs: Long,
        generation: Int,
    )

    internal abstract fun closeSessionResources(
        session: PeerSession,
        reason: String,
        expectedGeneration: Int? = null,
        expectedPeerConnection: WebRtcPeerConnection? = null,
    ): Int?

    internal fun completePendingConnectionCloseIfReady(session: PeerSession) {
        val request = session.pendingConnectionCloseRequestIfReady() ?: return
        closeSessionResources(
            session = session,
            reason = request.reason,
            expectedGeneration = request.expectedGeneration,
            expectedPeerConnection = request.expectedPeerConnection,
        )
    }

    internal abstract fun closeSessionPeerConnection(
        session: PeerSession,
        expectedGeneration: Int? = null,
        expectedPeerConnection: WebRtcPeerConnection? = null,
    ): Int?

    internal abstract suspend fun sendFileStreamControlEnvelope(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
        expectedControlState: FileStreamTransferControlState? = null,
        expectedGeneration: Int? = null,
        expectedChannel: WebRtcDataChannel? = null,
    ): Boolean

    internal abstract fun prepareIncomingFileTarget(
        finalPath: String,
        totalBytes: Long,
        transferId: String,
        secureDestination: ContainedDestination? = null,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        localResult: CompletableDeferred<Result<Boolean>>? = null,
        writer: IncomingFileChunkWriter = FileSystemIncomingFileChunkWriter,
    ): IncomingFileTarget

    internal abstract suspend fun cleanupIncomingFileTarget(target: IncomingFileTarget)

    protected abstract fun failActiveTransfersForPeer(
        peerId: String,
        reason: String,
        generation: Int? = null,
        sessionInstanceId: String? = null,
    )

    internal abstract suspend fun cleanupRetiredFileStreamTransferOwner(
        session: PeerSession,
        owner: FileStreamTransferControlOwner,
        reason: String,
    )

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

    internal abstract suspend fun sendSignaling(
        message: SignalingMessage,
        expectedSignalingContext: WebRtcSignalingContextSnapshot? = null,
    )

    internal abstract suspend fun failPendingPeerAccessTokenRequests(
        reason: String,
        owner: WebRtcPeerAccessTokenOwner? = null,
        contextEpoch: Long? = null,
    )

    protected abstract suspend fun failPendingDeviceRpcRequests(
        reason: String,
        remoteId: String? = null,
        generation: Int? = null,
        sessionInstanceId: String? = null,
    )

    protected abstract suspend fun failPendingFileStreamWaiters(reason: String)

    internal suspend fun tryAdmitRemoteRequestedFileStream(
        session: PeerSession,
        generation: Int,
        transferId: String,
    ): Boolean {
        return session.receiveMutex.withLock {
            if (generation != session.generation) return@withLock false
            if (session.remoteRequestedSendBudgetGeneration != generation) {
                session.remoteRequestedSendBudget.clear()
                session.remoteRequestedSendBudgetGeneration = generation
            }
            if (session.remoteRequestedSendBudget.isAdmitted(transferId)) {
                false
            } else {
                session.remoteRequestedSendBudget.tryAdmit(transferId)
            }
        }
    }

    internal suspend fun releaseRemoteRequestedFileStream(
        session: PeerSession,
        generation: Int,
        transferId: String,
    ): Boolean {
        return session.receiveMutex.withLock {
            if (session.remoteRequestedSendBudgetGeneration != generation) {
                false
            } else {
                session.remoteRequestedSendBudget.release(transferId)
            }
        }
    }

    internal suspend fun registerFileStreamTransferControl(
        transferId: String,
        remoteId: String,
        generation: Int,
        direction: TransferDirection,
        localSendsPayload: Boolean,
        requireNew: Boolean = false,
        ownerSession: PeerSession? = null,
        ownerChannel: WebRtcDataChannel? = ownerSession?.primaryChannel(),
        peerAccessTokenOwner: WebRtcPeerAccessTokenOwner? = null,
        locallyIssuedAuthToken: String? = null,
        peerIssuedAuthToken: String? = null,
    ): FileStreamTransferControlState {
        require(locallyIssuedAuthToken == null || peerIssuedAuthToken == null) {
            "文件流控制不能同时绑定本地签发与对端签发令牌"
        }
        require(
            peerAccessTokenOwner != null ||
                (locallyIssuedAuthToken == null && peerIssuedAuthToken == null)
        ) {
            "文件流令牌证明缺少精确授权 owner"
        }
        val sessionInstanceId = ownerSession?.sessionInstanceId.orEmpty()
        val authorizationEpoch = ownerSession?.fileStreamAuthorizationEpoch ?: 0L
        return fileStreamTransferControlMutex.withLock {
            check(
                ownerSession == null ||
                    (
                        currentPeerSession(remoteId) === ownerSession &&
                            ownerSession.remoteId == remoteId &&
                            ownerSession.generation == generation &&
                            ownerSession.fileStreamAuthorizationEpoch == authorizationEpoch &&
                            ownerSession.primaryChannel() === ownerChannel
                    )
            ) {
                "WebRTC 文件流所属会话已失效"
            }
            val existing = fileStreamTransferControls[transferId]
            existing?.also { control ->
                check(
                    matchesWebRtcTransferOwner(
                        ownerRemoteId = control.remoteId,
                        ownerGeneration = control.generation,
                        remoteId = remoteId,
                        generation = generation,
                    )
                ) {
                    "传输 ID 已属于其他对端会话"
                }
                check(
                    control.sessionInstanceId == sessionInstanceId &&
                        control.authorizationEpoch == authorizationEpoch &&
                        control.ownerChannel === ownerChannel &&
                        control.peerAccessTokenOwner == peerAccessTokenOwner &&
                        tokensMatch(control.locallyIssuedAuthToken, locallyIssuedAuthToken) &&
                        tokensMatch(control.peerIssuedAuthToken, peerIssuedAuthToken)
                ) {
                    "传输 ID 已属于其他授权实例"
                }
                check(
                    control.direction == direction &&
                        control.localSendsPayload == localSendsPayload
                ) {
                    "传输 ID 的方向或载荷角色与现有任务冲突"
                }
                check(!requireNew) {
                    "该对端会话的传输 ID 已存在"
                }
            } ?: run {
                val ownerKey = WebRtcFileStreamTransferKey(
                    remoteId = remoteId,
                    generation = generation,
                    transferId = transferId,
                    sessionInstanceId = sessionInstanceId,
                )
                check(!retiredFileStreamTransferIds.contains(ownerKey, nowMs())) {
                    "该对端会话的传输 ID 仍处于重放保护期"
                }
                FileStreamTransferControlState(
                    transferId = transferId,
                    remoteId = remoteId,
                    sessionInstanceId = sessionInstanceId,
                    generation = generation,
                    authorizationEpoch = authorizationEpoch,
                    peerAccessTokenOwner = peerAccessTokenOwner,
                    locallyIssuedAuthToken = locallyIssuedAuthToken,
                    peerIssuedAuthToken = peerIssuedAuthToken,
                    direction = direction,
                    localSendsPayload = localSendsPayload,
                    ownerChannel = ownerChannel,
                    ownerSession = ownerSession,
                ).also { control ->
                    fileStreamTransferControls[transferId] = control
                }
            }
        }
    }

    private fun tokensMatch(first: String?, second: String?): Boolean {
        if (first == null || second == null) return first == second
        return constantTimeTextEquals(first, second)
    }

    internal suspend fun claimIncomingFileStreamMetadata(
        transferId: String,
        remoteId: String,
        generation: Int,
        ownerSession: PeerSession? = null,
        ownerChannel: WebRtcDataChannel? = ownerSession?.primaryChannel(),
        peerAccessTokenOwner: WebRtcPeerAccessTokenOwner? = null,
    ): FileStreamTransferControlState {
        require(ownerSession != null || peerAccessTokenOwner == null) {
            "文件流授权 owner 缺少所属会话"
        }
        if (
            ownerSession != null &&
            peerAccessTokenOwner != null &&
            !isCurrentPeerAccessTokenOwner(
                session = ownerSession,
                owner = peerAccessTokenOwner,
                requireConnectedAndAuthorized = false,
            )
        ) {
            error("WebRTC 文件流授权 owner 已失效")
        }
        val sessionInstanceId = ownerSession?.sessionInstanceId.orEmpty()
        val authorizationEpoch = ownerSession?.fileStreamAuthorizationEpoch ?: 0L
        return fileStreamTransferControlMutex.withLock {
            check(
                ownerSession == null ||
                    (
                        currentPeerSession(remoteId) === ownerSession &&
                            ownerSession.remoteId == remoteId &&
                            ownerSession.generation == generation &&
                            ownerSession.fileStreamAuthorizationEpoch == authorizationEpoch &&
                            ownerSession.primaryChannel() === ownerChannel
                    )
            ) {
                "WebRTC 文件流所属会话已失效"
            }
            val control = fileStreamTransferControls[transferId]?.also { existing ->
                check(
                    matchesWebRtcTransferOwner(
                        ownerRemoteId = existing.remoteId,
                        ownerGeneration = existing.generation,
                        remoteId = remoteId,
                        generation = generation,
                    )
                ) {
                    "传输 ID 已属于其他对端会话"
                }
                check(
                    existing.sessionInstanceId == sessionInstanceId &&
                        existing.authorizationEpoch == authorizationEpoch &&
                        existing.ownerChannel === ownerChannel &&
                        existing.peerAccessTokenOwner == peerAccessTokenOwner
                ) {
                    "传输 ID 已属于其他授权实例"
                }
                check(
                    existing.direction == TransferDirection.Receive &&
                        !existing.localSendsPayload
                ) {
                    "传输 ID 的方向或载荷角色与现有任务冲突"
                }
            } ?: run {
                val ownerKey = WebRtcFileStreamTransferKey(
                    remoteId = remoteId,
                    generation = generation,
                    transferId = transferId,
                    sessionInstanceId = sessionInstanceId,
                )
                check(!retiredFileStreamTransferIds.contains(ownerKey, nowMs())) {
                    "该对端会话的传输 ID 仍处于重放保护期"
                }
                FileStreamTransferControlState(
                    transferId = transferId,
                    remoteId = remoteId,
                    sessionInstanceId = sessionInstanceId,
                    generation = generation,
                    authorizationEpoch = authorizationEpoch,
                    peerAccessTokenOwner = peerAccessTokenOwner,
                    locallyIssuedAuthToken = null,
                    peerIssuedAuthToken = null,
                    direction = TransferDirection.Receive,
                    localSendsPayload = false,
                    ownerChannel = ownerChannel,
                    ownerSession = ownerSession,
                ).also { created ->
                    fileStreamTransferControls[transferId] = created
                }
            }
            check(!control.incomingMetadataClaimed) {
                "该对端会话的传输 ID 已接收过元信息"
            }
            control.incomingMetadataClaimed = true
            control
        }
    }

    internal suspend fun getFileStreamTransferControl(
        transferId: String,
    ): FileStreamTransferControlState? {
        return fileStreamTransferControlMutex.withLock { fileStreamTransferControls[transferId] }
    }

    internal suspend fun isCurrentFileStreamTransferControl(
        controlState: FileStreamTransferControlState,
    ): Boolean {
        return fileStreamTransferControlMutex.withLock {
            fileStreamTransferControls[controlState.transferId] === controlState
        }
    }

    internal suspend fun getFileStreamTransferControlForOwner(
        transferId: String,
        remoteId: String,
        generation: Int,
        ownerSession: PeerSession? = null,
        ownerChannel: WebRtcDataChannel? = ownerSession?.primaryChannel(),
    ): FileStreamTransferControlState? {
        val sessionInstanceId = ownerSession?.sessionInstanceId.orEmpty()
        val authorizationEpoch = ownerSession?.fileStreamAuthorizationEpoch ?: 0L
        return fileStreamTransferControlMutex.withLock {
            if (
                ownerSession != null &&
                (
                    currentPeerSession(remoteId) !== ownerSession ||
                        ownerSession.remoteId != remoteId ||
                        ownerSession.generation != generation ||
                        ownerSession.fileStreamAuthorizationEpoch != authorizationEpoch ||
                        ownerSession.primaryChannel() !== ownerChannel
                )
            ) {
                return@withLock null
            }
            fileStreamTransferControls[transferId]?.takeIf { control ->
                matchesWebRtcTransferOwner(
                    ownerRemoteId = control.remoteId,
                    ownerGeneration = control.generation,
                    remoteId = remoteId,
                    generation = generation,
                ) &&
                    (
                        ownerSession == null ||
                            (
                                control.sessionInstanceId == sessionInstanceId &&
                                    control.authorizationEpoch == authorizationEpoch &&
                                    control.ownerChannel === ownerChannel
                            )
                    )
            }
        }
    }

    internal suspend fun unregisterFileStreamTransferControl(
        controlState: FileStreamTransferControlState,
    ): FileStreamTransferControlState? {
        return fileStreamTransferControlMutex.withLock {
            if (fileStreamTransferControls[controlState.transferId] === controlState) {
                fileStreamTransferControls.remove(controlState.transferId)?.also { removed ->
                    removed.markRetiredAtomically()
                    retiredFileStreamTransferIds.retire(removed.ownerKey, nowMs())
                }
            } else {
                null
            }
        }
    }

    internal suspend fun unregisterFileStreamTransferControl(
        transferId: String,
        remoteId: String,
        generation: Int,
    ): FileStreamTransferControlState? {
        return fileStreamTransferControlMutex.withLock {
            val control = fileStreamTransferControls[transferId]
            if (
                control != null &&
                matchesWebRtcTransferOwner(
                    ownerRemoteId = control.remoteId,
                    ownerGeneration = control.generation,
                    remoteId = remoteId,
                    generation = generation,
                )
            ) {
                fileStreamTransferControls.remove(transferId)?.also { removed ->
                    removed.markRetiredAtomically()
                    retiredFileStreamTransferIds.retire(removed.ownerKey, nowMs())
                }
            } else {
                null
            }
        }
    }

    internal suspend fun isFileStreamTransferControlOwnedBy(
        transferId: String,
        remoteId: String,
        generation: Int,
        ownerSession: PeerSession? = null,
    ): Boolean {
        return getFileStreamTransferControlForOwner(
            transferId = transferId,
            remoteId = remoteId,
            generation = generation,
            ownerSession = ownerSession,
        ) != null
    }

    internal fun isIssuedPeerAccessTokenValid(
        session: PeerSession,
        presentedToken: String,
    ): Boolean {
        val owner = session.peerAccessTokenOwner()
        return isIssuedPeerAccessTokenValid(
            session = session,
            expectedOwner = owner,
            presentedToken = presentedToken,
        )
    }

    internal fun isIssuedPeerAccessTokenValid(
        session: PeerSession,
        expectedOwner: WebRtcPeerAccessTokenOwner,
        presentedToken: String,
    ): Boolean {
        return session.withConnectionLifecycleOperation {
            withDataPlaneAuthorizationOperation {
                if (
                    !isPeerSessionAuthorizedLocked(session) ||
                    session.peerAccessTokenOwner() != expectedOwner
                ) {
                    return@withDataPlaneAuthorizationOperation false
                }
                matchesWebRtcSessionBoundAccessToken(
                    binding = issuedPeerAccessTokens[session.remoteId],
                    remoteId = session.remoteId,
                    signalingSessionId = activeSignalingSessionId,
                    presentedToken = presentedToken,
                    expectedOwner = expectedOwner,
                )
            }
        }
    }

    internal suspend fun setFileStreamTransferPaused(
        transferId: String,
        paused: Boolean,
    ): Boolean {
        val control = getFileStreamTransferControl(transferId) ?: return false
        return setFileStreamTransferPaused(control, paused)
    }

    internal suspend fun setFileStreamTransferPaused(
        control: FileStreamTransferControlState,
        paused: Boolean,
    ): Boolean {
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
        return cancelFileStreamTransferControl(control, reason)
    }

    internal suspend fun cancelFileStreamTransferControl(
        control: FileStreamTransferControlState,
        reason: String,
    ): Boolean {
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
        return isFileStreamTransferCancelled(control)
    }

    internal suspend fun isFileStreamTransferCancelled(
        control: FileStreamTransferControlState,
    ): Boolean {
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
        throw CancellationException(reason.ifBlank { "任务已取消" })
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

    internal suspend fun failFileStreamTransferControlsForOwner(
        owner: FileStreamTransferControlOwner,
        reason: String,
    ) {
        val controls = fileStreamTransferControlMutex.withLock {
            fileStreamTransferControls.values
                .filter { it.cleanupOwner == owner }
                .also { matched ->
                    matched.forEach { control ->
                        if (fileStreamTransferControls[control.transferId] === control) {
                            fileStreamTransferControls.remove(control.transferId)
                            control.markRetiredAtomically()
                            retiredFileStreamTransferIds.retire(control.ownerKey, nowMs())
                        }
                    }
                }
        }
        controls.forEach { control ->
            control.mutex.withLock {
                control.cancelled = true
                control.paused = false
                control.cancelReason = reason
            }
        }
    }

    internal suspend fun clearFileStreamTransferTombstonesForSession(
        remoteId: String,
        generation: Int,
        sessionInstanceId: String,
    ) {
        fileStreamTransferControlMutex.withLock {
            retiredFileStreamTransferIds.clearSession(
                remoteId = remoteId,
                generation = generation,
                sessionInstanceId = sessionInstanceId,
            )
        }
    }

    internal suspend fun failAllFileStreamTransferControls(
        reason: String,
    ) {
        val controls = fileStreamTransferControlMutex.withLock {
            retiredFileStreamTransferIds.clear()
            fileStreamTransferControls.values.toList().also {
                it.forEach(FileStreamTransferControlState::markRetiredAtomically)
                fileStreamTransferControls.clear()
            }
        }
        controls.forEach { control ->
            control.mutex.withLock {
                control.cancelled = true
                control.paused = false
                control.cancelReason = reason
            }
        }
    }

    protected fun publishPeerSessionStates() {
        val (sessionsById, pendingOutboundIds) = withDataPlaneAuthorizationOperation {
            peerSessions.toMap() to pendingOutboundApprovalIds.toSet()
        }
        val peersById = linkedMapOf<String, SignalingDevice>()
        _availablePeers.value.forEach { peer ->
            peersById[peer.id] = peer
        }
        sessionsById.values.forEach { session ->
            peersById[session.remoteId] = mergeSignalingDevice(peersById[session.remoteId], session.peer)
        }

        val preferred = _suggestedRemoteId.value
        val normalizedTarget = chooseTransferTargetPeerId(
            selectedPeerId = _selectedTransferPeerId.value,
            preferredPeerId = preferred,
            connectedPeerIds =
                sessionsById.values
                    .filter { it.isConnected() }
                    .mapTo(mutableSetOf()) { it.remoteId },
            availablePeerIds = peersById.keys
        )
        if (normalizedTarget != _selectedTransferPeerId.value) {
            _selectedTransferPeerId.value = normalizedTarget
        }

        _peerSessionStates.value = peersById.values
            .sortedWith(compareBy<SignalingDevice> { it.name ?: it.id }.thenBy { it.id })
            .map { peer ->
                val session = sessionsById[peer.id]
                val isAwaitingApproval = peer.id in pendingOutboundIds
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
        removeOnly: Boolean = false,
        expectedSignalingContext: WebRtcSignalingContextSnapshot,
    ) {
        val filtered = peers
            .asSequence()
            .filter { it.id.isNotBlank() && it.id != localId }
            .distinctBy { it.id }
            .take(MAX_AVAILABLE_PEERS)
            .toList()
        val shouldPublish = withDataPlaneAuthorizationOperation {
            if (!isSignalingContextCurrentLocked(expectedSignalingContext)) {
                return@withDataPlaneAuthorizationOperation false
            }
            if (filtered.isEmpty()) {
                if (!appendOnly && !removeOnly) {
                    _availablePeers.value = emptyList()
                    return@withDataPlaneAuthorizationOperation true
                }
                return@withDataPlaneAuthorizationOperation false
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
                        } else if (current.size < MAX_AVAILABLE_PEERS) {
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
                        .take(MAX_AVAILABLE_PEERS)
                        .forEach(current::add)
                }
            }

            _availablePeers.value = current
            current.forEach { peer ->
                peerSessions[peer.id]?.let { session ->
                    session.peer = mergeSignalingDevice(session.peer, peer)
                }
            }
            if (_suggestedRemoteId.value.isNullOrBlank()) {
                _suggestedRemoteId.value = current.firstOrNull()?.id
            }
            true
        }
        if (shouldPublish) {
            publishPeerSessionStates()
        }
    }

    protected fun updateTransfer(progress: TransferProgress, force: Boolean = false) {
        transferProgressOperation.withReentrantLock {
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
    }

    protected fun markTransferCompleted(id: String, bytes: Long) {
        val current = transferProgressOperation.withReentrantLock {
            latestTransfers[id] ?: _transfers.value[id]
        } ?: return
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
        val current = transferProgressOperation.withReentrantLock {
            latestTransfers[id] ?: _transfers.value[id]
        }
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
        transferProgressOperation.withReentrantLock {
            val key = transferLogKey(progress)
            loggedTransferProgress.remove(key)
            loggedTransferTimeMs.remove(key)
            latestTransfers.remove(progress.id)
            publishedTransferBytes.remove(progress.id)
            publishedTransferTimeMs.remove(progress.id)
        }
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
        if (
            !WebRtcReceiveStatePolicy.isValidTransferId(transferId) ||
            streamIndex !in 0 until WebRtcReceiveStatePolicy.MAX_STREAMS_PER_TRANSFER
        ) {
            return null
        }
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
                val settings = runCatching { createSettings() }.getOrNull()
                SignalingDevice(
                    id = localDeviceId,
                    name = settings?.getString(KEY_DEVICE_NAME, "")?.ifBlank { null } ?: PlatformType.name,
                    pathSeparator = PathUtils.getPathSeparator(),
                    type = PlatformType.name
                )
            }
    }

    protected fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
}
