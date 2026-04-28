package app.filemanager.service.webrtc

import app.filemanager.createSettings
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.path.buildDevicePathEntries
import app.filemanager.service.path.restoreDevicePathEntries
import app.filemanager.service.webrtc.controller.MultiPeerWebRtcController
import app.filemanager.service.webrtc.controller.core.buildWebRtcTransferProgressId
import app.filemanager.service.webrtc.controller.core.chooseTransferTargetPeerId
import app.filemanager.service.webrtc.controller.core.normalizeWebRtcRemoteProtocolId
import app.filemanager.service.webrtc.controller.core.shouldDisconnectOnConnectRejected
import app.filemanager.service.webrtc.controller.core.shouldReconnectAfterConnectApproved
import app.filemanager.service.webrtc.controller.core.shouldResetApprovalOnInboundConnectRequest
import app.filemanager.service.webrtc.controller.core.shouldReuseConnectedSessionForConnectRequest
import app.filemanager.utils.SettingsUtils
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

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
    fun fileStreamControlActionMapsToExpectedResultType() {
        assertEquals(
            WebRtcFileStreamControlType.PauseTransferResult,
            WebRtcFileStreamTransferControlAction.Pause.toControlType().resultTypeForControl()
        )
        assertEquals(
            WebRtcFileStreamControlType.ResumeTransferResult,
            WebRtcFileStreamTransferControlAction.Resume.toControlType().resultTypeForControl()
        )
        assertEquals(
            WebRtcFileStreamControlType.CancelTransferResult,
            WebRtcFileStreamTransferControlAction.Cancel.toControlType().resultTypeForControl()
        )
    }

    @Test
    fun pauseAndResumeStreamTransferUpdateLocalSenderControlState() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val control = controller.registerFileStreamTransferControl(
                transferId = "transfer-pause",
                remoteId = "peer-a",
                direction = TransferDirection.Send,
                localSendsPayload = true,
            )

            val pauseResult = controller.pauseFileStreamTransfer("transfer-pause")
            assertTrue(pauseResult.isSuccess && pauseResult.getOrDefault(false))
            assertTrue(controller.isFileStreamTransferPaused(control))

            val resumeResult = controller.resumeFileStreamTransfer("transfer-pause")
            assertTrue(resumeResult.isSuccess && resumeResult.getOrDefault(false))
            assertFalse(controller.isFileStreamTransferPaused(control))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancelStreamTransferMarksControlAsCancelled() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val control = controller.registerFileStreamTransferControl(
                transferId = "transfer-cancel",
                remoteId = "peer-b",
                direction = TransferDirection.Receive,
                localSendsPayload = false,
            )

            val cancelResult = controller.cancelFileStreamTransfer("transfer-cancel", "用户取消传输")
            assertTrue(cancelResult.isSuccess && cancelResult.getOrDefault(false))

            val error = assertFailsWith<CancellationException> {
                controller.awaitFileStreamTransferRunning(control)
            }
            assertEquals("用户取消传输", error.message)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun awaitFileStreamDeferredResultReturnsFailureOnTimeout() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val result = controller.awaitFileStreamDeferredResult(
                deferred = CompletableDeferred(),
                timeoutMs = 1L,
                controlState = null,
            )

            assertTrue(result.isFailure)
            assertEquals("等待文件流控制超时", result.exceptionOrNull()?.message)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun disconnectCleanupCancelsMatchingTransferControls() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val control = controller.registerFileStreamTransferControl(
                transferId = "transfer-disconnect",
                remoteId = "peer-c",
                direction = TransferDirection.Send,
                localSendsPayload = true,
            )

            controller.failFileStreamTransferControlsForPeer("peer-c", "连接已关闭")

            val error = assertFailsWith<CancellationException> {
                controller.awaitFileStreamTransferRunning(control)
            }
            assertEquals("连接已关闭", error.message)
        } finally {
            scope.cancel()
        }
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
