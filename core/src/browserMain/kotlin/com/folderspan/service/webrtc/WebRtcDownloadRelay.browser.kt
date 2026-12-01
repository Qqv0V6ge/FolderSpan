package com.folderspan.service.webrtc

import com.folderspan.service.session.DeviceSessionByteChannel

internal actual val webRtcDownloadRelayTargetAvailable: Boolean = false

internal actual suspend fun acceptWebRtcDownloadRelay(channel: DeviceSessionByteChannel) {
    channel.close()
}
