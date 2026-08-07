package com.folderspan.pro.core.network

import com.folderspan.pro.data.remote.api.SettingApiService
import com.folderspan.pro.data.remote.api.UserApiService
import com.folderspan.pro.data.remote.account.AccountDeviceWebSocketExecutor
import com.folderspan.pro.data.remote.account.AccountDeviceWebSocketRequest
import com.folderspan.pro.data.remote.account.KtorAccountDeviceChannel
import com.folderspan.pro.data.remote.dto.SettingCloneTargetRequest
import com.folderspan.pro.domain.usecase.AccountDeviceChannelFailure
import com.folderspan.pro.domain.usecase.AccountDeviceChannelListener
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.*

class ProNetworkHeadersTest {
    @Test
    fun accountDeviceChannelRequestsSignedSingleUseTicketForEveryConnection() = runTest {
        val ticketRequests = mutableListOf<HttpRequestData>()
        var ticketSequence = 0
        val engine = MockEngine { request ->
            ticketRequests += request
            ticketSequence++
            respond(
                content = """{"code":0,"msg":"OK","data":{"ticket":"ticket-$ticketSequence","expiresAt":31000}}""",
                status = HttpStatusCode.Created,
                headers = headersOf(
                    HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                    HttpHeaders.CacheControl to listOf("no-store"),
                ),
            )
        }
        val client = HttpClient(engine) {
            installCommonConfig(
                requestSigningConfig = RequestSigningConfig(
                    timestampProvider = { "1000" },
                    nonceProvider = { "nonce-$ticketSequence" },
                ),
                deviceIdentity = DeviceIdentity(
                    type = "JVM",
                    key = "device-a",
                    name = "Workstation",
                ),
            )
        }
        val webSocketRequests = mutableListOf<AccountDeviceWebSocketRequest>()
        val channel = KtorAccountDeviceChannel(
            client = client,
            userApiService = UserApiService(client, GatewayConfig(baseUrl = "https://example.test")),
            gatewayBaseUrl = "https://example.test",
            nowMillis = { 1_000L },
            messageIdProvider = { "message-id" },
            webSocketExecutor = AccountDeviceWebSocketExecutor { request, helloMessage, _ ->
                webSocketRequests += request
                assertEquals(
                    "device.hello",
                    defaultJson.parseToJsonElement(helloMessage).jsonObject["type"]?.jsonPrimitive?.content,
                )
                assertFalse(helloMessage.contains("access-token"))
                assertFalse(helloMessage.contains("ticket-"))
            },
        )
        val declaration = AccountDeviceDeclarationPayload(
            name = "Workstation",
            type = "JVM",
            pathSeparator = "/",
            appVersion = "1",
            capabilities = listOf("webrtc"),
        )
        val listener = object : AccountDeviceChannelListener {
            override suspend fun onConnecting() = Unit

            override suspend fun onMessage(message: AccountDeviceServerMessage): Boolean = false
        }

        channel.run("access-token", declaration, listener)
        channel.run("access-token", declaration, listener)

        assertEquals(2, ticketRequests.size)
        ticketRequests.forEach { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/v1/user/devices/ws-tickets", request.url.encodedPath)
            assertEquals("Bearer access-token", request.headers[HttpHeaders.Authorization])
            assertEquals("device-a", request.headers["X-Device-Key"])
            assertFalse(request.headers["X-Signature"].isNullOrBlank())
        }
        assertEquals(2, webSocketRequests.size)
        assertEquals(ACCOUNT_DEVICE_WEBSOCKET_SUBPROTOCOL, webSocketRequests[0].subprotocol)
        assertEquals(ACCOUNT_DEVICE_WEBSOCKET_SUBPROTOCOL, webSocketRequests[1].subprotocol)
        assertTrue(webSocketRequests[0].url.endsWith("/api/v1/user/devices/ws?ticket=ticket-1"))
        assertTrue(webSocketRequests[1].url.endsWith("/api/v1/user/devices/ws?ticket=ticket-2"))
        assertNotEquals(webSocketRequests[0].url, webSocketRequests[1].url)
    }

