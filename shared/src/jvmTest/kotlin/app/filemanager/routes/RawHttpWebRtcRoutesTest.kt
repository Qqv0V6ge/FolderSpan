package app.filemanager.routes

import app.filemanager.service.webrtc.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class RawHttpWebRtcRoutesTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun httpWebRtcSignalingJoinAndPollExposeBrowserToHostOnRawApi() = runBlocking {
        val dispatcher = RawHttpApiDispatcher()
        val app = SignalingDevice(id = "raw-app", name = "Desktop")
        val browser = SignalingDevice(id = "raw-browser", name = "Browser")

        val hostJoin = dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app))
        val browserJoin = dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, browser))
        val hostPoll = dispatcher.dispatch(httpWebRtcPollRequest("raw-app", cursor = 0))

        assertEquals(200, hostJoin.statusCode, bodyText(hostJoin))
        assertEquals(200, browserJoin.statusCode, bodyText(browserJoin))
        assertEquals(listOf(app), decodeJoin(browserJoin).peers)
        assertEquals(listOf("raw-browser"), decodePoll(hostPoll).messages.mapNotNull { it.from?.id })
    }

    @Test
    fun httpWebRtcSignalingRejectsBrowserToBrowserMessagesOnRawApi() = runBlocking {
        val dispatcher = RawHttpApiDispatcher()
        val app = SignalingDevice(id = "raw-app-2")
        val browserA = SignalingDevice(id = "raw-browser-a")
        val browserB = SignalingDevice(id = "raw-browser-b")
        dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app))
        dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, browserA))
        dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, browserB))

        val response = dispatcher.dispatch(
            httpWebRtcSendRequest(
                clientId = browserA.id,
                message = SignalingMessage(
                    type = "offer",
                    from = browserA,
                    to = browserB,
                    sdp = "v=0"
                )
            )
        )
        val decoded = json.decodeFromString(HttpWebRtcSignalResponse.serializer(), bodyText(response))

        assertEquals(409, response.statusCode, bodyText(response))
        assertEquals(false, decoded.accepted)
        assertEquals("PEER_NOT_ALLOWED", decoded.code)
    }

    @Test
    fun httpWebRtcDiscoverReturnsHostWithoutJoiningBrowserOnRawApi() = runBlocking {
        val dispatcher = RawHttpApiDispatcher()
        val app = SignalingDevice(id = "raw-app-discover", name = "Desktop")
        dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app))

        val discover = dispatcher.dispatch(httpWebRtcDiscoverRequest())
        val hostPoll = dispatcher.dispatch(httpWebRtcPollRequest(app.id, cursor = 0))

        assertEquals(200, discover.statusCode, bodyText(discover))
        assertEquals(app, decodeDiscover(discover).host)
        assertEquals(emptyList(), decodePoll(hostPoll).messages.map { it.type })
    }

    private fun httpWebRtcJoinRequest(
        role: HttpWebRtcSignalingRole,
        device: SignalingDevice
    ): RawHttpRequest {
        val body = """{"role":"${role.name}","device":{"id":"${device.id}","name":${device.name?.let { "\"$it\"" } ?: "null"}}}"""
            .encodeToByteArray()
        return RawHttpRequest(
            method = "POST",
            path = "/api/webrtc/signaling/join",
            headers = mapOf(
                "user-agent" to USER_AGENT,
                "content-type" to "application/json",
            ),
            body = body,
            remoteHost = CLIENT_IP,
        )
    }

    private fun httpWebRtcSendRequest(
        clientId: String,
        message: SignalingMessage
    ): RawHttpRequest {
        val body = json.encodeToString(
            HttpWebRtcSignalRequest.serializer(),
            HttpWebRtcSignalRequest(clientId = clientId, message = message)
        ).encodeToByteArray()
        return RawHttpRequest(
            method = "POST",
            path = "/api/webrtc/signaling/send",
            headers = mapOf(
                "user-agent" to USER_AGENT,
                "content-type" to "application/json",
            ),
            body = body,
            remoteHost = CLIENT_IP,
        )
    }

    private fun httpWebRtcPollRequest(clientId: String, cursor: Long): RawHttpRequest {
        return RawHttpRequest(
            method = "GET",
            path = "/api/webrtc/signaling/poll",
            queryParameters = mapOf("clientId" to clientId, "cursor" to cursor.toString()),
            headers = mapOf("user-agent" to USER_AGENT),
            remoteHost = CLIENT_IP,
        )
    }

    private fun httpWebRtcDiscoverRequest(): RawHttpRequest {
        return RawHttpRequest(
            method = "GET",
            path = "/api/webrtc/signaling/discover",
            headers = mapOf("user-agent" to USER_AGENT),
            remoteHost = CLIENT_IP,
        )
    }

    private fun decodeJoin(response: RawHttpResponse): HttpWebRtcJoinResponse {
        return json.decodeFromString(HttpWebRtcJoinResponse.serializer(), bodyText(response))
    }

    private fun decodePoll(response: RawHttpResponse): app.filemanager.service.webrtc.HttpWebRtcPollResponse {
        return json.decodeFromString(
            app.filemanager.service.webrtc.HttpWebRtcPollResponse.serializer(),
            bodyText(response)
        )
    }

    private fun decodeDiscover(response: RawHttpResponse): HttpWebRtcDiscoverResponse {
        return json.decodeFromString(HttpWebRtcDiscoverResponse.serializer(), bodyText(response))
    }

    private fun bodyText(response: RawHttpResponse): String {
        return (response.body as RawHttpBody.Bytes).bytes.decodeToString()
    }

    private companion object {
        private const val CLIENT_IP = "127.0.0.2"
        private const val USER_AGENT = "RawHttpWebRtcRoutesTest"
    }
}
