package app.filemanager.service.webrtc

import app.filemanager.createSettings
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.path.buildDevicePathEntries
import app.filemanager.service.path.restoreDevicePathEntries
import app.filemanager.utils.SettingsUtils
import kotlin.test.assertContentEquals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    @Test
    fun deviceRpcEnvelopeRoundTrips() {
        SettingsUtils.init(createSettings())
        val envelope = WebRtcDeviceRpcEnvelope(
            requestId = "req-1",
            method = WebRtcDeviceRpcMethod.GetBookmarks,
            isResponse = true,
            authToken = "token-1",
            payload = byteArrayOf(1, 2, 3),
            errorMessage = "boom"
        )

        val decoded = decodeWebRtcDeviceRpcEnvelope(encodeWebRtcDeviceRpcEnvelope(envelope))

        assertEquals(envelope.requestId, decoded.requestId)
        assertEquals(envelope.method, decoded.method)
        assertEquals(envelope.isResponse, decoded.isResponse)
        assertEquals(envelope.authToken, decoded.authToken)
        assertEquals(envelope.errorMessage, decoded.errorMessage)
        assertContentEquals(envelope.payload, decoded.payload)
    }

    @Test
    fun restoreDevicePathEntriesRecoversAbsolutePaths() {
        val requestPath = "/tmp/demo"
        val entries = buildDevicePathEntries(
            requestPath = requestPath,
            localDeviceId = "peer-a",
            fileSimpleInfos = listOf(
                FileSimpleInfo(
                    name = "hello.txt",
                    isDirectory = false,
                    isHidden = false,
                    path = "$requestPath/hello.txt",
                    mineType = "text/plain",
                    size = 5L,
                    createdDate = 0L,
                    updatedDate = 0L,
                )
            )
        )

        val restored = restoreDevicePathEntries(requestPath, entries)

        assertEquals(1, restored.size)
        assertEquals(FileProtocol.Device, restored.single().protocol)
        assertEquals("peer-a", restored.single().protocolId)
        assertTrue(restored.single().path.endsWith("/hello.txt"))
    }
}