    @Test
    fun accountDeviceChannelRejectsExpiredTicketBeforeWebSocketUpgrade() = runTest {
        val engine = MockEngine {
            respond(
                content = """{"code":0,"msg":"OK","data":{"ticket":"expired-ticket","expiresAt":999}}""",
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = HttpClient(engine) {
            installCommonConfig(
                requestSigningConfig = RequestSigningConfig(
                    timestampProvider = { "1000" },
                    nonceProvider = { "nonce" },
                ),
            )
        }
        var webSocketCalls = 0
        val channel = KtorAccountDeviceChannel(
            client = client,
            userApiService = UserApiService(client, GatewayConfig(baseUrl = "https://example.test")),
            gatewayBaseUrl = "https://example.test",
            nowMillis = { 1_000L },
            webSocketExecutor = AccountDeviceWebSocketExecutor { _, _, _ -> webSocketCalls++ },
        )
        val failure = runCatching {
            channel.run(
                token = "access-token",
                declaration = AccountDeviceDeclarationPayload(
                    name = "Workstation",
                    type = "JVM",
                    pathSeparator = "/",
                    appVersion = "1",
                    capabilities = listOf("webrtc"),
                ),
                listener = object : AccountDeviceChannelListener {
                    override suspend fun onConnecting() = Unit

                    override suspend fun onMessage(message: AccountDeviceServerMessage): Boolean = false
                },
            )
        }.exceptionOrNull()

        assertIs<AccountDeviceChannelFailure>(failure)
        assertEquals(0, webSocketCalls)
    }

    @Test
    fun commonConfigUsesCentralHeaderValuesAndInjectedDeviceIdentity() = runTest {
        var headers = Headers.Empty
        val engine = MockEngine { request ->
            headers = request.headers
            respondOk()
        }
        val client = HttpClient(engine) {
            installCommonConfig(
                requestSigningConfig = RequestSigningConfig(
                    timestampProvider = { "1000" },
                    nonceProvider = { "nonce" },
                ),
                deviceIdentity = DeviceIdentity(
                    type = "JVM",
                    key = "device-id",
                    name = "Workstation",
                ),
            )
        }

        client.get("https://example.test/api/v1/user/ping")

        assertEquals("application/json", headers[HttpHeaders.ContentType])
        assertEquals("application/json", headers[HttpHeaders.Accept])
        assertEquals("127.0.0.1:8888", headers[HttpHeaders.Host])
        assertEquals("desktop-app", headers["X-App-Key"])
        assertEquals("1000", headers["X-Timestamp"])
        assertEquals("nonce", headers["X-Nonce"])
        assertEquals("JVM", headers["X-Device-Type"])
        assertEquals("device-id", headers["X-Device-Key"])
        assertEquals("Workstation", headers["X-Device-Name"])
        assertFalse(headers["X-Signature"].isNullOrBlank())
    }

    @Test
    fun commonConfigDoesNotUseOldHardcodedDeviceHeaderValues() = runTest {
        var headers = Headers.Empty
        val engine = MockEngine { request ->
            headers = request.headers
            respondOk()
        }
        val client = HttpClient(engine) {
            installCommonConfig(
                requestSigningConfig = RequestSigningConfig(
                    timestampProvider = { "1000" },
                    nonceProvider = { "nonce" },
                ),
            )
        }

        client.get("https://example.test/api/v1/user/ping")

        assertNotEquals("desktop", headers["X-Device-Type"])
        assertNotEquals("dev-machine-001", headers["X-Device-Key"])
        assertNotEquals("device_local", headers["X-Device-Name"])
    }

    @Test
    fun headerOverrideIsOnlyAppliedBySettingApiService() = runTest {
        val capturedRequests = mutableListOf<Pair<String, Headers>>()
        val engine = MockEngine { request ->
            capturedRequests += request.url.encodedPath to request.headers
            respond(
                content = """{"code":0}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = HttpClient(engine) {
            installCommonConfig(
                requestSigningConfig = RequestSigningConfig(
                    timestampProvider = { "1000" },
                    nonceProvider = { "nonce" },
                ),
                deviceIdentity = DeviceIdentity(
                    type = "JVM",
                    key = "device-id",
                    name = "Workstation",
                ),
            )
        }
        val config = GatewayConfig(baseUrl = "https://example.test")
        val userApiService = UserApiService(client, config)
        val settingApiService = SettingApiService(
            client = client,
            config = config,
            headerOverrideProvider = {
                ProApiHeaderOverride(
                    host = "override-host:8888",
                    deviceType = "Android",
                    deviceKey = "other-device-key",
                    deviceName = "Other Phone",
                    appKey = "settings-app",
                )
            },
        )

        userApiService.ping()
        settingApiService.ping(token = "access-token")

        val userHeaders = capturedRequests.single { it.first == "/api/v1/user/ping" }.second
        val settingHeaders = capturedRequests.single { it.first == "/api/v1/settings/ping" }.second
        assertEquals("127.0.0.1:8888", userHeaders[HttpHeaders.Host])
        assertEquals("JVM", userHeaders["X-Device-Type"])
        assertEquals("device-id", userHeaders["X-Device-Key"])
        assertEquals("Workstation", userHeaders["X-Device-Name"])
        assertEquals("desktop-app", userHeaders["X-App-Key"])
        assertEquals("override-host:8888", settingHeaders[HttpHeaders.Host])
        assertEquals("Android", settingHeaders["X-Device-Type"])
        assertEquals("other-device-key", settingHeaders["X-Device-Key"])
        assertEquals("Other Phone", settingHeaders["X-Device-Name"])
        assertEquals("settings-app", settingHeaders["X-App-Key"])
    }

    @Test
    fun cloneTargetSettingsDoesNotApplyHeaderOverride() = runTest {
        var cloneHeaders = Headers.Empty
        val engine = MockEngine { request ->
            if (request.url.encodedPath == "/api/v1/settings/targets/clone") {
                cloneHeaders = request.headers
            }
            respond(
                content = """{"code":0}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = HttpClient(engine) {
            installCommonConfig(
                requestSigningConfig = RequestSigningConfig(
                    timestampProvider = { "1000" },
                    nonceProvider = { "nonce" },
                ),
                deviceIdentity = DeviceIdentity(
                    type = "JVM",
                    key = "device-id",
                    name = "Workstation",
                ),
            )
        }
        val settingApiService = SettingApiService(
            client = client,
            config = GatewayConfig(baseUrl = "https://example.test"),
            headerOverrideProvider = {
                ProApiHeaderOverride(
                    host = "override-host:8888",
                    deviceType = "Android",
                    deviceKey = "other-device-key",
                    deviceName = "Other Phone",
                    appKey = "settings-app",
                )
            },
        )

        settingApiService.cloneTargetSettings(
            request = SettingCloneTargetRequest(
                type = "personal",
                sourceTargetId = "source-device",
                targetId = "target-device",
                name = "Target Device",
            ),
            token = "access-token",
        )

        assertEquals("127.0.0.1:8888", cloneHeaders[HttpHeaders.Host])
        assertEquals("JVM", cloneHeaders["X-Device-Type"])
        assertEquals("device-id", cloneHeaders["X-Device-Key"])
        assertEquals("Workstation", cloneHeaders["X-Device-Name"])
        assertEquals("desktop-app", cloneHeaders["X-App-Key"])
    }

    @Test
    fun commonConfigDoesNotPrintHttpRequestDump() = runTest {
        val engine = MockEngine { respondOk() }
        val client = HttpClient(engine) {
            installCommonConfig(
                requestSigningConfig = RequestSigningConfig(
                    timestampProvider = { "1000" },
                    nonceProvider = { "nonce" },
                ),
                deviceIdentity = DeviceIdentity(
                    type = "JVM",
                    key = "device-id",
                    name = "Workstation",
                ),
            )
        }
        val originalOut = System.out
        val buffer = ByteArrayOutputStream()
        System.setOut(PrintStream(buffer))
        try {
            client.get("https://example.test/api/v1/user/ping")
        } finally {
            System.setOut(originalOut)
            client.close()
        }

        val output = buffer.toString()
        assertFalse(output.contains("REQUEST:"))
        assertFalse(output.contains("COMMON HEADERS"))
        assertFalse(output.contains("BODY START"))
    }

    @Test
    fun headerOverrideCodecFiltersDynamicAndUnsafeHeaders() {
        val override = proApiHeaderOverrideFromHeaders(
            mapOf(
                "Host" to "override-host:8888",
                "X-Device-Type" to "Android",
                "X-Device-Key" to "other-device-key",
                "X-Device-Name" to "Other Phone",
                "Authorization" to "Bearer leaked",
                "X-Timestamp" to "old",
                "X-Nonce" to "old-nonce",
                "X-Signature" to "old-signature",
                "Content-Type" to "text/plain",
            ),
        )
        val encoded = encodeProApiHeaderOverride(override)

        assertEquals("override-host:8888", override.host)
        assertEquals("Android", override.deviceType)
        assertEquals("other-device-key", override.deviceKey)
        assertEquals("Other Phone", override.deviceName)
        assertFalse(encoded.contains("Authorization"))
        assertFalse(encoded.contains("X-Timestamp"))
        assertFalse(encoded.contains("X-Nonce"))
        assertFalse(encoded.contains("X-Signature"))
        assertFalse(encoded.contains("Content-Type"))
    }

    @Test
    fun gatewayConfigUsesCentralApiRouteDefaults() {
        val config = GatewayConfig(baseUrl = "https://example.test")
        val routes = RouteBuilder(config)

        assertEquals("https://example.test/api/v1/user/ping", routes.user("/ping"))
        assertEquals("https://example.test/api/v1/plugins/abc", routes.plugin("/abc"))
        assertEquals("https://example.test/api/v1/plugins/simple/", routes.pluginSimple())
        assertEquals("https://example.test/api/v1/orders/ping", routes.order("/ping"))
        assertEquals("https://example.test/api/v1/settings/entries", routes.settings("/entries"))
    }

    @Test
    fun defaultGatewayBaseUrlUsesValidHttpUrlHost() {
        val url = Url(DEFAULT_GATEWAY_BASE_URL)
        val host = url.host

        assertTrue(url.protocol == URLProtocol.HTTP || url.protocol == URLProtocol.HTTPS)
        assertNotNull(host)
        if (host.firstOrNull()?.isDigit() == true) {
            assertTrue(host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")))
        }
    }

    @Test
    fun officialWebRtcWebSocketUrlConvertsGatewayHttpSchemeToWebSocketScheme() {
        assertEquals(
            "ws://gateway.example/api/v1/webrtc/ws",
            officialWebRtcWebSocketUrl("http://gateway.example/"),
        )
        assertEquals(
            "wss://gateway.example/api/v1/webrtc/ws",
            officialWebRtcWebSocketUrl("https://gateway.example"),
        )
    }

    @Test
    fun officialWebRtcWebSocketHeadersUseBearerDeviceIdAndRequestSignature() {
        val headers = officialWebRtcWebSocketHeaders(
            token = "access-token",
            deviceId = "device-a",
            requestSigningConfig = RequestSigningConfig(
                timestampProvider = { "1764144000" },
                nonceProvider = { "nonce-001" },
            ),
        ).getOrThrow()
        val expectedSignature = RequestSigner.sign(
            method = "GET",
            path = "/api/v1/webrtc/ws",
            query = emptyList(),
            body = ByteArray(0),
            timestamp = "1764144000",
            nonce = "nonce-001",
            secret = PRO_API_SIGNING_SECRET,
        ).signature

        assertEquals("Bearer access-token", headers[HttpHeaders.Authorization])
        assertEquals("device-a", headers["X-Device-ID"])
        assertEquals("desktop-app", headers["X-App-Key"])
        assertEquals("1764144000", headers["X-Timestamp"])
        assertEquals("nonce-001", headers["X-Nonce"])
        assertEquals(expectedSignature, headers["X-Signature"])
    }

    @Test
    fun officialWebRtcWebSocketHeadersRequireLoginTokenAndDeviceId() {
        assertTrue(
            officialWebRtcWebSocketHeaders(
                token = "",
                deviceId = "device-a",
            ).isFailure,
        )
        assertTrue(
            officialWebRtcWebSocketHeaders(
                token = "access-token",
                deviceId = "",
            ).isFailure,
        )
    }

    @Test
    fun defaultHttpProxyUsesRequestedHostAndPort() {
        val proxy = runtimeHttpProxyConfig()

        assertNotNull(proxy)
        assertEquals("10.0.0.122", proxy.host)
        assertEquals(8080, proxy.port)
        assertEquals("http://10.0.0.122:8080", proxy.url)
    }
}
