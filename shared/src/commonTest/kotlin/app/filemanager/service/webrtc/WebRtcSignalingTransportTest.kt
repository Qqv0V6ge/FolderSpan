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
    fun `browser http config uses http signaling url`() {
        val config = buildBrowserWebRtcConfig(" http://127.0.0.1:12040 ")

        assertEquals("http://127.0.0.1:12040", config.wssUrl)
        assertEquals(BROWSER_WEBRTC_ROOM_ID, config.roomId)
        assertTrue(config.iceServers.isNotEmpty())
    }

    @Test
    fun `browser certificate trust url is scoped to signaling origin`() {
        assertEquals(
            "http://127.0.0.1:12040/api/webrtc/signaling/trust",
            buildBrowserWebRtcCertificateTrustUrl(" http://127.0.0.1:12040/ ")
        )
        assertEquals("", buildBrowserWebRtcCertificateTrustUrl(" "))
    }

    @Test
    fun `browser device signaling base url follows page protocol without mixed content`() {
        assertEquals(
            "http://192.168.1.20:12040",
            buildBrowserWebRtcDeviceBaseUrl("192.168.1.20", 12040, browserPageProtocol = "http:")
        )
        assertEquals(
            "https://192.168.1.20:12040",
            buildBrowserWebRtcDeviceBaseUrl("192.168.1.20", 12040, browserPageProtocol = "https:")
        )
        assertEquals(
            "http://127.0.0.1:12040",
            buildBrowserWebRtcDeviceBaseUrl("127.0.0.1", 12040, browserPageProtocol = "https:")
        )
        assertEquals(
            "http://localhost:12040",
            buildBrowserWebRtcDeviceBaseUrl("localhost", 12040, browserPageProtocol = "https:")
        )
        assertEquals(
            "http://[fe80::1]:12040",
            buildBrowserWebRtcDeviceBaseUrl("fe80::1", 12040, browserPageProtocol = "http:")
        )
        assertEquals(
            "https://[fe80::1]:12040",
            buildBrowserWebRtcDeviceBaseUrl("fe80::1", 12040, browserPageProtocol = "https:")
        )
        assertEquals("", buildBrowserWebRtcDeviceBaseUrl("", 12040))
        assertEquals("", buildBrowserWebRtcDeviceBaseUrl("192.168.1.20", 0))
    }

    @Test
    fun `browser certificate trust page is not opened for http signaling origins`() {
        val openedOrigins = setOf("https://192.168.1.20:12040")

        assertFalse(shouldOpenBrowserWebRtcCertificateTrustPage("http://192.168.1.20:12040", emptySet()))
        assertTrue(shouldOpenBrowserWebRtcCertificateTrustPage("https://192.168.1.20:12040", emptySet()))
        assertFalse(shouldOpenBrowserWebRtcCertificateTrustPage("https://192.168.1.20:12040", openedOrigins))
        assertFalse(shouldOpenBrowserWebRtcCertificateTrustPage(" ", openedOrigins))
    }

    @Test
    fun `successful https discovery remembers certificate trust origin`() {
        assertTrue(shouldRememberBrowserWebRtcCertificateTrust("https://192.168.1.20:12040"))
        assertFalse(shouldRememberBrowserWebRtcCertificateTrust("http://192.168.1.20:12040"))
        assertFalse(shouldRememberBrowserWebRtcCertificateTrust(" "))
    }

    @Test
    fun `browser signaling base url accepts http and https device ports`() {
        assertTrue(isAllowedBrowserWebRtcSignalingBaseUrl("http://192.168.1.20:12040"))
        assertTrue(isAllowedBrowserWebRtcSignalingBaseUrl("https://192.168.1.20:12040"))
        assertTrue(isAllowedBrowserWebRtcSignalingBaseUrl("http://localhost:12040"))
        assertTrue(isAllowedBrowserWebRtcSignalingBaseUrl("https://localhost:12040"))
        assertTrue(isAllowedBrowserWebRtcSignalingBaseUrl("http://127.0.0.1:12040"))
        assertTrue(isAllowedBrowserWebRtcSignalingBaseUrl("https://127.0.0.1:12040"))
        assertFalse(isAllowedBrowserWebRtcSignalingBaseUrl("ws://192.168.1.20:12040"))
    }

    @Test
    fun `browser signaling enable also requires secure browser context`() {
        assertTrue(canEnableBrowserWebRtcSignaling("http://192.168.1.20:12040", browserSecureContext = true))
        assertTrue(canEnableBrowserWebRtcSignaling("https://192.168.1.20:12040", browserSecureContext = true))
        assertFalse(canEnableBrowserWebRtcSignaling("http://192.168.1.20:12040", browserSecureContext = false))
        assertFalse(canEnableBrowserWebRtcSignaling("https://192.168.1.20:12040", browserSecureContext = false))
    }
}
