package com.folderspan.service.session

import com.folderspan.service.webrtc.models.WebRtcIceSnapshot
import kotlinx.coroutines.CoroutineScope

internal fun interface DeviceSessionConnectivityProbe {
    suspend operator fun invoke(): Boolean
    val supportsWebRtcShare: Boolean get() = false
}

internal fun interface WebRtcDeviceSessionServerLauncher {
    suspend fun run(
        channel: DeviceSessionByteChannel,
        remoteDeviceId: String,
        connectionAttemptId: String,
        scope: CoroutineScope,
        iceSnapshot: () -> WebRtcIceSnapshot?,
        onAuthenticated: suspend (DeviceSessionConnectivityProbe) -> Unit,
    )
}

internal expect fun createWebRtcDeviceSessionServerLauncher(
    officialLocalDeviceId: String? = null,
): WebRtcDeviceSessionServerLauncher?
