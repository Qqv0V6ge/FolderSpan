package com.folderspan.routes

import com.folderspan.createSettings
import com.folderspan.service.http.FILE_SHARE_ACCESS_KEY_HEADER
import com.folderspan.service.http.FileShareAccessKeyConfig
import com.folderspan.service.http.readFileShareAccessKeyConfig
import com.folderspan.service.http.writeFileShareAccessKeyConfig
import com.folderspan.service.http.client.createNoProxyHttpClient
import com.folderspan.service.http.server.raw.RawTlsHttpServer
import com.folderspan.service.webrtc.signaling.*
import com.russhwolf.settings.MapSettings
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import io.ktor.client.request.get
import kotlinx.serialization.json.Json
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class RawHttpWebRtcRoutesTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun httpWebRtcSignalingJoinAndPollExposeBrowserToHostOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val app = SignalingDevice(id = "raw-app", name = "Desktop")
        val browser = SignalingDevice(id = "raw-browser", name = "Browser")

        val hostJoin = dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app))
        val browserJoin = dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, browser))
        val host = decodeJoin(hostJoin)
        val hostPoll = dispatcher.dispatch(httpWebRtcPollRequest("raw-app", host.clientToken, cursor = 0))

        assertEquals(200, hostJoin.statusCode, bodyText(hostJoin))
        assertEquals(200, browserJoin.statusCode, bodyText(browserJoin))
        assertEquals(listOf(app), decodeJoin(browserJoin).peers)
        assertEquals(listOf("raw-browser"), decodePoll(hostPoll).messages.mapNotNull { it.from?.id })
    }

    @Test
    fun httpWebRtcSignalingRejectsBrowserToBrowserMessagesOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val app = SignalingDevice(id = "raw-app-2")
        val browserA = SignalingDevice(id = "raw-browser-a")
        val browserB = SignalingDevice(id = "raw-browser-b")
        dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app))
        val browserAJoin = decodeJoin(dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, browserA)))
        dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, browserB))

        val response = dispatcher.dispatch(
            httpWebRtcSendRequest(
                clientId = browserA.id,
                clientToken = browserAJoin.clientToken,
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
    fun httpWebRtcSignalingRequiresClientTokenOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val app = SignalingDevice(id = "raw-app-secure")
        val browser = SignalingDevice(id = "raw-browser-secure")
        val hostJoin = decodeJoin(dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app)))
        dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, browser))

        val pollWithoutToken = dispatcher.dispatch(httpWebRtcPollRequest(app.id, clientToken = "", cursor = 0))
        val sendWithoutToken = dispatcher.dispatch(
            httpWebRtcSendRequest(
                clientId = app.id,
                clientToken = "",
                message = SignalingMessage(type = "answer", from = app, to = browser, sdp = "v=0")
            )
        )
        val pollWithToken = dispatcher.dispatch(httpWebRtcPollRequest(app.id, hostJoin.clientToken, cursor = 0))

        assertTrue(hostJoin.clientToken.isNotBlank())
        assertEquals(401, pollWithoutToken.statusCode)
        assertEquals(409, sendWithoutToken.statusCode, bodyText(sendWithoutToken))
        assertEquals("UNAUTHORIZED", json.decodeFromString(HttpWebRtcSignalResponse.serializer(), bodyText(sendWithoutToken)).code)
        assertEquals(listOf("raw-browser-secure"), decodePoll(pollWithToken).messages.mapNotNull { it.from?.id })
    }

    @Test
    fun httpWebRtcDiscoverAndBrowserJoinRequireConfiguredAccessKey() = runBlocking {
        val dispatcher = RawHttpApiDispatcher(MapSettings())
        val discover = dispatcher.dispatch(
            RawHttpRequest(method = "GET", path = "/api/webrtc/signaling/discover")
        )
        val browserJoin = dispatcher.dispatch(
            httpWebRtcJoinRequest(
                HttpWebRtcSignalingRole.Browser,
                SignalingDevice(id = "unauthenticated-browser"),
            )
        )

        assertEquals(401, discover.statusCode)
        assertEquals(403, browserJoin.statusCode)
        assertEquals("BROWSER_JOIN_FORBIDDEN", decodeJoin(browserJoin).code)
    }

    @Test
    fun httpWebRtcPollRejectsClientTokenInQueryString() = runBlocking {
        val response = protectedDispatcher().dispatch(
            RawHttpRequest(
                method = "GET",
                path = "/api/webrtc/signaling/poll",
                queryParameters = mapOf(
                    "clientId" to "raw-client",
                    "clientToken" to "query-secret",
                ),
                headers = mapOf(FILE_SHARE_ACCESS_KEY_HEADER.lowercase() to ACCESS_KEY),
                remoteHost = CLIENT_IP,
            )
        )

        assertEquals(401, response.statusCode)
        assertEquals(
            "UNAUTHORIZED",
            json.decodeFromString(HttpWebRtcSignalResponse.serializer(), bodyText(response)).code,
        )
    }

    @Test
    fun httpWebRtcLeaveRequiresClientTokenOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val app = SignalingDevice(id = "raw-app-leave-secure")
        val hostJoin = decodeJoin(dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app)))

        val rejectedLeave = dispatcher.dispatch(httpWebRtcLeaveRequest(app.id, clientToken = "bad-token"))
        val discoverAfterRejectedLeave = dispatcher.dispatch(httpWebRtcDiscoverRequest())

        assertEquals(409, rejectedLeave.statusCode, bodyText(rejectedLeave))
        assertEquals("UNAUTHORIZED", json.decodeFromString(HttpWebRtcSignalResponse.serializer(), bodyText(rejectedLeave)).code)
        assertEquals(app, decodeDiscover(discoverAfterRejectedLeave).host)
        assertEquals(200, dispatcher.dispatch(httpWebRtcLeaveRequest(app.id, hostJoin.clientToken)).statusCode)
    }

    @Test
    fun httpWebRtcHostJoinWithoutSecretIsRejectedOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val app = SignalingDevice(id = "raw-host-forbidden", name = "Fake Host")

        val response = dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app, includeHostSecret = false))
        val decoded = decodeJoin(response)

        assertEquals(403, response.statusCode, bodyText(response))
        assertEquals("HOST_JOIN_FORBIDDEN", decoded.code)
    }

    @Test
    fun httpWebRtcBrowserJoinCannotReuseExistingPeerIdOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val app = SignalingDevice(id = "raw-app-collision", name = "Desktop")
        val browser = SignalingDevice(id = "raw-browser-collision")
        val hostJoin = decodeJoin(dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app)))
        dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, browser))

        val hostCollision = dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, app.copy(name = "Fake Host")))
        val browserCollision = dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, browser.copy(name = "Imposter")))
        val hostPoll = dispatcher.dispatch(httpWebRtcPollRequest(app.id, hostJoin.clientToken, cursor = 0))

        assertEquals(403, hostCollision.statusCode, bodyText(hostCollision))
        assertEquals(403, browserCollision.statusCode, bodyText(browserCollision))
        assertEquals("DEVICE_ALREADY_JOINED", decodeJoin(hostCollision).code)
        assertEquals("DEVICE_ALREADY_JOINED", decodeJoin(browserCollision).code)
        assertEquals(listOf(browser.id), decodePoll(hostPoll).messages.mapNotNull { it.from?.id })
    }

    @Test
    fun httpWebRtcDiscoverReturnsHostWithoutJoiningBrowserOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val app = SignalingDevice(
            id = "raw-app-discover",
            name = "Desktop",
            pathSeparator = "/",
            host = "192.168.1.10",
            port = 12040,
            type = "JVM",
            connectType = "Connect"
        )
        val hostJoin = decodeJoin(dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app)))

        val discover = dispatcher.dispatch(httpWebRtcDiscoverRequest())
        val hostPoll = dispatcher.dispatch(httpWebRtcPollRequest(app.id, hostJoin.clientToken, cursor = 0))

        assertEquals(200, discover.statusCode, bodyText(discover))
        assertEquals(
            SignalingDevice(id = app.id, name = app.name, pathSeparator = app.pathSeparator, type = app.type),
            decodeDiscover(discover).host
        )
        assertEquals(emptyList(), decodePoll(hostPoll).messages.map { it.type })
    }

    @Test
    fun httpWebRtcSignalingAllowsPlainHttpForBrowserCompatibilityOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val app = SignalingDevice(id = "raw-app-plain-http")

        val response = dispatcher.dispatch(
            httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app, remoteHost = "192.0.2.10")
        )

        assertEquals(200, response.statusCode, bodyText(response))
        assertEquals(null, decodeJoin(response).code)
        assertTrue(decodeJoin(response).clientToken.isNotBlank())
    }

    @Test
    fun httpWebRtcSignalingUsesRestrictedCorsHeadersOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()

        val response = dispatcher.dispatch(httpWebRtcDiscoverRequest())

        assertEquals(null, response.headers["Access-Control-Allow-Origin"])
        assertEquals(null, response.headers["Access-Control-Allow-Private-Network"])
        assertTrue(response.headers.getValue("Access-Control-Allow-Headers").contains(HTTP_WEBRTC_CLIENT_TOKEN_HEADER))
    }

    @Test
    fun httpWebRtcPreflightRejectsUnrelatedLoopbackOriginOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val origin = "http://localhost:8080"

        val response = dispatcher.dispatch(
            httpWebRtcPreflightRequest(origin, privateNetwork = true, host = "192.168.1.20:12040")
        )

        assertEquals(403, response.statusCode)
        assertEquals(null, response.headers["Access-Control-Allow-Origin"])
        assertEquals(null, response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun httpWebRtcPreflightAllowsSameHostAndPortOriginOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher(advertisedHosts = setOf("192.168.1.20"))
        val origin = "https://192.168.1.20:12040"

        val response = dispatcher.dispatch(
            httpWebRtcPreflightRequest(origin, privateNetwork = true, host = "192.168.1.20:12040")
        )

        assertEquals(204, response.statusCode)
        assertEquals(origin, response.headers["Access-Control-Allow-Origin"])
        assertEquals(null, response.headers["Access-Control-Allow-Private-Network"])
        assertTrue(response.headers.getValue("Vary").contains("Origin"))
        assertTrue(response.headers.getValue("Access-Control-Allow-Headers").contains("Content-Type"))
        assertTrue(response.headers.getValue("Access-Control-Allow-Headers").contains(HTTP_WEBRTC_CLIENT_TOKEN_HEADER))
    }

    @Test
    fun httpWebRtcPreflightRejectsUnaadvertisedHostnameEvenWhenPortMatchesOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher(advertisedHosts = setOf("192.168.1.20"))
        val origin = "http://share.example:12040"

        val response = dispatcher.dispatch(
            httpWebRtcPreflightRequest(origin, privateNetwork = true, host = "share.example:12040")
        )

        assertEquals(403, response.statusCode)
        assertEquals(null, response.headers["Access-Control-Allow-Origin"])
        assertEquals(null, response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun httpWebRtcPreflightRejectsDifferentPrivateHostOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val origin = "https://10.0.0.122:8080"

        val response = dispatcher.dispatch(
            httpWebRtcPreflightRequest(
                origin = origin,
                privateNetwork = true,
                host = "10.0.0.50:12040",
            )
        )

        assertEquals(403, response.statusCode)
        assertEquals(null, response.headers["Access-Control-Allow-Origin"])
        assertEquals(null, response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun httpWebRtcSignalingRejectsDifferentPrivateHostOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val origin = "https://192.168.1.20:8080"

        val response = dispatcher.dispatch(
            httpWebRtcDiscoverRequest(
                origin = origin,
                host = "192.168.1.10:12040",
            )
        )

        assertEquals(403, response.statusCode)
        assertEquals(null, response.headers["Access-Control-Allow-Origin"])
    }

    @Test
    fun httpWebRtcSignalingRejectsSameHostDifferentPortOriginOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val origin = "https://192.168.1.20:8080"

        val response = dispatcher.dispatch(
            httpWebRtcDiscoverRequest(
                origin = origin,
                host = "192.168.1.20:12040",
            )
        )

        assertEquals(403, response.statusCode)
        assertEquals(null, response.headers["Access-Control-Allow-Origin"])
        assertEquals(null, response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun httpWebRtcSignalingAllowsSameHostAndPortOriginOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher(advertisedHosts = setOf("192.168.1.20"))
        val origin = "https://192.168.1.20:12040"

        val response = dispatcher.dispatch(
            httpWebRtcDiscoverRequest(
                origin = origin,
                host = "192.168.1.20:12040",
            )
        )

        assertEquals(200, response.statusCode)
        assertEquals(origin, response.headers["Access-Control-Allow-Origin"])
        assertEquals(null, response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun httpWebRtcPreflightRejectsPublicOriginOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()

        val response = dispatcher.dispatch(httpWebRtcPreflightRequest("http://example.com"))

        assertEquals(403, response.statusCode)
        assertEquals(null, response.headers["Access-Control-Allow-Origin"])
        assertEquals(null, response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun httpWebRtcSignalingRejectsUnrelatedLoopbackOriginOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val origin = "http://127.0.0.1:8080"

        val response = dispatcher.dispatch(httpWebRtcDiscoverRequest(origin = origin, host = "127.0.0.1:12040"))

        assertEquals(403, response.statusCode)
        assertEquals(null, response.headers["Access-Control-Allow-Origin"])
    }

    @Test
    fun httpWebRtcUnknownEndpointReturnsNotFoundOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val origin = "https://localhost:12040"

        val response = dispatcher.dispatch(httpWebRtcUnknownEndpointRequest(origin, host = "localhost:12040"))

        assertEquals(404, response.statusCode, bodyText(response))
        assertEquals(origin, response.headers["Access-Control-Allow-Origin"])
    }

    @Test
    fun httpWebRtcSignalingHubStateIsScopedToDispatcher() = runBlocking {
        val firstDispatcher = protectedDispatcher()
        val secondDispatcher = protectedDispatcher()
        val app = SignalingDevice(id = "raw-app-dispatcher-scope", name = "Desktop")

        firstDispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app))
        val secondDiscover = secondDispatcher.dispatch(httpWebRtcDiscoverRequest())

        assertEquals(null, decodeDiscover(secondDiscover).host)
    }

    @Test
    fun rawTlsHttpServerRegistersBrowserWebRtcHostThroughPublicHttpPort() = runBlocking {
        val settings = createSettings()
        val previousAccessKey = settings.readFileShareAccessKeyConfig()
        settings.writeFileShareAccessKeyConfig(
            FileShareAccessKeyConfig(enabled = true, value = ACCESS_KEY)
        )
        val port = allocateLocalPort()
        val server = RawTlsHttpServer()
        val hostClient = HttpWebRtcSignalingClient(
            baseUrl = "http://127.0.0.1:$port",
            role = HttpWebRtcSignalingRole.Host,
        )

        try {
            server.start(port)
            val failure = launch {
                hostClient.failureEvents.first().let { error ->
                    throw AssertionError("Host signaling failed: ${error.message}", error)
                }
            }
            hostClient.connect(this)
            withTimeout(3_000.milliseconds) {
                hostClient.openedEvents.first()
            }
            failure.cancelAndJoin()

            val unauthorized = HttpWebRtcDiscoveryClient().discoverHost("http://127.0.0.1:$port")
            assertTrue(unauthorized.isFailure)

            val authorizedClient = createNoProxyHttpClient { expectSuccess = false }
            try {
                val response = authorizedClient.get("http://127.0.0.1:$port/api/webrtc/signaling/discover") {
                    header("Accept", "application/json")
                    header("User-Agent", "FolderSpan-WebRTC")
                    header(FILE_SHARE_ACCESS_KEY_HEADER, ACCESS_KEY)
                }
                assertEquals(HttpStatusCode.OK, response.status)
                val decoded = json.decodeFromString(HttpWebRtcDiscoverResponse.serializer(), response.bodyAsText())
                assertEquals(com.folderspan.getSocketDevice().id, decoded.host?.id)
            } finally {
                authorizedClient.close()
            }
        } finally {
            hostClient.close()
            server.stop()
            settings.writeFileShareAccessKeyConfig(previousAccessKey)
        }
    }

    @Test
    fun httpWebRtcBrowserJoinLimitIsEnforcedOnRawApi() = runBlocking {
        val dispatcher = protectedDispatcher()
        val app = SignalingDevice(id = "raw-app-join-limit")
        val hostJoin = decodeJoin(dispatcher.dispatch(httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Host, app)))
        val browserJoins = mutableListOf<HttpWebRtcJoinResponse>()

        repeat(32) { index ->
            val response = dispatcher.dispatch(
                httpWebRtcJoinRequest(
                    HttpWebRtcSignalingRole.Browser,
                    SignalingDevice(id = "raw-browser-limit-$index")
                )
            )
            assertEquals(200, response.statusCode, bodyText(response))
            browserJoins += decodeJoin(response)
        }
        val rejected = dispatcher.dispatch(
            httpWebRtcJoinRequest(HttpWebRtcSignalingRole.Browser, SignalingDevice(id = "raw-browser-limit-over"))
        )

        assertEquals(429, rejected.statusCode, bodyText(rejected))
        assertEquals("PEER_LIMIT_EXCEEDED", decodeJoin(rejected).code)

        browserJoins.forEach { join ->
            dispatcher.dispatch(httpWebRtcLeaveRequest(join.clientId, join.clientToken))
        }
        dispatcher.dispatch(httpWebRtcLeaveRequest(app.id, hostJoin.clientToken))
        Unit
    }

    private fun httpWebRtcJoinRequest(
        role: HttpWebRtcSignalingRole,
        device: SignalingDevice,
        includeHostSecret: Boolean = true,
        remoteHost: String = CLIENT_IP,
    ): RawHttpRequest {
        val body = json.encodeToString(
            HttpWebRtcJoinRequest.serializer(),
            HttpWebRtcJoinRequest(role = role, device = device)
        ).encodeToByteArray()
        val headers = buildMap {
            put("user-agent", USER_AGENT)
            put("content-type", "application/json")
            put(FILE_SHARE_ACCESS_KEY_HEADER.lowercase(), ACCESS_KEY)
            if (role == HttpWebRtcSignalingRole.Host && includeHostSecret) {
                put(HTTP_WEBRTC_HOST_SECRET_HEADER, HttpWebRtcHostAuth.secret)
            }
        }
        return RawHttpRequest(
            method = "POST",
            path = "/api/webrtc/signaling/join",
            headers = headers,
            body = body,
            remoteHost = remoteHost,
        )
    }

    private fun httpWebRtcSendRequest(
        clientId: String,
        clientToken: String = "",
        message: SignalingMessage
    ): RawHttpRequest {
        val body = json.encodeToString(
            HttpWebRtcSignalRequest.serializer(),
            HttpWebRtcSignalRequest(clientId = clientId, clientToken = clientToken, message = message)
        ).encodeToByteArray()
        return RawHttpRequest(
            method = "POST",
            path = "/api/webrtc/signaling/send",
            headers = mapOf(
                "user-agent" to USER_AGENT,
                "content-type" to "application/json",
                FILE_SHARE_ACCESS_KEY_HEADER.lowercase() to ACCESS_KEY,
            ),
            body = body,
            remoteHost = CLIENT_IP,
        )
    }

    private fun httpWebRtcLeaveRequest(clientId: String, clientToken: String = ""): RawHttpRequest {
        val body = json.encodeToString(
            HttpWebRtcLeaveRequest.serializer(),
            HttpWebRtcLeaveRequest(clientId = clientId, clientToken = clientToken)
        ).encodeToByteArray()
        return RawHttpRequest(
            method = "POST",
            path = "/api/webrtc/signaling/leave",
            headers = mapOf(
                "user-agent" to USER_AGENT,
                "content-type" to "application/json",
                FILE_SHARE_ACCESS_KEY_HEADER.lowercase() to ACCESS_KEY,
            ),
            body = body,
            remoteHost = CLIENT_IP,
        )
    }

    private fun httpWebRtcPollRequest(clientId: String, clientToken: String = "", cursor: Long): RawHttpRequest {
        return RawHttpRequest(
            method = "GET",
            path = "/api/webrtc/signaling/poll",
            queryParameters = mapOf("clientId" to clientId, "cursor" to cursor.toString()),
            headers = mapOf(
                "user-agent" to USER_AGENT,
                HTTP_WEBRTC_CLIENT_TOKEN_HEADER to clientToken,
                FILE_SHARE_ACCESS_KEY_HEADER.lowercase() to ACCESS_KEY,
            ),
            remoteHost = CLIENT_IP,
        )
    }

    private fun httpWebRtcPreflightRequest(
        origin: String,
        path: String = "/api/webrtc/signaling/join",
        privateNetwork: Boolean = false,
        host: String? = null,
    ): RawHttpRequest {
        return RawHttpRequest(
            method = "OPTIONS",
            path = path,
            headers = buildMap {
                put("origin", origin)
                put("access-control-request-method", "POST")
                put(
                    "access-control-request-headers",
                    "content-type, $HTTP_WEBRTC_CLIENT_TOKEN_HEADER, $FILE_SHARE_ACCESS_KEY_HEADER",
                )
                host?.let { value -> put("host", value) }
                if (privateNetwork) {
                    put("access-control-request-private-network", "true")
                }
            },
            remoteHost = CLIENT_IP,
        )
    }

    private fun httpWebRtcDiscoverRequest(origin: String? = null, host: String? = null): RawHttpRequest {
        return RawHttpRequest(
            method = "GET",
            path = "/api/webrtc/signaling/discover",
            headers = buildMap {
                put("user-agent", USER_AGENT)
                put(FILE_SHARE_ACCESS_KEY_HEADER.lowercase(), ACCESS_KEY)
                if (origin != null) {
                    put("origin", origin)
                }
                if (host != null) {
                    put("host", host)
                }
            },
            remoteHost = CLIENT_IP,
        )
    }

    private fun httpWebRtcUnknownEndpointRequest(origin: String? = null, host: String? = null): RawHttpRequest {
        return RawHttpRequest(
            method = "GET",
            path = "/api/webrtc/signaling/unknown",
            headers = buildMap {
                put("user-agent", USER_AGENT)
                put(FILE_SHARE_ACCESS_KEY_HEADER.lowercase(), ACCESS_KEY)
                if (origin != null) {
                    put("origin", origin)
                }
                if (host != null) {
                    put("host", host)
                }
            },
            remoteHost = CLIENT_IP,
        )
    }

    private fun decodeJoin(response: RawHttpResponse): HttpWebRtcJoinResponse {
        return json.decodeFromString(HttpWebRtcJoinResponse.serializer(), bodyText(response))
    }

    private fun decodePoll(response: RawHttpResponse): HttpWebRtcPollResponse {
        return json.decodeFromString(
            HttpWebRtcPollResponse.serializer(),
            bodyText(response)
        )
    }

    private fun decodeDiscover(response: RawHttpResponse): HttpWebRtcDiscoverResponse {
        return json.decodeFromString(HttpWebRtcDiscoverResponse.serializer(), bodyText(response))
    }

    private fun bodyText(response: RawHttpResponse): String {
        return (response.body as RawHttpBody.Bytes).bytes.decodeToString()
    }

    private fun allocateLocalPort(): Int {
        return ServerSocket(0).use { socket -> socket.localPort }
    }

    private fun protectedDispatcher(
        advertisedHosts: Set<String> = setOf("127.0.0.1", "localhost", "::1"),
    ): RawHttpApiDispatcher {
        val settings = MapSettings().apply {
            writeFileShareAccessKeyConfig(
                FileShareAccessKeyConfig(enabled = true, value = ACCESS_KEY)
            )
        }
        return RawHttpApiDispatcher(
            settings = settings,
            advertisedHostProvider = { advertisedHosts },
        )
    }

    private companion object {
        private const val ACCESS_KEY = "raw-http-webrtc-test-key"
        private const val CLIENT_IP = "127.0.0.2"
        private const val USER_AGENT = "RawHttpWebRtcRoutesTest"
    }
}
