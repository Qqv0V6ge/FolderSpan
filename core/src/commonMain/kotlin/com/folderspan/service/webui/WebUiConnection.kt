package com.folderspan.service.webui

import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.utils.ProtoBufCodec
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.ChannelOverflow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.random.Random

internal class WebUiCommandException(val requestId: String, val code: String, message: String) :
    IllegalStateException(message.ifBlank { code })

/** One page connection. Commands are never replayed after a disconnect. */
internal class WebUiConnection(
    private val address: WebUiRuntimeAddress,
    private val token: String,
    private val applySnapshot: suspend (WebUiSnapshot) -> Unit,
    private val invalidate: suspend (Set<String>) -> Unit,
    private val onConnection: (Boolean) -> Unit,
    private val onExpired: () -> Unit,
    private val onError: (String) -> Unit,
) {
    private val client = HttpClient {
        followRedirects = false
        install(WebSockets) {
            // The JS/Wasm engine throws when maxFrameSize is set. Browser messages are
            // still bounded below before protobuf decoding; the server bounds reassembly.
            if (PlatformType != DeviceType.JS) maxFrameSize = WEB_UI_MAX_MESSAGE_BYTES
            channels {
                incoming = bounded(WEB_UI_MAX_UNACKNOWLEDGED, ChannelOverflow.CLOSE)
                outgoing = bounded(WEB_UI_MAX_PENDING_COMMANDS, ChannelOverflow.SUSPEND)
            }
        }
    }
    val ready = CompletableDeferred<Unit>()
    private val mutex = Mutex()
    private val pending = mutableMapOf<String, Channel<WebUiEnvelope>>()
    private var socket: DefaultWebSocketSession? = null
    private var pageId = ""
    private var connectionId = ""
    private var heartbeatReply = CompletableDeferred<Unit>()
    private var sequence = 0L
    private var requestNumber = 0L

    suspend fun checkConnection() {
        val check = mutex.withLock {
            val active = socket ?: return
            if (heartbeatReply.isCompleted) heartbeatReply = CompletableDeferred()
            try {
                withTimeout(5_000) {
                    active.send(Frame.Binary(true, ProtoBufCodec.encode(WebUiEnvelope(
                        kind = WebUiEnvelopeKind.Ping, connectionId = connectionId,
                    ))))
                }
            } catch (failure: Exception) {
                active.cancel(CancellationException("heartbeat send failed", failure))
                throw failure
            }
            active to heartbeatReply
        }
        try {
            withTimeout(5_000) { check.second.await() }
        } catch (failure: Exception) {
            check.first.cancel(CancellationException("heartbeat timed out", failure))
            throw failure
        }
    }

    suspend fun command(
        intent: WebUiIntent,
        onProgress: suspend (WebUiEnvelope) -> Unit = {},
    ): WebUiEnvelope {
        val reply = Channel<WebUiEnvelope>(1)
        val (id, active, commandConnectionId) = mutex.withLock {
            val active = checkNotNull(socket) { "连接未同步，请等待重连" }
            check(pending.size < WEB_UI_MAX_PENDING_COMMANDS) { "请求过多，请稍后再试" }
            val id = (++requestNumber).toString()
            val bytes = ProtoBufCodec.encode(WebUiEnvelope(
                kind = WebUiEnvelopeKind.Intent, requestId = id, intent = intent,
                connectionId = connectionId, sequence = sequence + 1,
            ))
            require(bytes.size <= WEB_UI_MAX_MESSAGE_BYTES) { "请求过大" }
            sequence++
            pending[id] = reply
            try {
                withTimeout(5_000) { active.send(Frame.Binary(true, bytes)) }
            } catch (failure: Throwable) {
                pending.remove(id)
                active.cancel(CancellationException("command send failed", failure))
                throw failure
            }
            Triple(id, active, connectionId)
        }
        try {
            while (true) {
                // Active scans may take minutes; only an idle request times out.
                val message = withTimeout(30_000) { reply.receive() }
                if (message.kind != WebUiEnvelopeKind.Progress) return message
                onProgress(message)
                active.sendAck(message.sequence, id, commandConnectionId)
            }
        } catch (timeout: TimeoutCancellationException) {
            throw IllegalStateException("请求超时，操作结果待确认；请查询后再重试", timeout)
        } finally {
            withContext(NonCancellable) {
                val abandoned = mutex.withLock { pending.remove(id) != null }
                if (abandoned && (intent.type == WebUiIntentType.SummarizeFiles || intent.type == WebUiIntentType.StreamFiles)) {
                    runCatching {
                        withTimeout(1_000) {
                            active.send(Frame.Binary(true, ProtoBufCodec.encode(WebUiEnvelope(
                                kind = WebUiEnvelopeKind.Cancel, requestId = id, connectionId = commandConnectionId,
                            ))))
                        }
                    }
                }
                reply.cancel()
            }
        }
    }

    suspend fun run(): Unit = coroutineScope {
        var backoff = 500L
        try {
            while (isActive) {
                var expired = false
                try {
                    client.webSocket(address.sessionUrl, request = {
                        header(HttpHeaders.SecWebSocketProtocol, WEB_UI_WEBSOCKET_PROTOCOL)
                    }) {
                        send(Frame.Binary(true, ProtoBufCodec.encode(WebUiEnvelope(
                            kind = WebUiEnvelopeKind.Authenticate, requestId = "authenticate",
                            sessionToken = token, uiSessionId = pageId,
                        ))))
                        val initial = withTimeout(5_000) { receiveEnvelope() }
                        if (initial.kind == WebUiEnvelopeKind.Error) {
                            expired = initial.error.code == "unauthorized"
                            if (!ready.isCompleted) ready.completeExceptionally(WebUiCommandException(
                                initial.requestId, initial.error.code, initial.error.message,
                            ))
                            error(initial.error.code)
                        }
                        require(initial.kind == WebUiEnvelopeKind.Snapshot && initial.sequence == 1L &&
                            initial.connectionId.isNotBlank() && initial.uiSessionId.isNotBlank()) { "无效的连接基线" }
                        applySnapshot(initial.snapshot)
                        mutex.withLock {
                            pageId = initial.uiSessionId
                            connectionId = initial.connectionId
                            sequence = 0L
                            heartbeatReply = CompletableDeferred()
                            socket = this@webSocket
                        }
                        sendAck(initial.sequence)
                        onConnection(true)
                        ready.complete(Unit)
                        backoff = 500L
                        var received = initial.sequence
                        val updates = Channel<Set<String>>(Channel.CONFLATED)
                        // Coalesce invalidations before querying; receiver remains free to resolve replies.
                        val dirty = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
                        val refresher = launch {
                            for (ignored in updates) {
                                delay(100)
                                val domains = dirty.getAndUpdate { emptySet() }
                                invalidate(domains)
                            }
                        }
                        val heartbeat = launch {
                            while (isActive) {
                                delay(15_000)
                                checkConnection()
                            }
                        }
                        try {
                            while (isActive) {
                                val message = withTimeout(35_000) { receiveEnvelope() }
                                if (message.connectionId != initial.connectionId) continue
                                if (message.kind == WebUiEnvelopeKind.Pong) {
                                    mutex.withLock { heartbeatReply.complete(Unit) }
                                    continue
                                }
                                if (message.sequence <= received) continue
                                require(message.sequence == received + 1) { "状态消息缺失，正在重新同步" }
                                when (message.kind) {
                                    WebUiEnvelopeKind.Snapshot, WebUiEnvelopeKind.Result -> {
                                        if (message.snapshotIncluded) applySnapshot(message.snapshot)
                                        mutex.withLock {
                                            pending.remove(message.requestId)?.let { reply ->
                                                check(reply.trySend(message).isSuccess) { "请求结果队列已满" }
                                                reply.close()
                                            }
                                        }
                                    }
                                    WebUiEnvelopeKind.Progress -> {
                                        mutex.withLock {
                                            pending[message.requestId]?.let { reply ->
                                                check(reply.trySend(message).isSuccess) { "请求进度队列已满" }
                                            }
                                        }
                                    }
                                    WebUiEnvelopeKind.Error -> {
                                        val failure = WebUiCommandException(message.requestId, message.error.code, message.error.message)
                                        mutex.withLock { pending.remove(message.requestId) }?.close(failure)
                                        if (message.error.code == "unauthorized") {
                                            expired = true
                                            throw failure
                                        }
                                    }
                                    WebUiEnvelopeKind.Invalidate -> {
                                        dirty.update { it + message.domains }
                                        updates.trySend(emptySet())
                                    }
                                    else -> error("不支持的状态消息")
                                }
                                received = message.sequence
                                sendAck(received)
                            }
                        } finally {
                            refresher.cancel()
                            heartbeat.cancel()
                            updates.close()
                            if (closeReason.isCompleted && closeReason.await()?.code?.toInt() == 4001) expired = true
                        }
                    }
                } catch (cancelled: CancellationException) {
                    if (!isActive) throw cancelled
                    onError("连接超时；未确认操作请查询结果后再决定是否重试")
                } catch (_: Exception) {
                    onError("连接中断；未确认操作请查询结果后再决定是否重试")
                } finally {
                    withContext(NonCancellable) {
                        mutex.withLock {
                            socket = null
                            pending.values.forEach { it.close(IllegalStateException("连接中断，操作结果待确认")) }
                            pending.clear()
                        }
                    }
                    onConnection(false)
                }
                if (expired) {
                    onExpired()
                    ready.completeExceptionally(IllegalStateException("会话已失效，请重新登录"))
                    break
                }
                delay(backoff + Random.nextLong(backoff / 2 + 1))
                backoff = (backoff * 2).coerceAtMost(15_000)
            }
        } finally {
            client.close()
        }
    }

    private suspend fun DefaultWebSocketSession.receiveEnvelope(): WebUiEnvelope {
        val frame = incoming.receive()
        require(frame is Frame.Binary && frame.data.size <= WEB_UI_MAX_MESSAGE_BYTES) { "无效的状态消息" }
        return ProtoBufCodec.decode<WebUiEnvelope>(frame.data).also {
            require(it.version == WEB_UI_PROTOCOL_VERSION) { "协议版本不兼容，请刷新页面" }
        }
    }

    private suspend fun DefaultWebSocketSession.sendAck(
        sequence: Long,
        requestId: String = "",
        acknowledgedConnectionId: String = connectionId,
    ) {
        send(Frame.Binary(true, ProtoBufCodec.encode(WebUiEnvelope(
            kind = WebUiEnvelopeKind.Acknowledge, connectionId = acknowledgedConnectionId,
            acknowledgedSequence = sequence, requestId = requestId,
        ))))
    }
}
