package com.folderspan.service.webrtc.controller.core

import com.folderspan.service.webrtc.controller.MultiPeerWebRtcController
import com.folderspan.service.webrtc.models.TransferDirection
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.models.WebRtcDataChannel
import com.folderspan.service.webrtc.models.WebRtcDataChannelState
import com.folderspan.service.webrtc.models.WebRtcPeerConnection
import com.folderspan.service.webrtc.transfer.ReceivedByteRangeTracker
import com.folderspan.service.webrtc.transfer.SpeedTracker
import com.folderspan.service.webrtc.transfer.WebRtcChunkCodec
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlEnvelope
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlType
import com.folderspan.service.webrtc.transfer.encodeWebRtcFileStreamControlEnvelope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import sun.misc.Unsafe
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MultiPeerWebRtcControllerReceiveOwnershipJvmTest {
    @Test
    fun concurrentCloseResetsCoalesceToLatestGeneration() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.ensureSession("peer-concurrent-close-reset")
        val cleanupEntered = CountDownLatch(1)
        val releaseCleanup = CountDownLatch(1)
        val transferId = "concurrent-close-target"
        val target = controller.prepareIncomingFileTarget(
            finalPath = "/virtual/concurrent-close-target.bin",
            totalBytes = 1L,
            transferId = transferId,
            writer = BlockingCleanupWriter(
                cleanupEntered = cleanupEntered,
                releaseCleanup = releaseCleanup,
            ),
        )
        session.receiveMutex.withLock {
            session.pendingIncomingFileTargets[transferId] = target
        }
        val initialGeneration = session.generation

        try {
            val firstClose = scope.async {
                controller.closeSessionPeerConnection(session)
            }
            assertTrue(
                cleanupEntered.await(BARRIER_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                "第一次 close 未进入受控 cleanup",
            )

            val secondClose = scope.async {
                controller.closeSessionPeerConnection(session)
            }
            withTimeout(BARRIER_TIMEOUT_MS) {
                secondClose.await()
            }

            assertEquals(initialGeneration + 2, session.generation)
            assertTrue(
                session.receiveStateGeneration < session.generation,
                "阻塞 cleanup 期间接收 gate 应保持关闭",
            )

            releaseCleanup.countDown()
            withTimeout(BARRIER_TIMEOUT_MS) {
                firstClose.await()
                while (session.receiveStateGeneration != session.generation) {
                    delay(10L)
                }
            }

            assertEquals(session.generation, session.receiveStateGeneration)
            assertTrue(
                session.receiveMutex.withLock {
                    session.pendingIncomingFileTargets.isEmpty()
                }
            )
        } finally {
            releaseCleanup.countDown()
            scope.cancel()
        }
    }

    @Test
    fun throwingCustomCleanupCannotPermanentlyCloseReceiveGate() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.ensureSession("peer-throwing-cleanup")
        val writer = ThrowingCleanupWriter()
        val transferId = "throwing-cleanup-target"
        val target = controller.prepareIncomingFileTarget(
            finalPath = "/virtual/throwing-cleanup-target.bin",
            totalBytes = 1L,
            transferId = transferId,
            writer = writer,
        )
        session.receiveMutex.withLock {
            session.pendingIncomingFileTargets[transferId] = target
        }
        val initialGeneration = session.generation

        try {
            controller.closeSessionPeerConnection(session)
            withTimeout(BARRIER_TIMEOUT_MS) {
                while (session.receiveStateGeneration != session.generation) {
                    delay(10L)
                }
            }

            assertEquals(initialGeneration + 1, session.generation)
            assertEquals(session.generation, session.receiveStateGeneration)
            assertEquals(1, writer.requestCleanupCalls.get())
            assertEquals(1, writer.cleanupCalls.get())
            assertTrue(
                session.receiveMutex.withLock {
                    session.pendingIncomingFileTargets.isEmpty()
                }
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun duplicateAndRetiredLegacyChannelEventsCannotAffectCurrentChannel() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.ensureSession("peer-legacy-channel-owner")
        session.remoteSignalingSessionId = "remote-legacy-session-0001"
        assertTrue(controller.bindPeerAuthorization(session))
        val generation = session.generation
        val retiredChannel = AcknowledgingDataChannel(label = "file")
        val duplicateChannel = AcknowledgingDataChannel(label = "file")
        val replacementChannel = AcknowledgingDataChannel(
            label = "file",
            initialState = WebRtcDataChannelState.Open,
        )
        val writtenChunks = ConcurrentLinkedQueue<ByteArray>()
        val transferId = "legacy-channel-owner-transfer"
        val target = controller.prepareIncomingFileTarget(
            finalPath = "/virtual/legacy-channel-owner.bin",
            totalBytes = 100L,
            transferId = transferId,
            writer = object : IncomingFileChunkWriter {
                override suspend fun writeChunk(
                    path: String,
                    fileSize: Long,
                    data: ByteArray,
                    offset: Long,
                ): Result<Boolean> {
                    writtenChunks.add(data.copyOf())
                    return Result.success(true)
                }
            },
        )
        try {
            controller.attachDataChannel(
                session = session,
                channel = retiredChannel,
                generation = generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            retiredChannel.awaitCollectors()

            controller.attachDataChannel(
                session = session,
                channel = duplicateChannel,
                generation = generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            assertEquals(WebRtcDataChannelState.Closed, duplicateChannel.state)
            assertEquals(1, duplicateChannel.closeCalls.get())
            assertSame(retiredChannel, session.legacyChannel)

            session.legacyChannel = null
            assertTrue(session.removeActiveChannel(generation, retiredChannel))
            controller.attachDataChannel(
                session = session,
                channel = replacementChannel,
                generation = generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            replacementChannel.awaitCollectors()
            assertSame(replacementChannel, session.legacyChannel)
            assertSame(session, controller.currentPeerSession(session.remoteId))
            assertSame(replacementChannel, session.primaryChannel())

            val transferControl = controller.registerFileStreamTransferControl(
                transferId = transferId,
                remoteId = session.remoteId,
                generation = generation,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                ownerSession = session,
                ownerChannel = replacementChannel,
            )
            val receiveState = MultiPeerWebRtcControllerCore.ReceiveTransferState(
                progressId = buildWebRtcTransferProgressId(session.remoteId, transferId),
                rawTransferId = transferId,
                ownerGeneration = generation,
                name = "legacy-channel-owner.bin",
                totalBytes = target.totalBytes,
                tracker = SpeedTracker { 0L }.apply { start() },
                striped = true,
                incomingFileTarget = target,
                transferControlState = transferControl,
                receivedRangeTracker = ReceivedByteRangeTracker(),
            )

            session.receiveMutex.withLock {
                assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
                session.receiveTransfers[transferId] = receiveState
                session.receiveOrder.add(transferId)
            }

            retiredChannel.emitMessageAndAwait(
                byteArrayOf(2) + WebRtcChunkCodec.encode(
                    transferId = transferId,
                    streamIndex = 0,
                    offset = 0L,
                    payload = byteArrayOf(1, 1),
                )
            )
            assertTrue(writtenChunks.isEmpty())

            replacementChannel.emitMessageAndAwait(
                byteArrayOf(2) + WebRtcChunkCodec.encode(
                    transferId = transferId,
                    streamIndex = 0,
                    offset = 0L,
                    payload = byteArrayOf(9, 9),
                )
            )
            assertEquals(1, writtenChunks.size)
            assertContentEquals(byteArrayOf(9, 9), writtenChunks.single())

            session.status = WebRtcConnectionStatus.Connected
            retiredChannel.emitCloseAndAwait()

            assertSame(replacementChannel, session.legacyChannel)
            assertTrue(replacementChannel in session.activeChannels)
            assertFalse(retiredChannel in session.activeChannels)
            assertEquals(WebRtcConnectionStatus.Connected, session.status)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun retiredNegotiationIdCannotBindAcrossReplacementPeerSessionWithSameIdentity() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val controller = MultiPeerWebRtcController(scope)
            val remoteId = "peer-negotiation-replay"
            val remoteSignalingSessionId = "peer-negotiation-replay-session"
            val retiredNegotiationId = "retired-negotiation-request-0001"
            val freshNegotiationId = "fresh-negotiation-request-000001"
            val retiredConnection = uninitializedPeerConnection()
            val replacementConnection = uninitializedPeerConnection()
            val retiredSession = controller.ensureSession(remoteId).also { session ->
                session.remoteSignalingSessionId = remoteSignalingSessionId
            }
            val retiredGeneration = retiredSession.generation

            try {
                assertTrue(
                    retiredSession.installPeerConnection(
                        expectedGeneration = retiredGeneration,
                        connection = retiredConnection,
                    )
                )
                assertTrue(
                    retiredSession.bindPeerConnectionNegotiationId(
                        expectedGeneration = retiredGeneration,
                        expectedConnection = retiredConnection,
                        negotiationId = retiredNegotiationId,
                    )
                )
                assertTrue(
                    retiredSession.retireConnectionResources(
                        expectedGeneration = retiredGeneration,
                        expectedConnection = retiredConnection,
                        reason = "test-negotiation-retirement",
                    ) != null
                )

                controller.peerSessions.remove(remoteId)
                val replacementSession = controller.ensureSession(remoteId).also { session ->
                    session.remoteSignalingSessionId = remoteSignalingSessionId
                }
                val replacementGeneration = replacementSession.generation
                assertTrue(
                    replacementSession.installPeerConnection(
                        expectedGeneration = replacementGeneration,
                        connection = replacementConnection,
                    )
                )

                assertFalse(
                    replacementSession.bindPeerConnectionNegotiationId(
                        expectedGeneration = replacementGeneration,
                        expectedConnection = replacementConnection,
                        negotiationId = retiredNegotiationId,
                    )
                )
                assertFalse(
                    replacementSession.isPeerConnectionNegotiationOwner(
                        expectedGeneration = replacementGeneration,
                        expectedConnection = replacementConnection,
                        negotiationId = retiredNegotiationId,
                    )
                )
                assertTrue(
                    replacementSession.bindPeerConnectionNegotiationId(
                        expectedGeneration = replacementGeneration,
                        expectedConnection = replacementConnection,
                        negotiationId = freshNegotiationId,
                    )
                )
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun controlClaimAndClosingGateRetireLegacyAndRejectLatePayloadChannels() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.ensureSession("peer-control-closing-gate")
        session.remoteSignalingSessionId = "peer-control-closing-gate-session"
        assertTrue(controller.bindPeerAuthorization(session))
        val generation = session.generation
        val transferId = "control-closing-gate-transfer"
        val legacyChannel = AcknowledgingDataChannel(
            label = "file",
            initialState = WebRtcDataChannelState.Open,
        )
        val controlChannel = AcknowledgingDataChannel(
            label = "control",
            initialState = WebRtcDataChannelState.Open,
        )
        val lateLegacyChannel = AcknowledgingDataChannel(
            label = "file",
            initialState = WebRtcDataChannelState.Open,
        )
        val lateStreamChannel = AcknowledgingDataChannel(
            label = "file:$transferId:0",
            initialState = WebRtcDataChannelState.Open,
        )
        val writtenChunks = ConcurrentLinkedQueue<ByteArray>()
        val target = controller.prepareIncomingFileTarget(
            finalPath = "/virtual/control-closing-gate.bin",
            totalBytes = 100L,
            transferId = transferId,
            writer = object : IncomingFileChunkWriter {
                override suspend fun writeChunk(
                    path: String,
                    fileSize: Long,
                    data: ByteArray,
                    offset: Long,
                ): Result<Boolean> {
                    writtenChunks.add(data.copyOf())
                    return Result.success(true)
                }
            },
        )
        val receiveState = MultiPeerWebRtcControllerCore.ReceiveTransferState(
            progressId = buildWebRtcTransferProgressId(session.remoteId, transferId),
            rawTransferId = transferId,
            ownerGeneration = generation,
            name = "control-closing-gate.bin",
            totalBytes = target.totalBytes,
            tracker = SpeedTracker { 0L }.apply { start() },
            striped = true,
            incomingFileTarget = target,
            receivedRangeTracker = ReceivedByteRangeTracker(),
        )
        val chunkFrame = byteArrayOf(2) + WebRtcChunkCodec.encode(
            transferId = transferId,
            streamIndex = 0,
            offset = 0L,
            payload = byteArrayOf(7, 7),
        )
        var dataPlaneReservationHeld = false

        try {
            controller.attachDataChannel(
                session = session,
                channel = legacyChannel,
                generation = generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            legacyChannel.awaitCollectors()
            session.receiveMutex.withLock {
                assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
                session.receiveTransfers[transferId] = receiveState
            }

            controller.attachDataChannel(
                session = session,
                channel = controlChannel,
                generation = generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            controlChannel.awaitCollectors()
            assertSame(controlChannel, session.controlChannel)
            assertEquals(WebRtcDataChannelState.Closed, legacyChannel.state)
            assertFalse(legacyChannel in session.activeChannels)
            assertFalse(session.ownsActiveChannel(
                expectedGeneration = generation,
                channel = legacyChannel,
                role = MultiPeerWebRtcControllerCore.ChannelRole.Legacy,
                isPersistentPayloadChannel = false,
            ))

            legacyChannel.emitMessageAndAwait(chunkFrame)
            assertTrue(writtenChunks.isEmpty())

            assertTrue(session.tryReserveDataPlaneSend(generation))
            dataPlaneReservationHeld = true
            controlChannel.emitCloseAndAwait()
            assertEquals(generation, session.generation)
            assertFalse(session.isConnectionGenerationActive(generation))

            controller.attachDataChannel(
                session = session,
                channel = lateLegacyChannel,
                generation = generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            controller.attachDataChannel(
                session = session,
                channel = lateStreamChannel,
                generation = generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            assertEquals(WebRtcDataChannelState.Closed, lateLegacyChannel.state)
            assertEquals(WebRtcDataChannelState.Closed, lateStreamChannel.state)
            assertFalse(lateLegacyChannel in session.activeChannels)
            assertFalse(lateStreamChannel in session.activeChannels)
            assertFalse(
                session.receiveMutex.withLock {
                    session.inboundStreamChannels.containsKey(transferId)
                }
            )

            controller.handleIncomingData(
                session = session,
                payload = chunkFrame,
                generation = generation,
                role = MultiPeerWebRtcControllerCore.ChannelRole.Legacy,
                label = lateLegacyChannel.label,
                streamInfo = null,
                sourceChannel = lateLegacyChannel,
                ingressPeerAccessTokenOwner = session.peerAccessTokenOwner(),
            )
            assertTrue(writtenChunks.isEmpty())

            assertTrue(session.releaseDataPlaneSendReservation())
            dataPlaneReservationHeld = false
            controller.completePendingConnectionCloseIfReady(session)
            withTimeout(BARRIER_TIMEOUT_MS) {
                while (
                    session.generation == generation ||
                    session.receiveStateGeneration != session.generation
                ) {
                    delay(10L)
                }
            }
            assertEquals(generation + 1, session.generation)
            assertTrue(writtenChunks.isEmpty())
        } finally {
            if (dataPlaneReservationHeld) {
                if (session.releaseDataPlaneSendReservation()) {
                    controller.completePendingConnectionCloseIfReady(session)
                }
            }
            scope.cancel()
        }
    }

    @Test
    fun oldControlStateCancellationAndResponseCannotAffectReplacementSession() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val remoteId = "peer-control-state-replacement"
        val transferId = "reused-control-state-transfer"
        val oldSession = controller.ensureSession(remoteId)
        oldSession.remoteSignalingSessionId = "old-control-state-session"
        val oldChannel = AcknowledgingDataChannel(
            label = "control",
            initialState = WebRtcDataChannelState.Open,
        )
        oldSession.controlChannel = oldChannel
        assertTrue(oldSession.registerActiveChannel(oldSession.generation, oldChannel))
        assertTrue(controller.bindPeerAuthorization(oldSession))
        val oldControl = controller.registerFileStreamTransferControl(
            transferId = transferId,
            remoteId = remoteId,
            generation = oldSession.generation,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
            ownerSession = oldSession,
        )
        assertSame(
            oldControl,
            controller.unregisterFileStreamTransferControl(oldControl),
        )

        controller.peerSessions.remove(remoteId)
        val replacementSession = controller.ensureSession(remoteId)
        replacementSession.remoteSignalingSessionId = "replacement-control-state-session"
        val replacementChannel = AcknowledgingDataChannel(
            label = "control",
            initialState = WebRtcDataChannelState.Open,
        )
        replacementSession.controlChannel = replacementChannel
        assertTrue(
            replacementSession.registerActiveChannel(
                replacementSession.generation,
                replacementChannel,
            )
        )
        assertTrue(controller.bindPeerAuthorization(replacementSession))
        val replacementControl = controller.registerFileStreamTransferControl(
            transferId = transferId,
            remoteId = remoteId,
            generation = replacementSession.generation,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
            ownerSession = replacementSession,
        )
        val replacementTarget = controller.prepareIncomingFileTarget(
            finalPath = "/virtual/replacement-control-target.bin",
            totalBytes = 1L,
            transferId = transferId,
            writer = NoopIncomingFileChunkWriter,
        ).copy(
            transferControlState = replacementControl,
            ownerGeneration = replacementSession.generation,
        )
        replacementSession.receiveMutex.withLock {
            assertTrue(replacementSession.receiveTransferBudget.tryAdmit(transferId))
            replacementSession.pendingIncomingFileTargets[transferId] = replacementTarget
        }
        val replacementWaiter = controller.registerPendingFileStreamControlResult(
            controlState = replacementControl,
            resultType = WebRtcFileStreamControlType.CancelTransferResult,
        )

        try {
            assertFalse(
                controller.cancelIncomingFileStreamTransfer(
                    session = replacementSession,
                    transferId = transferId,
                    reason = "旧控制状态迟到",
                    expectedControlState = oldControl,
                )
            )
            assertSame(
                replacementTarget,
                replacementSession.receiveMutex.withLock {
                    replacementSession.pendingIncomingFileTargets[transferId]
                },
            )
            assertTrue(replacementSession.receiveTransferBudget.isAdmitted(transferId))
            assertSame(
                replacementControl,
                controller.getFileStreamTransferControl(transferId),
            )
            assertFalse(controller.isFileStreamTransferCancelled(replacementControl))

            val resultFrame = byteArrayOf(FILE_STREAM_CONTROL_FRAME) +
                encodeWebRtcFileStreamControlEnvelope(
                    WebRtcFileStreamControlEnvelope(
                        type = WebRtcFileStreamControlType.CancelTransferResult,
                        transferId = transferId,
                        success = true,
                    )
                )
            controller.handleIncomingData(
                session = oldSession,
                payload = resultFrame,
                generation = oldSession.generation,
                role = MultiPeerWebRtcControllerCore.ChannelRole.Control,
                label = oldChannel.label,
                streamInfo = null,
                ingressPeerAccessTokenOwner = oldSession.peerAccessTokenOwner(),
            )
            assertFalse(replacementWaiter.isCompleted)

            controller.handleIncomingData(
                session = replacementSession,
                payload = resultFrame,
                generation = replacementSession.generation,
                role = MultiPeerWebRtcControllerCore.ChannelRole.Control,
                label = replacementChannel.label,
                streamInfo = null,
                ingressPeerAccessTokenOwner =
                    replacementSession.peerAccessTokenOwner(),
            )
            assertSame(
                replacementControl,
                controller.getFileStreamTransferControl(transferId),
            )
            assertTrue(
                withTimeout(BARRIER_TIMEOUT_MS) {
                    replacementWaiter.await()
                }.success
            )
        } finally {
            replacementSession.receiveMutex.withLock {
                replacementSession.pendingIncomingFileTargets.remove(transferId)
                replacementSession.receiveTransferBudget.release(transferId)
            }
            controller.unregisterPendingFileStreamControlResult(
                controlState = replacementControl,
                resultType = WebRtcFileStreamControlType.CancelTransferResult,
                deferred = replacementWaiter,
            )
            controller.unregisterFileStreamTransferControl(replacementControl)
            scope.cancel()
        }
    }

    @Test
    fun staleOrdinaryStreamCloseWithAbsentChannelMapCannotFinalizeReplacementState() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.ensureSession("peer-stream-close-absent-map")
        val generation = session.generation
        val transferId = "ordinary-stream-close-absent-map"
        val staleChannel = AcknowledgingDataChannel(
            label = "file:$transferId:0",
            initialState = WebRtcDataChannelState.Open,
        )
        val replacementState = receiveState(
            session = session,
            transferId = transferId,
            generation = generation,
            progressSuffix = "replacement",
        )

        try {
            session.receiveMutex.withLock {
                assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
                session.receiveTransfers[transferId] = replacementState
            }

            controller.handleStreamClosed(
                session = session,
                channel = staleChannel,
                label = staleChannel.label,
                isPersistentPayloadChannel = false,
                generation = generation,
            )

            assertSame(
                replacementState,
                session.receiveMutex.withLock {
                    session.receiveTransfers[transferId]
                },
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun staleOrdinaryStreamCloseBoundToOldStateCannotFinalizeSameGenerationReplacement() =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val controller = MultiPeerWebRtcController(scope)
            val session = controller.ensureSession("peer-stream-close-state-aba")
            val generation = session.generation
            val transferId = "ordinary-stream-close-state-aba"
            val staleChannel = AcknowledgingDataChannel(
                label = "file:$transferId:0",
                initialState = WebRtcDataChannelState.Open,
            )
            val retiredState = receiveState(
                session = session,
                transferId = transferId,
                generation = generation,
                progressSuffix = "retired",
            )
            val replacementState = receiveState(
                session = session,
                transferId = transferId,
                generation = generation,
                progressSuffix = "replacement",
            )

            try {
                session.receiveMutex.withLock {
                    assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
                    session.receiveTransfers[transferId] = replacementState
                    session.inboundStreamChannels[transferId] = mutableListOf(
                        MultiPeerWebRtcControllerCore.InboundStreamChannelBinding(
                            channel = staleChannel,
                            transferId = transferId,
                            ownerGeneration = generation,
                            receiveTransferState = retiredState,
                        )
                    )
                }

                controller.handleStreamClosed(
                    session = session,
                    channel = staleChannel,
                    label = staleChannel.label,
                    isPersistentPayloadChannel = false,
                    generation = generation,
                )

                session.receiveMutex.withLock {
                    assertSame(replacementState, session.receiveTransfers[transferId])
                    assertFalse(session.inboundStreamChannels.containsKey(transferId))
                }
            } finally {
                scope.cancel()
            }
        }

    private fun receiveState(
        session: MultiPeerWebRtcControllerCore.PeerSession,
        transferId: String,
        generation: Int,
        progressSuffix: String,
    ): MultiPeerWebRtcControllerCore.ReceiveTransferState {
        return MultiPeerWebRtcControllerCore.ReceiveTransferState(
            progressId = buildWebRtcTransferProgressId(
                peerId = session.remoteId,
                transferId = "$transferId-$progressSuffix",
            ),
            rawTransferId = transferId,
            ownerGeneration = generation,
            name = "$transferId.bin",
            totalBytes = 8L,
            tracker = SpeedTracker { 0L }.apply { start() },
            striped = true,
            receivedRangeTracker = ReceivedByteRangeTracker(),
        )
    }

    private class BlockingCleanupWriter(
        private val cleanupEntered: CountDownLatch,
        private val releaseCleanup: CountDownLatch,
    ) : IncomingFileChunkWriter {
        override suspend fun writeChunk(
            path: String,
            fileSize: Long,
            data: ByteArray,
            offset: Long,
        ): Result<Boolean> = Result.success(true)

        override fun cleanup(path: String) {
            cleanupEntered.countDown()
            check(releaseCleanup.await(BARRIER_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                "测试未释放 cleanup"
            }
        }
    }

    private class ThrowingCleanupWriter : IncomingFileChunkWriter {
        val requestCleanupCalls = AtomicInteger(0)
        val cleanupCalls = AtomicInteger(0)

        override suspend fun writeChunk(
            path: String,
            fileSize: Long,
            data: ByteArray,
            offset: Long,
        ): Result<Boolean> = Result.success(true)

        override fun requestCleanup(path: String) {
            requestCleanupCalls.incrementAndGet()
            error("requestCleanup failure")
        }

        override fun cleanup(path: String) {
            cleanupCalls.incrementAndGet()
            error("cleanup failure")
        }
    }

    private object NoopIncomingFileChunkWriter : IncomingFileChunkWriter {
        override suspend fun writeChunk(
            path: String,
            fileSize: Long,
            data: ByteArray,
            offset: Long,
        ): Result<Boolean> = Result.success(true)
    }

    private fun uninitializedPeerConnection(): WebRtcPeerConnection {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply {
            isAccessible = true
        }
        val unsafe = field.get(null) as Unsafe
        return unsafe.allocateInstance(WebRtcPeerConnection::class.java) as WebRtcPeerConnection
    }

    private class AcknowledgingDataChannel(
        override val label: String,
        initialState: WebRtcDataChannelState = WebRtcDataChannelState.Connecting,
    ) : WebRtcDataChannel {
        private data class Delivery<T>(
            val value: T,
            val processed: CompletableDeferred<Unit>,
        )

        private val closeEvents = MutableSharedFlow<Delivery<Unit>>()
        private val messageEvents = MutableSharedFlow<Delivery<ByteArray>>()
        private var currentState = initialState

        val closeCalls = AtomicInteger(0)

        override val state: WebRtcDataChannelState
            get() = currentState
        override val bufferedAmount: Long = 0L
        override val onOpen: Flow<Unit> = emptyFlow()
        override val onClose: Flow<Unit> = flow {
            closeEvents.collect { delivery ->
                try {
                    emit(Unit)
                } finally {
                    delivery.processed.complete(Unit)
                }
            }
        }
        override val onMessage: Flow<ByteArray> = flow {
            messageEvents.collect { delivery ->
                try {
                    emit(delivery.value)
                } finally {
                    delivery.processed.complete(Unit)
                }
            }
        }

        override fun send(data: ByteArray): Boolean = state != WebRtcDataChannelState.Closed

        override fun close() {
            closeCalls.incrementAndGet()
            currentState = WebRtcDataChannelState.Closed
        }

        suspend fun awaitCollectors() {
            withTimeout(BARRIER_TIMEOUT_MS) {
                closeEvents.subscriptionCount.first { it > 0 }
                messageEvents.subscriptionCount.first { it > 0 }
            }
        }

        suspend fun emitMessageAndAwait(data: ByteArray) {
            val delivery = Delivery(
                value = data,
                processed = CompletableDeferred(),
            )
            messageEvents.emit(delivery)
            withTimeout(BARRIER_TIMEOUT_MS) {
                delivery.processed.await()
            }
        }

        suspend fun emitCloseAndAwait() {
            currentState = WebRtcDataChannelState.Closed
            val delivery = Delivery(
                value = Unit,
                processed = CompletableDeferred(),
            )
            closeEvents.emit(delivery)
            withTimeout(BARRIER_TIMEOUT_MS) {
                delivery.processed.await()
            }
        }
    }

    private companion object {
        const val BARRIER_TIMEOUT_MS = 10_000L
        const val FILE_STREAM_CONTROL_FRAME: Byte = 6
    }
}
