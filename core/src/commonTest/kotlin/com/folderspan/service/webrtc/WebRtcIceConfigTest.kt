package com.folderspan.service.webrtc

import com.folderspan.service.webrtc.models.*
import kotlin.test.Test
import kotlin.test.assertEquals

class WebRtcIceConfigTest {
    @Test
    fun `buildWebRtcIceServers defaults to stun without shared turn credentials`() {
        val servers = buildWebRtcIceServers()

        assertEquals(
            listOf(
                WebRtcIceServerConfig(urls = listOf(DEFAULT_WEBRTC_STUN_URL))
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
    fun `buildWebRtcIceServers omits turn when credentials are blank`() {
        val servers = buildWebRtcIceServers(
            stunUrl = " ",
            turnUrl = "turn:119.91.209.238:3478",
            turnUsername = " ",
            turnPassword = ""
        )

        assertEquals(emptyList(), servers)
    }

    @Test
    fun `buildWebRtcIceServers omits turn when either credential is missing`() {
        assertEquals(
            emptyList(),
            buildWebRtcIceServers(
                stunUrl = "",
                turnUrl = "turn:119.91.209.238:3478",
                turnUsername = "user",
                turnPassword = ""
            )
        )
        assertEquals(
            emptyList(),
            buildWebRtcIceServers(
                stunUrl = "",
                turnUrl = "turn:119.91.209.238:3478",
                turnUsername = "",
                turnPassword = "secret"
            )
        )
    }
}
