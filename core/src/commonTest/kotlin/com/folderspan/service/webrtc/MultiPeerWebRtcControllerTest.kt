package com.folderspan.service.webrtc

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.normalizeWebRtcRemoteProtocolId
import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.path.buildDevicePathEntries
import com.folderspan.service.path.restoreDevicePathEntries
import com.folderspan.service.webrtc.controller.MultiPeerWebRtcController
import com.folderspan.service.webrtc.controller.WebRtcConnectRequestRejection
import com.folderspan.service.webrtc.controller.resolveWebRtcConnectRequestRejection
import com.folderspan.service.webrtc.controller.core.*
import com.folderspan.service.webrtc.download.WebRtcBrowserZipFileWriter
import com.folderspan.service.webrtc.download.WebRtcBrowserZipSession
import com.folderspan.service.webrtc.download.isAllowedWebRtcBrowserDownloadContext
import com.folderspan.service.webrtc.download.webRtcBrowserZipExpectedEntryCount
import com.folderspan.service.webrtc.models.*
import com.folderspan.service.webrtc.controller.rpc.MultiPeerWebRtcControllerDeviceRpc
import com.folderspan.service.webrtc.signaling.SignalingDevice
import com.folderspan.service.webrtc.signaling.SignalingMessage
import com.folderspan.service.webrtc.signaling.SignalingIceCandidate
import com.folderspan.service.webrtc.signaling.buildBrowserWebRtcConfig
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.test.createInMemorySettings
import com.folderspan.test.runSuspendTest
import com.folderspan.ui.state.main.resolveWebRtcApprovalTokenRotation
import com.folderspan.ui.state.main.shouldRevokeWebRtcApprovalToken
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.*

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
    fun rejectingRepeatedInboundRequestPreservesConnectedSessionAuthorization() {
        val connectedRejection = resolveWebRtcConnectRequestRejection(isConnected = true)

        assertSame(
            WebRtcConnectRequestRejection.RejectedPreservingConnectedSession,
            connectedRejection,
        )
        assertTrue(connectedRejection.wasRejected)
        assertFalse(connectedRejection.shouldRevokeAuthorization)

        val disconnectedRejection = resolveWebRtcConnectRequestRejection(isConnected = false)
        assertSame(
            WebRtcConnectRequestRejection.RejectedRevokingAuthorization,
            disconnectedRejection,
        )
        assertTrue(disconnectedRejection.wasRejected)
        assertTrue(disconnectedRejection.shouldRevokeAuthorization)

        assertFalse(WebRtcConnectRequestRejection.NotRejected.wasRejected)
        assertFalse(WebRtcConnectRequestRejection.NotRejected.shouldRevokeAuthorization)
    }

    @Test
    fun connectedRejectOnlyPreservesMatchingRemoteSignalingSession() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val signaling = RecordingSignalingClient()
        val controller = SignalingIdentityTestController(scope, signaling)
        try {
            val remoteId = "peer-a"
            val remoteSessionId = "remote-signaling-session-a-000001"
            val requestId = "same-session-request-000001"
            val channel = SignalingIdentityDataChannel()
            val originalSession = controller.attachAuthorizedConnectedPeer(
                remoteId = remoteId,
                remoteSessionId = remoteSessionId,
                authToken = "existing-access-token",
                channel = channel,
            )

            controller.receiveSignal(
                connectRequestSignal(
                    remoteId = remoteId,
                    remoteSessionId = remoteSessionId,
                    requestId = requestId,
                )
            )
            val requestOwner = controller.pendingConnectRequestOwner(remoteId)
            val rejection = controller.rejectConnectRequest(
                owner = requestOwner,
            )

            assertSame(
                WebRtcConnectRequestRejection.RejectedPreservingConnectedSession,
                rejection,
            )
            assertSame(originalSession, controller.session(remoteId))
            assertTrue(controller.isPeerSessionAuthorized(originalSession))
            assertTrue(controller.hasIssuedAccessToken(remoteId))
            assertEquals("existing-access-token", controller.consumeAccessTokenDelivery(remoteId))
            assertEquals(WebRtcDataChannelState.Open, channel.state)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun reusedDeviceIdCannotReplaceAnAuthorizedPeerSessionBeforeApproval() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = SignalingIdentityTestController(scope, RecordingSignalingClient())
        try {
            val remoteId = "peer-reused"
            val oldRemoteSessionId = "remote-signaling-session-old-0001"
            val newRemoteSessionId = "remote-signaling-session-new-0001"
            val replacementRequestId = "replacement-request-000001"
            val oldChannel = SignalingIdentityDataChannel()
            val oldSession = controller.attachAuthorizedConnectedPeer(
                remoteId = remoteId,
                remoteSessionId = oldRemoteSessionId,
                authToken = "old-access-token",
                channel = oldChannel,
            )

            controller.receiveSignal(
                connectRequestSignal(
                    remoteId = remoteId,
                    remoteSessionId = newRemoteSessionId,
                    requestId = replacementRequestId,
                )
            )

            assertSame(oldSession, controller.session(remoteId))
            assertEquals(oldRemoteSessionId, oldSession.remoteSignalingSessionId)
            assertTrue(controller.isPeerSessionAuthorized(oldSession))
            assertTrue(controller.hasIssuedAccessToken(remoteId))
            assertEquals(WebRtcDataChannelState.Open, oldChannel.state)
            assertFalse(controller.hasPendingConnectRequest(remoteId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun outgoingSignalingLeavesSenderSessionForServerAuthoritativeStamping() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val signaling = RecordingSignalingClient()
        val controller = SignalingIdentityTestController(scope, signaling)
        try {
            controller.sendTestSignal(
                SignalingMessage(
                    type = "connect-request",
                    senderSessionId = "caller-controlled-session-id",
                    from = SignalingDevice(id = "local"),
                    to = SignalingDevice(id = "remote"),
                )
            )

            assertEquals(
                null,
                signaling.sent.single().senderSessionId,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun wssJoinCanBeSentBeforeServerAssignsSessionAndNeverSelfStamps() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val signaling = RecordingSignalingClient()
        val controller = SignalingIdentityTestController(scope, signaling)
        try {
            controller.clearActiveSignalingSession()

            controller.sendTestSignal(
                SignalingMessage(
                    type = "join",
                    roomId = SignalingIdentityTestController.ROOM_ID,
                    senderSessionId = "caller-controlled-session-id",
                    from = SignalingDevice(id = "local"),
                )
            )

            assertEquals(1, signaling.sent.size)
            assertNull(signaling.sent.single().senderSessionId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun wssRejectsSignalsUntilJoinedCarriesStableServerAssignedSession() {
        val scope = CoroutineScope(SupervisorJob())
        val controller = SignalingIdentityTestController(scope, RecordingSignalingClient())
        try {
            controller.clearActiveSignalingSession()
            assertFalse(
                controller.acceptWssMessage(
                    SignalingMessage(
                        type = "offer",
                        roomId = SignalingIdentityTestController.ROOM_ID,
                        senderSessionId = "remote-signaling-session-000001",
                        from = SignalingDevice(id = "remote"),
                    )
                )
            )
            assertFalse(
                controller.acceptWssMessage(
                    SignalingMessage(
                        type = "joined",
                        roomId = SignalingIdentityTestController.ROOM_ID,
                        from = SignalingDevice(id = "local"),
                    )
                )
            )
            assertFalse(
                controller.acceptWssMessage(
                    SignalingMessage(
                        type = "joined",
                        roomId = SignalingIdentityTestController.ROOM_ID,
                        senderSessionId = "server-assigned-session-id-000000",
                        from = SignalingDevice(id = "other-local"),
                    )
                )
            )

            val assignedSessionId = "server-assigned-session-id-000001"
            assertTrue(
                controller.acceptWssMessage(
                    SignalingMessage(
                        type = "joined",
                        roomId = SignalingIdentityTestController.ROOM_ID,
                        senderSessionId = assignedSessionId,
                        from = SignalingDevice(id = "local"),
                    )
                )
            )
            assertEquals(assignedSessionId, controller.activeSessionId())
            assertTrue(
                controller.acceptWssMessage(
                    SignalingMessage(
                        type = "connect-request",
                        roomId = SignalingIdentityTestController.ROOM_ID,
                        senderSessionId = "remote-signaling-session-000001",
                        from = SignalingDevice(id = "remote"),
                    )
                )
            )
            assertFalse(
                controller.acceptWssMessage(
                    SignalingMessage(
                        type = "joined",
                        roomId = SignalingIdentityTestController.ROOM_ID,
                        senderSessionId = "server-assigned-session-id-000002",
                        from = SignalingDevice(id = "local"),
                    )
                )
            )
            assertEquals(assignedSessionId, controller.activeSessionId())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun peerLeftRequiresExactCurrentRemoteSignalingSession() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = SignalingIdentityTestController(scope, RecordingSignalingClient())
        try {
            val remoteId = "peer-left-owner"
            val remoteSessionId = "remote-signaling-session-left-0001"
            val channel = SignalingIdentityDataChannel()
            val original = controller.attachAuthorizedConnectedPeer(
                remoteId = remoteId,
                remoteSessionId = remoteSessionId,
                authToken = "existing-access-token",
                channel = channel,
            )
            fun peerLeft(senderSessionId: String?) = SignalingMessage(
                type = "peer-left",
                roomId = SignalingIdentityTestController.ROOM_ID,
                senderSessionId = senderSessionId,
                from = SignalingDevice(id = remoteId),
            )

            controller.receiveSignal(peerLeft(senderSessionId = null))
            controller.receiveSignal(peerLeft(senderSessionId = "too-short"))
            controller.receiveSignal(peerLeft(senderSessionId = " $remoteSessionId "))
            controller.receiveSignal(
                peerLeft(senderSessionId = "stale-remote-signaling-session-0001")
            )

            assertSame(original, controller.session(remoteId))
            assertTrue(controller.isPeerSessionAuthorized(original))
            assertEquals(WebRtcDataChannelState.Open, channel.state)

            controller.receiveSignal(peerLeft(senderSessionId = remoteSessionId))

            assertNull(controller.session(remoteId))
            assertEquals(WebRtcDataChannelState.Closed, channel.state)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun outboundConnectRequestReusesConnectedSession() {
        assertTrue(shouldReuseConnectedSessionForConnectRequest(isConnected = true))
        assertTrue(!shouldReuseConnectedSessionForConnectRequest(isConnected = false))
    }

    @Test
    fun peerAccessTokenDeliveryCanOnlyBeConsumedOnce() {
        val deliveries = WebRtcPeerAccessTokenDeliveryStore()

        assertTrue(deliveries.issue("peer-a", "test-access-token"))
        assertEquals("test-access-token", deliveries.consume("peer-a"))
        assertNull(deliveries.consume("peer-a"))
        assertFalse(deliveries.issue("peer-a", ""))
    }

    @Test
    fun sessionBoundAccessTokenRejectsCrossPeerAndCrossSessionReplay() {
        val binding = WebRtcSessionBoundAccessToken(
            remoteId = "peer-a",
            signalingSessionId = "session-a",
            token = "secret-token",
        )

        assertTrue(
            matchesWebRtcSessionBoundAccessToken(
                binding = binding,
                remoteId = "peer-a",
                signalingSessionId = "session-a",
                presentedToken = "secret-token",
            )
        )
        assertFalse(
            matchesWebRtcSessionBoundAccessToken(
                binding = binding,
                remoteId = "peer-b",
                signalingSessionId = "session-a",
                presentedToken = "secret-token",
            )
        )
        assertFalse(
            matchesWebRtcSessionBoundAccessToken(
                binding = binding,
                remoteId = "peer-a",
                signalingSessionId = "session-b",
                presentedToken = "secret-token",
            )
        )
        assertFalse(
            matchesWebRtcSessionBoundAccessToken(
                binding = binding,
                remoteId = "peer-a",
                signalingSessionId = "session-a",
                presentedToken = "other-token",
            )
        )
    }

    @Test
    fun transferOwnerIncludesPeerAndConnectionGeneration() {
        assertTrue(matchesWebRtcTransferOwner("peer-a", 3, "peer-a", 3))
        assertFalse(matchesWebRtcTransferOwner("peer-a", 3, "peer-b", 3))
        assertFalse(matchesWebRtcTransferOwner("peer-a", 3, "peer-a", 4))
    }

    @Test
    fun webRtcApprovalTokenSurvivesInitialIdleButRevokesOnTerminalFailure() {
        assertFalse(shouldRevokeWebRtcApprovalToken(WebRtcConnectionStatus.Idle))
        assertFalse(shouldRevokeWebRtcApprovalToken(WebRtcConnectionStatus.Connecting))
        assertFalse(shouldRevokeWebRtcApprovalToken(WebRtcConnectionStatus.Connected))
        assertTrue(shouldRevokeWebRtcApprovalToken(WebRtcConnectionStatus.Disconnected))
        assertTrue(shouldRevokeWebRtcApprovalToken(WebRtcConnectionStatus.Error))
    }

    @Test
    fun failedReapprovalKeepsPreviousTokenAndSuccessfulReapprovalRotatesIt() {
        val rolledBack = resolveWebRtcApprovalTokenRotation(
            previousToken = "previous-token",
            preparedToken = "prepared-token",
            approved = false,
        )
        assertEquals("previous-token", rolledBack.activeToken)
        assertEquals(setOf("prepared-token"), rolledBack.tokensToRevoke)

        val committed = resolveWebRtcApprovalTokenRotation(
            previousToken = "previous-token",
            preparedToken = "prepared-token",
            approved = true,
        )
        assertEquals("prepared-token", committed.activeToken)
        assertEquals(setOf("previous-token"), committed.tokensToRevoke)
    }

    @Test
    fun connectApprovedSignalingModelHasNoBearerField() {
        val encoded = Json.encodeToString(
            SignalingMessage(
                type = "connect-approved",
                requestId = "request-1",
                from = SignalingDevice(id = "host"),
                to = SignalingDevice(id = "peer"),
            ),
        )

        assertFalse("authToken" in encoded)
    }

    @Test
    fun peerConnectionAndIceBudgetsRejectResourceFlooding() {
        assertTrue(canAllocatePeerConnection(activeConnections = 31, limit = 32))
        assertFalse(canAllocatePeerConnection(activeConnections = 32, limit = 32))
        assertTrue(shouldRetainRemoteIceCandidate(currentCount = 255, limit = 256))
        assertFalse(shouldRetainRemoteIceCandidate(currentCount = 256, limit = 256))
    }

    @Test
    fun httpSignalingOpenedMarksCurrentRoomConnected() {
        val config = buildBrowserWebRtcConfig("https://127.0.0.1:12040")
        val staleConfig = buildBrowserWebRtcConfig("https://127.0.0.1:12041")

        val state = resolveHttpSignalingOpenedRoomState(
            currentConfig = config,
            openedConfig = config,
        )

        assertNotNull(state)
        assertEquals(WebRtcConnectionStatus.Connected, state.connectionStatus)
        assertEquals(config, state.activeRoomConfig)
        assertNull(resolveHttpSignalingOpenedRoomState(currentConfig = null, openedConfig = config))
        assertNull(resolveHttpSignalingOpenedRoomState(currentConfig = staleConfig, openedConfig = config))
    }

    @Test
    fun deviceRpcEnvelopeRoundTrips() {
        SettingsUtils.init(createInMemorySettings())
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
    fun pendingDeviceRpcResponseRequiresMatchingPeerGenerationAndMethod() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val pending = controller.registerPendingDeviceRpcRequest(
                requestId = "shared-request",
                remoteId = "peer-a",
                generation = 7,
                sessionInstanceId = "peer-a-session-instance-000001",
                method = WebRtcDeviceRpcMethod.RootPaths,
            )
            fun response(method: WebRtcDeviceRpcMethod = WebRtcDeviceRpcMethod.RootPaths) =
                WebRtcDeviceRpcEnvelope(
                    requestId = "shared-request",
                    method = method,
                    isResponse = true,
                    payload = byteArrayOf(1),
                )

            assertFalse(
                controller.consumePendingDeviceRpcResponse(
                    remoteId = "peer-b",
                    generation = 7,
                    sessionInstanceId = "peer-a-session-instance-000001",
                    envelope = response(),
                )
            )
            assertFalse(pending.deferred.isCompleted)
            assertFalse(
                controller.consumePendingDeviceRpcResponse(
                    remoteId = "peer-a",
                    generation = 6,
                    sessionInstanceId = "peer-a-session-instance-000001",
                    envelope = response(),
                )
            )
            assertFalse(pending.deferred.isCompleted)
            assertFalse(
                controller.consumePendingDeviceRpcResponse(
                    remoteId = "peer-a",
                    generation = 7,
                    sessionInstanceId = "peer-a-session-instance-000002",
                    envelope = response(),
                )
            )
            assertFalse(pending.deferred.isCompleted)
            assertFalse(
                controller.consumePendingDeviceRpcResponse(
                    remoteId = "peer-a",
                    generation = 7,
                    sessionInstanceId = "peer-a-session-instance-000001",
                    envelope = response(WebRtcDeviceRpcMethod.GetBookmarks),
                )
            )
            assertFalse(pending.deferred.isCompleted)

            val accepted = response()
            assertTrue(
                controller.consumePendingDeviceRpcResponse(
                    remoteId = "peer-a",
                    generation = 7,
                    sessionInstanceId = "peer-a-session-instance-000001",
                    envelope = accepted,
                )
            )
            assertSame(accepted, pending.deferred.await())
            assertTrue(accepted.authToken.isBlank())
            assertNull(controller.pendingDeviceRpcRequests[pending.key])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleDeviceRpcFinallyCannotRemoveReplacementWaiter() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val original = controller.registerPendingDeviceRpcRequest(
                requestId = "reused-request",
                remoteId = "peer-a",
                generation = 3,
                sessionInstanceId = "peer-a-session-instance-000001",
                method = WebRtcDeviceRpcMethod.Exists,
            )
            controller.unregisterPendingDeviceRpcRequest(original)
            val replacement = controller.registerPendingDeviceRpcRequest(
                requestId = "reused-request",
                remoteId = "peer-a",
                generation = 3,
                sessionInstanceId = "peer-a-session-instance-000001",
                method = WebRtcDeviceRpcMethod.Exists,
            )

            controller.unregisterPendingDeviceRpcRequest(original)

            assertSame(replacement, controller.pendingDeviceRpcRequests[replacement.key])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pendingDeviceRpcCleanupOnlyFailsMatchingPeerGenerationAndSessionInstance() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = SignalingIdentityTestController(scope, RecordingSignalingClient())
        try {
            val old = controller.registerPendingDeviceRpcRequest(
                requestId = "same-request",
                remoteId = "peer-a",
                generation = 4,
                sessionInstanceId = "peer-a-old-instance-000001",
                method = WebRtcDeviceRpcMethod.Exists,
            )
            val replacement = controller.registerPendingDeviceRpcRequest(
                requestId = "same-request",
                remoteId = "peer-a",
                generation = 4,
                sessionInstanceId = "peer-a-new-instance-000001",
                method = WebRtcDeviceRpcMethod.Exists,
            )
            val otherPeer = controller.registerPendingDeviceRpcRequest(
                requestId = "same-request",
                remoteId = "peer-b",
                generation = 4,
                sessionInstanceId = "peer-b-instance-00000001",
                method = WebRtcDeviceRpcMethod.Exists,
            )

            controller.failPendingDeviceRpcOwner(
                remoteId = old.key.remoteId,
                generation = old.key.generation,
                sessionInstanceId = old.key.sessionInstanceId,
            )

            assertTrue(old.deferred.isCompleted)
            assertNull(controller.pendingDeviceRpcRequests[old.key])
            assertSame(replacement, controller.pendingDeviceRpcRequests[replacement.key])
            assertSame(otherPeer, controller.pendingDeviceRpcRequests[otherPeer.key])
            assertFalse(replacement.deferred.isCompleted)
            assertFalse(otherPeer.deferred.isCompleted)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fileStreamPayloadReadyEnvelopeRoundTrips() {
        SettingsUtils.init(createInMemorySettings())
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
        SettingsUtils.init(createInMemorySettings())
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
    fun fileReadFailureKeepsUnderlyingReason() {
        val error = IllegalStateException("文件仅保存在本地，不在内存中")

        val formatted = formatWebRtcFileReadFailure(error)

        assertEquals("读取文件失败: 文件仅保存在本地，不在内存中", formatted)
    }

    @Test
    fun fileReadFailureFallsBackToGenericReason() {
        val formatted = formatWebRtcFileReadFailure(null)

        assertEquals("读取文件失败", formatted)
    }

    @Test
    fun sendFilePreservesExistingOutgoingTransferCountWhenPeerIsNotReady() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.PeerSession(SignalingDevice(id = "peer-a", name = "Peer A"))
        session.activeOutgoingTransferCount = 1
        val file = FileSimpleInfo(
            name = "hello.txt",
            isDirectory = false,
            isHidden = false,
            path = "/tmp/hello.txt",
            mineType = "text/plain",
            size = 5L,
            createdDate = 0L,
            updatedDate = 0L,
        )

        try {
            controller.sendFile(session, file)

            assertEquals(1, session.activeOutgoingTransferCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun incomingFileTargetCanUseCustomChunkWriter() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val writes = mutableListOf<Pair<Long, ByteArray>>()
        val writer = object : IncomingFileChunkWriter {
            override suspend fun writeChunk(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> {
                writes += offset to data.copyOf()
                return Result.success(true)
            }

            override suspend fun commit(path: String, fileSize: Long): Result<Boolean> = Result.success(true)

            override fun cleanup(path: String) {
                writes += -1L to byteArrayOf()
            }
        }
        try {
            val target = controller.prepareIncomingFileTarget(
                finalPath = "/downloads/demo.bin",
                totalBytes = 3L,
                transferId = "transfer-writer",
                writer = writer,
            )

            val writeResult = target.writeChunk(byteArrayOf(1, 2, 3), offset = 0L)
            val commitResult = target.commit()

            assertTrue(writeResult.isSuccess && writeResult.getOrDefault(false))
            assertTrue(commitResult.isSuccess && commitResult.getOrDefault(false))
            assertEquals(1, writes.size)
            assertEquals(0L, writes.single().first)
            assertContentEquals(byteArrayOf(1, 2, 3), writes.single().second)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleStripedChunkCannotWriteAfterGenerationReplacement() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.ensureSession("peer-striped-generation-race")
        session.remoteSignalingSessionId = "peer-striped-generation-race-session"
        assertTrue(controller.bindPeerAuthorization(session))
        val oldChannel = SignalingIdentityDataChannel(label = "file")
        controller.attachDataChannel(
            session = session,
            channel = oldChannel,
            generation = session.generation,
            origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
        )
        val transferId = "reused-striped-transfer"
        val oldGeneration = session.generation
        val oldControl = controller.registerFileStreamTransferControl(
            transferId = transferId,
            remoteId = session.remoteId,
            generation = oldGeneration,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
            requireNew = true,
            ownerSession = session,
            ownerChannel = oldChannel,
        )
        val writes = mutableListOf<ByteArray>()
        val target = controller.prepareIncomingFileTarget(
            finalPath = "/downloads/striped-race.bin",
            totalBytes = 8L,
            transferId = transferId,
            writer = object : IncomingFileChunkWriter {
                override suspend fun writeChunk(
                    path: String,
                    fileSize: Long,
                    data: ByteArray,
                    offset: Long,
                ): Result<Boolean> {
                    writes += data.copyOf()
                    return Result.success(true)
                }
            },
        ).copy(
            transferControlState = oldControl,
            ownerGeneration = oldGeneration,
        )
        val oldState = MultiPeerWebRtcControllerCore.ReceiveTransferState(
            progressId = buildWebRtcTransferProgressId(session.remoteId, transferId),
            rawTransferId = transferId,
            ownerGeneration = oldGeneration,
            name = "striped-race.bin",
            totalBytes = 8L,
            tracker = SpeedTracker { 0L }.apply { start() },
            striped = true,
            incomingFileTarget = target,
            transferControlState = oldControl,
            receivedRangeTracker = ReceivedByteRangeTracker(),
        )
        session.receiveMutex.lock()
        try {
            assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
            session.receiveTransfers[transferId] = oldState
            session.pendingIncomingFileTargets[transferId] = target
        } finally {
            session.receiveMutex.unlock()
        }

        var testHoldsWriteLock = false
        try {
            target.writeMutex.lock()
            testHoldsWriteLock = true
            val staleReceive = scope.async(start = CoroutineStart.UNDISPATCHED) {
                controller.handleIncomingData(
                    session = session,
                    payload = WebRtcChunkCodec.encodeFramed(
                        frameType = 2,
                        transferId = transferId,
                        streamIndex = 0,
                        offset = 0L,
                        payload = byteArrayOf(1, 2, 3),
                    ),
                    generation = oldGeneration,
                    role = MultiPeerWebRtcControllerCore.ChannelRole.Legacy,
                    label = oldChannel.label,
                    streamInfo = null,
                    sourceChannel = oldChannel,
                    ingressPeerAccessTokenOwner = session.peerAccessTokenOwner(),
                )
            }
            assertFalse(staleReceive.isCompleted)

            val newGeneration = oldGeneration + 1
            assertSame(
                oldControl,
                controller.unregisterFileStreamTransferControl(oldControl),
            )
            session.legacyChannel = null
            assertTrue(session.removeActiveChannel(oldGeneration, oldChannel))
            session.receiveMutex.withLock {
                session.generation = newGeneration
                session.receiveStateGeneration = newGeneration
            }
            val replacementChannel = SignalingIdentityDataChannel(label = "file")
            controller.attachDataChannel(
                session = session,
                channel = replacementChannel,
                generation = newGeneration,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            val replacementControl = controller.registerFileStreamTransferControl(
                transferId = transferId,
                remoteId = session.remoteId,
                generation = newGeneration,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
                ownerSession = session,
                ownerChannel = replacementChannel,
            )
            val replacementTarget = target.copy(
                transferControlState = replacementControl,
                ownerGeneration = newGeneration,
            )
            val replacement = oldState.copy(
                ownerGeneration = newGeneration,
                incomingFileTarget = replacementTarget,
                transferControlState = replacementControl,
                receivedRangeTracker = ReceivedByteRangeTracker(),
                receivedBytes = 0L,
            )
            session.receiveMutex.lock()
            try {
                session.receiveTransfers[transferId] = replacement
            } finally {
                session.receiveMutex.unlock()
            }

            testHoldsWriteLock = false
            target.writeMutex.unlock()
            staleReceive.await()

            assertTrue(writes.isEmpty())
            assertSame(replacement, session.receiveTransfers[transferId])
            assertEquals(0L, replacement.receivedBytes)
        } finally {
            if (testHoldsWriteLock) {
                target.writeMutex.unlock()
            }
            scope.cancel()
        }
    }

    @Test
    fun staleLegacyChunkCannotWriteAfterGenerationReplacement() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.ensureSession("peer-legacy-generation-race")
        session.remoteSignalingSessionId = "peer-legacy-generation-race-session"
        assertTrue(controller.bindPeerAuthorization(session))
        val oldChannel = SignalingIdentityDataChannel(label = "file")
        controller.attachDataChannel(
            session = session,
            channel = oldChannel,
            generation = session.generation,
            origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
        )
        val transferId = "reused-legacy-transfer"
        val oldGeneration = session.generation
        val oldControl = controller.registerFileStreamTransferControl(
            transferId = transferId,
            remoteId = session.remoteId,
            generation = oldGeneration,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
            requireNew = true,
            ownerSession = session,
            ownerChannel = oldChannel,
        )
        val writes = mutableListOf<ByteArray>()
        val target = controller.prepareIncomingFileTarget(
            finalPath = "/downloads/legacy-race.bin",
            totalBytes = 8L,
            transferId = transferId,
            writer = object : IncomingFileChunkWriter {
                override suspend fun writeChunk(
                    path: String,
                    fileSize: Long,
                    data: ByteArray,
                    offset: Long,
                ): Result<Boolean> {
                    writes += data.copyOf()
                    return Result.success(true)
                }
            },
        ).copy(
            transferControlState = oldControl,
            ownerGeneration = oldGeneration,
        )
        val oldState = MultiPeerWebRtcControllerCore.ReceiveTransferState(
            progressId = buildWebRtcTransferProgressId(session.remoteId, transferId),
            rawTransferId = transferId,
            ownerGeneration = oldGeneration,
            name = "legacy-race.bin",
            totalBytes = 8L,
            tracker = SpeedTracker { 0L }.apply { start() },
            striped = false,
            incomingFileTarget = target,
            transferControlState = oldControl,
        )
        session.receiveMutex.lock()
        try {
            assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
            session.receiveTransfers[transferId] = oldState
            session.receiveOrder.add(transferId)
        } finally {
            session.receiveMutex.unlock()
        }

        var testHoldsWriteLock = false
        try {
            target.writeMutex.lock()
            testHoldsWriteLock = true
            val staleReceive = scope.async(start = CoroutineStart.UNDISPATCHED) {
                controller.handleIncomingData(
                    session = session,
                    payload = byteArrayOf(2, 4, 5, 6),
                    generation = oldGeneration,
                    role = MultiPeerWebRtcControllerCore.ChannelRole.Legacy,
                    label = oldChannel.label,
                    streamInfo = null,
                    ingressPeerAccessTokenOwner = session.peerAccessTokenOwner(),
                )
            }
            assertFalse(staleReceive.isCompleted)

            val newGeneration = oldGeneration + 1
            assertSame(
                oldControl,
                controller.unregisterFileStreamTransferControl(oldControl),
            )
            session.legacyChannel = null
            assertTrue(session.removeActiveChannel(oldGeneration, oldChannel))
            session.receiveMutex.withLock {
                session.generation = newGeneration
                session.receiveStateGeneration = newGeneration
            }
            val replacementChannel = SignalingIdentityDataChannel(label = "file")
            controller.attachDataChannel(
                session = session,
                channel = replacementChannel,
                generation = newGeneration,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            val replacementControl = controller.registerFileStreamTransferControl(
                transferId = transferId,
                remoteId = session.remoteId,
                generation = newGeneration,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
                ownerSession = session,
                ownerChannel = replacementChannel,
            )
            val replacementTarget = target.copy(
                transferControlState = replacementControl,
                ownerGeneration = newGeneration,
            )
            val replacement = oldState.copy(
                ownerGeneration = newGeneration,
                incomingFileTarget = replacementTarget,
                transferControlState = replacementControl,
                receivedBytes = 0L,
            )
            session.receiveMutex.lock()
            try {
                session.receiveTransfers[transferId] = replacement
            } finally {
                session.receiveMutex.unlock()
            }

            testHoldsWriteLock = false
            target.writeMutex.unlock()
            staleReceive.await()

            assertTrue(writes.isEmpty())
            assertSame(replacement, session.receiveTransfers[transferId])
            assertEquals(0L, replacement.receivedBytes)
        } finally {
            if (testHoldsWriteLock) {
                target.writeMutex.unlock()
            }
            scope.cancel()
        }
    }

    @Test
    fun staleFinalizeCannotRemoveReplacementOrSendResultAfterCommitSuspends() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.ensureSession("peer-finalize-generation-race")
        val transferId = "reused-finalize-transfer"
        val commitStarted = CompletableDeferred<Unit>()
        val continueCommit = CompletableDeferred<Unit>()
        val preparedTarget = controller.prepareIncomingFileTarget(
            finalPath = "/downloads/finalize-race.bin",
            totalBytes = 3L,
            transferId = transferId,
            writer = object : IncomingFileChunkWriter {
                override suspend fun writeChunk(
                    path: String,
                    fileSize: Long,
                    data: ByteArray,
                    offset: Long,
                ): Result<Boolean> = Result.success(true)

                override suspend fun commit(path: String, fileSize: Long): Result<Boolean> {
                    commitStarted.complete(Unit)
                    continueCommit.await()
                    return Result.success(true)
                }
            },
        )
        session.remoteSignalingSessionId =
            "peer-finalize-generation-race-signaling-session"
        assertTrue(controller.bindPeerAuthorization(session))
        val channel = SignalingIdentityDataChannel(label = "file")
        channel.state = WebRtcDataChannelState.Connecting
        controller.attachDataChannel(
            session = session,
            channel = channel,
            generation = session.generation,
            origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
        )
        channel.state = WebRtcDataChannelState.Open
        val oldGeneration = session.generation
        val oldControl = controller.registerFileStreamTransferControl(
            transferId = transferId,
            remoteId = session.remoteId,
            generation = oldGeneration,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
            requireNew = true,
            ownerSession = session,
            ownerChannel = channel,
        )
        val target = preparedTarget.copy(
            transferControlState = oldControl,
            ownerGeneration = oldGeneration,
        )
        val oldState = MultiPeerWebRtcControllerCore.ReceiveTransferState(
            progressId = buildWebRtcTransferProgressId(session.remoteId, transferId),
            rawTransferId = transferId,
            ownerGeneration = oldGeneration,
            name = "finalize-race.bin",
            totalBytes = 3L,
            tracker = SpeedTracker { 0L }.apply { start() },
            striped = true,
            incomingFileTarget = target,
            transferControlState = oldControl,
            receivedRangeTracker = ReceivedByteRangeTracker(),
        )
        session.receiveMutex.lock()
        try {
            assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
            session.receiveTransfers[transferId] = oldState
            session.pendingIncomingFileTargets[transferId] = target
        } finally {
            session.receiveMutex.unlock()
        }
        val ingressOwner = session.peerAccessTokenOwner()
        assertSame(session, controller.currentPeerSession(session.remoteId))
        assertTrue(controller.isPeerSessionAuthorized(session))
        assertTrue(
            controller.isCurrentPeerAccessTokenOwner(
                session = session,
                owner = ingressOwner,
                requireConnectedAndAuthorized = false,
            )
        )
        assertTrue(session.isConnectionGenerationActive(oldGeneration))
        assertEquals(oldGeneration, session.receiveStateGeneration)
        assertSame(channel, session.primaryChannel())
        assertTrue(
            session.ownsActiveChannel(
                expectedGeneration = oldGeneration,
                channel = channel,
                role = MultiPeerWebRtcControllerCore.ChannelRole.Legacy,
                isPersistentPayloadChannel = false,
            )
        )
        assertTrue(
            session.isFileStreamTransferControlCurrent(
                expectedGeneration = oldGeneration,
                control = oldControl,
            )
        )

        try {
            val staleReceive = scope.async(start = CoroutineStart.UNDISPATCHED) {
                controller.handleIncomingData(
                    session = session,
                    payload = WebRtcChunkCodec.encodeFramed(
                        frameType = 2,
                        transferId = transferId,
                        streamIndex = 0,
                        offset = 0L,
                        payload = byteArrayOf(1, 2, 3),
                    ),
                    generation = oldGeneration,
                    role = MultiPeerWebRtcControllerCore.ChannelRole.Legacy,
                    label = channel.label,
                    streamInfo = null,
                    sourceChannel = channel,
                    ingressPeerAccessTokenOwner = ingressOwner,
                )
            }
            withTimeout(5_000L) {
                commitStarted.await()
            }
            assertFalse(staleReceive.isCompleted)

            val newGeneration = oldGeneration + 1
            assertSame(
                oldControl,
                controller.unregisterFileStreamTransferControl(oldControl),
            )
            session.controlChannel = null
            assertTrue(session.removeActiveChannel(oldGeneration, channel))
            session.legacyChannel = null
            session.generation = newGeneration
            session.receiveStateGeneration = newGeneration
            assertTrue(controller.bindPeerAuthorization(session))
            val replacementChannel = SignalingIdentityDataChannel(label = "file")
            replacementChannel.state = WebRtcDataChannelState.Connecting
            controller.attachDataChannel(
                session = session,
                channel = replacementChannel,
                generation = newGeneration,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            replacementChannel.state = WebRtcDataChannelState.Open
            val replacementControl = controller.registerFileStreamTransferControl(
                transferId = transferId,
                remoteId = session.remoteId,
                generation = newGeneration,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
                ownerSession = session,
                ownerChannel = replacementChannel,
            )
            val replacement = oldState.copy(
                ownerGeneration = newGeneration,
                tracker = SpeedTracker { 0L }.apply { start() },
                incomingFileTarget = target.copy(
                    transferControlState = replacementControl,
                    ownerGeneration = newGeneration,
                ),
                transferControlState = replacementControl,
                receivedRangeTracker = ReceivedByteRangeTracker(),
                receivedBytes = 0L,
            )
            session.receiveMutex.lock()
            try {
                session.receiveTransfers[transferId] = replacement
                session.pendingIncomingFileTargets[transferId] =
                    replacement.incomingFileTarget!!
            } finally {
                session.receiveMutex.unlock()
            }

            continueCommit.complete(Unit)
            staleReceive.await()

            assertSame(replacement, session.receiveTransfers[transferId])
            assertEquals(0L, replacement.receivedBytes)
            assertTrue(channel.sentFrames.isEmpty())
        } finally {
            continueCommit.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun generationResetClearsAllPreMetadataStateBeforeOpeningNextReceiveGeneration() =
        runSuspendTest {
            val scope = CoroutineScope(SupervisorJob())
            val controller = MultiPeerWebRtcController(scope)
            val session = controller.ensureSession("peer-receive-generation-reset")
            val transferId = "orphan-pre-metadata-transfer"
            val oldGeneration = session.generation
            val oldChannel = SignalingIdentityDataChannel(
                label = "file:$transferId:0",
            )
            try {
                session.receiveMutex.withLock {
                    assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
                    session.pendingStripedRanges[transferId] =
                        ReceivedByteRangeTracker().apply {
                            add(offset = 0L, size = 1L)
                        }
                    session.receiveDeadlines.track(transferId, createdAtMs = 0L)
                    session.inboundStreamChannels[transferId] = mutableListOf(
                        MultiPeerWebRtcControllerCore.InboundStreamChannelBinding(
                            channel = oldChannel,
                            transferId = transferId,
                            ownerGeneration = oldGeneration,
                            receiveTransferState = null,
                        )
                    )
                }

                controller.closeSessionPeerConnection(session)

                assertEquals(oldGeneration + 1, session.generation)
                assertEquals(session.generation, session.receiveStateGeneration)
                session.receiveMutex.withLock {
                    assertFalse(session.receiveTransferBudget.isAdmitted(transferId))
                    assertTrue(session.pendingStripedRanges.isEmpty())
                    assertEquals(0, session.receiveDeadlines.size)
                    assertTrue(session.inboundStreamChannels.isEmpty())
                }
                assertEquals(WebRtcDataChannelState.Closed, oldChannel.state)

                val staleLateChannel = SignalingIdentityDataChannel(
                    label = "file:$transferId:1",
                )
                controller.attachDataChannel(
                    session = session,
                    channel = staleLateChannel,
                    generation = oldGeneration,
                    origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
                )

                assertEquals(WebRtcDataChannelState.Closed, staleLateChannel.state)
                session.receiveMutex.withLock {
                    assertTrue(session.inboundStreamChannels.isEmpty())
                    assertFalse(session.receiveTransferBudget.isAdmitted(transferId))
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun copyProgressWaiterIsBoundToExactPeerSessionOwner() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val requestId = "shared-copy-progress-request"
        val peerA = controller.ensureSession("copy-peer-a")
        val peerB = controller.ensureSession("copy-peer-b")
        val controlChannelA = SignalingIdentityDataChannel()
        val controlChannelB = SignalingIdentityDataChannel()
        peerA.remoteSignalingSessionId = "copy-peer-a-signaling-session"
        peerA.status = WebRtcConnectionStatus.Connected
        peerA.controlChannel = controlChannelA
        peerA.activeChannels.add(controlChannelA)
        assertTrue(controller.bindPeerAuthorization(peerA))
        val ownerA = peerA.peerAccessTokenOwner()
        peerB.remoteSignalingSessionId = "copy-peer-b-signaling-session"
        peerB.status = WebRtcConnectionStatus.Connected
        peerB.controlChannel = controlChannelB
        peerB.activeChannels.add(controlChannelB)
        assertTrue(controller.bindPeerAuthorization(peerB))
        val ownerB = peerB.peerAccessTokenOwner()
        val channelA = Channel<CopyPathProgress>(Channel.CONFLATED)
        val channelB = Channel<CopyPathProgress>(Channel.CONFLATED)
        val keyA = WebRtcCopyProgressRequestKey(
            requestId = requestId,
            remoteId = peerA.remoteId,
            generation = peerA.generation,
            sessionInstanceId = peerA.sessionInstanceId,
            authorizationEpoch = ownerA.authorizationEpoch,
            contextEpoch = ownerA.contextEpoch,
        )
        val keyB = WebRtcCopyProgressRequestKey(
            requestId = requestId,
            remoteId = peerB.remoteId,
            generation = peerB.generation,
            sessionInstanceId = peerB.sessionInstanceId,
            authorizationEpoch = ownerB.authorizationEpoch,
            contextEpoch = ownerB.contextEpoch,
        )
        try {
            controller.pendingCopyProgressMutex.withLock {
                controller.pendingCopyProgressChannels[keyA] = channelA
                controller.pendingCopyProgressChannels[keyB] = channelB
            }
            val progress = CopyPathProgress(
                progressCur = 1L,
                progressMax = 1L,
                path = "/peer-b",
                done = true,
                success = true,
            )
            val encoded = encodeWebRtcCopyProgressEnvelope(
                WebRtcCopyProgressEnvelope(
                    requestId = requestId,
                    progress = progress,
                    owner = WebRtcCopyProgressOwner(
                        sessionInstanceId = keyB.sessionInstanceId,
                        generation = keyB.generation,
                        authorizationEpoch = keyB.authorizationEpoch,
                        contextEpoch = keyB.contextEpoch,
                    ),
                )
            )

            controller.handleIncomingData(
                session = peerB,
                payload = byteArrayOf(5) + encoded,
                generation = peerB.generation,
                role = MultiPeerWebRtcControllerCore.ChannelRole.Legacy,
                label = "legacy",
                streamInfo = null,
                ingressPeerAccessTokenOwner = peerB.peerAccessTokenOwner(),
            )

            assertNull(channelA.tryReceive().getOrNull())
            assertEquals(progress, channelB.tryReceive().getOrNull())
            controller.pendingCopyProgressMutex.withLock {
                assertSame(channelA, controller.pendingCopyProgressChannels[keyA])
                assertFalse(keyB in controller.pendingCopyProgressChannels)
            }

            val replacementChannel = Channel<CopyPathProgress>(Channel.CONFLATED)
            val replacementGeneration = peerA.generation + 1
            peerA.generation = replacementGeneration
            peerA.receiveStateGeneration = replacementGeneration
            val replacementKey = keyA.copy(generation = replacementGeneration)
            controller.pendingCopyProgressMutex.withLock {
                controller.pendingCopyProgressChannels[replacementKey] = replacementChannel
            }
            controller.handleIncomingData(
                session = peerA,
                payload = byteArrayOf(5) + encoded,
                generation = keyA.generation,
                role = MultiPeerWebRtcControllerCore.ChannelRole.Legacy,
                label = "legacy",
                streamInfo = null,
                ingressPeerAccessTokenOwner = peerA.peerAccessTokenOwner(),
            )
            assertNull(replacementChannel.tryReceive().getOrNull())
            assertTrue(
                controller.unregisterPendingCopyProgressRequest(keyA, channelA)
            )
            controller.pendingCopyProgressMutex.withLock {
                assertSame(
                    replacementChannel,
                    controller.pendingCopyProgressChannels[replacementKey],
                )
                controller.pendingCopyProgressChannels.remove(replacementKey)
            }
            replacementChannel.close()
        } finally {
            channelA.close()
            channelB.close()
            scope.cancel()
        }
    }

    @Test
    fun incomingFileTargetUsesConfiguredWriterFactoryWhenWriterIsNotExplicit() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val writes = mutableListOf<Pair<Long, ByteArray>>()
        val writer = object : IncomingFileChunkWriter {
            override suspend fun writeChunk(path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> {
                writes += offset to data.copyOf()
                return Result.success(true)
            }
        }
        val controller = MultiPeerWebRtcController(
            scope = scope,
            incomingFileChunkWriterFactory = { _, _, _, _ -> writer },
        )
        try {
            val target = controller.prepareIncomingFileTarget(
                finalPath = "/downloads/factory.bin",
                totalBytes = 2L,
                transferId = "transfer-factory",
            )

            val writeResult = target.writeChunk(byteArrayOf(4, 5), offset = 0L)

            assertTrue(writeResult.isSuccess && writeResult.getOrDefault(false))
            assertEquals(1, writes.size)
            assertContentEquals(byteArrayOf(4, 5), writes.single().second)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun browserZipFileWriterFlushesOutOfOrderChunksInFileOrder() = runSuspendTest {
        val events = mutableListOf<Pair<String, ByteArray>>()
        val session = object : WebRtcBrowserZipSession {
            override suspend fun registerDirectory(relativePath: String): Result<Boolean> = Result.success(true)

            override suspend fun beginFile(relativePath: String): Result<Boolean> {
                events += "begin:$relativePath" to ByteArray(0)
                return Result.success(true)
            }

            override suspend fun writeFileChunk(fileKey: String, bytes: ByteArray, isLast: Boolean): Result<Boolean> {
                events += (if (isLast) "last:$fileKey" else "chunk:$fileKey") to bytes.copyOf()
                return Result.success(true)
            }

            override suspend fun finalize(): Result<Boolean> = Result.success(true)

            override fun abort(reason: String) = Unit
        }
        val writer = WebRtcBrowserZipFileWriter(session, "folder/file.bin")

        assertTrue(writer.writeChunk("ignored", 6L, byteArrayOf(4, 5), 4L).getOrThrow())
        assertTrue(writer.writeChunk("ignored", 6L, byteArrayOf(0, 1), 0L).getOrThrow())
        assertTrue(writer.writeChunk("ignored", 6L, byteArrayOf(2, 3), 2L).getOrThrow())
        assertTrue(writer.commit("ignored", 6L).getOrThrow())

        assertEquals("begin:folder/file.bin", events[0].first)
        assertEquals("chunk:folder/file.bin", events[1].first)
        assertContentEquals(byteArrayOf(0, 1), events[1].second)
        assertEquals("chunk:folder/file.bin", events[2].first)
        assertContentEquals(byteArrayOf(2, 3), events[2].second)
        assertEquals("last:folder/file.bin", events[3].first)
        assertContentEquals(byteArrayOf(4, 5), events[3].second)
    }

    @Test
    fun browserZipExpectedEntryCountKeepsWorkerOpenForDirectoryOnlyFolders() {
        assertEquals(1, webRtcBrowserZipExpectedEntryCount(directoryCount = 0, fileCount = 0))
        assertEquals(3, webRtcBrowserZipExpectedEntryCount(directoryCount = 2, fileCount = 0))
        assertEquals(4, webRtcBrowserZipExpectedEntryCount(directoryCount = 1, fileCount = 2))
    }

    @Test
    fun browserDownloadSecureContextRequiresHttpsExceptLocalhost() {
        assertTrue(
            isAllowedWebRtcBrowserDownloadContext(
                protocol = "https:",
                hostname = "192.168.1.20",
                isSecureContext = true,
            )
        )
        assertTrue(
            isAllowedWebRtcBrowserDownloadContext(
                protocol = "http:",
                hostname = "localhost",
                isSecureContext = true,
            )
        )
        assertTrue(
            isAllowedWebRtcBrowserDownloadContext(
                protocol = "http:",
                hostname = "127.0.0.1",
                isSecureContext = true,
            )
        )
        assertFalse(
            isAllowedWebRtcBrowserDownloadContext(
                protocol = "http:",
                hostname = "192.168.1.20",
                isSecureContext = false,
            )
        )
        assertFalse(
            isAllowedWebRtcBrowserDownloadContext(
                protocol = "https:",
                hostname = "192.168.1.20",
                isSecureContext = false,
            )
        )
    }

    @Test
    fun pauseAndResumeStreamTransferUpdateLocalSenderControlState() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val control = controller.registerFileStreamTransferControl(
                transferId = "transfer-pause",
                remoteId = "peer-a",
                generation = 1,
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
    fun cancelStreamTransferMarksControlAsCancelled() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val control = controller.registerFileStreamTransferControl(
                transferId = "transfer-cancel",
                remoteId = "peer-b",
                generation = 1,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
            )

            val cancelResult = controller.cancelFileStreamTransfer("transfer-cancel", "用户取消传输")
            assertTrue(cancelResult.isFailure)

            val error = assertFailsWith<CancellationException> {
                controller.awaitFileStreamTransferRunning(control)
            }
            assertEquals("用户取消传输", error.message)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun awaitFileStreamDeferredResultReturnsFailureOnTimeout() = runSuspendTest {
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
    fun disconnectCleanupCancelsMatchingTransferControls() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val control = controller.registerFileStreamTransferControl(
                transferId = "transfer-disconnect",
                remoteId = "peer-c",
                generation = 1,
                direction = TransferDirection.Send,
                localSendsPayload = true,
            )

            controller.failFileStreamTransferControlsForOwner(
                owner = control.cleanupOwner,
                reason = "连接已关闭",
            )

            assertNull(controller.getFileStreamTransferControl("transfer-disconnect"))
            val error = assertFailsWith<CancellationException> {
                controller.awaitFileStreamTransferRunning(control)
            }
            assertEquals("连接已关闭", error.message)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun delayedFileStreamCleanupCannotCancelNewAuthorizationEpoch() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = SignalingIdentityTestController(scope, RecordingSignalingClient())
        try {
            val session = controller.replaceBareSession(
                remoteId = "peer-cleanup",
                remoteSessionId = "remote-cleanup-session-000001",
            )
            val oldControl = controller.registerFileStreamTransferControl(
                transferId = "old-transfer",
                remoteId = session.remoteId,
                generation = session.generation,
                direction = TransferDirection.Send,
                localSendsPayload = true,
                ownerSession = session,
            )
            val retiredOwner = session.retireFileStreamTransferOwner()
            val newControl = controller.registerFileStreamTransferControl(
                transferId = "new-transfer",
                remoteId = session.remoteId,
                generation = session.generation,
                direction = TransferDirection.Send,
                localSendsPayload = true,
                ownerSession = session,
            )

            controller.failFileStreamTransferControlsForOwner(
                owner = retiredOwner,
                reason = "旧授权已撤销",
            )

            assertNull(controller.getFileStreamTransferControl(oldControl.transferId))
            assertSame(
                newControl,
                controller.getFileStreamTransferControl(newControl.transferId),
            )
            assertFalse(controller.isFileStreamTransferCancelled(newControl))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun delayedFileStreamCleanupCannotCancelReplacementSession() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = SignalingIdentityTestController(scope, RecordingSignalingClient())
        try {
            val oldSession = controller.replaceBareSession(
                remoteId = "peer-replacement-cleanup",
                remoteSessionId = "remote-cleanup-session-old-0001",
            )
            val oldControl = controller.registerFileStreamTransferControl(
                transferId = "replacement-shared-transfer",
                remoteId = oldSession.remoteId,
                generation = oldSession.generation,
                direction = TransferDirection.Send,
                localSendsPayload = true,
                ownerSession = oldSession,
            )
            val retiredOwner = oldSession.retireFileStreamTransferOwner()
            assertSame(
                oldControl,
                controller.unregisterFileStreamTransferControl(oldControl),
            )
            val replacementSession = controller.replaceBareSession(
                remoteId = oldSession.remoteId,
                remoteSessionId = "remote-cleanup-session-new-0001",
            )
            val replacementControl = controller.registerFileStreamTransferControl(
                transferId = oldControl.transferId,
                remoteId = replacementSession.remoteId,
                generation = replacementSession.generation,
                direction = TransferDirection.Send,
                localSendsPayload = true,
                ownerSession = replacementSession,
            )

            controller.failFileStreamTransferControlsForOwner(
                owner = retiredOwner,
                reason = "旧会话已替换",
            )

            assertNotSame(
                oldControl,
                controller.getFileStreamTransferControl(oldControl.transferId),
            )
            assertSame(
                replacementControl,
                controller.getFileStreamTransferControl(replacementControl.transferId),
            )
            assertFalse(controller.isFileStreamTransferCancelled(replacementControl))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun transferIdCannotCrossPeerOrConnectionGeneration() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val original = controller.registerFileStreamTransferControl(
                transferId = "shared-transfer",
                remoteId = "peer-a",
                generation = 7,
                direction = TransferDirection.Send,
                localSendsPayload = true,
            )

            assertFailsWith<IllegalStateException> {
                controller.registerFileStreamTransferControl(
                    transferId = "shared-transfer",
                    remoteId = "peer-b",
                    generation = 7,
                    direction = TransferDirection.Send,
                    localSendsPayload = true,
                )
            }
            assertFailsWith<IllegalStateException> {
                controller.registerFileStreamTransferControl(
                    transferId = "shared-transfer",
                    remoteId = "peer-a",
                    generation = 8,
                    direction = TransferDirection.Send,
                    localSendsPayload = true,
                )
            }

            controller.unregisterFileStreamTransferControl(original)
            val replacement = controller.registerFileStreamTransferControl(
                transferId = "shared-transfer",
                remoteId = "peer-b",
                generation = 8,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
            )
            assertNull(controller.unregisterFileStreamTransferControl(original))
            assertSame(
                replacement,
                controller.getFileStreamTransferControl("shared-transfer"),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pendingTransferWaitersAreScopedByPeerAndGeneration() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val first = controller.registerFileStreamTransferControl(
                transferId = "transfer-a",
                remoteId = "peer-a",
                generation = 1,
                direction = TransferDirection.Send,
                localSendsPayload = true,
            )
            val firstWaiter = controller.registerPendingFileStreamReady(first)
            controller.unregisterFileStreamTransferControl(first)
            val second = controller.registerFileStreamTransferControl(
                transferId = "transfer-a",
                remoteId = "peer-b",
                generation = 2,
                direction = TransferDirection.Send,
                localSendsPayload = true,
            )
            val secondWaiter = controller.registerPendingFileStreamReady(second)

            assertSame(firstWaiter, controller.pendingFileStreamReady[first.ownerKey])
            assertSame(secondWaiter, controller.pendingFileStreamReady[second.ownerKey])
            assertEquals(2, controller.pendingFileStreamReady.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fileStreamStartRegistrationRejectsDuplicateOwnerAtomically() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val original = controller.registerFileStreamTransferControl(
                transferId = "duplicate-start",
                remoteId = "peer-a",
                generation = 3,
                direction = TransferDirection.Send,
                localSendsPayload = true,
                requireNew = true,
            )

            assertFailsWith<IllegalStateException> {
                controller.registerFileStreamTransferControl(
                    transferId = "duplicate-start",
                    remoteId = "peer-a",
                    generation = 3,
                    direction = TransferDirection.Send,
                    localSendsPayload = true,
                    requireNew = true,
                )
            }
            assertSame(
                original,
                controller.getFileStreamTransferControl("duplicate-start"),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun incomingMetadataCanClaimExistingControlOnlyOnce() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val pending = controller.registerFileStreamTransferControl(
                transferId = "metadata-once",
                remoteId = "peer-a",
                generation = 4,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
            )

            assertSame(
                pending,
                controller.claimIncomingFileStreamMetadata(
                    transferId = "metadata-once",
                    remoteId = "peer-a",
                    generation = 4,
                ),
            )
            assertFailsWith<IllegalStateException> {
                controller.claimIncomingFileStreamMetadata(
                    transferId = "metadata-once",
                    remoteId = "peer-a",
                    generation = 4,
                )
            }
            assertSame(
                pending,
                controller.getFileStreamTransferControl("metadata-once"),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleWaiterCleanupDoesNotRemoveReplacementWaiters() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val control = controller.registerFileStreamTransferControl(
                transferId = "waiter-replacement",
                remoteId = "peer-a",
                generation = 5,
                direction = TransferDirection.Send,
                localSendsPayload = true,
                requireNew = true,
            )

            val firstReady = controller.registerPendingFileStreamReady(control)
            assertSame(firstReady, controller.pendingFileStreamReady.remove(control.ownerKey))
            val secondReady = controller.registerPendingFileStreamReady(control)
            assertFalse(controller.unregisterPendingFileStreamReady(control, firstReady))
            assertSame(secondReady, controller.pendingFileStreamReady[control.ownerKey])

            val firstPayloadReady = controller.registerPendingFileStreamPayloadReady(control)
            assertSame(
                firstPayloadReady,
                controller.pendingFileStreamPayloadReady.remove(control.ownerKey),
            )
            val secondPayloadReady = controller.registerPendingFileStreamPayloadReady(control)
            assertFalse(
                controller.unregisterPendingFileStreamPayloadReady(control, firstPayloadReady)
            )
            assertSame(
                secondPayloadReady,
                controller.pendingFileStreamPayloadReady[control.ownerKey],
            )

            val firstResult = controller.registerPendingFileStreamResult(control)
            assertSame(firstResult, controller.pendingFileStreamResults.remove(control.ownerKey))
            val secondResult = controller.registerPendingFileStreamResult(control)
            assertFalse(controller.unregisterPendingFileStreamResult(control, firstResult))
            assertSame(secondResult, controller.pendingFileStreamResults[control.ownerKey])

            val resultType = WebRtcFileStreamControlType.PauseTransferResult
            val resultKey = WebRtcFileStreamControlResultWaiterKey(
                transfer = control.ownerKey,
                resultType = resultType,
            )
            val firstControlResult =
                controller.registerPendingFileStreamControlResult(control, resultType)
            assertSame(
                firstControlResult,
                controller.pendingFileStreamControlResults.remove(resultKey),
            )
            val secondControlResult =
                controller.registerPendingFileStreamControlResult(control, resultType)
            assertFalse(
                controller.unregisterPendingFileStreamControlResult(
                    controlState = control,
                    resultType = resultType,
                    deferred = firstControlResult,
                )
            )
            assertSame(
                secondControlResult,
                controller.pendingFileStreamControlResults[resultKey],
            )

            controller.unregisterPendingFileStreamReady(control, secondReady)
            controller.unregisterPendingFileStreamPayloadReady(control, secondPayloadReady)
            if (controller.unregisterPendingFileStreamResult(control, secondResult)) {
                secondResult.close()
            }
            controller.unregisterPendingFileStreamControlResult(
                controlState = control,
                resultType = resultType,
                deferred = secondControlResult,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun remoteRequestedSendAdmissionRejectsUniqueTransferIdFlood() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val session = controller.ensureSession("peer-flood")
            val generation = session.generation
            repeat(WebRtcReceiveStatePolicy.MAX_TRANSFERS_PER_PEER) { index ->
                assertTrue(
                    controller.tryAdmitRemoteRequestedFileStream(
                        session = session,
                        generation = generation,
                        transferId = "remote-send-$index",
                    )
                )
            }

            assertFalse(
                controller.tryAdmitRemoteRequestedFileStream(
                    session = session,
                    generation = generation,
                    transferId = "remote-send-over-limit",
                )
            )
            assertEquals(
                WebRtcReceiveStatePolicy.MAX_TRANSFERS_PER_PEER,
                session.remoteRequestedSendBudget.size,
            )

            assertTrue(
                controller.releaseRemoteRequestedFileStream(
                    session = session,
                    generation = generation,
                    transferId = "remote-send-0",
                )
            )
            assertTrue(
                controller.tryAdmitRemoteRequestedFileStream(
                    session = session,
                    generation = generation,
                    transferId = "remote-send-after-release",
                )
            )

            session.generation += 1
            assertTrue(
                controller.tryAdmitRemoteRequestedFileStream(
                    session = session,
                    generation = session.generation,
                    transferId = "remote-send-new-generation",
                )
            )
            assertEquals(1, session.remoteRequestedSendBudget.size)
            assertFalse(
                controller.releaseRemoteRequestedFileStream(
                    session = session,
                    generation = generation,
                    transferId = "remote-send-1",
                )
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun retiredTransferIdRejectsStaleWireFrameReplacementInSameGeneration() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        try {
            val original = controller.registerFileStreamTransferControl(
                transferId = "stale-wire-id",
                remoteId = "peer-a",
                generation = 9,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
            )
            val oldReady = controller.registerPendingFileStreamReady(original)
            controller.unregisterPendingFileStreamReady(original, oldReady)
            assertSame(original, controller.unregisterFileStreamTransferControl(original))
            assertFalse(
                controller.isFileStreamTransferControlOwnedBy(
                    transferId = "stale-wire-id",
                    remoteId = "peer-a",
                    generation = 9,
                )
            )

            assertFailsWith<IllegalStateException> {
                controller.registerFileStreamTransferControl(
                    transferId = "stale-wire-id",
                    remoteId = "peer-a",
                    generation = 9,
                    direction = TransferDirection.Receive,
                    localSendsPayload = false,
                    requireNew = true,
                )
            }
            assertFailsWith<IllegalStateException> {
                controller.claimIncomingFileStreamMetadata(
                    transferId = "stale-wire-id",
                    remoteId = "peer-a",
                    generation = 9,
                )
            }
            assertFalse(controller.pendingFileStreamReady.containsKey(original.ownerKey))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun transferIdTombstonesAreBoundedExpireAndClearBySession() {
        val registry = WebRtcTransferIdTombstoneRegistry(
            ttlMs = 100L,
            maxRecordsPerSession = 4,
            maxRecords = 8,
        )
        val first = WebRtcFileStreamTransferKey("peer-a", 1, "first")
        val second = WebRtcFileStreamTransferKey("peer-a", 1, "second")
        val otherSession = WebRtcFileStreamTransferKey("peer-b", 1, "third")

        registry.retire(first, nowMs = 0L)
        registry.retire(second, nowMs = 1L)
        registry.retire(otherSession, nowMs = 2L)

        assertTrue(registry.contains(first, nowMs = 2L))
        assertTrue(registry.contains(second, nowMs = 2L))
        assertTrue(registry.contains(otherSession, nowMs = 2L))
        assertEquals(3, registry.size)

        registry.clearSession(remoteId = "peer-a", generation = 1)
        assertFalse(registry.contains(first, nowMs = 2L))
        assertFalse(registry.contains(second, nowMs = 2L))
        assertTrue(registry.contains(otherSession, nowMs = 2L))

        val unseenAfterExpiry = WebRtcFileStreamTransferKey("peer-b", 1, "unseen")
        assertTrue(registry.contains(otherSession, nowMs = 102L))
        assertTrue(registry.contains(unseenAfterExpiry, nowMs = 102L))
        assertEquals(0, registry.size)
        registry.clearSession(remoteId = "peer-b", generation = 1)
        assertFalse(registry.contains(unseenAfterExpiry, nowMs = 102L))

        val saturatedRegistry = WebRtcTransferIdTombstoneRegistry(
            ttlMs = 10_000L,
            maxRecordsPerSession = WebRtcReceiveStatePolicy.MAX_TRANSFERS_PER_PEER,
            maxRecords = WebRtcReceiveStatePolicy.MAX_TRANSFERS_PER_PEER * 2,
        )
        repeat(WebRtcReceiveStatePolicy.MAX_TRANSFERS_PER_PEER) { index ->
            saturatedRegistry.retire(
                WebRtcFileStreamTransferKey("peer-capacity", 7, "retired-$index"),
                nowMs = index.toLong(),
            )
        }
        val oldestRetired = WebRtcFileStreamTransferKey("peer-capacity", 7, "retired-0")
        val unseenAtCapacity = WebRtcFileStreamTransferKey("peer-capacity", 7, "unseen")
        assertTrue(saturatedRegistry.contains(oldestRetired, nowMs = 64L))
        assertTrue(saturatedRegistry.contains(unseenAtCapacity, nowMs = 64L))
        assertEquals(0, saturatedRegistry.size)
        saturatedRegistry.clearSession(remoteId = "peer-capacity", generation = 7)
        assertFalse(saturatedRegistry.contains(unseenAtCapacity, nowMs = 64L))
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

private fun connectRequestSignal(
    remoteId: String,
    remoteSessionId: String,
    requestId: String,
): SignalingMessage {
    return SignalingMessage(
        type = "connect-request",
        requestId = requestId,
        roomId = SignalingIdentityTestController.ROOM_ID,
        senderSessionId = remoteSessionId,
        from = SignalingDevice(id = remoteId, name = remoteId),
        to = SignalingDevice(id = "local"),
    )
}

private class SignalingIdentityTestController(
    scope: CoroutineScope,
    signaling: RecordingSignalingClient,
) : MultiPeerWebRtcControllerDeviceRpc(scope = scope) {
    init {
        currentConfig = WebRtcConfig(
            wssUrl = "wss://signal.example.test",
            roomId = ROOM_ID,
            iceServers = emptyList(),
            unreliableMode = false,
        )
        currentLocalDeviceId = "local"
        activeSignalingSessionId = LOCAL_SESSION_ID
        signalingClient = signaling
    }

    fun attachAuthorizedConnectedPeer(
        remoteId: String,
        remoteSessionId: String,
        authToken: String,
        channel: WebRtcDataChannel,
    ): PeerSession {
        val session = PeerSession(SignalingDevice(id = remoteId, name = remoteId)).also { peerSession ->
            peerSession.remoteSignalingSessionId = remoteSessionId
            peerSession.status = WebRtcConnectionStatus.Connected
            peerSession.connectRequested = true
            peerSession.controlChannel = channel
            check(
                peerSession.registerActiveChannel(
                    expectedGeneration = peerSession.generation,
                    channel = channel,
                )
            )
        }
        peerSessions[remoteId] = session
        check(bindPeerAuthorization(session))
        check(peerAccessTokenDeliveries.issue(remoteId, authToken))
        issuedPeerAccessTokens[remoteId] = WebRtcSessionBoundAccessToken(
            remoteId = remoteId,
            signalingSessionId = activeSignalingSessionId,
            token = authToken,
            owner = session.peerAccessTokenOwner(),
        )
        return session
    }

    fun replaceBareSession(
        remoteId: String,
        remoteSessionId: String,
    ): PeerSession {
        return PeerSession(SignalingDevice(id = remoteId, name = remoteId)).also { session ->
            session.remoteSignalingSessionId = remoteSessionId
            peerSessions[remoteId] = session
        }
    }

    fun receiveSignal(message: SignalingMessage) {
        handleSignal(message)
    }

    fun pendingConnectRequestOwner(remoteId: String): WebRtcConnectRequestOwner {
        return withDataPlaneAuthorizationOperation {
            val session = checkNotNull(peerSessions[remoteId])
            val pending = checkNotNull(
                approvalStore.pendingInbound(
                    signalingSessionId = activeSignalingSessionId,
                    localPeerId = currentLocalDeviceId,
                    remotePeerId = remoteId,
                )
            )
            WebRtcConnectRequestOwner(
                signalingContextEpoch = peerAccessTokenContextEpoch,
                localSignalingSessionId = activeSignalingSessionId,
                remoteId = remoteId,
                remoteSignalingSessionId =
                    checkNotNull(session.remoteSignalingSessionId),
                requestId = pending.requestId,
            )
        }
    }

    fun hasPendingConnectRequest(remoteId: String): Boolean = withDataPlaneAuthorizationOperation {
        approvalStore.pendingInbound(
            signalingSessionId = activeSignalingSessionId,
            localPeerId = currentLocalDeviceId,
            remotePeerId = remoteId,
        ) != null
    }

    suspend fun sendTestSignal(message: SignalingMessage) {
        sendSignaling(message)
    }

    fun clearActiveSignalingSession() {
        activeSignalingSessionId = ""
    }

    fun activeSessionId(): String = activeSignalingSessionId

    fun acceptWssMessage(message: SignalingMessage): Boolean {
        return acceptAuthoritativeWssSignalingMessage(message)
    }

    suspend fun failPendingDeviceRpcOwner(
        remoteId: String,
        generation: Int,
        sessionInstanceId: String,
    ) {
        failPendingDeviceRpcRequests(
            reason = "test owner retired",
            remoteId = remoteId,
            generation = generation,
            sessionInstanceId = sessionInstanceId,
        )
    }

    fun session(remoteId: String): PeerSession? = peerSessions[remoteId]

    fun hasIssuedAccessToken(remoteId: String): Boolean = remoteId in issuedPeerAccessTokens

    fun consumeAccessTokenDelivery(remoteId: String): String? {
        return peerAccessTokenDeliveries.consume(remoteId)
    }

    companion object {
        const val ROOM_ID = "identity-test-room"
        const val LOCAL_SESSION_ID = "local-signaling-session-000001"
    }
}

private class RecordingSignalingClient : WebRtcRoomConnectionProbeClient {
    private val opened = MutableSharedFlow<Unit>()
    private val closed = MutableSharedFlow<Unit>()
    private val failures = MutableSharedFlow<Throwable>()
    private val inbound = MutableSharedFlow<SignalingMessage>()

    val sent = mutableListOf<SignalingMessage>()

    override val messages: Flow<SignalingMessage> = inbound
    override val openedEvents: Flow<Unit> = opened
    override val closedEvents: Flow<Unit> = closed
    override val failureEvents: Flow<Throwable> = failures

    override fun connect(scope: CoroutineScope) = Unit

    override suspend fun send(message: SignalingMessage) {
        sent += message
    }

    override suspend fun close() = Unit
}

private class SignalingIdentityDataChannel(
    override val label: String = "control",
) : WebRtcDataChannel {
    private val opened = MutableSharedFlow<Unit>()
    private val closed = MutableSharedFlow<Unit>()
    private val messages = MutableSharedFlow<ByteArray>()

    val sentFrames = mutableListOf<ByteArray>()

    override var state: WebRtcDataChannelState = WebRtcDataChannelState.Open
    override val bufferedAmount: Long = 0L
    override val onOpen: Flow<Unit> = opened
    override val onClose: Flow<Unit> = closed
    override val onMessage: Flow<ByteArray> = messages

    override fun send(data: ByteArray): Boolean {
        if (state != WebRtcDataChannelState.Open) return false
        sentFrames += data.copyOf()
        return true
    }

    override fun close() {
        state = WebRtcDataChannelState.Closed
        closed.tryEmit(Unit)
    }
}
