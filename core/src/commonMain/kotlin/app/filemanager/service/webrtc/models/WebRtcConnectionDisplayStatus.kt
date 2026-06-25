package app.filemanager.service.webrtc.models

enum class WebRtcPeerSessionDisplayStatus {
    Idle,
    WaitingForApproval,
    IceNegotiating,
    EstablishingDataChannel,
    Connected,
    Disconnected,
    Error
}

fun resolveWebRtcPeerSessionDisplayStatus(
    status: WebRtcConnectionStatus,
    isAwaitingApproval: Boolean,
    peerConnectionState: WebRtcPeerConnectionState?,
    hasPrimaryChannel: Boolean
): WebRtcPeerSessionDisplayStatus {
    return when {
        status == WebRtcConnectionStatus.Connected && hasPrimaryChannel -> {
            WebRtcPeerSessionDisplayStatus.Connected
        }

        isAwaitingApproval -> WebRtcPeerSessionDisplayStatus.WaitingForApproval

        status == WebRtcConnectionStatus.Connecting &&
            peerConnectionState == WebRtcPeerConnectionState.Connected &&
            !hasPrimaryChannel -> {
            WebRtcPeerSessionDisplayStatus.EstablishingDataChannel
        }

        status == WebRtcConnectionStatus.Connecting -> WebRtcPeerSessionDisplayStatus.IceNegotiating
        status == WebRtcConnectionStatus.Disconnected -> WebRtcPeerSessionDisplayStatus.Disconnected
        status == WebRtcConnectionStatus.Error -> WebRtcPeerSessionDisplayStatus.Error
        else -> WebRtcPeerSessionDisplayStatus.Idle
    }
}

fun WebRtcPeerSessionDisplayStatus.toChineseLabel(): String {
    return when (this) {
        WebRtcPeerSessionDisplayStatus.Idle -> "未连接"
        WebRtcPeerSessionDisplayStatus.WaitingForApproval -> "等待对端批准"
        WebRtcPeerSessionDisplayStatus.IceNegotiating -> "ICE 协商中"
        WebRtcPeerSessionDisplayStatus.EstablishingDataChannel -> "数据通道建立中"
        WebRtcPeerSessionDisplayStatus.Connected -> "已连接"
        WebRtcPeerSessionDisplayStatus.Disconnected -> "已断开"
        WebRtcPeerSessionDisplayStatus.Error -> "错误"
    }
}

fun WebRtcConnectionStatus.toRoomChineseLabel(): String {
    return when (this) {
        WebRtcConnectionStatus.Idle -> "未加入房间"
        WebRtcConnectionStatus.Connecting -> "等待加入房间"
        WebRtcConnectionStatus.Connected -> "已连接"
        WebRtcConnectionStatus.Disconnected -> "已离开房间"
        WebRtcConnectionStatus.Error -> "错误"
    }
}

