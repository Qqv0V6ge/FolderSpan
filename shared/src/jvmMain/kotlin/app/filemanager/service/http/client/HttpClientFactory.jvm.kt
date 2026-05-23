package app.filemanager.service.http.client

import app.filemanager.service.http.tls.normalizeTlsFingerprintSha256
import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * JVM 平台实现：使用 OkHttp 引擎并显式禁用代理（Proxy.NO_PROXY）。
 * 这样可避免读取系统/环境代理导致的请求走代理。
 */
actual fun createNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient =
    createOkHttpClient(tlsMode = ClientTlsMode.System, config = config)

actual fun createPinnedNoProxyHttpClient(
    expectedFingerprintSha256: String,
    config: HttpClientConfig<*>.() -> Unit
): HttpClient = createOkHttpClient(
    tlsMode = ClientTlsMode.Pinned(expectedFingerprintSha256),
    config = config
)

actual fun createDiscoveryNoProxyHttpClient(config: HttpClientConfig<*>.() -> Unit): HttpClient =
    createOkHttpClient(tlsMode = ClientTlsMode.TrustAll, config = config)

private fun createOkHttpClient(
    tlsMode: ClientTlsMode,
    config: HttpClientConfig<*>.() -> Unit,
): HttpClient =
    HttpClient(OkHttp) {
        engine {
            // 禁用系统或环境代理
            config {
                proxy(Proxy.NO_PROXY)
                socketFactory(DirectSocketFactory)
                // 提升并发连接与队列能力
                dispatcher(Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 64
                })
                // 扩大连接池以减少连接重建
                connectionPool(ConnectionPool(64, 5, TimeUnit.MINUTES))
                // 合理的超时设置（可按需调整）
                connectTimeout(30, TimeUnit.SECONDS)
                readTimeout(5, TimeUnit.MINUTES)
                writeTimeout(5, TimeUnit.MINUTES)
                retryOnConnectionFailure(true)
                when (tlsMode) {
                    ClientTlsMode.System -> Unit
                    ClientTlsMode.TrustAll -> installTlsTrustManager(FingerprintTrustManager(null, trustAll = true))
                    is ClientTlsMode.Pinned -> installTlsTrustManager(
                        FingerprintTrustManager(tlsMode.expectedFingerprintSha256, trustAll = false)
                    )
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        this.config()
    }

private object DirectSocketFactory : SocketFactory() {
    override fun createSocket(): Socket = Socket(Proxy.NO_PROXY)

    override fun createSocket(host: String, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port)) }

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        createSocket().apply {
            bind(InetSocketAddress(localHost, localPort))
            connect(InetSocketAddress(host, port))
        }

    override fun createSocket(host: InetAddress, port: Int): Socket =
        createSocket().apply { connect(InetSocketAddress(host, port)) }

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        createSocket().apply {
            bind(InetSocketAddress(localAddress, localPort))
            connect(InetSocketAddress(address, port))
        }
}

private sealed interface ClientTlsMode {
    data object System : ClientTlsMode
    data object TrustAll : ClientTlsMode
    data class Pinned(val expectedFingerprintSha256: String) : ClientTlsMode
}

private fun okhttp3.OkHttpClient.Builder.installTlsTrustManager(trustManager: FingerprintTrustManager) {
    val sslContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustManager), SecureRandom())
    }
    sslSocketFactory(sslContext.socketFactory, trustManager)
    hostnameVerifier { _, session ->
        if (trustManager.trustAll) {
            true
        } else {
            val peer = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
            peer != null && trustManager.matches(peer)
        }
    }
}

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
            throw CertificateException("服务端证书指纹不匹配")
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
