package com.folderspan.service.session

import com.folderspan.service.operation.HttpTransferRuntimeMemoryStatus
import com.folderspan.test.runSuspendTest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DeviceSessionFramesTest {
    @Test
    fun encodeDecodeRoundTripPreservesLittleEndianHeader() {
        val payload = byteArrayOf(9, 8, 7, 6)
        val encoded = DeviceSessionFrames.encode(
            DeviceSessionFrame(
                type = DeviceSessionFrameType.Data,
                streamId = 7,
                payload = payload,
            ),
        )

        assertEquals(DEVICE_SESSION_HEADER_SIZE + payload.size, encoded.size)
        assertEquals(DeviceSessionFrameType.Data.code.toByte(), encoded[0])
        assertEquals(7, DeviceSessionFrames.readIntLe(encoded, 1))
        assertEquals(payload.size, DeviceSessionFrames.readIntLe(encoded, 5))

        val decoded = DeviceSessionFrames.decode(encoded)
        val frame = assertIs<DeviceSessionDecodeResult.Frame>(decoded).frame
        assertEquals(DeviceSessionFrameType.Data, frame.type)
        assertEquals(7, frame.streamId)
        assertTrue(payload.contentEquals(frame.payload))
    }

    @Test
    fun decodeRejectsUnknownTypeOversizedAndTruncatedFrames() {
        val unknown = DeviceSessionFrames.encode(
            DeviceSessionFrame(type = DeviceSessionFrameType.Ping, streamId = 0, payload = byteArrayOf(1)),
        )
        unknown[0] = 99
        assertEquals(
            DeviceSessionProtocolError.UnknownType,
            (DeviceSessionFrames.decode(unknown) as DeviceSessionDecodeResult.Invalid).error,
        )

        val oversizedLength = DEVICE_SESSION_MAX_PAYLOAD_BYTES + 1
        val oversized = ByteArray(DEVICE_SESSION_HEADER_SIZE)
        oversized[0] = DeviceSessionFrameType.Data.code.toByte()
        oversized[5] = (oversizedLength and 0xFF).toByte()
        oversized[6] = ((oversizedLength ushr 8) and 0xFF).toByte()
        oversized[7] = ((oversizedLength ushr 16) and 0xFF).toByte()
        oversized[8] = ((oversizedLength ushr 24) and 0xFF).toByte()
        assertEquals(
            DeviceSessionProtocolError.OversizedPayload,
            (DeviceSessionFrames.decode(oversized) as DeviceSessionDecodeResult.Invalid).error,
        )

        val truncated = DeviceSessionFrames.encode(
            DeviceSessionFrame(type = DeviceSessionFrameType.Data, streamId = 3, payload = byteArrayOf(1, 2, 3)),
        ).copyOf(DEVICE_SESSION_HEADER_SIZE + 1)
        assertEquals(
            DeviceSessionProtocolError.Truncated,
            (DeviceSessionFrames.decode(truncated) as DeviceSessionDecodeResult.Invalid).error,
        )
    }

    @Test
    fun encodeRejectsPayloadAboveCap() {
        assertFailsWith<IllegalArgumentException> {
            DeviceSessionFrames.encode(
                DeviceSessionFrame(
                    type = DeviceSessionFrameType.Data,
                    streamId = 1,
                    payload = ByteArray(DEVICE_SESSION_MAX_PAYLOAD_BYTES + 1),
                ),
            )
        }
    }
}

class DeviceSessionCreditTest {
    @Test
    fun ampleMemoryAllowsOneStreamToFillTheSessionWindowWithFrames() = runSuspendTest {
        val plan = DeviceSessionWindowPlan.fromMemory(HttpTransferRuntimeMemoryStatus.unknown())
        val credit = DeviceSessionCredit(plan)
        val frameCapacity = plan.sessionWindowBytes / DEVICE_SESSION_MAX_PAYLOAD_BYTES

        repeat(frameCapacity) {
            assertTrue(
                credit.tryConsume(
                    streamId = 1,
                    bytes = DEVICE_SESSION_MAX_PAYLOAD_BYTES,
                ),
            )
        }

        assertEquals(256, frameCapacity)
        assertEquals(plan.sessionWindowBytes, credit.inFlightBytes())
        assertFalse(credit.tryConsume(streamId = 1, bytes = 1))
    }

