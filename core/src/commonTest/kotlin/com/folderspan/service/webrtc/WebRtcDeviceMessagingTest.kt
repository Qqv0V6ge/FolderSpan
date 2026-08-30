package com.folderspan.service.webrtc

import strings.AppStrings

import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import com.folderspan.service.message.DeviceMessageClient
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageLiveEndpoint
import com.folderspan.service.message.DeviceMessageLiveEndpointRegistry
import com.folderspan.service.message.DeviceMessageMetadata
import com.folderspan.service.message.DeviceMessageReceipt
import com.folderspan.service.message.DeviceMessageService
import com.folderspan.service.message.DeviceMessageStatus
import com.folderspan.service.message.DeviceMessageTransferError
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.service.message.FakeDeviceMessageStore
import com.folderspan.service.message.IncomingDeviceMessageCoordinator
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WebRtcDeviceMessagingTest {
    @Test
    fun messageBodyFrameRoundTripsWithoutChangingBytes() {
        val frame = WebRtcDeviceMessageBodyFrame(
            messageId = "webrtc-frame-message-01",
            chunkIndex = 7,
            bodyChunk = byteArrayOf(0, 1, 2, 127, -1),
        )

        val decoded = decodeWebRtcDeviceMessageBodyFrame(encodeWebRtcDeviceMessageBodyFrame(frame))

        assertEquals(frame.messageId, decoded.messageId)
        assertEquals(frame.chunkIndex, decoded.chunkIndex)
        assertContentEquals(frame.bodyChunk, decoded.bodyChunk)
    }

    @Test
    fun negotiatedMessageChunkRespectsPayloadFrameAndSharedCaps() {
        assertEquals(16 * 1024, resolveWebRtcDeviceMessageChunkBytes(16 * 1024, 256 * 1024))
        assertEquals(32 * 1024 - 512, resolveWebRtcDeviceMessageChunkBytes(64 * 1024, 32 * 1024))
        assertEquals(64 * 1024, resolveWebRtcDeviceMessageChunkBytes(128 * 1024, 256 * 1024))
    }

    @Test
    fun unauthorizedPeerErrorKeepsItsSharedTransferMeaning() {
        val encoded = encodeWebRtcDeviceMessageError(
            DeviceMessageTransferException(DeviceMessageTransferError.Unauthorized),
        )

        val decoded = assertIs<DeviceMessageTransferException>(decodeWebRtcDeviceMessageError(encoded))

        assertEquals(DeviceMessageTransferError.Unauthorized, decoded.error)
    }

    @Test
    fun twoPeersDeliverSmallAndOneMiBMessagesBidirectionally() = runTest {
        val a = createPeer("device-a", "device-b")
        val b = createPeer("device-b", "device-a")
        val aClient = createWireClient(a, b, chunkBytes = 24 * 1024)
        val bClient = createWireClient(b, a, chunkBytes = 32 * 1024)
        a.outgoingRegistry.register(DeviceMessageLiveEndpoint(a.outgoingIdentity, aClient) { true })
        b.outgoingRegistry.register(DeviceMessageLiveEndpoint(b.outgoingIdentity, bClient) { true })

        val longBody = "x".repeat(DEVICE_MESSAGE_MAX_BODY_BYTES)
        val results = listOf(
            async { a.service.send(a.outgoingIdentity, longBody, "webrtc-long-message-001").getOrThrow() },
            async { b.service.send(b.outgoingIdentity, AppStrings.ui_test_webrtc_device_message_whitespace_html_chinese_emoji, "webrtc-small-message-01").getOrThrow() },
        ).awaitAll()

        assertTrue(results.all { it.status == DeviceMessageStatus.Delivered })
        assertEquals(longBody, b.incomingStore.page("device-a", 10).single().body)
        assertEquals(AppStrings.ui_test_webrtc_device_message_whitespace_html_chinese_emoji, a.incomingStore.page("device-b", 10).single().body)
    }

    @Test
    fun receiverAuthorizationAndPartialBodyFailuresReturnNoReceipt() = runTest {
        var receiverAuthorized = true
        val sender = createPeer("sender-device", "receiver-device")
        val receiver = createPeer("receiver-device", "sender-device", authorization = { receiverAuthorized })
        val client = createWireClient(sender, receiver, chunkBytes = 4, dropLastChunk = true)

        val partial = client.send(
            metadata = com.folderspan.service.message.prepareDeviceMessage(
                body = "partial",
                messageId = "webrtc-partial-message",
                sentAtEpochMillis = NOW,
                nowEpochMillis = NOW,
            ).metadata,
            bodyChunks = com.folderspan.service.message.chunkDeviceMessageBody("partial".encodeToByteArray(), 4),
        )

        assertTrue(partial.isFailure)
        assertEquals(0L, receiver.incomingStore.count("sender-device"))

        receiverAuthorized = false
        val unauthorized = createWireClient(sender, receiver, chunkBytes = 4).send(
            metadata = com.folderspan.service.message.prepareDeviceMessage(
                body = "denied",
                messageId = "webrtc-denied-message-01",
                sentAtEpochMillis = NOW,
                nowEpochMillis = NOW,
            ).metadata,
            bodyChunks = com.folderspan.service.message.chunkDeviceMessageBody("denied".encodeToByteArray(), 4),
        ).exceptionOrNull()

        assertEquals(
            DeviceMessageTransferError.Unauthorized,
            assertIs<DeviceMessageTransferException>(unauthorized).error,
        )
        assertEquals(0L, receiver.incomingStore.count("sender-device"))
    }

    private suspend fun createPeer(
        localId: String,
        remoteId: String,
        authorization: () -> Boolean = { true },
    ): PeerFixture {
        val outgoingIdentity = endpoint(remoteId, "$localId-outgoing")
        val incomingIdentity = endpoint(remoteId, "$localId-incoming")
        val outgoingStore = FakeDeviceMessageStore()
        val incomingStore = FakeDeviceMessageStore()
        val outgoingRegistry = DeviceMessageLiveEndpointRegistry()
        val incomingRegistry = DeviceMessageLiveEndpointRegistry()
        val placeholder = NoOpWebRtcMessageClient(incomingIdentity)
        incomingRegistry.register(DeviceMessageLiveEndpoint(incomingIdentity, placeholder, authorization))
        return PeerFixture(
            localId = localId,
            outgoingIdentity = outgoingIdentity,
            incomingIdentity = incomingIdentity,
            outgoingRegistry = outgoingRegistry,
            incomingStore = incomingStore,
            incomingCoordinator = IncomingDeviceMessageCoordinator(
                store = incomingStore,
                endpointRegistry = incomingRegistry,
                nowMillis = { NOW + 1 },
            ),
            service = DeviceMessageService(outgoingStore, outgoingRegistry) { NOW },
        )
    }

    private fun createWireClient(
        sender: PeerFixture,
        receiver: PeerFixture,
        chunkBytes: Int,
        dropLastChunk: Boolean = false,
    ): WebRtcDeviceMessageClient {
        var receivedChunkCount = 0
        return WebRtcDeviceMessageClient(
            endpointIdentity = sender.outgoingIdentity,
            chunkBytesProvider = { chunkBytes },
            beginMessage = { metadata ->
                runCatching { receiver.incomingCoordinator.begin(receiver.incomingIdentity, metadata) }
            },
            sendBodyFrame = { frame ->
                receivedChunkCount += 1
                if (dropLastChunk && receivedChunkCount > 1) {
                    true
                } else {
                    val decoded = decodeWebRtcDeviceMessageBodyFrame(encodeWebRtcDeviceMessageBodyFrame(frame))
                    receiver.incomingCoordinator.appendChunk(
                        endpointIdentity = receiver.incomingIdentity,
                        messageId = decoded.messageId,
                        chunkIndex = decoded.chunkIndex,
                        chunk = decoded.bodyChunk,
                    )
                    true
                }
            },
            commitMessage = { messageId ->
                runCatching { receiver.incomingCoordinator.commit(receiver.incomingIdentity, messageId) }
            },
        )
    }

    private fun endpoint(peerId: String, connectionId: String) = DeviceMessageEndpointIdentity(
        peerDeviceId = peerId,
        transport = DeviceMessageTransport.WebRtc,
        connectionId = connectionId,
    )

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}

private data class PeerFixture(
    val localId: String,
    val outgoingIdentity: DeviceMessageEndpointIdentity,
    val incomingIdentity: DeviceMessageEndpointIdentity,
    val outgoingRegistry: DeviceMessageLiveEndpointRegistry,
    val incomingStore: FakeDeviceMessageStore,
    val incomingCoordinator: IncomingDeviceMessageCoordinator,
    val service: DeviceMessageService,
)

private class NoOpWebRtcMessageClient(
    override val endpointIdentity: DeviceMessageEndpointIdentity,
) : DeviceMessageClient {
    override val maxChunkBytes: Int = 64 * 1024

    override suspend fun send(
        metadata: DeviceMessageMetadata,
        bodyChunks: Flow<ByteArray>,
    ): Result<DeviceMessageReceipt> = Result.failure(IllegalStateException("not used"))
}
