package app.filemanager.signaling

import app.filemanager.service.data.SocketDevice
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.WebSocketServerSession
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max

internal fun Application.signalingModule(config: SignalingConfig) {
    install(WebSockets) {
        pingPeriodMillis = config.heartbeat.pingIntervalMs
        timeoutMillis = config.heartbeat.timeoutMs
        maxFrameSize = config.limits.messageMaxBytes
    }

    val roomManager = SignalingRoomManager(config.limits)
    val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val cleanupIntervalMs = max(1000L, config.limits.roomIdleTimeoutMs / 2)
    cleanupScope.launch {
        while (true) {
            delay(cleanupIntervalMs)
            val removed = roomManager.removeIdleRooms(config.limits.roomIdleTimeoutMs)
            if (removed > 0) {
                log.info("Removed $removed idle rooms")
            }
        }
    }
    monitor.subscribe(ApplicationStopped) {
        cleanupScope.cancel()
    }

    routing {
        webSocket("/ws") {
            handleSignalingSession(this, roomManager, config)
        }
    }
}

private suspend fun handleSignalingSession(
    session: WebSocketServerSession,
    roomManager: SignalingRoomManager,
    config: SignalingConfig
) {
    val rateLimiter = RateLimiter(config.limits.rateLimitPerSecond)
    var joinedRoomId: String? = null
    var selfDevice: SocketDevice? = null
    var connection: SignalingConnection? = null

    suspend fun sendError(roomId: String?, code: String, message: String, closeAfter: Boolean = false) {
        val payload = SignalingJson.buildError(roomId, code, message)
        session.send(Frame.Text(payload))
        if (closeAfter) {
            session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, message))
        }
    }

    try {
        for (frame in session.incoming) {
            if (frame !is Frame.Text) continue
            if (frame.data.size.toLong() > config.limits.messageMaxBytes) {
                sendError(joinedRoomId, "MESSAGE_TOO_LARGE", "Message too large", closeAfter = true)
                return
            }
            if (!rateLimiter.tryConsume()) {
                sendError(joinedRoomId, "RATE_LIMIT", "Rate limit exceeded", closeAfter = true)
                return
            }

            val text = frame.readText()
            val message = try {
                SignalingJson.parseMessage(text)
            } catch (e: Exception) {
                sendError(joinedRoomId, "INVALID_MESSAGE", "Invalid message", closeAfter = true)
                return
            }

            when (message.type) {
                "join" -> {
                    if (joinedRoomId != null) {
                        sendError(joinedRoomId, "ALREADY_JOINED", "Already joined", closeAfter = true)
                        return
                    }
                    val roomId = message.roomId
                    if (roomId == null || !isValidRoomId(roomId)) {
                        sendError(roomId, "INVALID_ROOM_ID", "Invalid roomId", closeAfter = true)
                        return
                    }
                    val device = message.from ?: run {
                        sendError(roomId, "INVALID_MESSAGE", "Missing from device", closeAfter = true)
                        return
                    }
                    val newConnection = KtorSignalingConnection(session, device)
                    when (val outcome = roomManager.join(roomId, newConnection)) {
                        is JoinOutcome.Rejected -> {
                            sendError(roomId, outcome.code, outcome.message, closeAfter = true)
                            return
                        }
                        is JoinOutcome.Accepted -> {
                            joinedRoomId = roomId
                            selfDevice = device
                            connection = newConnection

                            outcome.result.kicked?.let { kicked ->
                                kicked.close("Duplicate deviceId")
                                broadcastTo(
                                    outcome.result.broadcastTargets,
                                    SignalingJson.buildPeerLeft(roomId, kicked.device)
                                )
                            }

                            session.send(Frame.Text(SignalingJson.buildJoined(roomId, device, outcome.result.peers)))
                            broadcastTo(
                                outcome.result.broadcastTargets,
                                SignalingJson.buildPeerJoined(roomId, device)
                            )
                        }
                    }
                }

                "leave" -> {
                    val roomId = joinedRoomId
                    val device = selfDevice
                    if (roomId == null || device == null) {
                        sendError(null, "NOT_JOINED", "Not joined", closeAfter = true)
                        return
                    }
                    val result = roomManager.leave(roomId, device.id)
                    if (result.removed != null) {
                        broadcastTo(result.broadcastTargets, SignalingJson.buildPeerLeft(roomId, result.removed))
                    }
                    session.close(CloseReason(CloseReason.Codes.NORMAL, "left"))
                    return
                }

                "connect-request", "connect-approved", "connect-rejected", "offer", "answer", "ice" -> {
                    val roomId = joinedRoomId
                    val device = selfDevice
                    if (roomId == null || device == null) {
                        sendError(null, "NOT_JOINED", "Not joined", closeAfter = true)
                        return
                    }
                    if (message.roomId != roomId) {
                        sendError(roomId, "ROOM_NOT_FOUND", "Room mismatch", closeAfter = true)
                        return
                    }
                    val from = message.from
                    if (from == null || from.id != device.id) {
                        sendError(roomId, "INVALID_MESSAGE", "from.id mismatch", closeAfter = true)
                        return
                    }
                    val target = message.to?.id
                    if (target.isNullOrBlank()) {
                        sendError(roomId, "INVALID_MESSAGE", "Missing to.id", closeAfter = true)
                        return
                    }
                    val targetConnection = roomManager.getConnection(roomId, target)
                    if (targetConnection == null) {
                        sendError(roomId, "PEER_NOT_FOUND", "Target not found")
                        continue
                    }
                    roomManager.touchRoom(roomId)
                    targetConnection.send(message.rawText)
                }

                "ping" -> {
                    session.send(Frame.Text(SignalingJson.buildPong(joinedRoomId)))
                }

                "pong" -> {
                    joinedRoomId?.let { roomManager.touchRoom(it) }
                }

                else -> {
                    sendError(joinedRoomId, "INVALID_MESSAGE", "Unknown type", closeAfter = true)
                    return
                }
            }
        }
    } finally {
        val roomId = joinedRoomId
        val device = selfDevice
        if (roomId != null && device != null) {
            val result = roomManager.leave(roomId, device.id)
            if (result.removed != null) {
                broadcastTo(result.broadcastTargets, SignalingJson.buildPeerLeft(roomId, result.removed))
            }
        }
    }
}

private suspend fun broadcastTo(targets: List<SignalingConnection>, payload: String) {
    targets.forEach { target ->
        target.send(payload)
    }
}

private class KtorSignalingConnection(
    private val session: WebSocketServerSession,
    override val device: SocketDevice
) : SignalingConnection {
    override suspend fun send(text: String) {
        session.send(Frame.Text(text))
    }

    override suspend fun close(reason: String) {
        session.close(CloseReason(CloseReason.Codes.NORMAL, reason))
    }
}
