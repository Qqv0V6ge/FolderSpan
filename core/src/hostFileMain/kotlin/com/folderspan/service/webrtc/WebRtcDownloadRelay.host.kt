package com.folderspan.service.webrtc

import com.folderspan.AppBuildConfig
import com.folderspan.service.session.DeviceSessionByteChannel
import com.folderspan.utils.SettingsUtils
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val RELAY_CHUNK_BYTES = 16 * 1024
private class Listener(val port: Int, val isBound: () -> Boolean)

private val listener = MutableStateFlow<Listener?>(null)
private val listenerLock = Mutex()

internal actual val webRtcDownloadRelayTargetAvailable: Boolean
    get() = AppBuildConfig.WEBRTC_AVAILABLE && listener.value?.isBound?.invoke() == true && SettingsUtils.fileShare.isEnabled()

internal suspend fun withDownloadRelayDeviceListener(port: Int, isBound: () -> Boolean, run: suspend () -> Unit) {
    require(port in 1..65535)
    val active = Listener(port, isBound)
    listenerLock.withLock {
        check(listener.value == null)
        listener.value = active
    }
    try {
        run()
    } finally {
        withContext(NonCancellable) {
            listenerLock.withLock {
                if (listener.value === active) listener.value = null
            }
        }
    }
}

internal suspend fun closeDownloadRelayDeviceListener(port: Int, close: () -> Unit) {
    withContext(NonCancellable) {
        listenerLock.withLock {
            if (listener.value?.port == port) listener.value = null
            close()
        }
    }
}

internal actual suspend fun acceptWebRtcDownloadRelay(channel: DeviceSessionByteChannel) {
    val selector = SelectorManager(Dispatchers.IO)
    try {
        val socket = listenerLock.withLock {
            check(webRtcDownloadRelayTargetAvailable) { "The device TLS listener is unavailable" }
            val port = checkNotNull(listener.value).port
            // The listener owns this port until this lock is released. Only its Device Session
            // TLS socket is registered, and the peer cannot supply an address or port.
            withTimeout(5_000) { aSocket(selector).tcp().connect("127.0.0.1", port) }
        }
        try {
            coroutineScope {
                val upstream = launch {
                    val output = socket.openWriteChannel(autoFlush = true)
                    val buffer = ByteArray(RELAY_CHUNK_BYTES)
                    try {
                        while (true) {
                            val count = channel.read(buffer, 0, buffer.size)
                            if (count < 0) break
                            if (count > 0) output.writeFully(buffer, 0, count)
                        }
                    } finally {
                        socket.close()
                    }
                }
                val input = socket.openReadChannel()
                val buffer = ByteArray(RELAY_CHUNK_BYTES)
                try {
                    while (true) {
                        val count = input.readAvailable(buffer, 0, buffer.size)
                        if (count < 0) break
                        if (count > 0) {
                            channel.write(buffer, 0, count)
                            channel.flush()
                        }
                    }
                } finally {
                    upstream.cancel()
                }
            }
        } finally {
            socket.close()
        }
    } finally {
        selector.close()
        channel.close()
    }
}
