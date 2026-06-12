package app.filemanager.service.http.client

import app.filemanager.service.http.tls.SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE
import app.filemanager.service.http.tls.normalizeTlsFingerprintSha256
import io.ktor.client.*
import io.ktor.client.engine.cio.*
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager

/**
 * JVM 平台实现：使用 CIO 引擎。
 * 桌面入口会清空 Java 代理参数，避免 CIO 读取全局 ProxySelector 时走代理。
 */
actual fun createNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient =
    createCioClient(tlsMode = ClientTlsMode.System, config = config)

actual fun createPinnedNoProxyHttpClient(
    expectedFingerprintSha256: String,
    config: HttpClientConfig<*>.() -> Unit
): HttpClient = createCioClient(
    tlsMode = ClientTlsMode.Pinned(expectedFingerprintSha256),
    config = config
)

actual fun createDiscoveryNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient =
    createCioClient(tlsMode = ClientTlsMode.TrustAll, config = config)

private fun createCioClient(
    tlsMode: ClientTlsMode,
    config: HttpClientConfig<*>.() -> Unit,
): HttpClient =
    HttpClient(CIO) {
        engine {
            requestTimeout = CIO_REQUEST_TIMEOUT_MS
            maxConnectionsCount = CIO_MAX_CONNECTIONS
            endpoint {
                connectTimeout = CIO_CONNECT_TIMEOUT_MS
                socketTimeout = CIO_SOCKET_TIMEOUT_MS
                connectAttempts = 1
                maxConnectionsPerRoute = CIO_MAX_CONNECTIONS_PER_ROUTE
            }
            when (tlsMode) {
                ClientTlsMode.System -> Unit
                ClientTlsMode.TrustAll -> https {
                    trustManager = FingerprintTrustManager(null, trustAll = true)
                }
                is ClientTlsMode.Pinned -> https {
                    trustManager = FingerprintTrustManager(tlsMode.expectedFingerprintSha256, trustAll = false)
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        this.config()
    }

private sealed interface ClientTlsMode {
    data object System : ClientTlsMode
    data object TrustAll : ClientTlsMode
    data class Pinned(val expectedFingerprintSha256: String) : ClientTlsMode
}

private const val CIO_MAX_CONNECTIONS = 64
private const val CIO_MAX_CONNECTIONS_PER_ROUTE = 64
private const val CIO_CONNECT_TIMEOUT_MS = 30_000L
private const val CIO_SOCKET_TIMEOUT_MS = 5 * 60 * 1000L
private const val CIO_REQUEST_TIMEOUT_MS = 5 * 60 * 1000L

private class FingerprintTrustManager(
    expectedFingerprintSha256: String?,
    val trustAll: Boolean,
) : X509TrustManager {
    private val expected = normalizeTlsFingerprintSha256(expectedFingerprintSha256.orEmpty())

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        if (trustAll) return
        val certificate = chain?.firstOrNull()
            ?: throw CertificateException("服务端证书为空")
        if (!matches(certificate)) {
            throw CertificateException(SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE)
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    fun matches(certificate: X509Certificate): Boolean {
        if (expected.isBlank()) return false
        return certificate.encoded.sha256Hex() == expected
    }
}

private fun ByteArray.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(this)
    return digest.joinToString("") { byte -> "%02X".format(byte) }
}
