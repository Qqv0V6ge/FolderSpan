package app.filemanager.ui.screen.webrtc

import androidx.compose.ui.unit.dp
import app.filemanager.service.webrtc.models.WebRtcConnectionStatus
import app.filemanager.service.webrtc.models.WebRtcPeerSessionDisplayStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class WebRtcRoomDevicesScreenTest {

    @Test
    fun busyProgressUsesIconButtonActionSlotSize() {
        assertEquals(48.dp, WebRtcRoomDeviceActionSlotSize)
    }

    @Test
    fun busyProgressActionDisconnectsPeer() {
        assertEquals("断开连接", WebRtcRoomPeerDisconnectContentDescription)
    }

    @Test
    fun connectedItemClickDisconnectsPeer() {
        assertEquals(
            WebRtcRoomPeerItemClickAction.Disconnect,
            resolveWebRtcRoomPeerItemClickAction(
                status = WebRtcConnectionStatus.Connected,
                displayStatus = WebRtcPeerSessionDisplayStatus.Connected
            )
        )
    }

    @Test
    fun busyItemClickDisconnectsPeer() {
        assertEquals(
            WebRtcRoomPeerItemClickAction.Disconnect,
            resolveWebRtcRoomPeerItemClickAction(
                status = WebRtcConnectionStatus.Connecting,
                displayStatus = WebRtcPeerSessionDisplayStatus.IceNegotiating
            )
        )
    }

    @Test
    fun idleItemClickConnectsPeer() {
        assertEquals(
            WebRtcRoomPeerItemClickAction.Connect,
            resolveWebRtcRoomPeerItemClickAction(
                status = WebRtcConnectionStatus.Idle,
                displayStatus = WebRtcPeerSessionDisplayStatus.Idle
            )
        )
    }
}
