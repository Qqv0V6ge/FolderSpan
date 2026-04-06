package app.filemanager.service.webrtc

import app.filemanager.createSettings
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.path.buildDevicePathEntries
import app.filemanager.service.path.restoreDevicePathEntries
import app.filemanager.utils.SettingsUtils
import kotlin.test.assertContentEquals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultiPeerWebRtcControllerTest {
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
    fun inboundConnectRequestKeepsApprovalForConnectedSession() {
        assertTrue(!shouldResetApprovalOnInboundConnectRequest(isConnected = true))
        assertTrue(shouldResetApprovalOnInboundConnectRequest(isConnected = false))
    }

    @Test
    fun connectApprovedDoesNotReconnectWhenOnlyAccessTokenWasRequested() {
        assertTrue(
            !shouldReconnectAfterConnectApproved(
                isConnected = true,
                hasPendingAccessTokenRequest = true
            )
        )
        assertTrue(
            shouldReconnectAfterConnectApproved(
                isConnected = false,
                hasPendingAccessTokenRequest = false
            )
        )
    }

    @Test
    fun connectRejectedDoesNotDisconnectExistingSessionWhenAccessTokenWasRequested() {
        assertTrue(
            !shouldDisconnectOnConnectRejected(
                isConnected = true,
                hasPendingAccessTokenRequest = true
            )
        )
        assertTrue(
            shouldDisconnectOnConnectRejected(
                isConnected = false,
                hasPendingAccessTokenRequest = false
            )
        )
    }

    @Test
    fun outboundConnectRequestReusesConnectedSession() {
        assertTrue(shouldReuseConnectedSessionForConnectRequest(isConnected = true))
        assertTrue(!shouldReuseConnectedSessionForConnectRequest(isConnected = false))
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
    fun fileStreamPayloadReadyEnvelopeRoundTrips() {
        SettingsUtils.init(createSettings())
        val envelope = WebRtcFileStreamControlEnvelope(
            type = WebRtcFileStreamControlType.PayloadReady,
            transferId = "transfer-1",
            success = true,
        )

        val decoded = decodeWebRtcFileStreamControlEnvelope(encodeWebRtcFileStreamControlEnvelope(envelope))

        assertEquals(envelope.type, decoded.type)
        assertEquals(envelope.transferId, decoded.transferId)
        assertEquals(envelope.success, decoded.success)
    }

    @Test
    fun fileStreamPayloadCompleteEnvelopeRoundTripsMissingRanges() {
        SettingsUtils.init(createSettings())
        val envelope = WebRtcFileStreamControlEnvelope(
            type = WebRtcFileStreamControlType.PayloadComplete,
            transferId = "transfer-2",
            success = false,
            missingRanges = listOf(
                WebRtcFileStreamMissingRange(startOffset = 0L, endOffsetExclusive = 16L),
                WebRtcFileStreamMissingRange(startOffset = 32L, endOffsetExclusive = 48L),
            )
        )

        val decoded = decodeWebRtcFileStreamControlEnvelope(encodeWebRtcFileStreamControlEnvelope(envelope))

        assertEquals(envelope.type, decoded.type)
        assertEquals(envelope.transferId, decoded.transferId)
        assertEquals(envelope.missingRanges, decoded.missingRanges)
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

    @Test
    fun normalizeWebRtcRemoteProtocolIdUsesActivePeerIdForFiles() {
        val info = FileSimpleInfo(
            name = "hello.txt",
            isDirectory = false,
            isHidden = false,
            path = "/tmp/hello.txt",
            mineType = "text/plain",
            size = 5L,
            createdDate = 0L,
            updatedDate = 0L,
            protocol = FileProtocol.Device,
            protocolId = "persistent-device-id"
        )

        val normalized = info.normalizeWebRtcRemoteProtocolId("legacy-local")

        assertEquals(FileProtocol.Device, normalized.protocol)
        assertEquals("legacy-local", normalized.protocolId)
    }

    @Test
    fun normalizeWebRtcRemoteProtocolIdUsesActivePeerIdForFileInfo() {
        val info = FileInfo(
            name = "hello.txt",
            isDirectory = false,
            isHidden = false,
            path = "/tmp/hello.txt",
            mineType = "text/plain",
            size = 5L,
            permissions = 0,
            user = "user",
            userGroup = "group",
            createdDate = 0L,
            updatedDate = 0L,
            protocol = FileProtocol.Device,
            protocolId = "persistent-device-id"
        )

        val normalized = info.normalizeWebRtcRemoteProtocolId("legacy-local")

        assertEquals(FileProtocol.Device, normalized.protocol)
        assertEquals("legacy-local", normalized.protocolId)
    }
}
