package com.folderspan.service.http.server

import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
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
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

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
            delay(100.milliseconds)

            withTimeout(1_000.milliseconds) {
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
    fun rawServerTreatsCertificateUnknownAsExpectedIdleDisconnect() {
        assertTrue(
            SSLHandshakeException("(certificate_unknown) Received fatal alert: certificate_unknown")
                .isExpectedLinkShareClientDisconnect()
        )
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
            delay(100.milliseconds)

            withTimeout(1_000.milliseconds) {
                proxy.stop()
            }
        } finally {
            runCatching { client.close() }
            proxy.stop()
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyRejectsPlainHttpWithoutBusinessDispatch() {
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

            val connection = URI("http://127.0.0.1:$publicHttpPort/health")
                .toURL()
                .openConnection() as HttpURLConnection

            assertEquals(426, connection.responseCode)
            assertEquals(
                "HTTPS required\n",
                connection.errorStream.bufferedReader().use { reader -> reader.readText() }
            )
        } finally {
            runBlocking {
                proxy.stop()
                internal.stop()
            }
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyDoesNotEchoSensitivePlaintextRequest() = runBlocking {
        val publicHttpPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicHttpPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val canary = "plaintext-secret-canary"
        val sensitivePath = "/api/files/read"

        try {
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )

            Socket("127.0.0.1", publicHttpPort).use { client ->
                client.soTimeout = 1_000
                client.getOutputStream().write(
                    (
                        "POST $sensitivePath HTTP/1.1\r\n" +
                            "Host: 127.0.0.1\r\n" +
                            "Authorization: Bearer $canary\r\n" +
                            "Content-Length: 0\r\n" +
                            "Connection: close\r\n\r\n"
                    ).toByteArray()
                )
                client.getOutputStream().flush()
                val response = client.getInputStream().bufferedReader().use { reader -> reader.readText() }
                assertTrue(response.startsWith("HTTP/1.1 426 Upgrade Required\r\n"))
                assertFalse(response.contains(canary))
                assertFalse(response.contains(sensitivePath))
            }
        } finally {
            proxy.stop()
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyForwardsTlsToInternalHttpsPortOnSamePublicPort() {
        val publicHttpPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicHttpPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val internal = LinkShareRawHttpServer("https") { request ->
            if (request.path == "/health") {
                LinkShareHttpResponse.text(text = "ok:${request.scheme}:${request.port}")
            } else {
                LinkShareHttpResponse.bytes(statusCode = 404)
            }
        }

        try {
            internal.start(internalHttpsPort, host = "127.0.0.1", tls = true)
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )
            val connection = URI("https://127.0.0.1:$publicHttpPort/health")
                .toURL()
                .openConnection() as HttpsURLConnection
            connection.sslSocketFactory = trustAllSslContext.socketFactory
            connection.hostnameVerifier = { _, _ -> true }
            connection.setRequestProperty("Connection", "close")

            assertEquals(
                "ok:https:$publicHttpPort",
                connection.inputStream.bufferedReader().use { reader -> reader.readText() }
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
