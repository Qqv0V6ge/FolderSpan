package app.filemanager.service.webrtc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebRtcSignalingTransportTest {
    @Test
    fun `http urls use http signaling transport`() {
        assertEquals(WebRtcSignalingTransport.Http, resolveWebRtcSignalingTransport("http://127.0.0.1:12040"))
        assertEquals(WebRtcSignalingTransport.Http, resolveWebRtcSignalingTransport("https://example.test/webrtc"))
    }

    @Test
    fun `websocket urls use websocket signaling transport`() {
        assertEquals(WebRtcSignalingTransport.WebSocket, resolveWebRtcSignalingTransport("ws://127.0.0.1:8443/ws"))
        assertEquals(WebRtcSignalingTransport.WebSocket, resolveWebRtcSignalingTransport("wss://example.test/ws"))
    }

    @Test
    fun `room config never accepts empty room id`() {
        assertFalse(isWebRtcConfigRoomIdValidForTransport("http://127.0.0.1:12040", ""))
        assertFalse(isWebRtcConfigRoomIdValidForTransport("ws://127.0.0.1:8443/ws", ""))
    }

    @Test
    fun `browser http config uses internal scope`() {
        val config = buildBrowserWebRtcConfig(" http://127.0.0.1:12040 ")

        assertEquals("http://127.0.0.1:12040", config.wssUrl)
        assertEquals(BROWSER_WEBRTC_ROOM_ID, config.roomId)
        assertTrue(config.iceServers.isNotEmpty())
    }
}