    @Test
    fun criticalMemoryClampsSessionWindow() {
        val plan = DeviceSessionWindowPlan.fromMemory(
            HttpTransferRuntimeMemoryStatus(
                availableHeapBytes = 4L * 1024L * 1024L,
                maxHeapBytes = 64L * 1024L * 1024L,
                lowMemory = true,
            ),
        )
        assertEquals(DEVICE_SESSION_CRITICAL_WINDOW_BYTES, plan.sessionWindowBytes)
        assertEquals(DEVICE_SESSION_CRITICAL_WINDOW_BYTES, plan.streamWindowBytes)
        assertEquals(1, plan.maxFileStreams)
    }

    @Test
    fun zeroCreditBlocksUntilWindowUpdate() = runSuspendTest {
        val credit = DeviceSessionCredit(
            DeviceSessionWindowPlan(
                sessionWindowBytes = 8,
                streamWindowBytes = 8,
                maxFileStreams = 1,
            ),
        )
        assertTrue(credit.tryConsume(streamId = 1, bytes = 8))
        assertFalse(credit.tryConsume(streamId = 1, bytes = 1))
        assertEquals(0, credit.remainingSessionBytes())

        coroutineScope {
            val waiter = async {
                credit.awaitAndConsume(streamId = 1, bytes = 4)
                true
            }
            delay(10)
            assertFalse(waiter.isCompleted)
            credit.grant(streamId = 1, bytes = 8)
            assertTrue(waiter.await())
        }
        assertEquals(4, credit.inFlightBytes())
    }
}

class DeviceSessionConnectionTest {
    @Test
    fun loopbackInterleavesDataAndAnswersPing() = runSuspendTest {
        val pair = InMemoryDeviceSessionPair(
            clientPlan = DeviceSessionWindowPlan(
                sessionWindowBytes = 64 * 1024,
                streamWindowBytes = 64 * 1024,
                maxFileStreams = 4,
            ),
        )
        pair.use { client, server ->
            val first = client.openStream()
            val second = client.openStream()
            val opened = mutableListOf<Int>()
            opened += assertIs<DeviceSessionFrame>(server.incomingEvents.receive()).streamId
            opened += assertIs<DeviceSessionFrame>(server.incomingEvents.receive()).streamId
            assertEquals(setOf(first, second), opened.toSet())

            client.sendData(first, byteArrayOf(1, 2))
            client.sendData(second, byteArrayOf(3, 4, 5))
            val firstData = server.incomingEvents.receive()
            val secondData = server.incomingEvents.receive()
            assertEquals(DeviceSessionFrameType.Data, firstData.type)
            assertEquals(first, firstData.streamId)
            assertTrue(byteArrayOf(1, 2).contentEquals(firstData.payload))
            assertEquals(second, secondData.streamId)
            assertTrue(byteArrayOf(3, 4, 5).contentEquals(secondData.payload))

            val pong = client.ping(byteArrayOf(9, 8, 7))
            assertTrue(byteArrayOf(9, 8, 7).contentEquals(pong))
        }
    }

    @Test
    fun streamCapRefusesAdditionalOpens() = runSuspendTest {
        val pair = InMemoryDeviceSessionPair(maxActiveStreams = 1)
        pair.use { client, _ ->
            client.openStream()
            assertFailsWith<DeviceSessionStreamLimitException> {
                client.openStream()
            }
        }
    }

    @Test
    fun rstAndGoAwayCloseTheSessionPath() = runSuspendTest {
        val pair = InMemoryDeviceSessionPair()
        pair.use { client, server ->
            val streamId = client.openStream()
            assertEquals(DeviceSessionFrameType.Open, server.incomingEvents.receive().type)
            client.sendRst(streamId, errorCode = 7)
            val rst = server.incomingEvents.receive()
            assertEquals(DeviceSessionFrameType.Rst, rst.type)
            assertEquals(7, DeviceSessionFrames.readIntLe(rst.payload))

            client.goAway()
            val goAway = server.incomingEvents.receive()
            assertEquals(DeviceSessionFrameType.GoAway, goAway.type)
            val received = server.receivedGoAway()
            requireNotNull(received)
            assertEquals(streamId, received.lastStreamId)
        }
    }
}

