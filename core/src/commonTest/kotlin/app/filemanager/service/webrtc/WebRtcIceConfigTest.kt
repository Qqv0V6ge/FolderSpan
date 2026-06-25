package app.filemanager.service.webrtc

import app.filemanager.service.webrtc.models.*
import kotlin.test.Test
import kotlin.test.assertEquals

class WebRtcIceConfigTest {
    @Test
    fun `buildWebRtcIceServers uses ip defaults`() {
        val servers = buildWebRtcIceServers()

        assertEquals(
            listOf(
                WebRtcIceServerConfig(urls = listOf(DEFAULT_WEBRTC_STUN_URL)),
                WebRtcIceServerConfig(
                    urls = listOf(DEFAULT_WEBRTC_TURN_URL),
                    username = DEFAULT_WEBRTC_TURN_USERNAME,
                    password = DEFAULT_WEBRTC_TURN_PASSWORD
                )
            ),
            servers
        )
    }

    @Test
    fun `buildWebRtcIceServers skips blank urls and keeps turn credentials`() {
        val servers = buildWebRtcIceServers(
            stunUrl = " ",
            turnUrl = "turn:119.91.209.238:3478",
            turnUsername = "user",
            turnPassword = "secret"
        )

        assertEquals(
            listOf(
                WebRtcIceServerConfig(
                    urls = listOf("turn:119.91.209.238:3478"),
                    username = "user",
                    password = "secret"
                )
            ),
            servers
        )
    }

    @Test
    fun `buildWebRtcIceServerAttempts removes credentialless turn before stun only fallback`() {
        val servers = listOf(
            WebRtcIceServerConfig(urls = listOf("stun:119.91.209.238:3478")),
            WebRtcIceServerConfig(urls = listOf("turn:119.91.209.238:3478"))
        )

        assertEquals(
            listOf(
                WebRtcIceServerAttempt(
                    label = "configured",
                    iceServers = servers
                ),
                WebRtcIceServerAttempt(
                    label = "without-credentialless-turn",
                    iceServers = listOf(
                        WebRtcIceServerConfig(urls = listOf("stun:119.91.209.238:3478"))
                    )
                ),
                WebRtcIceServerAttempt(
                    label = "no-ice-servers",
                    iceServers = emptyList()
                )
            ),
            buildWebRtcIceServerAttempts(servers)
        )
    }

    @Test
    fun `buildWebRtcIceServers fills default turn credentials when blank`() {
        val servers = buildWebRtcIceServers(
            stunUrl = " ",
            turnUrl = "turn:119.91.209.238:3478",
            turnUsername = " ",
            turnPassword = ""
        )

        assertEquals(
            listOf(
                WebRtcIceServerConfig(
                    urls = listOf("turn:119.91.209.238:3478"),
                    username = DEFAULT_WEBRTC_TURN_USERNAME,
                    password = DEFAULT_WEBRTC_TURN_PASSWORD
                )
            ),
            servers
        )
    }
}
