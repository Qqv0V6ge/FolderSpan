package app.filemanager.service.http.client

import app.filemanager.PlatformType
import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.SocketDevice
import app.filemanager.service.http.tls.normalizeTlsFingerprintSha256
import io.ktor.http.*

fun SocketDevice.httpsPortOrFallback(): Int {
    return httpsPort.takeIf { item -> item > 0 } ?: port
}

fun SocketDevice.httpPortOrFallback(): Int {
    return port.takeIf { item -> item > 0 } ?: httpsPortOrFallback()
}

fun SocketDevice.httpsBaseUrl(): String {
    return "https://${hostForUrl(host)}:${httpsPortOrFallback()}"
}

fun SocketDevice.httpBaseUrl(): String {
    return "http://${hostForUrl(host)}:${httpPortOrFallback()}"
}

fun usePlainHttpDeviceTransport(): Boolean {
    return false
}

fun useBrowserHttpDeviceTransport(): Boolean {
    return PlatformType == DeviceType.JS
}

fun SocketDevice.deviceApiBaseUrl(): String {
    return if (useBrowserHttpDeviceTransport()) httpBaseUrl() else httpsBaseUrl()
}

fun SocketDevice.deviceApiProtocol(
    browserHttpTransport: Boolean = useBrowserHttpDeviceTransport(),
    plainHttpTransport: Boolean = usePlainHttpDeviceTransport(),
): URLProtocol {
    return if (browserHttpTransport || plainHttpTransport) URLProtocol.HTTP else URLProtocol.HTTPS
}

fun SocketDevice.normalizedTlsFingerprint(): String {
    return normalizeTlsFingerprintSha256(tlsFingerprintSha256)
}

private fun hostForUrl(value: String): String {
    val host = value.trim().removePrefix("[").removeSuffix("]")
    return if (host.contains(":")) "[$host]" else host
}
