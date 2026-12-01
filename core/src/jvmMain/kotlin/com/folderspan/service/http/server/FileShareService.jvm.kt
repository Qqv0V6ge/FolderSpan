package com.folderspan.service.http.server

import com.folderspan.service.http.server.raw.RawTlsHttpServer
import com.folderspan.service.session.DeviceListenerCallbacks
import com.folderspan.service.webrtc.withDownloadRelayDeviceListener
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

internal actual suspend fun runDeviceListener(port: Int, callbacks: DeviceListenerCallbacks) {
    val server = RawTlsHttpServer(callbacks)
    try {
        server.start(port)
        withDownloadRelayDeviceListener(server.deviceSessionLoopbackPort, { server.deviceSessionListenerBound }) { awaitCancellation() }
    } finally {
        withContext(NonCancellable) { server.stop() }
    }
}