class DeviceSessionProtocolTest {
    @Test
    fun controlRequestRoundTripKeepsMethodAndPayload() {
        val request = DeviceSessionControlRequest(
            requestId = 7,
            method = DEVICE_SESSION_RPC_CONNECT,
            payload = byteArrayOf(1, 2, 3),
        )
        val encoded = DeviceSessionProtocol.encodeControlRequest(request)
        val decoded = DeviceSessionProtocol.decodeControlMessage(encoded)
        val restored = assertIs<DeviceSessionControlRequest>(decoded)
        assertEquals(7, restored.requestId)
        assertEquals(DEVICE_SESSION_RPC_CONNECT, restored.method)
        assertTrue(byteArrayOf(1, 2, 3).contentEquals(restored.payload))
    }

    @Test
    fun streamOpenRoundTripKeepsWriteMetadata() {
        val open = DeviceSessionStreamOpen(
            kind = DEVICE_SESSION_STREAM_WRITE,
            path = "/tmp/file.bin",
            fileSize = 1024L,
            startOffset = 64L,
            endOffset = 1024L,
        )
        val restored = DeviceSessionProtocol.decodeStreamOpen(DeviceSessionProtocol.encodeStreamOpen(open))
        assertEquals(DEVICE_SESSION_STREAM_WRITE, restored.kind)
        assertEquals("/tmp/file.bin", restored.path)
        assertEquals(1024L, restored.fileSize)
        assertEquals(64L, restored.startOffset)
    }

    @Test
    fun messageStreamOpenRoundTripKeepsOnlyStableMessageId() {
        val messageId = "message-stream-open-001"
        val open = DeviceSessionStreamOpen(
            kind = DEVICE_SESSION_STREAM_MESSAGE_BODY,
            payload = com.folderspan.utils.ProtoBufCodec.encode(DeviceSessionMessageBodyOpen(messageId)),
        )

        val restored = DeviceSessionProtocol.decodeStreamOpen(DeviceSessionProtocol.encodeStreamOpen(open))
        val body = com.folderspan.utils.ProtoBufCodec.decode<DeviceSessionMessageBodyOpen>(restored.payload)

        assertEquals(DEVICE_SESSION_STREAM_MESSAGE_BODY, restored.kind)
        assertEquals(messageId, body.messageId)
        assertEquals("", restored.path)
    }

    @Test
    fun controlAssemblerReassemblesChunkedEnvelope() {
        val payload = ByteArray(DEVICE_SESSION_MAX_PAYLOAD_BYTES + 17) { index -> (index % 251).toByte() }
        val enveloped = DeviceSessionProtocol.envelopeControl(payload)
        val assembler = DeviceSessionControlAssembler()
        val first = assembler.push(enveloped.copyOfRange(0, DEVICE_SESSION_MAX_PAYLOAD_BYTES))
        assertTrue(first.isEmpty())
        val restored = assembler.push(enveloped.copyOfRange(DEVICE_SESSION_MAX_PAYLOAD_BYTES, enveloped.size))
        assertEquals(1, restored.size)
        assertTrue(payload.contentEquals(restored.single()))
    }

    @Test
    fun controlAssemblerOverflowResetsAndAcceptsLaterMessage() {
        val assembler = DeviceSessionControlAssembler(maxMessageBytes = 16)
        assertFailsWith<DeviceSessionIoException> {
            assembler.push(ByteArray(32))
        }
        val restored = assembler.push(DeviceSessionProtocol.envelopeControl(byteArrayOf(9, 8, 7)))
        assertEquals(1, restored.size)
        assertTrue(byteArrayOf(9, 8, 7).contentEquals(restored.single()))
    }
}

