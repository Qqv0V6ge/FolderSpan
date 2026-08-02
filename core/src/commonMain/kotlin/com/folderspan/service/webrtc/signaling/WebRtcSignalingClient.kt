package com.folderspan.service.webrtc.signaling

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.requireWithinNetworkJsonTextBudget
import com.folderspan.service.http.client.createNoProxyHttpClient
import com.folderspan.service.webrtc.WebRtcRoomConnectionProbeClient
import com.folderspan.utils.LogKit
import io.ktor.client.plugins.websocket.*
import io.ktor.client.request.*
import io.ktor.websocket.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

internal fun WebSockets.Config.applyWebRtcSignalingFrameLimit(
    maxFrameBytes: Long = NetworkSecurityDefaults.networkWork.maxResponseBytes,
) {
    require(maxFrameBytes > 0L)
    maxFrameSize = maxFrameBytes
}

internal fun Json.decodeWebRtcSignalingMessageWithinBudget(
    payload: String,
): SignalingMessage {
    return decodeFromString(
        SignalingMessage.serializer(),
        payload.requireWithinNetworkJsonTextBudget(),
    )
}

class WebRtcSignalingClient(
    wssUrl: String,
    private val headers: Map<String, String> = emptyMap()
) : WebRtcRoomConnectionProbeClient {
    private val wssUrl: String = requireSecureWebRtcSignalingUrl(wssUrl)
    private val json = Json { ignoreUnknownKeys = true }
    private val client = createNoProxyHttpClient {
        install(WebSockets) {
            applyWebRtcSignalingFrameLimit()
        }
    }
    private val outgoing = Channel<String>(Channel.BUFFERED)
    private val outgoingReceiver: ReceiveChannel<String> = outgoing
    private val _messages = MutableSharedFlow<SignalingMessage>(extraBufferCapacity = 64)
    private val _openedEvents = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
    private val _closedEvents = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
    private val _failureEvents = MutableSharedFlow<Throwable>(replay = 1, extraBufferCapacity = 1)
    private var job: Job? = null

    override val messages: Flow<SignalingMessage> = _messages.asSharedFlow()
    override val openedEvents: Flow<Unit> = _openedEvents.asSharedFlow()
    override val closedEvents: Flow<Unit> = _closedEvents.asSharedFlow()
    override val failureEvents: Flow<Throwable> = _failureEvents.asSharedFlow()

    override fun connect(scope: CoroutineScope) {
        if (job != null) return
        LogKit.i("WebRTC信令连接中: $wssUrl")
        job = scope.launch {
            try {
                client.webSocket(
                    request = {
                        url(wssUrl)
                        this@WebRtcSignalingClient.headers.forEach { (name, value) ->
                            header(name, value)
                        }
                    }
                ) {
                    LogKit.i("WebRTC信令已连接: $wssUrl")
                    _openedEvents.tryEmit(Unit)
                    val sender = launch {
                        for (text in outgoingReceiver) {
                            send(Frame.Text(text))
                        }
                    }
                    try {
                        for (frame in incoming) {
                            if (frame is Frame.Text) {
                                val payload = frame.readText()
                                runCatching {
                                    json.decodeWebRtcSignalingMessageWithinBudget(payload)
                                }.onSuccess { message ->
                                    LogKit.d("WebRTC信令接收: ${summarize(message)} payloadLen=${payload.length}")
                                    _messages.tryEmit(message)
                                }.onFailure { error ->
                                    LogKit.w("解析信令消息失败: ${error.message} payloadLen=${payload.length}")
                                }
                            }
                        }
                    } catch (error: Throwable) {
                        LogKit.w("WebRTC信令接收循环异常: ${error.message}", error)
                    } finally {
                        sender.cancel()
                    }
                }
            } catch (error: Throwable) {
                if (error is CancellationException) {
                    LogKit.i("WebRTC信令连接已取消: ${error.message}")
                } else {
                    _failureEvents.tryEmit(error)
                    LogKit.e("WebRTC信令连接失败: ${error.message}", error)
                }
            } finally {
                job = null
                _closedEvents.tryEmit(Unit)
                LogKit.i("WebRTC信令连接结束: $wssUrl")
            }
        }
    }

    override suspend fun send(message: SignalingMessage) {
        val currentJob = job ?: throw IllegalStateException("WebRTC信令未连接")
        if (currentJob.isCompleted) {
            throw IllegalStateException("WebRTC信令已关闭")
        }
        val payload = json.encodeToString(SignalingMessage.serializer(), message)
        LogKit.d("WebRTC信令发送: ${summarize(message)} payloadLen=${payload.length}")
        outgoing.send(payload)
    }

    override suspend fun close() {
        LogKit.i("WebRTC信令主动关闭: $wssUrl")
        job?.cancel()
        job = null
        outgoing.close()
        client.close()
    }

    private fun summarize(message: SignalingMessage): String {
        val fromId = message.from?.id ?: "-"
        val toId = message.to?.id ?: "-"
        val room = message.roomId ?: "-"
        val sdpLen = message.sdp?.length ?: 0
        val candidate = message.candidate?.let {
            "candidate(mid=${it.sdpMid}, index=${it.sdpMLineIndex}, len=${it.candidate.length})"
        } ?: "candidate=-"
        val peersCount = message.peers?.size ?: 0
        return "type=${message.type} room=$room from=$fromId to=$toId sdpLen=$sdpLen peers=$peersCount $candidate"
    }
}
