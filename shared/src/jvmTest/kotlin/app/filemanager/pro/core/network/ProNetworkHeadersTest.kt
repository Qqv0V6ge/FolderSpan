package app.filemanager.pro.core.network

import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ProNetworkHeadersTest {
    @Test
    fun commonConfigUsesCentralHeaderValuesAndInjectedDeviceIdentity() = runTest {
        var headers = io.ktor.http.Headers.Empty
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
        var headers = io.ktor.http.Headers.Empty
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

        assertFalse(headers["X-Device-Type"] == "desktop")
        assertFalse(headers["X-Device-Key"] == "dev-machine-001")
        assertFalse(headers["X-Device-Name"] == "device_local")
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
}
