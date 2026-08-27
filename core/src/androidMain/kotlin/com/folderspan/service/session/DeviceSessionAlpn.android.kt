package com.folderspan.service.session

import android.os.Build
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

internal fun SSLServerSocket.advertiseDeviceSessionAlpn() {
    applyDeviceSessionAlpn(sslParameters)?.let { params -> sslParameters = params }
}

internal fun SSLSocket.offerDeviceSessionAlpn() {
    applyDeviceSessionAlpn(sslParameters)?.let { params -> sslParameters = params }
}

internal fun SSLSocket.hasDeviceSessionAlpn(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return applicationProtocolViaReflection() == DEVICE_SESSION_ALPN
    }
    return isDeviceSessionAlpn(applicationProtocol)
}

private fun applyDeviceSessionAlpn(params: SSLParameters): SSLParameters? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        params.applicationProtocols = arrayOf(DEVICE_SESSION_ALPN)
        return params
    }
    return runCatching {
        val method = params.javaClass.getMethod("setApplicationProtocols", Array<String>::class.java)
        method.invoke(params, arrayOf(DEVICE_SESSION_ALPN))
        params
    }.getOrNull()
}

private fun SSLSocket.applicationProtocolViaReflection(): String? {
    return runCatching {
        javaClass.getMethod("getApplicationProtocol").invoke(this) as? String
    }.getOrNull()
}
