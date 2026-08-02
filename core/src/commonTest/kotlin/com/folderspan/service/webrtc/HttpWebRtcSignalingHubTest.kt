package com.folderspan.service.webrtc

import com.folderspan.service.webrtc.signaling.HttpWebRtcSignalingHub
import com.folderspan.service.webrtc.signaling.HttpWebRtcSignalingRole
import com.folderspan.service.webrtc.signaling.SignalingDevice
import com.folderspan.service.webrtc.signaling.SignalingMessage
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

        val hostJoin = hub.registerHost(app)
        val browserAJoin = hub.join(HttpWebRtcSignalingRole.Browser, browserA)
        hub.join(HttpWebRtcSignalingRole.Browser, browserB)

        assertEquals(emptyList(), hostJoin.peers)
        assertEquals(listOf(app), browserAJoin.peers)
        assertEquals(
            listOf("browser-a", "browser-b"),
            hub.poll(app.id, hostJoin.clientToken, 0).messages.mapNotNull { it.from?.id }
        )
        assertTrue(hub.poll(browserA.id, browserAJoin.clientToken, 0).messages.none { it.from?.id == browserB.id })
    }

    @Test
    fun `browser joins are capped to avoid unbounded peer growth`() {
        val hub = HttpWebRtcSignalingHub()
        hub.registerHost(SignalingDevice(id = "app"))

        val accepted = (1..32).map { index ->
            hub.join(HttpWebRtcSignalingRole.Browser, SignalingDevice(id = "browser-$index"))
        }
        val rejected = hub.join(HttpWebRtcSignalingRole.Browser, SignalingDevice(id = "browser-over-limit"))

        assertTrue(accepted.all { response -> response.code == null })
        assertEquals("PEER_LIMIT_EXCEEDED", rejected.code)
    }

    @Test
    fun `one network source cannot consume the global browser pool`() {
        val hub = HttpWebRtcSignalingHub()
        hub.registerHost(SignalingDevice(id = "app"))

        val accepted = (1..4).map { index ->
            hub.join(
                role = HttpWebRtcSignalingRole.Browser,
                device = SignalingDevice(id = "same-source-browser-$index"),
                requestSource = "192.0.2.10",
            )
        }
        val rejected = hub.join(
            role = HttpWebRtcSignalingRole.Browser,
            device = SignalingDevice(id = "same-source-browser-over-limit"),
            requestSource = "192.0.2.10",
        )

        assertTrue(accepted.all { response -> response.code == null })
        assertEquals("SOURCE_PEER_LIMIT_EXCEEDED", rejected.code)
    }

    @Test
    fun `polling cannot keep an unapproved browser allocation alive`() {
        var now = 1_000L
        val hub = HttpWebRtcSignalingHub(clockMs = { now })
        val browser = SignalingDevice(id = "unapproved-browser")
        val first = hub.join(
            role = HttpWebRtcSignalingRole.Browser,
            device = browser,
            requestSource = "192.0.2.20",
        )

        now += 20_000L
        hub.poll(browser.id, first.clientToken, 0L)
        now += 10_001L

        assertTrue(hub.poll(browser.id, first.clientToken, 0L).messages.isEmpty())
        val replacement = hub.join(
            role = HttpWebRtcSignalingRole.Browser,
            device = browser,
            requestSource = "192.0.2.20",
        )
        assertEquals(null, replacement.code)
        assertFalse(first.clientToken == replacement.clientToken)
    }

    @Test
    fun `send throttles a browser that floods host signaling`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browser = SignalingDevice(id = "browser")
        hub.registerHost(app)
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)

        val accepted = (1..32).map { index ->
            hub.send(
                clientId = browser.id,
                clientToken = browserJoin.clientToken,
                message = SignalingMessage(
                    type = "connect-request",
                    requestId = "request-${index.toString().padStart(24, '0')}",
                    from = browser,
                    to = app,
                )
            )
        }
        val rejected = hub.send(
            clientId = browser.id,
            clientToken = browserJoin.clientToken,
            message = SignalingMessage(
                type = "connect-request",
                requestId = "request-over-rate-limit-000000",
                from = browser,
                to = app,
            )
        )

        assertTrue(accepted.all { response -> response.accepted })
        assertFalse(rejected.accepted)
        assertEquals("RATE_LIMITED", rejected.code)
    }

    @Test
    fun `oversized device and message fields are rejected`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browser = SignalingDevice(id = "browser")
        val longName = "x".repeat(257)
        val longSdp = "v".repeat(16 * 1024 + 1)
        val hostJoin = hub.registerHost(app)

        val invalidJoin = hub.join(
            HttpWebRtcSignalingRole.Browser,
            SignalingDevice(id = "oversized-browser", name = longName)
        )
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)
        val invalidSend = hub.send(
            clientId = browser.id,
            clientToken = browserJoin.clientToken,
            message = SignalingMessage(type = "offer", from = browser, to = app, sdp = longSdp)
        )

        assertTrue(hostJoin.clientToken.isNotBlank())
        assertEquals("INVALID_DEVICE", invalidJoin.code)
        assertFalse(invalidSend.accepted)
        assertEquals("INVALID_MESSAGE", invalidSend.code)
    }

    @Test
    fun `joining new host replaces previous host`() {
        val hub = HttpWebRtcSignalingHub()
        val oldApp = SignalingDevice(id = "app-old", name = "Old Desktop")
        val newApp = SignalingDevice(id = "app-new", name = "New Desktop")
        val browser = SignalingDevice(id = "browser", name = "Browser")

        val oldJoin = hub.registerHost(oldApp)
        val newJoin = hub.registerHost(newApp)
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)

        assertEquals(listOf(newApp), browserJoin.peers)
        assertFalse(oldJoin.sessionId == newJoin.sessionId)
        assertFalse(
            hub.send(
                clientId = oldApp.id,
                clientToken = oldJoin.clientToken,
                SignalingMessage(type = "connect-approved", from = oldApp, to = browser),
            ).accepted,
        )
    }

    @Test
    fun `discover host returns app without joining browser`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(
            id = "app",
            name = "Desktop",
            pathSeparator = "/",
            host = "192.168.1.10",
            port = 12040,
            type = "JVM",
            connectType = "Connect"
        )

        val hostJoin = hub.registerHost(app)
        val discovered = hub.discoverHost()

        assertEquals(
            SignalingDevice(id = "app", name = "Desktop", pathSeparator = "/", type = "JVM"),
            discovered.host
        )
        assertTrue(hub.poll(app.id, hostJoin.clientToken, 0).messages.isEmpty())
    }

    @Test
    fun `external join cannot register host role`() {
        val hub = HttpWebRtcSignalingHub()
        val result = hub.join(HttpWebRtcSignalingRole.Host, SignalingDevice(id = "fake-host"))

        assertEquals("HOST_JOIN_FORBIDDEN", result.code)
        assertEquals(null, hub.discoverHost().host)
    }

    @Test
    fun `browser join cannot reuse an existing peer id`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app", name = "Desktop")
        val browser = SignalingDevice(id = "browser")
        val hostJoin = hub.registerHost(app)
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)

        val hostCollision = hub.join(HttpWebRtcSignalingRole.Browser, SignalingDevice(id = app.id, name = "Fake Host"))
        val browserCollision = hub.join(HttpWebRtcSignalingRole.Browser, SignalingDevice(id = browser.id, name = "Imposter"))

        assertEquals("DEVICE_ALREADY_JOINED", hostCollision.code)
        assertEquals("DEVICE_ALREADY_JOINED", browserCollision.code)
        assertTrue(hostCollision.clientToken.isBlank())
        assertTrue(browserCollision.clientToken.isBlank())
        assertEquals(SignalingDevice(id = app.id, name = app.name), hub.discoverHost().host)
        assertTrue(hub.poll(app.id, hostJoin.clientToken, 0).messages.mapNotNull { it.from?.id }.contains(browser.id))
        assertTrue(hub.poll(browser.id, browserJoin.clientToken, 0).messages.none { it.from?.id == app.id })
    }

    @Test
    fun `poll and leave require matching client token`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browser = SignalingDevice(id = "browser")
        val hostJoin = hub.registerHost(app)
        hub.join(HttpWebRtcSignalingRole.Browser, browser)

        assertTrue(hub.poll(app.id, "bad-token", 0).messages.isEmpty())
        assertFalse(hub.leave(app.id, "bad-token").accepted)
        assertEquals(SignalingDevice(id = app.id), hub.discoverHost().host)
        assertTrue(hub.leave(app.id, hostJoin.clientToken).accepted)
        assertEquals(null, hub.discoverHost().host)
    }

    @Test
    fun `send requires matching client id and token`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browser = SignalingDevice(id = "browser")
        val hostJoin = hub.registerHost(app)
        hub.join(HttpWebRtcSignalingRole.Browser, browser)

        val forged = hub.send(
            clientId = app.id,
            clientToken = "bad-token",
            message = SignalingMessage(
                type = "answer",
                from = app,
                to = browser,
                sdp = "v=0"
            )
        )
        val mismatch = hub.send(
            clientId = browser.id,
            clientToken = hostJoin.clientToken,
            message = SignalingMessage(
                type = "answer",
                from = app,
                to = browser,
                sdp = "v=0"
            )
        )

        assertFalse(forged.accepted)
        assertEquals("UNAUTHORIZED", forged.code)
        assertFalse(mismatch.accepted)
        assertEquals("CLIENT_MISMATCH", mismatch.code)
    }

    @Test
    fun `send canonicalizes authenticated endpoints and rejects whitespace aliases`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app", name = "Canonical Host")
        val browser = SignalingDevice(id = "browser", name = "Canonical Browser")
        val hostJoin = hub.registerHost(app)
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)
        val requestId = "canonical-sender-request-000001"

        assertTrue(
            hub.send(
                clientId = browser.id,
                clientToken = browserJoin.clientToken,
                message = SignalingMessage(
                    type = "connect-request",
                    requestId = requestId,
                    from = SignalingDevice(id = browser.id, name = "Forged Browser"),
                    to = SignalingDevice(id = app.id, name = "Forged Host"),
                ),
            ).accepted,
        )
        val delivered = hub.poll(app.id, hostJoin.clientToken, 0L).messages.single { message ->
            message.type == "connect-request" && message.requestId == requestId
        }
        assertEquals(browser, delivered.from)
        assertEquals(app, delivered.to)
        assertEquals(browserJoin.sessionId, delivered.senderSessionId)

        val senderAlias = hub.send(
            clientId = browser.id,
            clientToken = browserJoin.clientToken,
            message = SignalingMessage(
                type = "connect-request",
                requestId = "canonical-sender-request-000002",
                from = SignalingDevice(id = " browser "),
                to = app,
            ),
        )
        assertFalse(senderAlias.accepted)
        assertEquals("CLIENT_MISMATCH", senderAlias.code)

        val targetAlias = hub.send(
            clientId = browser.id,
            clientToken = browserJoin.clientToken,
            message = SignalingMessage(
                type = "connect-request",
                requestId = "canonical-sender-request-000003",
                from = browser,
                to = SignalingDevice(id = " app "),
            ),
        )
        assertFalse(targetAlias.accepted)
        assertEquals("INVALID_TARGET", targetAlias.code)
    }

    @Test
    fun `browser cannot send signaling to another browser`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browserA = SignalingDevice(id = "browser-a")
        val browserB = SignalingDevice(id = "browser-b")
        hub.registerHost(app)
        val browserAJoin = hub.join(HttpWebRtcSignalingRole.Browser, browserA)
        hub.join(HttpWebRtcSignalingRole.Browser, browserB)

        val result = hub.send(
            clientId = browserA.id,
            clientToken = browserAJoin.clientToken,
            SignalingMessage(
                type = "offer",
                from = browserA,
                to = browserB,
                sdp = "v=0"
            )
        )

        assertFalse(result.accepted)
        assertEquals("PEER_NOT_ALLOWED", result.code)
        assertTrue(hub.poll(browserB.id, "bad-token", 0).messages.none { it.type == "offer" })
    }

    @Test
    fun `browser cannot approve itself through the host route`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browser = SignalingDevice(id = "browser")
        hub.registerHost(app)
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)

        val result = hub.send(
            clientId = browser.id,
            clientToken = browserJoin.clientToken,
            SignalingMessage(
                type = "connect-approved",
                from = browser,
                to = app,
            ),
        )

        assertFalse(result.accepted)
        assertEquals("SIGNAL_STATE_NOT_ALLOWED", result.code)
    }

    @Test
    fun `reused browser device id cannot replay departed session events`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browser = SignalingDevice(id = "browser")
        val hostJoin = hub.registerHost(app)
        val firstJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)
        val requestId = "replay-request-0000000000000001"
        assertTrue(
            hub.send(
                clientId = browser.id,
                clientToken = firstJoin.clientToken,
                SignalingMessage(
                    type = "connect-request",
                    requestId = requestId,
                    from = browser,
                    to = app,
                ),
            ).accepted,
        )
        assertTrue(
            hub.send(
                clientId = app.id,
                clientToken = hostJoin.clientToken,
                SignalingMessage(
                    type = "connect-approved",
                    requestId = requestId,
                    from = app,
                    to = browser,
                ),
            ).accepted,
        )

        assertTrue(hub.leave(browser.id, firstJoin.clientToken).accepted)
        val replacementJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)

        assertFalse(firstJoin.clientToken == replacementJoin.clientToken)
        assertFalse(firstJoin.sessionId == replacementJoin.sessionId)
        assertTrue(
            hub.poll(browser.id, replacementJoin.clientToken, 0).messages.none { message ->
                message.type == "connect-approved" && message.requestId == requestId
            },
        )
    }

    @Test
    fun `http hub stamps authoritative sender session and rotates it after device id reuse`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browser = SignalingDevice(id = "browser")
        val hostJoin = hub.registerHost(app)
        val firstJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)
        val firstRequestId = "sender-session-request-000001"

        assertTrue(
            hub.send(
                clientId = browser.id,
                clientToken = firstJoin.clientToken,
                SignalingMessage(
                    type = "connect-request",
                    requestId = firstRequestId,
                    senderSessionId = "client-spoofed-session-000001",
                    from = browser,
                    to = app,
                ),
            ).accepted,
        )
        val firstPoll = hub.poll(app.id, hostJoin.clientToken, 0L)
        assertEquals(
            firstJoin.sessionId,
            firstPoll.messages.single { message ->
                message.type == "connect-request" && message.requestId == firstRequestId
            }.senderSessionId,
        )

        assertTrue(hub.leave(browser.id, firstJoin.clientToken).accepted)
        val replacementJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)
        val replacementRequestId = "sender-session-request-000002"
        assertTrue(
            hub.send(
                clientId = browser.id,
                clientToken = replacementJoin.clientToken,
                SignalingMessage(
                    type = "connect-request",
                    requestId = replacementRequestId,
                    senderSessionId = firstJoin.sessionId,
                    from = browser,
                    to = app,
                ),
            ).accepted,
        )
        val replacementPoll = hub.poll(app.id, hostJoin.clientToken, firstPoll.nextCursor)
        val deliveredReplacement = replacementPoll.messages.single { message ->
            message.type == "connect-request" && message.requestId == replacementRequestId
        }

        assertFalse(firstJoin.sessionId == replacementJoin.sessionId)
        assertEquals(replacementJoin.sessionId, deliveredReplacement.senderSessionId)
    }

    @Test
    fun `expired sessions and stop purge tokens events and approvals`() {
        var now = 1_000L
        val hub = HttpWebRtcSignalingHub(clockMs = { now })
        val app = SignalingDevice(id = "app")
        val browser = SignalingDevice(id = "browser")
        val hostJoin = hub.registerHost(app)
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)
        val requestId = "timeout-request-000000000000001"

        assertTrue(
            hub.send(
                browser.id,
                browserJoin.clientToken,
                SignalingMessage(
                    type = "connect-request",
                    requestId = requestId,
                    from = browser,
                    to = app,
                ),
            ).accepted,
        )

        now += 2 * 60_000L + 1L
        assertEquals(null, hub.discoverHost().host)
        assertTrue(hub.poll(browser.id, browserJoin.clientToken, 0).messages.isEmpty())
        assertFalse(
            hub.send(
                app.id,
                hostJoin.clientToken,
                SignalingMessage(
                    type = "connect-approved",
                    requestId = requestId,
                    from = app,
                    to = browser,
                ),
            ).accepted,
        )

        val replacementHost = hub.registerHost(app)
        val replacementBrowser = hub.join(HttpWebRtcSignalingRole.Browser, browser)
        hub.stop()
        assertEquals(null, hub.discoverHost().host)
        assertTrue(hub.poll(browser.id, replacementBrowser.clientToken, 0).messages.isEmpty())
        assertFalse(
            hub.send(
                app.id,
                replacementHost.clientToken,
                SignalingMessage(type = "answer", from = app, to = browser, sdp = "v=0"),
            ).accepted,
        )
    }

    @Test
    fun `app routes signaling to the selected browser only`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browserA = SignalingDevice(id = "browser-a")
        val browserB = SignalingDevice(id = "browser-b")
        val hostJoin = hub.registerHost(app)
        val browserAJoin = hub.join(HttpWebRtcSignalingRole.Browser, browserA)
        val browserBJoin = hub.join(HttpWebRtcSignalingRole.Browser, browserB)
        val requestId = "selected-browser-00000000000001"
        assertTrue(
            hub.send(
                clientId = browserA.id,
                clientToken = browserAJoin.clientToken,
                SignalingMessage(
                    type = "connect-request",
                    requestId = requestId,
                    from = browserA,
                    to = app,
                ),
            ).accepted,
        )
        assertTrue(
            hub.send(
                clientId = app.id,
                clientToken = hostJoin.clientToken,
                SignalingMessage(
                    type = "connect-approved",
                    requestId = requestId,
                    from = app,
                    to = browserA,
                ),
            ).accepted,
        )
        val browserACursor = hub.poll(browserA.id, browserAJoin.clientToken, 0).nextCursor

        val result = hub.send(
            clientId = app.id,
            clientToken = hostJoin.clientToken,
            SignalingMessage(
                type = "answer",
                from = app,
                to = browserA,
                sdp = "v=0"
            )
        )

        assertTrue(result.accepted)
        assertEquals(
            listOf("answer"),
            hub.poll(browserA.id, browserAJoin.clientToken, browserACursor).messages.map { it.type },
        )
        assertTrue(hub.poll(browserB.id, browserBJoin.clientToken, 0).messages.none { it.type == "answer" })
    }

    @Test
    fun `browser leave notifies host but not other browsers`() {
        val hub = HttpWebRtcSignalingHub()
        val app = SignalingDevice(id = "app")
        val browserA = SignalingDevice(id = "browser-a")
        val browserB = SignalingDevice(id = "browser-b")
        val hostJoin = hub.registerHost(app)
        val browserAJoin = hub.join(HttpWebRtcSignalingRole.Browser, browserA)
        hub.join(HttpWebRtcSignalingRole.Browser, browserB)
        val appCursor = hub.poll(app.id, hostJoin.clientToken, 0).nextCursor

        hub.leave(browserA.id, browserAJoin.clientToken)

        assertEquals(listOf("peer-left"), hub.poll(app.id, hostJoin.clientToken, appCursor).messages.map { it.type })
        assertTrue(hub.poll(browserB.id, "bad-token", 0).messages.none { it.type == "peer-left" })
    }

    @Test
    fun `host replacement notifies browsers with retired authoritative session`() {
        val hub = HttpWebRtcSignalingHub()
        val oldHost = SignalingDevice(id = "host-old", name = "Old Host")
        val newHost = SignalingDevice(id = "host-new", name = "New Host")
        val browser = SignalingDevice(id = "browser")
        val oldJoin = hub.registerHost(oldHost)
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)
        val cursor = hub.poll(browser.id, browserJoin.clientToken, 0L).nextCursor

        val newJoin = hub.registerHost(newHost)

        val messages = hub.poll(browser.id, browserJoin.clientToken, cursor).messages
        val left = messages.single { message -> message.type == "peer-left" }
        val joined = messages.single { message -> message.type == "peer-joined" }
        assertEquals(oldHost, left.from)
        assertEquals(oldJoin.sessionId, left.senderSessionId)
        assertEquals(newHost, joined.from)
        assertEquals(newJoin.sessionId, joined.senderSessionId)
    }

    @Test
    fun `host timeout notifies still active browser with retired authoritative session`() {
        var now = 1_000L
        val hub = HttpWebRtcSignalingHub(clockMs = { now })
        val host = SignalingDevice(id = "host")
        val browser = SignalingDevice(id = "browser")
        val hostJoin = hub.registerHost(host)
        val browserJoin = hub.join(HttpWebRtcSignalingRole.Browser, browser)
        val requestId = "host-timeout-request-000000001"
        assertTrue(
            hub.send(
                clientId = browser.id,
                clientToken = browserJoin.clientToken,
                message = SignalingMessage(
                    type = "connect-request",
                    requestId = requestId,
                    from = browser,
                    to = host,
                ),
            ).accepted,
        )
        assertTrue(
            hub.send(
                clientId = host.id,
                clientToken = hostJoin.clientToken,
                message = SignalingMessage(
                    type = "connect-approved",
                    requestId = requestId,
                    from = host,
                    to = browser,
                ),
            ).accepted,
        )

        now += 60_000L
        val cursor = hub.poll(browser.id, browserJoin.clientToken, 0L).nextCursor
        now += 60_001L

        val messages = hub.poll(browser.id, browserJoin.clientToken, cursor).messages
        val left = messages.single { message -> message.type == "peer-left" }
        assertEquals(host, left.from)
        assertEquals(hostJoin.sessionId, left.senderSessionId)
        assertEquals(null, hub.discoverHost().host)
    }
}
