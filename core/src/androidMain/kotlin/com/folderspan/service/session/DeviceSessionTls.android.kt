package com.folderspan.service.session

import com.folderspan.utils.LogKit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

internal class AndroidDeviceSessionByteChannel(
    private val socket: Socket,
) : DeviceSessionByteChannel {
    private val input: InputStream = socket.getInputStream()
    private val output: OutputStream = socket.getOutputStream()

    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int = withContext(Dispatchers.IO) {
        input.read(buffer, offset, length)
    }

    override suspend fun write(buffer: ByteArray, offset: Int, length: Int) = withContext(Dispatchers.IO) {
        output.write(buffer, offset, length)
    }

    override suspend fun flush() = withContext(Dispatchers.IO) {
        output.flush()
    }

    override fun close() {
        runCatching { socket.close() }
    }
}

internal fun createPinnedDeviceSessionSocket(
    host: String,
    port: Int,
    expectedFingerprintSha256: String,
): SSLSocket {
    val context = SSLContext.getInstance("TLS")
    context.init(
        null,
        arrayOf(FingerprintTrustManager(expectedFingerprintSha256)),
        SecureRandom(),
    )
    LogKit.d("设备会话客户端连接: host=$host port=$port")
    val socket = context.socketFactory.createSocket(host, port) as SSLSocket
    socket.enabledProtocols = socket.supportedProtocols
        .filter { protocol -> protocol == "TLSv1.2" || protocol == "TLSv1.3" }
        .toTypedArray()
    socket.offerDeviceSessionAlpn()
    LogKit.d("设备会话客户端 TLS 握手: host=$host")
    socket.startHandshake()
    if (!socket.hasDeviceSessionAlpn()) {
        LogKit.w("设备会话客户端缺少 ALPN $DEVICE_SESSION_ALPN: host=$host")
        runCatching { socket.close() }
        throw DeviceSessionIoException("missing ALPN $DEVICE_SESSION_ALPN")
    }
    LogKit.i("设备会话客户端 TLS 完成: host=$host alpn=$DEVICE_SESSION_ALPN")
    return socket
}

private class FingerprintTrustManager(
    expectedFingerprintSha256: String,
) : X509TrustManager {
    private val expected = expectedFingerprintSha256.trim().uppercase()

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val certificate = chain?.firstOrNull()
            ?: throw java.security.cert.CertificateException("服务端证书为空")
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
        val actual = digest.joinToString("") { byte -> "%02X".format(byte) }
        if (actual != expected) {
            throw java.security.cert.CertificateException("设备 TLS 证书指纹不匹配")
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
