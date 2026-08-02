package com.folderspan.service.webrtc.models

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebRtcPeerConnectionJvmSecurityTest {
    @Test
    fun rejectedInboundDataChannelIsReleasedImmediately() {
        var released = false

        val emitted = emitInboundDataChannelOrRelease(
            value = "channel",
            emit = { false },
            release = { released = true },
        )

        assertFalse(emitted)
        assertTrue(released)
    }

    @Test
    fun acceptedInboundDataChannelIsNotReleased() {
        var released = false

        val emitted = emitInboundDataChannelOrRelease(
            value = "channel",
            emit = { true },
            release = { released = true },
        )

        assertTrue(emitted)
        assertFalse(released)
    }
}
