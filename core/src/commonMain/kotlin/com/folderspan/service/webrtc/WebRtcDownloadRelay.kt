package com.folderspan.service.webrtc

import com.folderspan.service.data.SocketDevice
import com.folderspan.service.session.DeviceSessionByteChannel

internal const val WEB_RTC_DOWNLOAD_RELAY_CHANNEL_LABEL = "folderspan-device-download-tls-v1"

internal data class WebRtcDownloadRelayCarrier(
    val channel: DeviceSessionByteChannel,
    val target: SocketDevice,
)

internal expect val webRtcDownloadRelayTargetAvailable: Boolean

internal expect suspend fun acceptWebRtcDownloadRelay(channel: DeviceSessionByteChannel)
