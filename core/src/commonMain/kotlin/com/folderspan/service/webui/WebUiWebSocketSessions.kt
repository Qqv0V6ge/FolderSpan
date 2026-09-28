package com.folderspan.service.webui

import com.folderspan.service.mcp.automation.toMcpAutomationException
import com.folderspan.utils.ProtoBufCodec
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.random.Random

internal class WebUiWebSocketSessions(
    private val sessions: WebUiSessionStore,
    private val facade: WebUiFacade,
) {
    private val connectionsMutex = Mutex()
    private val connections = mutableMapOf<String, Job>()
    // Bound expensive reads across all pages; writes and heartbeats use neither permit.
    private val fileQuerySlots = Semaphore(2)

    suspend fun stop() {
        val jobs = connectionsMutex.withLock { connections.values.toList() }
        jobs.forEach { it.cancel() }
        jobs.forEach { it.join() }
    }

    suspend fun serve(socket: DefaultWebSocketSession): Unit = coroutineScope {
        val auth = withTimeout(5_000) { receive(socket) }
        if (auth.version != WEB_UI_PROTOCOL_VERSION || auth.kind != WebUiEnvelopeKind.Authenticate) {
            socket.sendError(auth.requestId, "protocol_version", "WebSocket v$WEB_UI_PROTOCOL_VERSION authentication is required")
            return@coroutineScope
        }
        val page = try {
            sessions.openPage(auth.sessionToken, auth.uiSessionId)
        } catch (_: WebUiSessionCapacityException) {
            socket.sendError(auth.requestId, "capacity", "too many page sessions")
            return@coroutineScope
        }
        if (page == null) {
            socket.sendError(auth.requestId, "unauthorized", "session expired or unavailable")
            return@coroutineScope
        }
        val connectionJob = coroutineContext.job
        val previous = connectionsMutex.withLock { connections.put(page.id, connectionJob) }
        socket.maxFrameSize = WEB_UI_MAX_MESSAGE_BYTES
        val connectionId = "${Random.nextLong().toString(16)}${Random.nextLong().toString(16)}"
        val output = Channel<WebUiEnvelope>(WEB_UI_MAX_UNACKNOWLEDGED)
        val sendMutex = Mutex()
        val commandMutex = Mutex()
        val pending = Semaphore(WEB_UI_MAX_PENDING_COMMANDS)
        val queries = MutableStateFlow<Map<String, FileQuery>>(emptyMap())
        var sent = 0L
        var acknowledged = 0L
        var received = 0L
        suspend fun send(value: WebUiEnvelope, ordered: Boolean = true) = sendMutex.withLock {
            if (ordered && sent - acknowledged >= WEB_UI_MAX_UNACKNOWLEDGED) {
                throw CancellationException("unacknowledged window exceeded").also(connectionJob::cancel)
            }
            val message = value.copy(
                uiSessionId = page.id, connectionId = connectionId,
                sequence = if (ordered) ++sent else 0,
            )
            if (!output.trySend(message).isSuccess) {
                throw CancellationException("slow Web UI connection").also(connectionJob::cancel)
            }
            message.sequence
        }
        fun error(requestId: String, code: String, message: String) = WebUiEnvelope(
            kind = WebUiEnvelopeKind.Error, requestId = requestId,
            error = WebUiProtocolError(code, message),
        )
        try {
            previous?.cancelAndJoin()
            launch {
                for (message in output) {
                    val bytes = ProtoBufCodec.encode(message)
                    require(bytes.size <= WEB_UI_MAX_MESSAGE_BYTES) { "response requires pagination" }
                    withTimeout(5_000) { socket.send(Frame.Binary(true, bytes)) }
                }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                sessions.activeSessions.collect { active ->
                    if (auth.sessionToken !in active) {
                        socket.close(CloseReason(4001, "session expired"))
                        connectionJob.cancel()
                    }
                }
            }
            // Subscribe before taking the initial snapshot. Changes during the read remain queued.
            val changes = MutableStateFlow<Set<String>>(emptySet())
            launch(start = CoroutineStart.UNDISPATCHED) { facade.changes.collect { domains -> changes.update { it + domains } } }
            send(WebUiEnvelope(
                kind = WebUiEnvelopeKind.Snapshot, requestId = auth.requestId,
                snapshot = facade.snapshot(page),
            ))
            launch {
                changes.filter { it.isNotEmpty() }.collect {
                    delay(100)
                    val domains = changes.getAndUpdate { emptySet() }
                    send(WebUiEnvelope(kind = WebUiEnvelopeKind.Invalidate, domains = domains.toList()))
                }
            }
            launch {
                while (true) {
                    delay(15_000)
                    if (sessions.get(auth.sessionToken, touch = false) == null) {
                        socket.close(CloseReason(4001, "session expired"))
                        connectionJob.cancel()
                    }
                }
            }
            while (true) {
                val message = receive(socket)
                require(message.version == WEB_UI_PROTOCOL_VERSION && message.connectionId == connectionId) {
                    "stale connection or incompatible version"
                }
                if (sessions.get(auth.sessionToken, touch = false) == null) {
                    socket.close(CloseReason(4001, "session expired"))
                    break
                }
                when (message.kind) {
                    WebUiEnvelopeKind.Acknowledge -> {
                        sendMutex.withLock {
                            require(message.acknowledgedSequence in 0..sent) { "invalid acknowledgement" }
                            acknowledged = maxOf(acknowledged, message.acknowledgedSequence)
                        }
                        queries.value[message.requestId]?.acknowledged?.value = message.acknowledgedSequence
                    }
                    WebUiEnvelopeKind.Cancel -> queries.value[message.requestId]?.job?.cancel()
                    WebUiEnvelopeKind.Ping -> send(WebUiEnvelope(kind = WebUiEnvelopeKind.Pong), ordered = false)
                    WebUiEnvelopeKind.Intent -> {
                        // A repeated client sequence never executes a write twice.
                        if (message.sequence <= received) continue
                        require(message.sequence == received + 1) { "client sequence gap; resynchronize" }
                        received = message.sequence
                        require(message.requestId.isNotBlank() && message.requestId.length <= 128) { "requestId is required" }
                        if (sessions.get(auth.sessionToken) == null) {
                            send(error(message.requestId, "unauthorized", "session expired"))
                            continue
                        }
                        if (!pending.tryAcquire()) {
                            send(error(message.requestId, "busy", "too many pending commands"))
                            continue
                        }
                        if (message.intent.type == WebUiIntentType.SummarizeFiles || message.intent.type == WebUiIntentType.StreamFiles) {
                            if (queries.value.containsKey(message.requestId)) {
                                pending.release()
                                send(error(message.requestId, "busy", "file query already running"))
                                continue
                            }
                            val progressAcknowledged = MutableStateFlow(0L)
                            val querySession = page.copy()
                            val queryJob = launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
                                try {
                                    val result = fileQuerySlots.withPermit {
                                        facade.apply(querySession, message.intent) { progress ->
                                            val sequence = send(progress.copy(requestId = message.requestId))
                                            // Consume one batch before producing the next; slow clients cannot accumulate results.
                                            withTimeout(30_000) { progressAcknowledged.first { it >= sequence } }
                                        }
                                    }
                                    send(result.copy(requestId = message.requestId))
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    send(error(message.requestId, failure.toMcpAutomationException().code, "query could not be completed"))
                                }
                            }
                            queries.update { it + (message.requestId to FileQuery(queryJob, progressAcknowledged)) }
                            queryJob.invokeOnCompletion {
                                queries.update { it - message.requestId }
                                pending.release()
                            }
                            queryJob.start()
                            continue
                        }
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                val result = commandMutex.withLock { facade.apply(page, message.intent) }
                                send(result.copy(requestId = message.requestId))
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                val code = failure.toMcpAutomationException().code
                                send(error(message.requestId, code, "command could not be completed"))
                            } finally {
                                pending.release()
                            }
                        }
                    }
                    else -> send(error(message.requestId, "invalid_argument", "unknown message kind"))
                }
            }
        } finally {
            coroutineContext.cancelChildren()
            output.close()
            withContext(NonCancellable) {
                connectionsMutex.withLock {
                    if (connections[page.id] === connectionJob) connections.remove(page.id)
                }
            }
        }
    }

    private suspend fun receive(socket: DefaultWebSocketSession): WebUiEnvelope {
        val frame = socket.incoming.receive()
        require(frame is Frame.Binary && frame.data.size <= socket.maxFrameSize) { "protobuf binary message required" }
        return ProtoBufCodec.decode(frame.data)
    }

    private data class FileQuery(val job: Job, val acknowledged: MutableStateFlow<Long>)

    private suspend fun DefaultWebSocketSession.sendError(requestId: String, code: String, message: String) {
        send(Frame.Binary(true, ProtoBufCodec.encode(WebUiEnvelope(
            kind = WebUiEnvelopeKind.Error, requestId = requestId.take(128), error = WebUiProtocolError(code, message),
        ))))
        close(CloseReason(4001, code))
    }
}
