package com.folderspan.service.webrtc.controller.core

import com.folderspan.service.webrtc.controller.MultiPeerWebRtcController
import com.folderspan.service.webrtc.models.TransferDirection
import com.folderspan.service.webrtc.models.WebRtcDataChannel
import com.folderspan.service.webrtc.models.WebRtcDataChannelState
import com.folderspan.service.webrtc.transfer.ReceivedByteRangeTracker
import com.folderspan.service.webrtc.transfer.SpeedTracker
import com.folderspan.service.webrtc.transfer.WebRtcChunkCodec
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlEnvelope
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MultiPeerWebRtcControllerSinkLinearizationJvmTest {
    @Test
    fun inMemoryFinalizeRechecksCancellationBeforePublishingSuccess() {
        var publicationChecks = 0
        var publicationAllowed = false

        val cancelledResult = finalizeInMemoryReceiveResult(
            success = true,
            errorMessage = "",
        ) {
            publicationChecks += 1
            publicationAllowed
        }

        assertTrue(cancelledResult.isFailure)
        assertEquals("接收任务已取消", cancelledResult.exceptionOrNull()?.message)
        assertEquals(1, publicationChecks)

        publicationAllowed = true
        val activeResult = finalizeInMemoryReceiveResult(
            success = true,
            errorMessage = "",
        ) {
            publicationChecks += 1
            publicationAllowed
        }
        activeResult.assertSucceeded()
        assertEquals(2, publicationChecks)
    }

    @Test
    fun staleOwnerWriteSerializesReplacementAndCannotOverwriteFinalPath() = runBlocking {
        withTempDir("webrtc-controller-stale-write-") { directory ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val controller = MultiPeerWebRtcController(scope)
            val session = controller.ensureSession("peer-stale-writer")
            session.remoteSignalingSessionId = "peer-stale-writer-signaling-session"
            assertTrue(controller.bindPeerAuthorization(session))
            val staleChannel = OpenDataChannel(label = "control")
            controller.attachDataChannel(
                session = session,
                channel = staleChannel,
                generation = session.generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            val transferId = "reused-stale-writer-transfer"
            val staleGeneration = session.generation
            val staleControl = controller.registerFileStreamTransferControl(
                transferId = transferId,
                remoteId = session.remoteId,
                generation = staleGeneration,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
                ownerSession = session,
                ownerChannel = staleChannel,
            )
            val finalFile = File(directory, "received.bin")
            val staleBytes = byteArrayOf(1, 2, 3)
            val replacementBytes = byteArrayOf(7, 8, 9)
            val staleWriteEntered = CompletableDeferred<Unit>()
            val resumeStaleWrite = CompletableDeferred<Unit>()
            val replacementWriteEntered = CompletableDeferred<Unit>()
            val replacementCommitEntered = CompletableDeferred<Unit>()
            val staleWriter = BarrierIncomingFileChunkWriter(
                delegate = OwnerScopedFileSystemIncomingFileChunkWriter(
                    finalPath = finalFile.absolutePath,
                    expectedBytes = staleBytes.size.toLong(),
                    ownerToken = "stale-controller-owner",
                ),
                beforeWrite = {
                    staleWriteEntered.complete(Unit)
                    resumeStaleWrite.await()
                },
            )
            val staleTarget = controller.prepareIncomingFileTarget(
                finalPath = finalFile.absolutePath,
                totalBytes = staleBytes.size.toLong(),
                transferId = transferId,
                writer = staleWriter,
            ).copy(
                transferControlState = staleControl,
                ownerGeneration = staleGeneration,
            )
            staleTarget.prepare().assertSucceeded()
            val staleState = receiveState(
                session = session,
                transferId = transferId,
                generation = staleGeneration,
                target = staleTarget,
                control = staleControl,
            )
            session.receiveMutex.lock()
            try {
                assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
                session.receiveTransfers[transferId] = staleState
                session.pendingIncomingFileTargets[transferId] = staleTarget
            } finally {
                session.receiveMutex.unlock()
            }

            try {
                val staleReceive = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    controller.handleIncomingData(
                        session = session,
                        payload = chunkFrame(transferId, staleBytes),
                        generation = staleGeneration,
                        role = MultiPeerWebRtcControllerCore.ChannelRole.Control,
                        label = staleChannel.label,
                        streamInfo = null,
                        sourceChannel = staleChannel,
                        ingressPeerAccessTokenOwner =
                            session.peerAccessTokenOwner(),
                    )
                }
                withTimeout(BARRIER_TIMEOUT_MS) {
                    staleWriteEntered.await()
                }
                assertFalse(staleReceive.isCompleted)

                val replacementGeneration = staleGeneration + 1
                assertSame(
                    staleControl,
                    controller.unregisterFileStreamTransferControl(staleControl),
                )
                session.controlChannel = null
                assertTrue(session.removeActiveChannel(staleGeneration, staleChannel))
                session.receiveMutex.withLock {
                    session.generation = replacementGeneration
                    session.receiveStateGeneration = replacementGeneration
                }
                val replacementChannel = OpenDataChannel(label = "control")
                controller.attachDataChannel(
                    session = session,
                    channel = replacementChannel,
                    generation = replacementGeneration,
                    origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
                )
                val replacementControl = controller.registerFileStreamTransferControl(
                    transferId = transferId,
                    remoteId = session.remoteId,
                    generation = replacementGeneration,
                    direction = TransferDirection.Receive,
                    localSendsPayload = false,
                    requireNew = true,
                    ownerSession = session,
                    ownerChannel = replacementChannel,
                )
                val replacementWriter = BarrierIncomingFileChunkWriter(
                    delegate = OwnerScopedFileSystemIncomingFileChunkWriter(
                        finalPath = finalFile.absolutePath,
                        expectedBytes = replacementBytes.size.toLong(),
                        ownerToken = "replacement-controller-owner",
                    ),
                    beforeWrite = {
                        replacementWriteEntered.complete(Unit)
                    },
                    beforeCommit = {
                        replacementCommitEntered.complete(Unit)
                    },
                )
                val replacementTarget = controller.prepareIncomingFileTarget(
                    finalPath = finalFile.absolutePath,
                    totalBytes = replacementBytes.size.toLong(),
                    transferId = transferId,
                    writer = replacementWriter,
                ).copy(
                    transferControlState = replacementControl,
                    ownerGeneration = replacementGeneration,
                )
                replacementTarget.prepare().assertSucceeded()
                val replacementState = receiveState(
                    session = session,
                    transferId = transferId,
                    generation = replacementGeneration,
                    target = replacementTarget,
                    control = replacementControl,
                )
                session.receiveMutex.lock()
                try {
                    session.receiveTransfers[transferId] = replacementState
                    session.pendingIncomingFileTargets[transferId] = replacementTarget
                } finally {
                    session.receiveMutex.unlock()
                }

                val replacementReceive = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    controller.handleIncomingData(
                        session = session,
                        payload = chunkFrame(transferId, replacementBytes),
                        generation = replacementGeneration,
                        role = MultiPeerWebRtcControllerCore.ChannelRole.Control,
                        label = replacementChannel.label,
                        streamInfo = null,
                        sourceChannel = replacementChannel,
                        ingressPeerAccessTokenOwner =
                            session.peerAccessTokenOwner(),
                    )
                }
                assertFalse(replacementWriteEntered.isCompleted)
                assertFalse(replacementCommitEntered.isCompleted)
                assertFalse(replacementReceive.isCompleted)

                resumeStaleWrite.complete(Unit)
                withTimeout(BARRIER_TIMEOUT_MS) {
                    staleReceive.await()
                    replacementReceive.await()
                    replacementWriteEntered.await()
                    replacementCommitEntered.await()
                }
                controller.cleanupIncomingFileTarget(staleTarget)

                assertContentEquals(replacementBytes, finalFile.readBytes())
                assertFalse(
                    File(directory, ".folderspan-webrtc-stale-controller-owner.part").exists()
                )
            } finally {
                resumeStaleWrite.complete(Unit)
                scope.cancel()
            }
        }
    }

    @Test
    fun pendingCloseWaitsForClaimedPublishThenRetiresBeforeReplacementPublish() = runBlocking {
        withTempDir("webrtc-controller-publish-stripe-") { directory ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val controller = MultiPeerWebRtcController(scope)
            val session = controller.ensureSession("peer-publish-stripe")
            session.remoteSignalingSessionId = "peer-publish-stripe-signaling-session"
            assertTrue(controller.bindPeerAuthorization(session))
            val transferId = "reused-publish-stripe-transfer"
            val finalFile = File(directory, "received.bin")
            val staleBytes = byteArrayOf(3, 3, 3)
            val replacementBytes = byteArrayOf(9, 9, 9)
            val staleCommitEntered = CompletableDeferred<Unit>()
            val resumeStaleCommit = CompletableDeferred<Unit>()
            val replacementCommitEntered = CompletableDeferred<Unit>()
            val staleChannel = OpenDataChannel(label = "control")
            controller.attachDataChannel(
                session = session,
                channel = staleChannel,
                generation = session.generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            val staleGeneration = session.generation
            val staleControl = controller.registerFileStreamTransferControl(
                transferId = transferId,
                remoteId = session.remoteId,
                generation = staleGeneration,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
                ownerSession = session,
                ownerChannel = staleChannel,
            )
            val staleWriter = BarrierIncomingFileChunkWriter(
                delegate = OwnerScopedFileSystemIncomingFileChunkWriter(
                    finalPath = finalFile.absolutePath,
                    expectedBytes = staleBytes.size.toLong(),
                    ownerToken = "claimed-stale-owner",
                ),
                beforeCommit = {
                    staleCommitEntered.complete(Unit)
                    resumeStaleCommit.await()
                },
            )
            val staleTarget = controller.prepareIncomingFileTarget(
                finalPath = finalFile.absolutePath,
                totalBytes = staleBytes.size.toLong(),
                transferId = transferId,
                writer = staleWriter,
            ).copy(
                transferControlState = staleControl,
                ownerGeneration = staleGeneration,
            )
            staleTarget.prepare().assertSucceeded()
            val staleState = receiveState(
                session = session,
                transferId = transferId,
                generation = staleGeneration,
                target = staleTarget,
                control = staleControl,
            )
            session.receiveMutex.lock()
            try {
                assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
                session.receiveTransfers[transferId] = staleState
                session.pendingIncomingFileTargets[transferId] = staleTarget
            } finally {
                session.receiveMutex.unlock()
            }

            try {
                val staleReceive = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    controller.handleIncomingData(
                        session = session,
                        payload = chunkFrame(transferId, staleBytes),
                        generation = staleGeneration,
                        role = MultiPeerWebRtcControllerCore.ChannelRole.Control,
                        label = staleChannel.label,
                        streamInfo = null,
                        sourceChannel = staleChannel,
                        ingressPeerAccessTokenOwner =
                            session.peerAccessTokenOwner(),
                    )
                }
                withTimeout(BARRIER_TIMEOUT_MS) {
                    staleCommitEntered.await()
                }
                assertFalse(staleReceive.isCompleted)
                assertTrue(
                    session.receiveMutex.withLock {
                        session.receiveTransfers.containsKey(transferId)
                    }
                )

                val closeResult = controller.closeSessionResources(
                    session = session,
                    reason = "test-close-during-publish",
                    expectedGeneration = staleGeneration,
                )
                assertNull(closeResult)
                assertEquals(staleGeneration, session.generation)
                assertFalse(session.isConnectionGenerationActive(staleGeneration))
                assertNull(
                    session.tryAcquireFilePublishLease(
                        expectedGeneration = staleGeneration,
                        expectedFileStreamControl = staleControl,
                    )
                )
                val rejectedDuringClose = OpenDataChannel(label = "control")
                controller.attachDataChannel(
                    session = session,
                    channel = rejectedDuringClose,
                    generation = staleGeneration,
                    origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
                )
                assertEquals(WebRtcDataChannelState.Closed, rejectedDuringClose.state)

                resumeStaleCommit.complete(Unit)
                withTimeout(BARRIER_TIMEOUT_MS) {
                    staleReceive.await()
                    while (
                        session.generation == staleGeneration ||
                        session.receiveStateGeneration != session.generation
                    ) {
                        delay(10L)
                    }
                }
                assertEquals(staleGeneration + 1, session.generation)
                assertContentEquals(staleBytes, finalFile.readBytes())

                val replacementGeneration = session.generation
                val replacementChannel = OpenDataChannel(label = "control")
                controller.attachDataChannel(
                    session = session,
                    channel = replacementChannel,
                    generation = replacementGeneration,
                    origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
                )
                assertSame(replacementChannel, session.controlChannel)
                val replacementControl = controller.registerFileStreamTransferControl(
                    transferId = transferId,
                    remoteId = session.remoteId,
                    generation = replacementGeneration,
                    direction = TransferDirection.Receive,
                    localSendsPayload = false,
                    requireNew = true,
                    ownerSession = session,
                    ownerChannel = replacementChannel,
                )
                val replacementWriter = BarrierIncomingFileChunkWriter(
                    delegate = OwnerScopedFileSystemIncomingFileChunkWriter(
                        finalPath = finalFile.absolutePath,
                        expectedBytes = replacementBytes.size.toLong(),
                        ownerToken = "current-replacement-owner",
                    ),
                    beforeCommit = {
                        replacementCommitEntered.complete(Unit)
                    },
                )
                val replacementTarget = controller.prepareIncomingFileTarget(
                    finalPath = finalFile.absolutePath,
                    totalBytes = replacementBytes.size.toLong(),
                    transferId = transferId,
                    writer = replacementWriter,
                ).copy(
                    transferControlState = replacementControl,
                    ownerGeneration = replacementGeneration,
                )
                replacementTarget.prepare().assertSucceeded()
                val replacementState = receiveState(
                    session = session,
                    transferId = transferId,
                    generation = replacementGeneration,
                    target = replacementTarget,
                    control = replacementControl,
                )
                session.receiveMutex.lock()
                try {
                    assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
                    session.receiveTransfers[transferId] = replacementState
                    session.pendingIncomingFileTargets[transferId] = replacementTarget
                } finally {
                    session.receiveMutex.unlock()
                }
                val replacementReceive = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    controller.handleIncomingData(
                        session = session,
                        payload = chunkFrame(transferId, replacementBytes),
                        generation = replacementGeneration,
                        role = MultiPeerWebRtcControllerCore.ChannelRole.Control,
                        label = replacementChannel.label,
                        streamInfo = null,
                        sourceChannel = replacementChannel,
                        ingressPeerAccessTokenOwner =
                            session.peerAccessTokenOwner(),
                    )
                }
                withTimeout(BARRIER_TIMEOUT_MS) {
                    replacementReceive.await()
                    replacementCommitEntered.await()
                }

                assertEquals(replacementGeneration, session.generation)
                assertContentEquals(replacementBytes, finalFile.readBytes())
            } finally {
                resumeStaleCommit.complete(Unit)
                scope.cancel()
            }
        }
    }

    @Test
    fun claimedPublishLeaseOrdersBeforePeerOwnerRetirementAndBlocksLaterClaims() = runBlocking {
        val fixture = createClaimedPublishFixture(
            remoteId = "peer-owner-retirement-lease",
            transferId = "owner-retirement-lease",
        )
        var leaseReleased = false
        try {
            assertEquals(
                fixture.owner,
                fixture.controller.revokePeerAuthorization(
                    remoteId = fixture.session.remoteId,
                    reason = "test-owner-retirement",
                    ownerSession = fixture.session,
                    expectedOwner = fixture.owner,
                ),
            )
            assertNull(
                fixture.session.tryAcquireFilePublishLease(
                    expectedGeneration = fixture.session.generation,
                    expectedFileStreamControl = fixture.control,
                )
            )
            assertFalse(fixture.session.releaseFilePublishLease(fixture.lease))
            leaseReleased = true
        } finally {
            if (!leaseReleased) {
                runCatching { fixture.session.releaseFilePublishLease(fixture.lease) }
            }
            fixture.scope.cancel()
        }
    }

    @Test
    fun claimedPublishLeaseOrdersBeforeContextRetirementAndBlocksLaterClaims() = runBlocking {
        val fixture = createClaimedPublishFixture(
            remoteId = "peer-context-retirement-lease",
            transferId = "context-retirement-lease",
        )
        var leaseReleased = false
        try {
            assertEquals(
                fixture.owner.contextEpoch,
                fixture.controller.retirePeerAccessTokenContext(
                    reason = "test-context-retirement",
                ),
            )
            assertNull(
                fixture.session.tryAcquireFilePublishLease(
                    expectedGeneration = fixture.session.generation,
                    expectedFileStreamControl = fixture.control,
                )
            )
            assertFalse(fixture.session.releaseFilePublishLease(fixture.lease))
            leaseReleased = true
        } finally {
            if (!leaseReleased) {
                runCatching { fixture.session.releaseFilePublishLease(fixture.lease) }
            }
            fixture.scope.cancel()
        }
    }

    @Test
    fun claimedPublishLeaseOrdersBeforeControlRetirementAndBlocksLaterClaims() = runBlocking {
        val fixture = createClaimedPublishFixture(
            remoteId = "peer-control-retirement-lease",
            transferId = "control-retirement-lease",
        )
        var leaseReleased = false
        try {
            assertSame(
                fixture.control,
                fixture.controller.unregisterFileStreamTransferControl(fixture.control),
            )
            assertNull(
                fixture.session.tryAcquireFilePublishLease(
                    expectedGeneration = fixture.session.generation,
                    expectedFileStreamControl = fixture.control,
                )
            )
            assertFalse(fixture.session.releaseFilePublishLease(fixture.lease))
            leaseReleased = true
        } finally {
            if (!leaseReleased) {
                runCatching { fixture.session.releaseFilePublishLease(fixture.lease) }
            }
            fixture.scope.cancel()
        }
    }

    @Test
    fun publishLeaseRejectsForeignAndDuplicateReleaseWithoutLosingReservation() = runBlocking {
        val fixture = createClaimedPublishFixture(
            remoteId = "peer-release-lease",
            transferId = "release-lease",
        )
        var leaseReleased = false
        try {
            val foreignSession = fixture.controller.ensureSession("peer-foreign-release")
            assertFailsWith<IllegalArgumentException> {
                foreignSession.releaseFilePublishLease(fixture.lease)
            }

            assertFalse(fixture.session.releaseFilePublishLease(fixture.lease))
            leaseReleased = true
            assertFailsWith<IllegalStateException> {
                fixture.session.releaseFilePublishLease(fixture.lease)
            }
        } finally {
            if (!leaseReleased) {
                runCatching { fixture.session.releaseFilePublishLease(fixture.lease) }
            }
            fixture.scope.cancel()
        }
        Unit
    }

    @Test
    fun staleTransferResultCannotBorrowReplacementControlWithSameTransferId() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val remoteId = "peer-terminal-control-replacement"
        val transferId = "terminal-control-replacement"
        val oldSession = controller.ensureSession(remoteId)
        oldSession.remoteSignalingSessionId = "old-terminal-control-signaling-session"
        assertTrue(controller.bindPeerAuthorization(oldSession))
        val oldChannel = OpenDataChannel(label = "control")
        controller.attachDataChannel(
            session = oldSession,
            channel = oldChannel,
            generation = oldSession.generation,
            origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
        )
        val oldOwner = oldSession.peerAccessTokenOwner()
        val oldControl = controller.registerFileStreamTransferControl(
            transferId = transferId,
            remoteId = remoteId,
            generation = oldSession.generation,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
            requireNew = true,
            ownerSession = oldSession,
            ownerChannel = oldChannel,
            peerAccessTokenOwner = oldOwner,
        )
        assertSame(oldControl, controller.unregisterFileStreamTransferControl(oldControl))
        assertEquals(
            oldOwner,
            controller.revokePeerAuthorization(
                remoteId = remoteId,
                reason = "test-terminal-control-replacement",
                ownerSession = oldSession,
                expectedOwner = oldOwner,
            ),
        )
        controller.withDataPlaneAuthorizationOperation {
            assertSame(oldSession, controller.peerSessions.remove(remoteId))
        }

        val replacementSession = controller.ensureSession(remoteId)
        replacementSession.remoteSignalingSessionId =
            "replacement-terminal-control-signaling-session"
        assertTrue(controller.bindPeerAuthorization(replacementSession))
        val replacementChannel = OpenDataChannel(label = "control")
        controller.attachDataChannel(
            session = replacementSession,
            channel = replacementChannel,
            generation = replacementSession.generation,
            origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
        )
        val replacementOwner = replacementSession.peerAccessTokenOwner()
        val replacementControl = controller.registerFileStreamTransferControl(
            transferId = transferId,
            remoteId = remoteId,
            generation = replacementSession.generation,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
            requireNew = true,
            ownerSession = replacementSession,
            ownerChannel = replacementChannel,
            peerAccessTokenOwner = replacementOwner,
        )
        val terminalEnvelope = WebRtcFileStreamControlEnvelope(
            type = WebRtcFileStreamControlType.TransferResult,
            transferId = transferId,
            success = true,
        )

        try {
            assertFalse(
                controller.sendFileStreamControlEnvelope(
                    session = oldSession,
                    envelope = terminalEnvelope,
                    expectedControlState = oldControl,
                )
            )
            assertTrue(
                oldChannel.sentFrames.none { frame ->
                    frame.firstOrNull() == FILE_STREAM_CONTROL_FRAME
                }
            )
            assertTrue(
                replacementChannel.sentFrames.none { frame ->
                    frame.firstOrNull() == FILE_STREAM_CONTROL_FRAME
                }
            )
            assertSame(
                replacementControl,
                controller.getFileStreamTransferControl(transferId),
            )

            assertTrue(
                controller.sendFileStreamControlEnvelope(
                    session = replacementSession,
                    envelope = terminalEnvelope,
                    expectedControlState = replacementControl,
                )
            )
            val replacementControlFrames = replacementChannel.sentFrames.filter { frame ->
                frame.firstOrNull() == FILE_STREAM_CONTROL_FRAME
            }
            assertEquals(1, replacementControlFrames.size)
            assertEquals(
                FILE_STREAM_CONTROL_FRAME,
                replacementControlFrames.single().first(),
            )
        } finally {
            controller.unregisterFileStreamTransferControl(replacementControl)
            scope.cancel()
        }
    }

    @Test
    fun finalResultNotificationCannotKeepNonCancellableFinalizeBlocked() = runBlocking {
        withTempDir("webrtc-controller-final-result-timeout-") { directory ->
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val controller = MultiPeerWebRtcController(scope)
            val session = controller.ensureSession("peer-final-result-timeout")
            session.remoteSignalingSessionId = "peer-final-result-timeout-signaling-session"
            assertTrue(controller.bindPeerAuthorization(session))
            val blockedChannel = OpenDataChannel(
                label = "control",
                bufferedAmountBytes = 8L * 1024L * 1024L,
            )
            controller.attachDataChannel(
                session = session,
                channel = blockedChannel,
                generation = session.generation,
                origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
            )
            val transferId = "bounded-final-result-transfer"
            val generation = session.generation
            val control = controller.registerFileStreamTransferControl(
                transferId = transferId,
                remoteId = session.remoteId,
                generation = generation,
                direction = TransferDirection.Receive,
                localSendsPayload = false,
                requireNew = true,
                ownerSession = session,
                ownerChannel = blockedChannel,
            )
            val payload = byteArrayOf(4, 5, 6)
            val finalFile = File(directory, "received.bin")
            val localResult = CompletableDeferred<Result<Boolean>>()
            val target = controller.prepareIncomingFileTarget(
                finalPath = finalFile.absolutePath,
                totalBytes = payload.size.toLong(),
                transferId = transferId,
                localResult = localResult,
                writer = OwnerScopedFileSystemIncomingFileChunkWriter(
                    finalPath = finalFile.absolutePath,
                    expectedBytes = payload.size.toLong(),
                    ownerToken = "bounded-final-result-owner",
                ),
            ).copy(
                transferControlState = control,
                ownerGeneration = generation,
            )
            target.prepare().assertSucceeded()
            val state = receiveState(
                session = session,
                transferId = transferId,
                generation = generation,
                target = target,
                control = control,
            )
            session.receiveMutex.withLock {
                assertTrue(session.receiveTransferBudget.tryAdmit(transferId))
                session.receiveTransfers[transferId] = state
                session.pendingIncomingFileTargets[transferId] = target
            }

            val receive = scope.async(start = CoroutineStart.UNDISPATCHED) {
                controller.handleIncomingData(
                    session = session,
                    payload = chunkFrame(transferId, payload),
                    generation = generation,
                    role = MultiPeerWebRtcControllerCore.ChannelRole.Control,
                    label = blockedChannel.label,
                    streamInfo = null,
                    sourceChannel = blockedChannel,
                    ingressPeerAccessTokenOwner =
                        session.peerAccessTokenOwner(),
                )
            }
            try {
                withTimeout(BARRIER_TIMEOUT_MS) {
                    localResult.await()
                }.assertSucceeded()
                assertContentEquals(payload, finalFile.readBytes())

                delay(FINAL_RESULT_COMPLETION_WAIT_MS)
                val completedWithinBound = receive.isCompleted
                blockedChannel.close()
                withTimeout(BARRIER_TIMEOUT_MS) {
                    receive.await()
                }

                assertTrue(
                    completedWithinBound,
                    "终态通知的背压等待不应无限延长不可取消收尾",
                )
                assertTrue(
                    blockedChannel.sentFrames.none { frame ->
                        frame.firstOrNull() == FILE_STREAM_CONTROL_FRAME
                    }
                )
            } finally {
                blockedChannel.close()
                scope.cancel()
            }
        }
    }

    private suspend fun createClaimedPublishFixture(
        remoteId: String,
        transferId: String,
    ): ClaimedPublishFixture {
        val scope = CoroutineScope(currentCoroutineContext() + SupervisorJob())
        val controller = MultiPeerWebRtcController(scope)
        val session = controller.ensureSession(remoteId)
        session.remoteSignalingSessionId = "$remoteId-signaling-session"
        assertTrue(controller.bindPeerAuthorization(session))
        val channel = OpenDataChannel(label = "control")
        controller.attachDataChannel(
            session = session,
            channel = channel,
            generation = session.generation,
            origin = MultiPeerWebRtcControllerCore.ChannelOrigin.Remote,
        )
        val owner = session.peerAccessTokenOwner()
        val control = controller.registerFileStreamTransferControl(
            transferId = transferId,
            remoteId = remoteId,
            generation = session.generation,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
            requireNew = true,
            ownerSession = session,
            ownerChannel = channel,
            peerAccessTokenOwner = owner,
        )
        val lease = checkNotNull(
            session.tryAcquireFilePublishLease(
                expectedGeneration = session.generation,
                expectedFileStreamControl = control,
            )
        )
        return ClaimedPublishFixture(
            scope = scope,
            controller = controller,
            session = session,
            owner = owner,
            control = control,
            lease = lease,
        )
    }

    private class OpenDataChannel(
        override val label: String,
        private val bufferedAmountBytes: Long = 0L,
    ) : WebRtcDataChannel {
        override var state: WebRtcDataChannelState = WebRtcDataChannelState.Open
        override val bufferedAmount: Long
            get() = bufferedAmountBytes
        override val onOpen: Flow<Unit> = emptyFlow()
        override val onClose: Flow<Unit> = emptyFlow()
        override val onMessage: Flow<ByteArray> = emptyFlow()
        val sentFrames = mutableListOf<ByteArray>()

        override fun send(data: ByteArray): Boolean {
            sentFrames += data.copyOf()
            return state == WebRtcDataChannelState.Open
        }

        override fun close() {
            state = WebRtcDataChannelState.Closed
        }
    }

    private fun receiveState(
        session: MultiPeerWebRtcControllerCore.PeerSession,
        transferId: String,
        generation: Int,
        target: MultiPeerWebRtcControllerCore.IncomingFileTarget,
        control: MultiPeerWebRtcControllerCore.FileStreamTransferControlState,
    ): MultiPeerWebRtcControllerCore.ReceiveTransferState {
        return MultiPeerWebRtcControllerCore.ReceiveTransferState(
            progressId = buildWebRtcTransferProgressId(session.remoteId, transferId),
            rawTransferId = transferId,
            ownerGeneration = generation,
            name = "received.bin",
            totalBytes = target.totalBytes,
            tracker = SpeedTracker { 0L }.apply { start() },
            striped = true,
            incomingFileTarget = target,
            transferControlState = control,
            receivedRangeTracker = ReceivedByteRangeTracker(),
        )
    }

    private fun chunkFrame(transferId: String, bytes: ByteArray): ByteArray {
        return WebRtcChunkCodec.encodeFramed(
            frameType = 2,
            transferId = transferId,
            streamIndex = 0,
            offset = 0L,
            payload = bytes,
        )
    }

    private fun Result<Boolean>.assertSucceeded() {
        assertTrue(isSuccess, exceptionOrNull()?.stackTraceToString().orEmpty())
        assertTrue(getOrThrow())
    }

    private inline fun withTempDir(prefix: String, block: (File) -> Unit) {
        val directory = Files.createTempDirectory(prefix).toFile()
        try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }

    private class BarrierIncomingFileChunkWriter(
        private val delegate: IncomingFileChunkWriter,
        private val beforeWrite: suspend () -> Unit = {},
        private val afterWrite: suspend () -> Unit = {},
        private val beforeCommit: suspend () -> Unit = {},
    ) : IncomingFileChunkWriter {
        override suspend fun prepare(path: String, fileSize: Long): Result<Boolean> {
            return delegate.prepare(path, fileSize)
        }

        override suspend fun writeChunk(
            path: String,
            fileSize: Long,
            data: ByteArray,
            offset: Long,
        ): Result<Boolean> {
            beforeWrite()
            return delegate.writeChunk(path, fileSize, data, offset).also {
                afterWrite()
            }
        }

        override suspend fun commit(path: String, fileSize: Long): Result<Boolean> {
            beforeCommit()
            return delegate.commit(path, fileSize)
        }

        override fun cleanup(path: String) {
            delegate.cleanup(path)
        }
    }

    private data class ClaimedPublishFixture(
        val scope: CoroutineScope,
        val controller: MultiPeerWebRtcController,
        val session: MultiPeerWebRtcControllerCore.PeerSession,
        val owner: WebRtcPeerAccessTokenOwner,
        val control: MultiPeerWebRtcControllerCore.FileStreamTransferControlState,
        val lease: WebRtcFilePublishLease,
    )

    private companion object {
        const val BARRIER_TIMEOUT_MS = 10_000L
        const val FINAL_RESULT_COMPLETION_WAIT_MS = 1_500L
        const val FILE_STREAM_CONTROL_FRAME: Byte = 6
    }
}
