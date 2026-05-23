package app.filemanager.service.http.server

import app.filemanager.service.http.tls.DeviceTlsIdentity
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.test.Test
import kotlin.test.assertEquals

class HttpShareFileServerEngineJvmTest {
    @Test
    fun nettyServerStartsWithHttpAndHttpsConnectors() {
        val httpPort = allocateLocalPort()
        val httpsPort = allocateLocalPort(httpPort)
        val tlsConfig = DeviceTlsIdentity.createServerKeyStoreConfig()
        val engine = embeddedServer(
            Netty,
            applicationEnvironment {
                log = LoggerFactory.getLogger("ktor.test.link-share")
            },
            {
                connector {
                    port = httpPort
                }
                sslConnector(
                    keyStore = tlsConfig.keyStore,
                    keyAlias = tlsConfig.keyAlias,
                    keyStorePassword = { tlsConfig.passwordChars() },
                    privateKeyPassword = { tlsConfig.passwordChars() }
                ) {
                    port = httpsPort
                    enabledProtocols = listOf("TLSv1.3", "TLSv1.2")
                }
            },
            module = {
                routing {
                    get("/health") {
                        call.respondText("ok")
                    }
                }
            }
        )

        try {
            engine.start(wait = false)
            assertEquals("ok", java.net.URI("http://127.0.0.1:$httpPort/health").toURL().readText())
        } finally {
            engine.stop(100, 500)
        }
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
    fun redirectingTlsProxyForwardsTlsToInternalHttpsPort() {
        val httpPort = allocateLocalPort()
        val publicHttpsPort = allocateLocalPort(httpPort)
        val internalHttpsPort = allocateLocalPort(httpPort, publicHttpsPort)
        val proxy = HttpSchemeRedirectingTlsProxy()
        val tlsConfig = DeviceTlsIdentity.createServerKeyStoreConfig()
        val engine = embeddedServer(
            Netty,
            applicationEnvironment {
                log = LoggerFactory.getLogger("ktor.test.link-share.proxy")
            },
            {
                sslConnector(
                    keyStore = tlsConfig.keyStore,
                    keyAlias = tlsConfig.keyAlias,
                    keyStorePassword = { tlsConfig.passwordChars() },
                    privateKeyPassword = { tlsConfig.passwordChars() }
                ) {
                    host = "127.0.0.1"
                    port = internalHttpsPort
                    enabledProtocols = listOf("TLSv1.3", "TLSv1.2")
                }
            },
            module = {
                routing {
                    get("/health") {
                        call.respondText("ok")
                    }
                }
            }
        )

        try {
            engine.start(wait = false)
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

            assertEquals("ok", connection.inputStream.bufferedReader().use { reader -> reader.readText() })
        } finally {
            runBlocking { proxy.stop() }
            engine.stop(100, 500)
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyForwardsPlainHttpToInternalHttpPort() {
        val publicHttpPort = allocateLocalPort()
        val internalHttpPort = allocateLocalPort(publicHttpPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val engine = embeddedServer(
            Netty,
            applicationEnvironment {
                log = LoggerFactory.getLogger("ktor.test.link-share.http-proxy")
            },
            {
                connector {
                    host = "127.0.0.1"
                    port = internalHttpPort
                }
            },
            module = {
                routing {
                    get("/health") {
                        call.respondText("ok")
                    }
                }
            }
        )

        try {
            engine.start(wait = false)
            proxy.start(
                publicHttpPort = publicHttpPort,
                internalHttpPort = internalHttpPort,
                internalTlsPort = internalHttpsPort
            )

            assertEquals("ok", URI("http://127.0.0.1:$publicHttpPort/health").toURL().readText())
        } finally {
            runBlocking { proxy.stop() }
            engine.stop(100, 500)
        }
    }

    @Test
    fun httpPortSchemeSwitchingProxyForwardsTlsToInternalHttpsPortForRedirect() {
        val publicHttpPort = allocateLocalPort()
        val publicHttpsPort = allocateLocalPort(publicHttpPort)
        val internalHttpPort = allocateLocalPort(publicHttpPort, publicHttpsPort)
        val internalHttpsPort = allocateLocalPort(publicHttpPort, publicHttpsPort, internalHttpPort)
        val proxy = HttpPortSchemeSwitchingProxy()
        val tlsConfig = DeviceTlsIdentity.createServerKeyStoreConfig()
        val engine = embeddedServer(
            Netty,
            applicationEnvironment {
                log = LoggerFactory.getLogger("ktor.test.link-share.https-on-http-proxy")
            },
            {
                sslConnector(
                    keyStore = tlsConfig.keyStore,
                    keyAlias = tlsConfig.keyAlias,
                    keyStorePassword = { tlsConfig.passwordChars() },
                    privateKeyPassword = { tlsConfig.passwordChars() }
                ) {
                    host = "127.0.0.1"
                    port = internalHttpsPort
                    enabledProtocols = listOf("TLSv1.3", "TLSv1.2")
                }
            },
            module = {
                routing {
                    get("/docs") {
                        if (shouldRedirectHttpsRequestOnHttpPort(
                                scheme = call.request.origin.scheme,
                                requestPort = call.request.port(),
                                httpPort = publicHttpPort,
                                httpsAvailable = true
                            )
                        ) {
                            call.response.headers.append(
                                HttpHeaders.Location,
                                buildHttpsPortRedirectLocation(
                                    httpsBaseUrl = "https://127.0.0.1:$publicHttpsPort",
                                    uri = call.request.uri
                                )
                            )
                            call.respond(HttpStatusCode.PermanentRedirect)
                        } else {
                            call.respondText("miss:${call.request.origin.scheme}:${call.request.port()}")
                        }
                    }
                }
            }
        )

        try {
            engine.start(wait = false)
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
            runBlocking { proxy.stop() }
            engine.stop(100, 500)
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
