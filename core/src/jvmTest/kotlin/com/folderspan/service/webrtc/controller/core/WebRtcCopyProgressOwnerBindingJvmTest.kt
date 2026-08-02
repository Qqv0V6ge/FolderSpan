package com.folderspan.service.webrtc.controller.core

import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.data.CopyPathRequest
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.webrtc.controller.MultiPeerWebRtcController
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.models.WebRtcCopyProgressEnvelope
import com.folderspan.service.webrtc.models.WebRtcCopyProgressOwner
import com.folderspan.service.webrtc.models.WebRtcDataChannel
import com.folderspan.service.webrtc.models.WebRtcDataChannelState
import com.folderspan.service.webrtc.models.WebRtcDeviceRpcEnvelope
import com.folderspan.service.webrtc.models.WebRtcDeviceRpcMethod
import com.folderspan.service.webrtc.models.decodeWebRtcCopyProgressEnvelope
import com.folderspan.service.webrtc.models.decodeWebRtcDeviceRpcEnvelope
import com.folderspan.service.webrtc.models.encodeWebRtcCopyProgressEnvelope
import com.folderspan.service.webrtc.models.encodeWebRtcDeviceRpcEnvelope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalSerializationApi::class)
class WebRtcCopyProgressOwnerBindingJvmTest {
    @Test
    fun progressFrameCannotUseRetiredAuthorizationEpochToHitReplacementWaiter() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = MultiPeerWebRtcController(scope)
        val controlChannel = TestDataChannel()
        val session = authorizedConnectedSession(
            controller = controller,
            remoteId = "copy-progress-wire-owner",
            channel = controlChannel,
        )
        val retiredOwner = session.peerAccessTokenOwner()
        assertEquals(retiredOwner, session.retirePeerAccessTokenOwner())
        val replacementOwner = session.peerAccessTokenOwner()
        val progressChannel = Channel<CopyPathProgress>(Channel.CONFLATED)
        val requestId = "same-request-after-owner-rotation"
        val progress = successfulProgress(path = "/replacement")
        val replacementKey = controller.registerPendingCopyProgressRequest(
            session = session,
            requestId = requestId,
            channel = progressChannel,
            owner = replacementOwner,
        )

