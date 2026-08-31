package com.folderspan.service.webrtc

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.normalizeWebRtcRemoteProtocolId
import com.folderspan.service.path.buildDevicePathEntries
import com.folderspan.service.path.restoreDevicePathEntries
import com.folderspan.service.webrtc.client.WebRtcDeviceFileClient
import com.folderspan.service.webrtc.controller.MultiPeerWebRtcController
import com.folderspan.service.webrtc.controller.core.*
import com.folderspan.service.webrtc.download.WebRtcBrowserZipFileWriter
import com.folderspan.service.webrtc.download.WebRtcBrowserZipSession
import com.folderspan.service.webrtc.download.isAllowedWebRtcBrowserDownloadContext
import com.folderspan.service.webrtc.download.webRtcBrowserZipExpectedEntryCount
import com.folderspan.service.webrtc.models.*
import com.folderspan.service.webrtc.signaling.SignalingDevice
import com.folderspan.service.webrtc.signaling.buildBrowserWebRtcConfig
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.service.http.archive.FolderSpanArchiveTransferResult
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.test.createInMemorySettings
import com.folderspan.test.runSuspendTest
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.*
import strings.AppStrings
import kotlin.test.*

class MultiPeerWebRtcControllerTest {
    @Test
    fun missingArchiveCapabilityRpcIsNotDowngradedToUnsupportedCapabilities() = runSuspendTest {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val client = WebRtcDeviceFileClient(MultiPeerWebRtcController(scope), "missing-peer")

            assertFailsWith<IllegalStateException> {
                client.archiveCapabilities()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun archiveFramesRoundTripWithoutAggregatingChunks() {
        val first = WebRtcArchiveFrame(
            transferId = "archive-1",
            type = WebRtcArchiveFrameType.Chunk,
            sequence = 0,
            payload = ByteArray(64 * 1024) { 7 },
        )
        val restored = decodeWebRtcArchiveFrame(encodeWebRtcArchiveFrame(first))
        val sequence = WebRtcArchiveFrameSequence()

        sequence.acceptChunk(restored)
        sequence.acceptTerminal(
            WebRtcArchiveFrame("archive-1", WebRtcArchiveFrameType.Complete, sequence = 1),
            WebRtcArchiveFrameType.Complete,
        )

        assertEquals(first.transferId, restored.transferId)
        assertContentEquals(first.payload, restored.payload)
        assertFailsWith<IllegalArgumentException> {
            WebRtcArchiveFrameSequence().acceptChunk(first.copy(sequence = 2))
        }
    }

    @Test
    fun archiveResultTrailerPreservesPartialCommit() {
        val trailer = WebRtcArchiveTransferTrailer(
            result = FolderSpanArchiveTransferResult(listOf("done.txt"), 12L),
            errorMessage = "truncated",
        )

        val restored = ProtoBufCodec.decode<WebRtcArchiveTransferTrailer>(ProtoBufCodec.encode(trailer))

        assertEquals(listOf("done.txt"), restored.result.completedRelativePaths)
        assertEquals(12L, restored.result.committedFileBytes)
        assertEquals("truncated", restored.errorMessage)
    }

    @Test
    fun archiveSequenceRejectsTruncatedTerminalAndRoundTripsCancellation() {
        val sequence = WebRtcArchiveFrameSequence()
        sequence.acceptChunk(
            WebRtcArchiveFrame("archive-2", WebRtcArchiveFrameType.Chunk, sequence = 0, payload = byteArrayOf(1))
        )

        assertFailsWith<IllegalArgumentException> {
            sequence.acceptTerminal(
                WebRtcArchiveFrame("archive-2", WebRtcArchiveFrameType.Complete, sequence = 2),
                WebRtcArchiveFrameType.Complete,
            )
        }
        val cancel = WebRtcArchiveFrame(
            transferId = "archive-2",
            type = WebRtcArchiveFrameType.Cancel,
            sequence = 1,
            errorMessage = "cancelled",
        )
        val restored = decodeWebRtcArchiveFrame(encodeWebRtcArchiveFrame(cancel))
        sequence.acceptTerminal(restored, WebRtcArchiveFrameType.Cancel)

        assertEquals("cancelled", restored.errorMessage)
    }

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
    fun httpSignalingOpenedMarksCurrentRoomConnected() {
        val config = buildBrowserWebRtcConfig("http://127.0.0.1:12040")
        val staleConfig = buildBrowserWebRtcConfig("http://127.0.0.1:12041")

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
    fun reorderBookmarksDeviceRpcEnvelopeRoundTrips() {
        SettingsUtils.init(createInMemorySettings())
        val envelope = WebRtcDeviceRpcEnvelope(
            requestId = "bookmark-reorder-1",
            method = WebRtcDeviceRpcMethod.ReorderBookmarks,
            payload = byteArrayOf(4, 5, 6),
        )

        val decoded = decodeWebRtcDeviceRpcEnvelope(encodeWebRtcDeviceRpcEnvelope(envelope))

        assertEquals(WebRtcDeviceRpcMethod.ReorderBookmarks, decoded.method)
        assertContentEquals(envelope.payload, decoded.payload)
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
        val error = IllegalStateException(AppStrings.ui_the_file_is_saved_locally_not_in_memory)

        val formatted = formatWebRtcFileReadFailure(error)

        assertEquals(
            AppStrings.webrtc_read_file_failed_with_detail.format(
                detail = AppStrings.ui_the_file_is_saved_locally_not_in_memory
            ),
            formatted,
        )
    }

    @Test
    fun fileReadFailureFallsBackToGenericReason() {
        val formatted = formatWebRtcFileReadFailure(null)

        assertEquals(AppStrings.webrtc_read_file_failed, formatted)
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
                direction = TransferDirection.Receive,
                localSendsPayload = false,
            )

            val cancelResult = controller.cancelFileStreamTransfer("transfer-cancel", AppStrings.ui_test_multi_peer_web_rtc_controller_user_canceled_transmission)
            assertTrue(cancelResult.isSuccess && cancelResult.getOrDefault(false))

            val error = assertFailsWith<CancellationException> {
                controller.awaitFileStreamTransferRunning(control)
            }
            assertEquals(AppStrings.ui_test_multi_peer_web_rtc_controller_user_canceled_transmission, error.message)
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
            assertEquals(AppStrings.webrtc_file_stream_control_timeout, result.exceptionOrNull()?.message)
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
                direction = TransferDirection.Send,
                localSendsPayload = true,
            )

            controller.failFileStreamTransferControlsForPeer("peer-c", AppStrings.ui_connection_closed)

            val error = assertFailsWith<CancellationException> {
                controller.awaitFileStreamTransferRunning(control)
            }
            assertEquals(AppStrings.ui_connection_closed, error.message)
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
