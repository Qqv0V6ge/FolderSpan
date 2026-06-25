package app.filemanager.service.webrtc

import app.filemanager.service.webrtc.signaling.SignalingDevice
import app.filemanager.service.webrtc.signaling.SignalingIceCandidate
import app.filemanager.service.webrtc.signaling.SignalingMessage
import app.filemanager.service.webrtc.transfer.SpeedTracker
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class WebRtcSignalingTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun signalingMessageRoundTrip() {
        val message = SignalingMessage(
            type = "offer",
            roomId = "room-1",
            from = SignalingDevice(id = "local", name = "Local"),
            to = SignalingDevice(id = "remote"),
            sdp = "v=0...",
            candidate = SignalingIceCandidate(
                sdpMid = "0",
                sdpMLineIndex = 0,
                candidate = "candidate:1 1 UDP 2122252543 ..."
            ),
            ts = 1234567890L
        )

        val encoded = json.encodeToString(SignalingMessage.serializer(), message)
        val decoded = json.decodeFromString(SignalingMessage.serializer(), encoded)

        assertEquals(message.type, decoded.type)
        assertEquals(message.roomId, decoded.roomId)
        assertEquals(message.from?.id, decoded.from?.id)
        assertEquals(message.to?.id, decoded.to?.id)
        assertEquals(message.sdp, decoded.sdp)
        assertEquals(message.candidate?.candidate, decoded.candidate?.candidate)
        assertEquals(message.ts, decoded.ts)
    }

    @Test
    fun speedTrackerComputesRate() {
        var now = 0L
        val tracker = SpeedTracker { now }

        now = 1000L
        val speed1 = tracker.update(1024L)
        assertEquals(0L, speed1.instantBytesPerSec)
        assertEquals(0L, speed1.averageBytesPerSec)
        assertEquals(0L, speed1.elapsedMs)

        now = 1500L
        val speed2 = tracker.update(1536L)
        assertEquals(1024L, speed2.instantBytesPerSec)
        assertEquals(1024L, speed2.averageBytesPerSec)
        assertEquals(500L, speed2.elapsedMs)
    }
}