        try {
            assertTrue(replacementKey != null)
            deliverProgress(
                controller = controller,
                session = session,
                channel = controlChannel,
                requestId = requestId,
                owner = retiredOwner.toWireOwner(),
                progress = progress,
            )
            assertNull(progressChannel.tryReceive().getOrNull())

            deliverProgress(
                controller = controller,
                session = session,
                channel = controlChannel,
                requestId = requestId,
                owner = replacementOwner.toWireOwner(),
                progress = progress,
            )
            assertEquals(progress, progressChannel.tryReceive().getOrNull())
        } finally {
            replacementKey?.let { key ->
                controller.unregisterPendingCopyProgressRequest(key, progressChannel)
            }
            progressChannel.close()
            controlChannel.close()
            scope.cancel()
        }
    }

    @Test
    fun copyProgressSendStopsWhenLocalOwnerRotatesDuringBackpressure() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = MultiPeerWebRtcController(scope)
        val controlChannel = TestDataChannel(initialBufferedAmount = BACKPRESSURE_BYTES)
        val session = authorizedConnectedSession(
            controller = controller,
            remoteId = "copy-progress-local-owner-backpressure",
            channel = controlChannel,
        )
        val localCopyOwner = session.peerAccessTokenOwner()
        val send = async(Dispatchers.Default) {
            controller.sendCopyProgressEnvelope(
                session = session,
                copyOwner = localCopyOwner,
                envelope = WebRtcCopyProgressEnvelope(
                    requestId = "owner-rotates-during-backpressure",
                    progress = successfulProgress(),
                    owner = localCopyOwner.toWireOwner(),
                ),
                generation = session.generation,
                channel = controlChannel,
            )
        }

        try {
            awaitBackpressureRead(controlChannel)
            assertEquals(localCopyOwner, session.retirePeerAccessTokenOwner())
            controlChannel.bufferedAmountValue.set(0L)
            withTimeout(BARRIER_TIMEOUT_MS) {
                send.await()
            }
            assertEquals(0, controlChannel.sentCount.get())
        } finally {
            send.cancel()
            controlChannel.close()
            scope.cancel()
        }
    }

    @Test
    fun copyProgressSendStopsWhenExactPrimaryChannelChangesDuringBackpressure() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = MultiPeerWebRtcController(scope)
        val retiredChannel = TestDataChannel(initialBufferedAmount = BACKPRESSURE_BYTES)
        val replacementChannel = TestDataChannel()
        val session = authorizedConnectedSession(
            controller = controller,
            remoteId = "copy-progress-channel-backpressure",
            channel = retiredChannel,
        )
        val localCopyOwner = session.peerAccessTokenOwner()
        val send = async(Dispatchers.Default) {
            controller.sendCopyProgressEnvelope(
                session = session,
                copyOwner = localCopyOwner,
                envelope = WebRtcCopyProgressEnvelope(
                    requestId = "channel-changes-during-backpressure",
                    progress = successfulProgress(),
                    owner = localCopyOwner.toWireOwner(),
                ),
                generation = session.generation,
                channel = retiredChannel,
            )
        }

        try {
            awaitBackpressureRead(retiredChannel)
            session.controlChannel = replacementChannel
            session.activeChannels.add(replacementChannel)
            retiredChannel.bufferedAmountValue.set(0L)
            withTimeout(BARRIER_TIMEOUT_MS) {
                send.await()
            }
            assertEquals(0, retiredChannel.sentCount.get())
            assertEquals(0, replacementChannel.sentCount.get())
        } finally {
            send.cancel()
            retiredChannel.close()
            replacementChannel.close()
            scope.cancel()
        }
    }

    @Test
    fun serverProgressSendPreservesClientWireOwnerInsteadOfComparingLocalOwner() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = MultiPeerWebRtcController(scope)
        val controlChannel = TestDataChannel()
        val session = authorizedConnectedSession(
            controller = controller,
            remoteId = "copy-progress-owner-echo",
            channel = controlChannel,
        )
        val localCopyOwner = session.peerAccessTokenOwner()
        val clientWireOwner = WebRtcCopyProgressOwner(
            sessionInstanceId = "client-session-instance-0123456789",
            generation = 77,
            authorizationEpoch = 81L,
            contextEpoch = 93L,
        )

        try {
            controller.sendCopyProgressEnvelope(
                session = session,
                copyOwner = localCopyOwner,
                envelope = WebRtcCopyProgressEnvelope(
                    requestId = "echo-client-wire-owner",
                    progress = successfulProgress(),
                    owner = clientWireOwner,
                ),
                generation = session.generation,
                channel = controlChannel,
            )

            val sentFrame = withTimeout(BARRIER_TIMEOUT_MS) {
                controlChannel.sentFrames.receive()
            }
            assertEquals(COPY_PROGRESS_FRAME, sentFrame.first())
            val echoed = decodeWebRtcCopyProgressEnvelope(
                sentFrame.copyOfRange(1, sentFrame.size)
            )
            assertEquals(clientWireOwner, echoed.owner)
            assertNotEquals(localCopyOwner.toWireOwner(), echoed.owner)
        } finally {
            controlChannel.close()
            scope.cancel()
        }
    }

    @Test
    fun reusedCallerRequestIdGetsFreshOperationNonceAndRejectsOldTerminalProgress() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val controller = MultiPeerWebRtcController(scope)
            val controlChannel = TestDataChannel()
            val session = authorizedConnectedSession(
                controller = controller,
                remoteId = "copy-progress-operation-nonce",
                channel = controlChannel,
            )
            val owner = session.peerAccessTokenOwner()
            assertTrue(controller.cachePeerAccessTokenForOwner(owner, TEST_ACCESS_TOKEN))
            val callerRequest = CopyPathRequest(
                srcPath = "/source",
                destPath = "/destination",
                requestId = "caller-reused-request-id",
            )

            try {
                val firstCopy = async {
                    controller.copyPeerPath(session.remoteId, callerRequest)
                }
                val firstRpc = receiveCopyRpc(controlChannel)
                val firstCopyRequest =
                    ProtoBuf.decodeFromByteArray<CopyPathRequest>(firstRpc.payload)
                assertEquals(owner.toWireOwner(), firstRpc.copyProgressOwner)
                assertEquals(callerRequest.requestId, firstCopyRequest.requestId)
                assertNotEquals(callerRequest.requestId, firstRpc.copyProgressRequestId)
                deliverRpcSuccess(controller, session, controlChannel, firstRpc)
                deliverProgress(
                    controller = controller,
                    session = session,
                    channel = controlChannel,
                    requestId = firstRpc.copyProgressRequestId,
                    owner = owner.toWireOwner(),
                    progress = successfulProgress(path = "/first"),
                )
                assertTrue(
                    withTimeout(BARRIER_TIMEOUT_MS) {
                        firstCopy.await()
                    }.getOrThrow()
                )

                val secondCopy = async {
                    controller.copyPeerPath(session.remoteId, callerRequest)
                }
                val secondRpc = receiveCopyRpc(controlChannel)
                val secondCopyRequest =
                    ProtoBuf.decodeFromByteArray<CopyPathRequest>(secondRpc.payload)
                assertEquals(owner.toWireOwner(), secondRpc.copyProgressOwner)
                assertEquals(callerRequest.requestId, secondCopyRequest.requestId)
                assertNotEquals(callerRequest.requestId, secondRpc.copyProgressRequestId)
                assertNotEquals(
                    firstRpc.copyProgressRequestId,
                    secondRpc.copyProgressRequestId,
                )
                deliverRpcSuccess(controller, session, controlChannel, secondRpc)

                deliverProgress(
                    controller = controller,
                    session = session,
                    channel = controlChannel,
                    requestId = firstRpc.copyProgressRequestId,
                    owner = owner.toWireOwner(),
                    progress = successfulProgress(path = "/stale-first"),
                )
                delay(50L)
                assertFalse(secondCopy.isCompleted)

                deliverProgress(
                    controller = controller,
                    session = session,
                    channel = controlChannel,
                    requestId = secondRpc.copyProgressRequestId,
                    owner = owner.toWireOwner(),
                    progress = successfulProgress(path = "/second"),
                )
                assertTrue(
                    withTimeout(BARRIER_TIMEOUT_MS) {
                        secondCopy.await()
                    }.getOrThrow()
                )
            } finally {
                controlChannel.close()
                scope.cancel()
            }
        }

    @Test
    fun copyPathRevalidatesOwnerAfterProgressCallbackBeforeTerminalSuccess() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = MultiPeerWebRtcController(scope)
        val controlChannel = TestDataChannel()
        val session = authorizedConnectedSession(
            controller = controller,
            remoteId = "copy-progress-callback-toctou",
            channel = controlChannel,
        )
        val owner = session.peerAccessTokenOwner()
        assertTrue(controller.cachePeerAccessTokenForOwner(owner, TEST_ACCESS_TOKEN))
        val callbackCount = AtomicInteger(0)

        try {
            val copy = async {
                controller.copyPeerPath(
                    remoteId = session.remoteId,
                    request = CopyPathRequest(
                        srcPath = "/source",
                        destPath = "/destination",
                        requestId = "caller-visible-id",
                    ),
                    onProgress = {
                        callbackCount.incrementAndGet()
                        session.retirePeerAccessTokenOwner()
                    },
                )
            }
            val rpc = receiveCopyRpc(controlChannel)
            deliverRpcSuccess(controller, session, controlChannel, rpc)
            deliverProgress(
                controller = controller,
                session = session,
                channel = controlChannel,
                requestId = rpc.copyProgressRequestId,
                owner = owner.toWireOwner(),
                progress = successfulProgress(path = "/terminal"),
            )

            val result = withTimeout(BARRIER_TIMEOUT_MS) {
                copy.await()
            }
            assertTrue(result.isFailure)
            assertTrue(
                result.exceptionOrNull()
                    ?.message
                    ?.contains("会话或授权已替换") == true
            )
            assertEquals(1, callbackCount.get())
        } finally {
            controlChannel.close()
            scope.cancel()
        }
    }

    private fun authorizedConnectedSession(
        controller: MultiPeerWebRtcController,
        remoteId: String,
        channel: TestDataChannel,
    ): MultiPeerWebRtcControllerCore.PeerSession {
        return controller.ensureSession(remoteId).also { session ->
            session.remoteSignalingSessionId =
                "$remoteId-signaling-session-0123456789"
            session.status = WebRtcConnectionStatus.Connected
            session.controlChannel = channel
            check(
                session.registerActiveChannel(
                    expectedGeneration = session.generation,
                    channel = channel,
                )
            )
            check(controller.bindPeerAuthorization(session))
        }
    }

    private suspend fun awaitBackpressureRead(channel: TestDataChannel) {
        withTimeout(BARRIER_TIMEOUT_MS) {
            while (channel.bufferedAmountReads.get() == 0) {
                delay(1L)
            }
        }
    }

    private suspend fun receiveCopyRpc(
        channel: TestDataChannel,
    ): WebRtcDeviceRpcEnvelope {
        val frame = withTimeout(BARRIER_TIMEOUT_MS) {
            channel.sentFrames.receive()
        }
        assertEquals(DEVICE_RPC_FRAME, frame.first())
        return decodeWebRtcDeviceRpcEnvelope(frame.copyOfRange(1, frame.size)).also { envelope ->
            assertEquals(WebRtcDeviceRpcMethod.CopyPath, envelope.method)
            assertFalse(envelope.isResponse)
            assertTrue(envelope.copyProgressRequestId.isNotBlank())
        }
    }

    private suspend fun deliverRpcSuccess(
        controller: MultiPeerWebRtcController,
        session: MultiPeerWebRtcControllerCore.PeerSession,
        channel: TestDataChannel,
        request: WebRtcDeviceRpcEnvelope,
    ) {
        val response = WebRtcDeviceRpcEnvelope(
            requestId = request.requestId,
            method = request.method,
            isResponse = true,
            payload = ProtoBuf.encodeToByteArray(SerializableResult.success(true)),
        )
        deliverFrame(
            controller = controller,
            session = session,
            channel = channel,
            frame = byteArrayOf(DEVICE_RPC_FRAME) + encodeWebRtcDeviceRpcEnvelope(response),
        )
    }

    private suspend fun deliverProgress(
        controller: MultiPeerWebRtcController,
        session: MultiPeerWebRtcControllerCore.PeerSession,
        channel: TestDataChannel,
        requestId: String,
        owner: WebRtcCopyProgressOwner,
        progress: CopyPathProgress,
    ) {
        deliverFrame(
            controller = controller,
            session = session,
            channel = channel,
            frame = byteArrayOf(COPY_PROGRESS_FRAME) +
                encodeWebRtcCopyProgressEnvelope(
                    WebRtcCopyProgressEnvelope(
                        requestId = requestId,
                        progress = progress,
                        owner = owner,
                    )
                ),
        )
    }

    private suspend fun deliverFrame(
        controller: MultiPeerWebRtcController,
        session: MultiPeerWebRtcControllerCore.PeerSession,
        channel: TestDataChannel,
        frame: ByteArray,
    ) {
        controller.handleIncomingData(
            session = session,
            payload = frame,
            generation = session.generation,
            role = MultiPeerWebRtcControllerCore.ChannelRole.Control,
            label = channel.label,
            streamInfo = null,
            sourceChannel = channel,
            ingressPeerAccessTokenOwner = session.peerAccessTokenOwner(),
        )
    }

    private fun WebRtcPeerAccessTokenOwner.toWireOwner(): WebRtcCopyProgressOwner {
        return WebRtcCopyProgressOwner(
            sessionInstanceId = sessionInstanceId,
            generation = generation,
            authorizationEpoch = authorizationEpoch,
            contextEpoch = contextEpoch,
        )
    }

    private fun successfulProgress(path: String = "/copy"): CopyPathProgress {
        return CopyPathProgress(
            progressCur = 1L,
            progressMax = 1L,
            path = path,
            done = true,
            success = true,
        )
    }

    private class TestDataChannel(
        initialBufferedAmount: Long = 0L,
        override val label: String = "control",
    ) : WebRtcDataChannel {
        override var state: WebRtcDataChannelState = WebRtcDataChannelState.Open
        val bufferedAmountValue = AtomicLong(initialBufferedAmount)
        val bufferedAmountReads = AtomicInteger(0)
        val sentCount = AtomicInteger(0)
        val sentFrames = Channel<ByteArray>(Channel.UNLIMITED)

        override val bufferedAmount: Long
            get() {
                bufferedAmountReads.incrementAndGet()
                return bufferedAmountValue.get()
            }
        override val onOpen: Flow<Unit> = emptyFlow()
        override val onClose: Flow<Unit> = emptyFlow()
        override val onMessage: Flow<ByteArray> = emptyFlow()

        override fun send(data: ByteArray): Boolean {
            if (state != WebRtcDataChannelState.Open) return false
            sentCount.incrementAndGet()
            return sentFrames.trySend(data.copyOf()).isSuccess
        }

        override fun close() {
            state = WebRtcDataChannelState.Closed
            sentFrames.close()
        }
    }

    private companion object {
        const val BARRIER_TIMEOUT_MS = 10_000L
        const val TEST_ACCESS_TOKEN = "copy-progress-test-access-token"
        const val BACKPRESSURE_BYTES = 8L * 1024L * 1024L
        const val DEVICE_RPC_FRAME: Byte = 4
        const val COPY_PROGRESS_FRAME: Byte = 5
    }
}
