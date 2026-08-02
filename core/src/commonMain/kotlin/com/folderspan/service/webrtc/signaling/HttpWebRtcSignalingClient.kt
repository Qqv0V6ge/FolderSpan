package com.folderspan.service.webrtc.signaling

import com.folderspan.getSocketDevice
import com.folderspan.security.CURRENT_NETWORK_SECURITY_VERSION
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.actionableSecureTransportError
import com.folderspan.security.requireWithinNetworkJsonTextBudget
import com.folderspan.service.http.client.createNoProxyHttpClient
import com.folderspan.service.network.readBoundedText
import com.folderspan.service.webrtc.WebRtcRoomConnectionProbeClient
import com.folderspan.utils.LogKit
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.milliseconds

class HttpWebRtcSignalingClient(
    private val baseUrl: String,
    private val client: HttpClient = createNoProxyHttpClient { expectSuccess = false },
    private val role: HttpWebRtcSignalingRole = HttpWebRtcSignalingRole.Browser,
    private val maxResponseBytes: Long = NetworkSecurityDefaults.networkWork.maxResponseBytes,
) : WebRtcRoomConnectionProbeClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val _messages = MutableSharedFlow<SignalingMessage>(extraBufferCapacity = 64)
    private val _openedEvents = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
    private val _closedEvents = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
    private val _failureEvents = MutableSharedFlow<Throwable>(replay = 1, extraBufferCapacity = 1)
    private var job: Job? = null
    private var cursor: Long = 0L
    private var clientId: String = ""
    private var clientToken: String = ""
    var sessionId: String = ""
        private set

    init {
        require(maxResponseBytes > 0L)
    }

    override val messages: Flow<SignalingMessage> = _messages.asSharedFlow()
    override val openedEvents: Flow<Unit> = _openedEvents.asSharedFlow()
    override val closedEvents: Flow<Unit> = _closedEvents.asSharedFlow()
    override val failureEvents: Flow<Throwable> = _failureEvents.asSharedFlow()

    override fun connect(scope: CoroutineScope) {
        if (job != null) return
        job = scope.launch {
            try {
                val localDevice = getSocketDevice().toSignalingDevice()
                val joinResponse = postJson<HttpWebRtcJoinResponse>(
                    path = "join",
                    body = json.encodeToString(
                        HttpWebRtcJoinRequest(
                            role = role,
                            device = localDevice,
                            securityVersion = CURRENT_NETWORK_SECURITY_VERSION,
                        )
                    )
                )
                if (joinResponse.code != null) {
                    throw IllegalStateException(joinResponse.message ?: joinResponse.code)
                }
                clientId = joinResponse.clientId
                sessionId = joinResponse.sessionId.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("HTTP WebRTC signaling server did not issue a session id")
                clientToken = joinResponse.clientToken
                cursor = joinResponse.nextCursor
                _openedEvents.tryEmit(Unit)
                joinResponse.messages.forEach { message -> _messages.tryEmit(message) }
                LogKit.i("HTTP WebRTC 信令已连接: $baseUrl client=$clientId role=$role")

                while (isActive) {
                    val pollResponse = getPoll(clientId, clientToken, cursor)
                    cursor = pollResponse.nextCursor
                    pollResponse.messages.forEach { message ->
                        _messages.tryEmit(message)
                    }
                    if (pollResponse.messages.isEmpty()) {
                        delay(POLL_IDLE_DELAY_MS.milliseconds)
                    }
                }
            } catch (error: Throwable) {
                if (error is CancellationException) {
                    LogKit.i("HTTP WebRTC 信令连接已取消: ${error.message}")
                } else {
                    val actionableError = actionableSecureTransportError(error)
                    _failureEvents.tryEmit(actionableError)
                    LogKit.e("HTTP WebRTC 信令连接失败: ${actionableError.message}", actionableError)
                }
            } finally {
                job = null
                _closedEvents.tryEmit(Unit)
            }
        }
    }

    override suspend fun send(message: SignalingMessage) {
        val currentClientId = clientId.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("HTTP WebRTC 信令未连接")
        val response = postJson<HttpWebRtcSignalResponse>(
            path = "send",
            body = json.encodeToString(
                HttpWebRtcSignalRequest(
                    clientId = currentClientId,
                    clientToken = clientToken,
                    message = message
                )
            )
        )
        if (!response.accepted) {
            throw IllegalStateException(response.message ?: response.code ?: "HTTP WebRTC 信令发送失败")
        }
    }

    override suspend fun close() {
        val currentClientId = clientId
        job?.cancel()
        job = null
        if (currentClientId.isNotBlank()) {
            runCatching {
                postJson<HttpWebRtcSignalResponse>(
                    path = "leave",
                    body = json.encodeToString(HttpWebRtcLeaveRequest(currentClientId, clientToken))
                )
            }
        }
        client.close()
        sessionId = ""
        _closedEvents.tryEmit(Unit)
    }

    private suspend inline fun <reified T> postJson(path: String, body: String): T {
        val response = client.post(endpoint(path)) {
            contentType(ContentType.Application.Json)
            accept(ContentType.Application.Json)
            headers.append(HttpHeaders.UserAgent, "FolderSpan-WebRTC")
            if (role == HttpWebRtcSignalingRole.Host) {
                headers.append(HTTP_WEBRTC_HOST_SECRET_HEADER, HttpWebRtcHostAuth.secret)
            }
            setBody(body)
        }
        val responseText = response.readBoundedText(maxResponseBytes).text
            .requireWithinNetworkJsonTextBudget()
        return json.decodeFromString(responseText)
    }

    private suspend fun getPoll(clientId: String, clientToken: String, cursor: Long): HttpWebRtcPollResponse {
        val response = client.get("${endpoint("poll")}?clientId=$clientId&cursor=$cursor") {
            accept(ContentType.Application.Json)
            headers.append(HttpHeaders.UserAgent, "FolderSpan-WebRTC")
            headers.append(HTTP_WEBRTC_CLIENT_TOKEN_HEADER, clientToken)
        }
        val responseText = response.readBoundedText(maxResponseBytes).text
            .requireWithinNetworkJsonTextBudget()
        return json.decodeFromString(responseText)
    }

    private fun endpoint(path: String): String {
        return "${baseUrl.trimEnd('/')}/api/webrtc/signaling/$path"
    }

    companion object {
        private const val POLL_IDLE_DELAY_MS = 500L
    }
}
