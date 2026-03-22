package app.filemanager.service.webrtc

import kotlin.test.Test
import kotlin.test.assertEquals

class MultiPeerWebRtcTestControllerTest {
    @Test
    fun transferProgressIdIncludesPeerId() {
        assertEquals(
            "peer-a::transfer-1",
            buildWebRtcTransferProgressId(peerId = "peer-a", transferId = "transfer-1")
        )
    }

    @Test
    fun chooseTransferTargetPrefersConnectedPeer() {
        val selected = chooseTransferTargetPeerId(
            selectedPeerId = "peer-a",
            preferredPeerId = "peer-b",
            connectedPeerIds = setOf("peer-b", "peer-c"),
            availablePeerIds = setOf("peer-a", "peer-b", "peer-c")
        )

        assertEquals("peer-b", selected)
    }

    @Test
    fun chooseTransferTargetFallsBackToAvailablePeer() {
        val selected = chooseTransferTargetPeerId(
            selectedPeerId = null,
            preferredPeerId = "peer-z",
            connectedPeerIds = emptySet(),
            availablePeerIds = setOf("peer-b", "peer-a")
        )

        assertEquals("peer-a", selected)
    }
}
