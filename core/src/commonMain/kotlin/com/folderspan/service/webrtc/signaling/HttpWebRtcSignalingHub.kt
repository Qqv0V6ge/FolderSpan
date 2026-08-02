package com.folderspan.service.webrtc.signaling

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.CURRENT_NETWORK_SECURITY_VERSION
import com.folderspan.security.secureRandomToken
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

enum class HttpWebRtcSignalingRole {
    Host,
    Browser
}

@Serializable
data class HttpWebRtcJoinRequest(
    val role: HttpWebRtcSignalingRole,
    val device: SignalingDevice,
    val securityVersion: Int = 0,
)

@Serializable
data class HttpWebRtcJoinResponse(
    val clientId: String,
    val sessionId: String = "",
    val clientToken: String = "",
    val peers: List<SignalingDevice>,
    val messages: List<SignalingMessage> = emptyList(),
    val nextCursor: Long = 0L,
    val code: String? = null,
    val message: String? = null
)

@Serializable
data class HttpWebRtcDiscoverResponse(
    val host: SignalingDevice? = null,
    val code: String? = null,
    val message: String? = null
)

@Serializable
data class HttpWebRtcSignalRequest(
    val clientId: String,
    val clientToken: String = "",
    val message: SignalingMessage
)

@Serializable
data class HttpWebRtcLeaveRequest(
    val clientId: String,
    val clientToken: String = ""
)

@Serializable
data class HttpWebRtcPollResponse(
    val messages: List<SignalingMessage>,
    val nextCursor: Long
)

@Serializable
data class HttpWebRtcSignalResponse(
    val accepted: Boolean,
    val code: String? = null,
    val message: String? = null
)