class DeviceSessionConnectionControlTest {
    @Test
    fun sendControlSplitsPayloadAboveFrameCap() = runSuspendTest {
        val pair = InMemoryDeviceSessionPair()
        pair.use { client, server ->
            val payload = ByteArray(DEVICE_SESSION_MAX_PAYLOAD_BYTES + 8) { 7 }
            client.sendControl(DeviceSessionProtocol.encodeControlRequest(
                DeviceSessionControlRequest(requestId = 1, method = "ListPath", payload = payload),
            ))
            val first = server.incomingEvents.receive()
            val second = server.incomingEvents.receive()
            assertEquals(DeviceSessionFrameType.Data, first.type)
            assertEquals(DEVICE_SESSION_CONTROL_STREAM_ID, first.streamId)
            assertEquals(DEVICE_SESSION_MAX_PAYLOAD_BYTES, first.payload.size)
            assertEquals(DeviceSessionFrameType.Data, second.type)
            val assembler = DeviceSessionControlAssembler()
            val messages = assembler.push(first.payload) + assembler.push(second.payload)
            val decoded = DeviceSessionProtocol.decodeControlMessage(messages.single())
            val restored = assertIs<DeviceSessionControlRequest>(decoded)
            assertEquals(1, restored.requestId)
            assertEquals("ListPath", restored.method)
            assertEquals(payload.size, restored.payload.size)
        }
    }

    @Test
    fun sendDataSplitsPayloadAboveFrameCap() = runSuspendTest {
        val pair = InMemoryDeviceSessionPair()
        pair.use { client, server ->
            val streamId = client.openStream()
            assertEquals(DeviceSessionFrameType.Open, server.incomingEvents.receive().type)
            val payload = ByteArray(DEVICE_SESSION_MAX_PAYLOAD_BYTES + 12) { 3 }
            coroutineScope {
                val sender = async {
                    client.sendData(streamId, payload)
                }
                val first = server.incomingEvents.receive()
                server.sendWindowUpdate(streamId, first.payload.size)
                val second = server.incomingEvents.receive()
                sender.await()
                assertEquals(DEVICE_SESSION_MAX_PAYLOAD_BYTES, first.payload.size)
                assertEquals(12, second.payload.size)
                assertEquals(streamId, first.streamId)
                assertEquals(streamId, second.streamId)
            }
        }
    }

    @Test
    fun oversizedOpenPayloadDoesNotConsumeStreamSlot() = runSuspendTest {
        val pair = InMemoryDeviceSessionPair(maxActiveStreams = 1)
        pair.use { client, _ ->
            assertFailsWith<IllegalArgumentException> {
                client.openStream(ByteArray(DEVICE_SESSION_MAX_PAYLOAD_BYTES + 1))
            }
            client.openStream()
        }
    }
}

class DeviceSessionTransportBatchTest {
    @Test
    fun transportWritesAlreadyQueuedFramesInOneBoundedFlush() = runSuspendTest {
        coroutineScope {
            val channel = RecordingDeviceSessionByteChannel()
            val transport = DeviceSessionTransport(
                channel = channel,
                sendPlan = DeviceSessionWindowPlan.fromMemory(),
                isClient = true,
            )
            val transportJob = transport.start(this)
            val streamId = transport.connection.openStream()
            transport.connection.sendData(
                streamId = streamId,
                payload = ByteArray(DEVICE_SESSION_MAX_PAYLOAD_BYTES * 4) { index -> index.toByte() },
            )
            transport.connection.sendTrailer(streamId)

            while (channel.writes.isEmpty()) yield()
            transportJob.cancelAndJoin()

            assertEquals(1, channel.writes.size)
            assertEquals(1, channel.flushes)
            val frames = DeviceSessionFrames.decodeAll(channel.writes.single())
            assertEquals(
                listOf(
                    DeviceSessionFrameType.Open,
                    DeviceSessionFrameType.Data,
                    DeviceSessionFrameType.Data,
                    DeviceSessionFrameType.Data,
                    DeviceSessionFrameType.Data,
                    DeviceSessionFrameType.Trailer,
                ),
                frames.map { it.type },
            )
            assertTrue(frames.filter { it.type == DeviceSessionFrameType.Data }.all {
                it.payload.size == DEVICE_SESSION_MAX_PAYLOAD_BYTES
            })
        }
    }
}

private class RecordingDeviceSessionByteChannel : DeviceSessionByteChannel {
    val writes = mutableListOf<ByteArray>()
    var flushes = 0

    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int = awaitCancellation()

    override suspend fun write(buffer: ByteArray, offset: Int, length: Int) {
        writes += buffer.copyOfRange(offset, offset + length)
    }

    override suspend fun flush() {
        flushes++
    }

    override fun close() = Unit
}
