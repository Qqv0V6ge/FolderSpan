package com.folderspan.service.http.client

import com.folderspan.service.http.tls.SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import com.folderspan.service.http.tls.normalizeTlsFingerprintSha256
import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.engine.okhttp.*
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import java.net.Proxy
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.X509TrustManager
import strings.AppStrings

/**
 * Android 系统信任使用平台 TLS；证书发现和钉扎保持 CIO。
 */
actual fun createNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(OkHttp) {
        engine {
            proxy = Proxy.NO_PROXY
            config {
                retryOnConnectionFailure(false)
                connectTimeout(CIO_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                readTimeout(CIO_SOCKET_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                writeTimeout(CIO_SOCKET_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                callTimeout(CIO_REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                connectionPool(ConnectionPool(CIO_MAX_CONNECTIONS, CIO_KEEP_ALIVE_TIME_MS, TimeUnit.MILLISECONDS))
                dispatcher(Dispatcher().apply {
                    maxRequests = CIO_MAX_CONNECTIONS
                    maxRequestsPerHost = CIO_MAX_CONNECTIONS_PER_ROUTE
                })
            }
        }
        this.config()
    }

actual fun createPinnedNoProxyHttpClient(
    expectedFingerprintSha256: String,
    config: HttpClientConfig<*>.() -> Unit
): HttpClient = createCioClient(
    tlsMode = ClientTlsMode.Pinned(expectedFingerprintSha256),
    config = config
)

internal actual fun createDiscoveryNoProxyHttpClient(
    leafCertificateCapture: LeafCertificateCapture,
    config: HttpClientConfig<*>.() -> Unit,
): HttpClient = createCioClient(
    tlsMode = ClientTlsMode.Capture(leafCertificateCapture),
    config = config,
)

private fun createCioClient(
    tlsMode: ClientTlsMode,
    config: HttpClientConfig<*>.() -> Unit,
): HttpClient =
    HttpClient(CIO) {
        engine {
            requestTimeout = CIO_REQUEST_TIMEOUT_MS
            maxConnectionsCount = if (tlsMode is ClientTlsMode.Capture) 1 else CIO_MAX_CONNECTIONS
            endpoint {
                connectTimeout = CIO_CONNECT_TIMEOUT_MS
                socketTimeout = CIO_SOCKET_TIMEOUT_MS
                connectAttempts = 1
                maxConnectionsPerRoute = if (tlsMode is ClientTlsMode.Capture) 1 else CIO_MAX_CONNECTIONS_PER_ROUTE
                keepAliveTime = if (tlsMode is ClientTlsMode.Capture) 1 else CIO_KEEP_ALIVE_TIME_MS
            }
            when (tlsMode) {
                ClientTlsMode.System -> Unit
                is ClientTlsMode.Capture -> https {
                    trustManager = FingerprintTrustManager(capture = tlsMode.capture)
                }
                is ClientTlsMode.Pinned -> https {
                    trustManager = FingerprintTrustManager(
                        expectedFingerprintSha256 = tlsMode.expectedFingerprintSha256,
                    )
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        this.config()
    }

private sealed interface ClientTlsMode {
    data object System : ClientTlsMode
    data class Capture(val capture: LeafCertificateCapture) : ClientTlsMode
    data class Pinned(val expectedFingerprintSha256: String) : ClientTlsMode
}

private const val CIO_MAX_CONNECTIONS = 64
private const val CIO_MAX_CONNECTIONS_PER_ROUTE = 64
private const val CIO_CONNECT_TIMEOUT_MS = 30_000L
private const val CIO_SOCKET_TIMEOUT_MS = 5 * 60 * 1000L
private const val CIO_REQUEST_TIMEOUT_MS = 5 * 60 * 1000L
private const val CIO_KEEP_ALIVE_TIME_MS = 5_000L

private class FingerprintTrustManager(
    expectedFingerprintSha256: String? = null,
    private val capture: LeafCertificateCapture? = null,
) : X509TrustManager {
    private val expected = normalizeTlsFingerprintSha256(expectedFingerprintSha256.orEmpty())

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val certificate = chain?.firstOrNull()
            ?: throw CertificateException(AppStrings.ui_server_certificate_is_empty)
        val actual = certificate.encoded.sha256Hex()
        capture?.accept(actual)
        if (capture != null) return
        if (expected.isBlank() || actual != expected) {
            throw CertificateException(SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE)
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

private fun ByteArray.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(this)
    return digest.joinToString("") { byte -> "%02X".format(byte) }
}