class HttpWebRtcSignalingHub(
    private val clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val peers = linkedMapOf<String, Peer>()
    private val events = mutableListOf<Event>()
    private val sendWindows = mutableMapOf<String, RateWindow>()
    private val browserJoinWindows = mutableMapOf<String, RateWindow>()
    private val pendingConnections = linkedMapOf<String, PendingConnection>()
    private val approvedConnections = mutableSetOf<PeerPairKey>()
    private val mutex = Mutex()
    private var nextSequence = 1L

    fun join(
        role: HttpWebRtcSignalingRole,
        device: SignalingDevice,
        requestSource: String? = device.id,
    ): HttpWebRtcJoinResponse {
        if (role == HttpWebRtcSignalingRole.Host) {
            return HttpWebRtcJoinResponse(
                clientId = "",
                peers = emptyList(),
                code = "HOST_JOIN_FORBIDDEN",
                message = "Host can only be registered by the local app"
            )
        }
        return joinInternal(role, device, requestSource)
    }

    fun registerHost(device: SignalingDevice): HttpWebRtcJoinResponse {
        return joinInternal(HttpWebRtcSignalingRole.Host, device, requestSource = null)
    }

    suspend fun registerHostLocked(device: SignalingDevice): HttpWebRtcJoinResponse {
        return mutex.withLock { registerHost(device) }
    }

    private fun joinInternal(
        role: HttpWebRtcSignalingRole,
        device: SignalingDevice,
        requestSource: String?,
    ): HttpWebRtcJoinResponse {
        purgeExpiredPeers()
        val normalized = device.normalized()
        if (normalized.id.isBlank()) {
            return HttpWebRtcJoinResponse(
                clientId = "",
                peers = emptyList(),
                code = "INVALID_DEVICE",
                message = "Device id is required"
            )
        }
        if (!normalized.isWithinLimits()) {
            return HttpWebRtcJoinResponse(
                clientId = "",
                peers = emptyList(),
                code = "INVALID_DEVICE",
                message = "Device fields are too long"
            )
        }

        val existingPeer = peers[normalized.id]
        if (role == HttpWebRtcSignalingRole.Browser && existingPeer != null) {
            return HttpWebRtcJoinResponse(
                clientId = "",
                peers = emptyList(),
                code = "DEVICE_ALREADY_JOINED",
                message = "Device id is already joined"
            )
        }
        if (role == HttpWebRtcSignalingRole.Browser && browserPeerCount() >= MAX_BROWSER_PEERS) {
            return HttpWebRtcJoinResponse(
                clientId = "",
                peers = emptyList(),
                code = "PEER_LIMIT_EXCEEDED",
                message = "Too many browser peers are connected"
            )
        }
        val admissionSource = if (role == HttpWebRtcSignalingRole.Browser) {
            normalizeAdmissionSource(requestSource)
        } else {
            null
        }
        if (
            admissionSource != null &&
            peers.values.count { peer ->
                peer.role == HttpWebRtcSignalingRole.Browser &&
                    peer.admissionSource == admissionSource
            } >= MAX_BROWSER_PEERS_PER_SOURCE
        ) {
            return HttpWebRtcJoinResponse(
                clientId = "",
                peers = emptyList(),
                code = "SOURCE_PEER_LIMIT_EXCEEDED",
                message = "Too many browser peers joined from this source",
            )
        }
        if (admissionSource != null && !allowBrowserJoin(admissionSource)) {
            return HttpWebRtcJoinResponse(
                clientId = "",
                peers = emptyList(),
                code = "JOIN_RATE_LIMITED",
                message = "Too many browser join attempts from this source",
            )
        }

        if (role == HttpWebRtcSignalingRole.Host) {
            peers.values
                .filter { item -> item.role == HttpWebRtcSignalingRole.Host }
                .toList()
                .forEach(::cleanupPeer)
        }
        val sessionId = secureRandomToken(16)
        val clientToken = secureRandomToken(32)
        val eventLowerBound = nextSequence - 1L
        val peer = Peer(
            role = role,
            device = normalized,
            sessionId = sessionId,
            clientToken = clientToken,
            admissionSource = admissionSource,
            eventLowerBound = eventLowerBound,
            joinedAtMs = nowMs(),
            lastActivityAtMs = nowMs(),
        )
        peers[normalized.id] = peer
        val visiblePeers = when (role) {
            HttpWebRtcSignalingRole.Host -> peers.values
                .filter { item -> item.role == HttpWebRtcSignalingRole.Browser && item.device.id != normalized.id }
                .map { item -> item.device }

            HttpWebRtcSignalingRole.Browser -> peers.values
                .firstOrNull { item -> item.role == HttpWebRtcSignalingRole.Host }
                ?.let { item -> listOf(item.device) }
                .orEmpty()
        }

        val joined = SignalingMessage(
            type = "joined",
            senderSessionId = sessionId,
            from = normalized,
            peers = visiblePeers,
            ts = nowMs()
        )
        notifyPeerJoined(peer)
        return HttpWebRtcJoinResponse(
            clientId = normalized.id,
            sessionId = sessionId,
            clientToken = clientToken,
            peers = visiblePeers,
            messages = listOf(joined),
            nextCursor = eventLowerBound,
        )
    }

    fun discoverHost(): HttpWebRtcDiscoverResponse {
        purgeExpiredPeers()
        val host = peers.values
            .firstOrNull { item -> item.role == HttpWebRtcSignalingRole.Host }
            ?.device
            ?.asDiscoveredHost()
        return HttpWebRtcDiscoverResponse(host = host)
    }

    suspend fun discoverHostLocked(): HttpWebRtcDiscoverResponse {
        return mutex.withLock { discoverHost() }
    }

    suspend fun joinLocked(
        role: HttpWebRtcSignalingRole,
        device: SignalingDevice,
        requestSource: String? = device.id,
    ): HttpWebRtcJoinResponse {
        return mutex.withLock { join(role, device, requestSource) }
    }

    fun send(clientId: String, clientToken: String, message: SignalingMessage): HttpWebRtcSignalResponse {
        purgeExpiredPeers()
        val normalizedClientId = clientId.trim()
        val claimedFromId = message.from?.id.orEmpty()
        if (
            normalizedClientId.isBlank() ||
            clientId != normalizedClientId ||
            claimedFromId != normalizedClientId
        ) {
            return HttpWebRtcSignalResponse(
                accepted = false,
                code = "CLIENT_MISMATCH",
                message = "Signal sender does not match client id"
            )
        }
        val from = peers[normalizedClientId] ?: return HttpWebRtcSignalResponse(
            accepted = false,
            code = "NOT_JOINED",
            message = "Sender is not joined"
        )
        if (!from.clientToken.secureEquals(clientToken)) {
            return HttpWebRtcSignalResponse(
                accepted = false,
                code = "UNAUTHORIZED",
                message = "Invalid signaling client token"
            )
        }
        if (!message.isWithinLimits()) {
            return HttpWebRtcSignalResponse(
                accepted = false,
                code = "INVALID_MESSAGE",
                message = "Signaling message fields are too long"
            )
        }
        if (!allowSend(from.sessionId)) {
            return HttpWebRtcSignalResponse(
                accepted = false,
                code = "RATE_LIMITED",
                message = "Too many signaling messages"
            )
        }
        val claimedToId = message.to?.id.orEmpty()
        val toId = claimedToId.trim()
        if (toId.isBlank() || claimedToId != toId) {
            return HttpWebRtcSignalResponse(
                accepted = false,
                code = "INVALID_TARGET",
                message = "Signal target must use its canonical peer id"
            )
        }
        val to = peers[toId] ?: return HttpWebRtcSignalResponse(
            accepted = false,
            code = "PEER_NOT_FOUND",
            message = "Target peer is not joined"
        )
        if (!canRoute(from, to)) {
            return HttpWebRtcSignalResponse(
                accepted = false,
                code = "PEER_NOT_ALLOWED",
                message = "Browser peers can only signal with the app host"
            )
        }
        val canonicalMessage = message.copy(
            senderSessionId = from.sessionId,
            from = from.device,
            to = to.device,
        )
        validateSignalTransition(from, to, canonicalMessage)?.let { code ->
            return HttpWebRtcSignalResponse(
                accepted = false,
                code = code,
                message = "Signaling transition is not allowed for this session",
            )
        }
        enqueue(
            recipient = to,
            message = canonicalMessage,
            senderSessionId = from.sessionId,
        )
        from.lastActivityAtMs = nowMs()
        return HttpWebRtcSignalResponse(accepted = true)
    }

    suspend fun sendLocked(
        clientId: String,
        clientToken: String,
        message: SignalingMessage
    ): HttpWebRtcSignalResponse {
        return mutex.withLock { send(clientId, clientToken, message) }
    }

    fun poll(clientId: String, clientToken: String, cursor: Long): HttpWebRtcPollResponse {
        purgeExpiredPeers()
        val normalizedId = clientId.trim()
        val peer = peers[normalizedId]
        if (normalizedId.isBlank() || peer == null || !peer.clientToken.secureEquals(clientToken)) {
            return HttpWebRtcPollResponse(messages = emptyList(), nextCursor = cursor.coerceAtLeast(0L))
        }
        if (
            peer.role == HttpWebRtcSignalingRole.Host ||
            hasPendingOrApprovedConnection(peer)
        ) {
            peer.lastActivityAtMs = nowMs()
        }
        val startCursor = cursor.coerceAtLeast(peer.eventLowerBound)
        val messages = events
            .asSequence()
            .filter { event -> event.sequence > startCursor && event.recipientSessionId == peer.sessionId }
            .toList()
        if (messages.isNotEmpty()) {
            val deliveredSequences = messages.mapTo(mutableSetOf()) { event -> event.sequence }
            events.removeAll { event -> event.sequence in deliveredSequences }
        }
        val nextCursor = messages.lastOrNull()?.sequence ?: startCursor
        return HttpWebRtcPollResponse(
            messages = messages.map { event -> event.message },
            nextCursor = nextCursor
        )
    }

    suspend fun pollLocked(clientId: String, clientToken: String, cursor: Long): HttpWebRtcPollResponse {
        return mutex.withLock { poll(clientId, clientToken, cursor) }
    }

    fun leave(clientId: String, clientToken: String): HttpWebRtcSignalResponse {
        purgeExpiredPeers()
        val normalizedId = clientId.trim()
        val peer = peers[normalizedId] ?: return HttpWebRtcSignalResponse(accepted = true)
        if (!peer.clientToken.secureEquals(clientToken)) {
            return HttpWebRtcSignalResponse(
                accepted = false,
                code = "UNAUTHORIZED",
                message = "Invalid signaling client token"
            )
        }
        val leaving = peers[normalizedId] ?: return HttpWebRtcSignalResponse(accepted = true)
        cleanupPeer(leaving)
        return HttpWebRtcSignalResponse(accepted = true)
    }

    suspend fun leaveLocked(clientId: String, clientToken: String): HttpWebRtcSignalResponse {
        return mutex.withLock { leave(clientId, clientToken) }
    }

    private fun notifyPeerJoined(peer: Peer) {
        val joined = SignalingMessage(
            type = "peer-joined",
            senderSessionId = peer.sessionId,
            from = peer.device,
            ts = nowMs(),
        )
        when (peer.role) {
            HttpWebRtcSignalingRole.Host -> peers.values
                .filter { item ->
                    item.role == HttpWebRtcSignalingRole.Browser &&
                        item.device.id != peer.device.id
                }
                .forEach { item -> enqueue(item, joined, peer.sessionId) }

            HttpWebRtcSignalingRole.Browser -> peers.values
                .filter { item -> item.role == HttpWebRtcSignalingRole.Host }
                .forEach { item -> enqueue(item, joined, peer.sessionId) }
        }
    }

    private fun canRoute(from: Peer, to: Peer): Boolean {
        return from.role != to.role && from.device.id != to.device.id
    }

    private fun validateSignalTransition(from: Peer, to: Peer, message: SignalingMessage): String? {
        purgeExpiredPendingConnections()
        return when (message.type) {
            "connect-request" -> {
                if (from.role != HttpWebRtcSignalingRole.Browser || to.role != HttpWebRtcSignalingRole.Host) {
                    "SIGNAL_STATE_NOT_ALLOWED"
                } else {
                    val requestId = message.requestId.orEmpty()
                    if (requestId.length < MIN_REQUEST_ID_LENGTH) {
                        "INVALID_REQUEST_ID"
                    } else if (pendingConnections.containsKey(requestId)) {
                        "DUPLICATE_REQUEST_ID"
                    } else if (pendingConnections.size >= MAX_PENDING_CONNECTIONS) {
                        "PENDING_LIMIT_EXCEEDED"
                    } else {
                        pendingConnections[requestId] = PendingConnection(
                            requestId = requestId,
                            hostSessionId = to.sessionId,
                            browserSessionId = from.sessionId,
                            createdAtMs = nowMs(),
                        )
                        null
                    }
                }
            }

            "connect-approved", "connect-rejected" -> {
                if (from.role != HttpWebRtcSignalingRole.Host || to.role != HttpWebRtcSignalingRole.Browser) {
                    "SIGNAL_STATE_NOT_ALLOWED"
                } else {
                    val requestId = message.requestId.orEmpty()
                    val pending = pendingConnections[requestId]
                    if (
                        pending == null ||
                        pending.hostSessionId != from.sessionId ||
                        pending.browserSessionId != to.sessionId ||
                        nowMs() - pending.createdAtMs > PENDING_CONNECTION_LIFETIME_MS
                    ) {
                        "APPROVAL_NOT_PENDING"
                    } else {
                        pendingConnections.remove(requestId)
                        if (message.type == "connect-approved") {
                            approvedConnections += peerPairKey(from.sessionId, to.sessionId)
                        }
                        null
                    }
                }
            }

            "offer", "answer", "ice" -> {
                if (peerPairKey(from.sessionId, to.sessionId) !in approvedConnections) {
                    "PEER_NOT_APPROVED"
                } else {
                    null
                }
            }

            else -> "UNSUPPORTED_SIGNAL_TYPE"
        }
    }

    private fun browserPeerCount(): Int {
        return peers.values.count { item -> item.role == HttpWebRtcSignalingRole.Browser }
    }

    private fun allowSend(sessionId: String): Boolean {
        val now = nowMs()
        val window = sendWindows[sessionId]
        if (window == null || now - window.startedAtMs >= SEND_RATE_WINDOW_MS) {
            sendWindows[sessionId] = RateWindow(startedAtMs = now, count = 1)
            return true
        }
        if (window.count >= MAX_SENDS_PER_WINDOW) return false
        sendWindows[sessionId] = window.copy(count = window.count + 1)
        return true
    }

    private fun allowBrowserJoin(source: String): Boolean {
        val now = nowMs()
        browserJoinWindows.entries.removeAll { entry ->
            now - entry.value.startedAtMs >= BROWSER_JOIN_RATE_WINDOW_MS
        }
        val window = browserJoinWindows[source]
        if (window == null) {
            if (browserJoinWindows.size >= MAX_TRACKED_BROWSER_JOIN_SOURCES) return false
            browserJoinWindows[source] = RateWindow(startedAtMs = now, count = 1)
            return true
        }
        if (window.count >= MAX_BROWSER_JOINS_PER_WINDOW) return false
        browserJoinWindows[source] = window.copy(count = window.count + 1)
        return true
    }

    private fun normalizeAdmissionSource(source: String?): String {
        return source
            ?.trim()
            ?.takeIf { value -> value.isNotEmpty() && value.length <= MAX_ADMISSION_SOURCE_LENGTH }
            ?: UNKNOWN_ADMISSION_SOURCE
    }

    private fun hasPendingOrApprovedConnection(peer: Peer): Boolean {
        return pendingConnections.values.any { pending ->
            pending.browserSessionId == peer.sessionId || pending.hostSessionId == peer.sessionId
        } || approvedConnections.any { key ->
            key.firstSessionId == peer.sessionId || key.secondSessionId == peer.sessionId
        }
    }

    private fun SignalingDevice.normalized(): SignalingDevice {
        return copy(
            id = id.trim(),
            name = name?.trim(),
            pathSeparator = pathSeparator?.trim(),
            host = host?.trim(),
            type = type?.trim(),
            connectType = connectType?.trim()
        )
    }

    private fun SignalingDevice.isWithinLimits(): Boolean {
        return id.length <= MAX_DEVICE_ID_LENGTH &&
            name.orEmpty().length <= MAX_DEVICE_FIELD_LENGTH &&
            pathSeparator.orEmpty().length <= MAX_DEVICE_FIELD_LENGTH &&
            host.orEmpty().length <= MAX_DEVICE_FIELD_LENGTH &&
            type.orEmpty().length <= MAX_DEVICE_FIELD_LENGTH &&
            connectType.orEmpty().length <= MAX_DEVICE_FIELD_LENGTH
    }

    private fun SignalingMessage.isWithinLimits(): Boolean {
        return type.length <= MAX_MESSAGE_TYPE_LENGTH &&
            requestId.orEmpty().length <= MAX_REQUEST_ID_LENGTH &&
            roomId.orEmpty().length <= MAX_ROOM_ID_LENGTH &&
            senderSessionId.orEmpty().length <= MAX_SIGNALING_SESSION_ID_LENGTH &&
            sdp.orEmpty().length <= MAX_SDP_LENGTH &&
            candidate?.sdpMid.orEmpty().length <= MAX_DEVICE_FIELD_LENGTH &&
            candidate?.candidate.orEmpty().length <= MAX_CANDIDATE_LENGTH &&
            code.orEmpty().length <= MAX_DEVICE_FIELD_LENGTH &&
            errorMessage.orEmpty().length <= MAX_ERROR_MESSAGE_LENGTH &&
            peers.orEmpty().size <= MAX_BROWSER_PEERS &&
            from?.isWithinLimits() != false &&
            to?.isWithinLimits() != false &&
            peers.orEmpty().all { item -> item.isWithinLimits() }
    }

    private fun SignalingDevice.asDiscoveredHost(): SignalingDevice {
        return SignalingDevice(
            id = id,
            name = name,
            pathSeparator = pathSeparator,
            type = type
        )
    }

    private fun enqueue(recipient: Peer, message: SignalingMessage, senderSessionId: String?) {
        events += Event(
            sequence = nextSequence++,
            recipientSessionId = recipient.sessionId,
            senderSessionId = senderSessionId,
            message = message
        )
        if (events.size > MAX_EVENTS) {
            events.removeAt(0)
        }
    }

    fun stop() {
        peers.clear()
        events.clear()
        sendWindows.clear()
        browserJoinWindows.clear()
        pendingConnections.clear()
        approvedConnections.clear()
    }

    suspend fun stopLocked() {
        mutex.withLock { stop() }
    }

    private fun nowMs(): Long = clockMs()

    private fun purgeExpiredPendingConnections() {
        val now = nowMs()
        pendingConnections.entries.removeAll { entry ->
            now - entry.value.createdAtMs >= PENDING_CONNECTION_LIFETIME_MS
        }
    }

    private fun purgeExpiredPeers() {
        val now = nowMs()
        purgeExpiredPendingConnections()
        peers.values
            .filter { peer ->
                now - peer.joinedAtMs >= MAX_SESSION_LIFETIME_MS ||
                    now - peer.lastActivityAtMs >= SESSION_IDLE_TIMEOUT_MS ||
                    (
                        peer.role == HttpWebRtcSignalingRole.Browser &&
                            !hasPendingOrApprovedConnection(peer) &&
                            now - peer.joinedAtMs >= UNAPPROVED_BROWSER_LIFETIME_MS
                        )
            }
            .toList()
            .forEach(::cleanupPeer)
    }

    private fun cleanupPeer(peer: Peer) {
        if (peers[peer.device.id] !== peer) return
        peers.remove(peer.device.id)
        sendWindows.remove(peer.sessionId)
        events.removeAll { event ->
            event.recipientSessionId == peer.sessionId || event.senderSessionId == peer.sessionId
        }
        pendingConnections.entries.removeAll { entry ->
            entry.value.hostSessionId == peer.sessionId || entry.value.browserSessionId == peer.sessionId
        }
        approvedConnections.removeAll { key ->
            key.firstSessionId == peer.sessionId || key.secondSessionId == peer.sessionId
        }
        notifyPeerLeft(peer)
    }

    private fun notifyPeerLeft(peer: Peer) {
        val left = SignalingMessage(
            type = "peer-left",
            senderSessionId = peer.sessionId,
            from = peer.device,
            ts = nowMs(),
        )
        when (peer.role) {
            HttpWebRtcSignalingRole.Host -> peers.values
                .filter { item -> item.role == HttpWebRtcSignalingRole.Browser }
                .forEach { item -> enqueue(item, left, peer.sessionId) }

            HttpWebRtcSignalingRole.Browser -> peers.values
                .filter { item -> item.role == HttpWebRtcSignalingRole.Host }
                .forEach { item -> enqueue(item, left, peer.sessionId) }
        }
    }

    private fun peerPairKey(first: String, second: String): PeerPairKey {
        return if (first < second) PeerPairKey(first, second) else PeerPairKey(second, first)
    }

    private data class Peer(
        val role: HttpWebRtcSignalingRole,
        val device: SignalingDevice,
        val sessionId: String,
        val clientToken: String,
        val admissionSource: String?,
        val eventLowerBound: Long,
        val joinedAtMs: Long,
        var lastActivityAtMs: Long,
    )

    private data class Event(
        val sequence: Long,
        val recipientSessionId: String,
        val senderSessionId: String?,
        val message: SignalingMessage
    )

    private data class PendingConnection(
        val requestId: String,
        val hostSessionId: String,
        val browserSessionId: String,
        val createdAtMs: Long,
    )

    private data class RateWindow(
        val startedAtMs: Long,
        val count: Int
    )

    private data class PeerPairKey(
        val firstSessionId: String,
        val secondSessionId: String,
    )

    companion object {
        private val MAX_EVENTS = NetworkSecurityDefaults.networkWork.maxRetainedEvents
        private val MAX_BROWSER_PEERS = NetworkSecurityDefaults.networkWork.maxPeerSessions
        private val MAX_PENDING_CONNECTIONS = NetworkSecurityDefaults.networkWork.maxPendingActions
        private const val MAX_SENDS_PER_WINDOW = 32
        private const val SEND_RATE_WINDOW_MS = 60_000L
        private const val MAX_BROWSER_PEERS_PER_SOURCE = 4
        private const val MAX_BROWSER_JOINS_PER_WINDOW = 8
        private const val BROWSER_JOIN_RATE_WINDOW_MS = 60_000L
        private const val MAX_TRACKED_BROWSER_JOIN_SOURCES = 256
        private const val MAX_ADMISSION_SOURCE_LENGTH = 256
        private const val UNKNOWN_ADMISSION_SOURCE = "<unknown>"
        private const val PENDING_CONNECTION_LIFETIME_MS = 2 * 60_000L
        private const val UNAPPROVED_BROWSER_LIFETIME_MS = 30_000L
        private const val SESSION_IDLE_TIMEOUT_MS = 2 * 60_000L
        private val MAX_SESSION_LIFETIME_MS = NetworkSecurityDefaults.networkWork.maxDurationMs
        private const val MAX_DEVICE_ID_LENGTH = 128
        private const val MAX_DEVICE_FIELD_LENGTH = 256
        private const val MAX_MESSAGE_TYPE_LENGTH = 64
        private const val MIN_REQUEST_ID_LENGTH = 22
        private const val MAX_REQUEST_ID_LENGTH = 128
        private const val MAX_ROOM_ID_LENGTH = 128
        private const val MAX_SIGNALING_SESSION_ID_LENGTH = 128
        private const val MAX_SDP_LENGTH = 16 * 1024
        private const val MAX_CANDIDATE_LENGTH = 4 * 1024
        private const val MAX_ERROR_MESSAGE_LENGTH = 512
    }
}
