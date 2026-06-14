package app.filemanager.service.webrtc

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
    val device: SignalingDevice
)

@Serializable
data class HttpWebRtcJoinResponse(
    val clientId: String,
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
    val message: SignalingMessage
)

@Serializable
data class HttpWebRtcLeaveRequest(
    val clientId: String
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

class HttpWebRtcSignalingHub {
    private val peers = linkedMapOf<String, Peer>()
    private val events = mutableListOf<Event>()
    private var nextSequence = 1L

    fun join(role: HttpWebRtcSignalingRole, device: SignalingDevice): HttpWebRtcJoinResponse {
        val normalized = device.copy(id = device.id.trim())
        if (normalized.id.isBlank()) {
            return HttpWebRtcJoinResponse(
                clientId = "",
                peers = emptyList(),
                code = "INVALID_DEVICE",
                message = "Device id is required"
            )
        }

        if (role == HttpWebRtcSignalingRole.Host) {
            peers.entries.removeAll { item ->
                item.value.role == HttpWebRtcSignalingRole.Host && item.key != normalized.id
            }
        }
        peers[normalized.id] = Peer(role = role, device = normalized)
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
            from = normalized,
            peers = visiblePeers,
            ts = nowMs()
        )
        notifyPeerJoined(role, normalized)
        return HttpWebRtcJoinResponse(
            clientId = normalized.id,
            peers = visiblePeers,
            messages = listOf(joined),
            nextCursor = nextSequence - 1L
        )
    }

    fun discoverHost(): HttpWebRtcDiscoverResponse {
        val host = peers.values
            .firstOrNull { item -> item.role == HttpWebRtcSignalingRole.Host }
            ?.device
        return HttpWebRtcDiscoverResponse(host = host)
    }

    suspend fun discoverHostLocked(): HttpWebRtcDiscoverResponse {
        return mutex.withLock { discoverHost() }
    }

    suspend fun joinLocked(role: HttpWebRtcSignalingRole, device: SignalingDevice): HttpWebRtcJoinResponse {
        return mutex.withLock { join(role, device) }
    }

    fun send(message: SignalingMessage): HttpWebRtcSignalResponse {
        val fromId = message.from?.id?.trim().orEmpty()
        val toId = message.to?.id?.trim().orEmpty()
        val from = peers[fromId] ?: return HttpWebRtcSignalResponse(
            accepted = false,
            code = "NOT_JOINED",
            message = "Sender is not joined"
        )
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
        enqueue(to.device.id, message)
        return HttpWebRtcSignalResponse(accepted = true)
    }

    suspend fun sendLocked(message: SignalingMessage): HttpWebRtcSignalResponse {
        return mutex.withLock { send(message) }
    }

    fun poll(clientId: String, cursor: Long): HttpWebRtcPollResponse {
        val normalizedId = clientId.trim()
        if (normalizedId.isBlank() || !peers.containsKey(normalizedId)) {
            return HttpWebRtcPollResponse(messages = emptyList(), nextCursor = cursor.coerceAtLeast(0L))
        }
        val startCursor = cursor.coerceAtLeast(0L)
        val messages = events
            .asSequence()
            .filter { event -> event.sequence > startCursor && event.recipientId == normalizedId }
            .toList()
        val nextCursor = messages.lastOrNull()?.sequence ?: startCursor
        return HttpWebRtcPollResponse(
            messages = messages.map { event -> event.message },
            nextCursor = nextCursor
        )
    }

    suspend fun pollLocked(clientId: String, cursor: Long): HttpWebRtcPollResponse {
        return mutex.withLock { poll(clientId, cursor) }
    }

    fun leave(clientId: String): HttpWebRtcSignalResponse {
        val leaving = peers.remove(clientId.trim()) ?: return HttpWebRtcSignalResponse(accepted = true)
        val left = SignalingMessage(
            type = "peer-left",
            from = leaving.device,
            ts = nowMs()
        )
        when (leaving.role) {
            HttpWebRtcSignalingRole.Host -> peers.values
                .filter { item -> item.role == HttpWebRtcSignalingRole.Browser }
                .forEach { item -> enqueue(item.device.id, left) }

            HttpWebRtcSignalingRole.Browser -> peers.values
                .filter { item -> item.role == HttpWebRtcSignalingRole.Host }
                .forEach { item -> enqueue(item.device.id, left) }
        }
        return HttpWebRtcSignalResponse(accepted = true)
    }

    suspend fun leaveLocked(clientId: String): HttpWebRtcSignalResponse {
        return mutex.withLock { leave(clientId) }
    }

    private fun notifyPeerJoined(role: HttpWebRtcSignalingRole, device: SignalingDevice) {
        val joined = SignalingMessage(type = "peer-joined", from = device, ts = nowMs())
        when (role) {
            HttpWebRtcSignalingRole.Host -> peers.values
                .filter { item -> item.role == HttpWebRtcSignalingRole.Browser && item.device.id != device.id }
                .forEach { item -> enqueue(item.device.id, joined) }

            HttpWebRtcSignalingRole.Browser -> peers.values
                .filter { item -> item.role == HttpWebRtcSignalingRole.Host }
                .forEach { item -> enqueue(item.device.id, joined) }
        }
    }

    private fun canRoute(from: Peer, to: Peer): Boolean {
        return from.role != to.role && from.device.id != to.device.id
    }

    private fun enqueue(recipientId: String, message: SignalingMessage) {
        events += Event(
            sequence = nextSequence++,
            recipientId = recipientId,
            message = message
        )
        if (events.size > MAX_EVENTS) {
            events.removeAt(0)
        }
    }

    @OptIn(ExperimentalTime::class)
    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    private data class Peer(
        val role: HttpWebRtcSignalingRole,
        val device: SignalingDevice
    )

    private data class Event(
        val sequence: Long,
        val recipientId: String,
        val message: SignalingMessage
    )

    companion object {
        private const val MAX_EVENTS = 1024
        private val mutex = Mutex()
    }
}
