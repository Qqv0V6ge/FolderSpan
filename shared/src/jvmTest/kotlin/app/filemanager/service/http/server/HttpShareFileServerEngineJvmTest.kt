package app.filemanager.service.http.server

import app.filemanager.service.http.server.linkshare.LinkShareHttpResponse
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HttpShareFileServerEngineJvmTest {
    @Test
    fun rawServerStartsWithHttpAndHttpsListeners() {
        val httpPort = allocateLocalPort()
        val httpsPort = allocateLocalPort(httpPort)
        val http = healthServer("http")
        val https = healthServer("https")

        try {
            http.start(httpPort)
            https.start(httpsPort, tls = true)

            assertEquals("ok:http", URI("http://127.0.0.1:$httpPort/health").toURL().readText())
            val connection = URI("https://127.0.0.1:$httpsPort/health")
                .toURL()
                .openConnection() as HttpsURLConnection
            connection.sslSocketFactory = trustAllSslContext.socketFactory
            connection.hostnameVerifier = { _, _ -> true }

            assertEquals("ok:https", connection.inputStream.bufferedReader().use { reader -> reader.readText() })
        } finally {
            runBlocking {
                http.stop()
                https.stop()
            }
        }
    }

    @Test
    fun rawServerStopClosesIdleClientWithoutWaitingForSocketTimeout() = runBlocking {
        val port = allocateLocalPort()
        val server = healthServer("http")
        val client = Socket()

        try {
            server.start(port)
            client.connect(java.net.InetSocketAddress("127.0.0.1", port))
            delay(100)

            withTimeout(1_000) {
                server.stop()
            }
        } finally {
            runCatching { client.close() }
            server.stop()
        }
    }

    @Test
    fun rawServerTreatsSocketReadTimeoutAsExpectedIdleDisconnect() {
        assertTrue(SocketTimeoutException("Read timed out").isExpectedLinkShareClientDisconnect())
    }

    @Test
    fun redirectingTlsProxyRedirectsPlainHttpOnHttpsPortToHttpPort() {
        val httpPort = allocateLocalPort()
        val publicHttpsPort = allocateLocalPort(httpPort)
        val internalHttpsPort = allocateLocalPort(httpPort, publicHttpsPort)
        val proxy = HttpSchemeRedirectingTlsProxy()

        try {
            proxy.start(
                publicHttpsPort = publicHttpsPort,
                internalTlsPort = internalHttpsPort,
                httpPort = httpPort
            )
            val connection = URI("http://127.0.0.1:$publicHttpsPort/docs/file.txt?download=1")
                .toURL()
                .openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false

            assertEquals(308, connection.responseCode)
            assertEquals(
                "http://127.0.0.1:$httpPort/docs/file.txt?download=1",
                connection.getHeaderField("Location")
            )
        } finally {
            runBlocking { proxy.stop() }
        }
    }

    @Test
    fun redirectingTlsProxyStopClosesIdleClient() = runBlocking {
        val httpPort = allocateLocalPort()
        val publicHttpsPort = allocateLocalPort(httpPort)
        val internalHttpsPort = allocateLocalPort(httpPort, publicHttpsPort)
        val proxy = HttpSchemeRedirectingTlsProxy()
        val client = Socket()

        try {
            proxy.start(
                publicHttpsPort = publicHttpsPort,
                internalTlsPort = internalHttpsPort,
                httpPort = httpPort
            )
            client.connect(java.net.InetSocketAddress("127.0.0.1", publicHttpsPort))
            delay(100)

            withTimeout(1_000) {
                proxy.stop()
            }
        } finally {
            runCatching { client.close() }
            proxy.stop()
        }
    }

    @Test
    fun redirectingTlsProxyForwardsTlsToInternalHttpsPort() {
        val httpPort = allocateLocalPort()
        val publicHttpsPort = allocateLocalPort(httpPort)
        val internalHttpsPort = allocateLocalPort(httpPort, publicHttpsPort)
        val proxy = HttpSchemeRedirectingTlsProxy()
        val internal = healthServer("https")

        try {
            internal.start(internalHttpsPort, host = "127.0.0.1", tls = true)
            proxy.start(
                publicHttpsPort = publicHttpsPort,
                internalTlsPort = internalHttpsPort,
                httpPort = httpPort
            )
            val connection = URI("https://127.0.0.1:$publicHttpsPort/health")
                .toURL()
                .openConnection() as HttpsURLConnection
            connection.sslSocketFactory = trustAllSslContext.socketFactory
            connection.hostnameVerifier = { _, _ -> true }
            connection.setRequestProperty("Connection", "close")

            assertEquals("ok:https", connection.inputStream.bufferedReader().use { reader -> reader.readText() })
        } finally {
            runBlocking {
                proxy.stop()
                internal.stop()
            }
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyStopClosesIdleClient() = runBlocking {
        val publicHttpPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicHttpPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val client = Socket()

        try {
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )
            client.connect(java.net.InetSocketAddress("127.0.0.1", publicHttpPort))
            delay(100)

            withTimeout(1_000) {
                proxy.stop()
            }
        } finally {
            runCatching { client.close() }
            proxy.stop()
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyForwardsPlainHttpToInternalHttpPort() {
        val publicHttpPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicHttpPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val internal = healthServer("http")

        try {
            internal.start(internalHttpPort, host = "127.0.0.1")
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )

            assertEquals("ok:http", URI("http://127.0.0.1:$publicHttpPort/health").toURL().readText())
        } finally {
            runBlocking {
                proxy.stop()
                internal.stop()
            }
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyForwardsTlsToInternalHttpsPortForRedirect() {
        val publicHttpPort = allocateLocalPort()
        val publicHttpsPort = allocateLocalPort(publicHttpPort)
        val internalHttpPort = allocateLocalPort(publicHttpPort, publicHttpsPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, publicHttpsPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val internal = LinkShareRawHttpServer("https") { request ->
            if (request.path == "/docs" &&
                shouldRedirectHttpsRequestOnHttpPort(
                    scheme = request.scheme,
                    requestPort = request.port,
                    httpPort = publicHttpPort,
                    httpsAvailable = true
                )
            ) {
                LinkShareHttpResponse.redirect(
                    location = buildHttpsPortRedirectLocation(
                        httpsBaseUrl = "https://127.0.0.1:$publicHttpsPort",
                        uri = request.rawUri
                    ),
                    statusCode = 308
                )
            } else {
                LinkShareHttpResponse.text(text = "miss:${request.scheme}:${request.port}")
            }
        }

        try {
            internal.start(internalHttpsPort, host = "127.0.0.1", tls = true)
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )
            val connection = URI("https://127.0.0.1:$publicHttpPort/docs?download=1")
                .toURL()
                .openConnection() as HttpsURLConnection
            connection.sslSocketFactory = trustAllSslContext.socketFactory
            connection.hostnameVerifier = { _, _ -> true }
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Connection", "close")

            assertEquals(308, connection.responseCode)
            assertEquals(
                "https://127.0.0.1:$publicHttpsPort/docs?download=1",
                connection.getHeaderField("Location")
            )
        } finally {
            runBlocking {
                proxy.stop()
                internal.stop()
            }
        }
    }

    private fun healthServer(scheme: String): LinkShareRawHttpServer {
        return LinkShareRawHttpServer(scheme) { request ->
            if (request.path == "/health") {
                LinkShareHttpResponse.text(text = "ok:$scheme")
            } else {
                LinkShareHttpResponse.bytes(statusCode = 404)
            }
        }
    }

    private fun allocateLocalPort(vararg except: Int): Int {
        var port: Int
        do {
            port = ServerSocket(0).use { socket -> socket.localPort }
        } while (except.contains(port))
        return port
    }

    private val trustAllSslContext: SSLContext by lazy {
        val trustManager = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        }
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), SecureRandom())
        }
    }
}
