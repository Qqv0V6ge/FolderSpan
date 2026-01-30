package app.filemanager.service.webrtc

import app.filemanager.service.http.client.createNoProxyHttpClient
import app.filemanager.utils.LogKit
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class WebRtcSignalingClient(private val wssUrl: String) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = createNoProxyHttpClient { install(WebSockets) }
    private val outgoing = Channel<String>(Channel.BUFFERED)
    private val outgoingReceiver: ReceiveChannel<String> = outgoing
    private val _messages = MutableSharedFlow<SignalingMessage>(extraBufferCapacity = 64)
    private var job: Job? = null

    val messages: Flow<SignalingMessage> = _messages.asSharedFlow()

    fun connect(scope: CoroutineScope) {
        if (job != null) return
        job = scope.launch {
            client.webSocket(urlString = wssUrl) {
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
                                json.decodeFromString(SignalingMessage.serializer(), payload)
                            }.onSuccess { message ->
                                _messages.tryEmit(message)
                            }.onFailure { error ->
                                LogKit.w("解析信令消息失败: ${error.message}")
                            }
                        }
                    }
                } finally {
                    sender.cancel()
                }
            }
        }
    }

    suspend fun send(message: SignalingMessage) {
        val payload = json.encodeToString(SignalingMessage.serializer(), message)
        outgoing.send(payload)
    }

    suspend fun close() {
        job?.cancel()
        job = null
        outgoing.close()
        client.close()
    }
}
