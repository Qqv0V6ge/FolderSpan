package com.folderspan.service.webrtc

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.service.webrtc.signaling.applyWebRtcSignalingFrameLimit
import com.folderspan.service.webrtc.signaling.decodeWebRtcSignalingMessageWithinBudget
import com.folderspan.service.webrtc.signaling.WebRtcSignalingClient
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WebRtcSignalingClientSecurityTest {
    @Test
    fun signalingClientRejectsPlaintextWebSocketAtFinalSink() {
        assertFailsWith<IllegalArgumentException> {
            WebRtcSignalingClient("ws://example.com/ws")
        }
    }

    @Test
    fun webSocketFrameLimitUsesTheSharedNetworkResponseBudget() {
        val config = WebSockets.Config()

        config.applyWebRtcSignalingFrameLimit()

        assertEquals(
            NetworkSecurityDefaults.networkWork.maxResponseBytes,
            config.maxFrameSize,
        )
        assertTrue(config.maxFrameSize < Int.MAX_VALUE.toLong())
    }

    @Test
    fun webSocketFrameLimitRejectsNonPositiveBudgets() {
        val config = WebSockets.Config()

        assertFailsWith<IllegalArgumentException> {
            config.applyWebRtcSignalingFrameLimit(maxFrameBytes = 0L)
        }
    }

    @Test
    fun webSocketMessageDecodeRejectsExcessiveJsonDepth() {
        val nestedValue = "[".repeat(NetworkSecurityDefaults.MAX_JSON_DEPTH + 1) +
            "null" +
            "]".repeat(NetworkSecurityDefaults.MAX_JSON_DEPTH + 1)
        val payload = """{"type":"joined","ignored":$nestedValue}"""

        assertFailsWith<SecurityBoundaryException> {
            Json { ignoreUnknownKeys = true }
                .decodeWebRtcSignalingMessageWithinBudget(payload)
        }
    }
}
