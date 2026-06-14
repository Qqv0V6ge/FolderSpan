package app.filemanager.service.webrtc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpWebRtcSignalingHubTest {
    @Test
    fun `browser join exposes app host only`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app", name = "Desktop")
        val browserA = SignalingDevice(id = "browser-a", name = "Browser A")
        val browserB = SignalingDevice(id = "browser-b", name = "Browser B")

        val hostJoin = hub.join(HttpWebRtcSignalingRole.Host, app)
        val browserAJoin = hub.join(HttpWebRtcSignalingRole.Browser, browserA)
        hub.join(HttpWebRtcSignalingRole.Browser, browserB)

        assertEquals(emptyList(), hostJoin.peers)
        assertEquals(listOf(app), browserAJoin.peers)
        assertEquals(
            listOf("browser-a", "browser-b"),
            hub.poll(app.id, 0).messages.mapNotNull { it.from?.id }
        )
        assertTrue(hub.poll(browserA.id, 0).messages.none { it.from?.id == browserB.id })
    }

    @Test
    fun `joining new host replaces previous host`() {
        val hub = HttpWebRtcSignalingHub()
        val oldApp = SignalingDevice(id = "app-old", name = "Old Desktop")
        val newApp = SignalingDevice(id = "app-new", name = "New Desktop")
        val browser = SignalingDevice(id = "browser", name = "Browser")

        hub.join(HttpWebRtcSignalingRole.Host, oldApp)
        hub.join(HttpWebRtcSignalingRole.Host, newApp)
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)

        assertEquals(listOf(newApp), browserJoin.peers)
    }

    @Test
    fun `discover host returns app without joining browser`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app", name = "Desktop")

        hub.join(HttpWebRtcSignalingRole.Host, app)
        val discovered = hub.discoverHost()

        assertEquals(app, discovered.host)
        assertTrue(hub.poll(app.id, 0).messages.isEmpty())
    }

    @Test
    fun `browser cannot send signaling to another browser`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browserA = SignalingDevice(id = "browser-a")
        val browserB = SignalingDevice(id = "browser-b")
        hub.join(HttpWebRtcSignalingRole.Host, app)
        hub.join(HttpWebRtcSignalingRole.Browser, browserA)
        hub.join(HttpWebRtcSignalingRole.Browser, browserB)

        val result = hub.send(
            SignalingMessage(
                type = "offer",
                from = browserA,
                to = browserB,
                sdp = "v=0"
            )
        )

        assertFalse(result.accepted)
        assertEquals("PEER_NOT_ALLOWED", result.code)
        assertTrue(hub.poll(browserB.id, 0).messages.none { it.type == "offer" })
    }

    @Test
    fun `app routes signaling to the selected browser only`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browserA = SignalingDevice(id = "browser-a")
        val browserB = SignalingDevice(id = "browser-b")
        hub.join(HttpWebRtcSignalingRole.Host, app)
        hub.join(HttpWebRtcSignalingRole.Browser, browserA)
        hub.join(HttpWebRtcSignalingRole.Browser, browserB)

        val result = hub.send(
            SignalingMessage(
                type = "answer",
                from = app,
                to = browserA,
                sdp = "v=0"
            )
        )

        assertTrue(result.accepted)
        assertEquals(listOf("answer"), hub.poll(browserA.id, 0).messages.map { it.type })
        assertTrue(hub.poll(browserB.id, 0).messages.none { it.type == "answer" })
    }

    @Test
    fun `browser leave notifies host but not other browsers`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browserA = SignalingDevice(id = "browser-a")
        val browserB = SignalingDevice(id = "browser-b")
        hub.join(HttpWebRtcSignalingRole.Host, app)
        hub.join(HttpWebRtcSignalingRole.Browser, browserA)
        hub.join(HttpWebRtcSignalingRole.Browser, browserB)
        val appCursor = hub.poll(app.id, 0).nextCursor

        hub.leave(browserA.id)

        assertEquals(listOf("peer-left"), hub.poll(app.id, appCursor).messages.map { it.type })
        assertTrue(hub.poll(browserB.id, 0).messages.none { it.type == "peer-left" })
    }
}
