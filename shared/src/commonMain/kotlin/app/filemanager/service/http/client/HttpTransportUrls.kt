package app.filemanager.service.http.client

import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.tls.normalizeTlsFingerprintSha256

fun SocketDevice.httpsPortOrFallback(): Int {
    return httpsPort.takeIf { item -> item > 0 } ?: port
}

fun SocketDevice.httpsBaseUrl(): String {
    return "https://${hostForUrl(host)}:${httpsPortOrFallback()}"
}

fun SocketDevice.normalizedTlsFingerprint(): String {
    return normalizeTlsFingerprintSha256(tlsFingerprintSha256)
}

private fun hostForUrl(value: String): String {
    val host = value.trim().removePrefix("[").removeSuffix("]")
    return if (host.contains(":")) "[$host]" else host
}

