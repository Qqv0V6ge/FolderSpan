package com.folderspan.service.session

import com.folderspan.data.main.share.ShareSession
import com.folderspan.service.message.DeviceAttachment
import com.folderspan.service.message.DeviceAttachmentStatus
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageLiveEndpoint
import com.folderspan.service.message.DeviceMessageLiveEndpointRegistry
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.service.message.newDeviceMessageId
import com.folderspan.service.message.withLocalFile
import com.folderspan.utils.ProtoBufCodec
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceAttachmentSessionJvmTest {
    private class Side(peer: DeviceSessionPeer, scope: CoroutineScope) : DeviceAttachmentEvents {
        val identity = DeviceMessageEndpointIdentity(newDeviceMessageId(), DeviceMessageTransport.Session, newDeviceMessageId())
        val registry = DeviceMessageLiveEndpointRegistry().also { it.attachmentEvents = this }
        val shares = mutableMapOf<String, ShareSession>()
        val offered = mutableListOf<DeviceAttachment>()
        val receipts = mutableListOf<DeviceAttachment>()
        var authorized = true
        val session = DeviceAttachmentSession(
            identity, registry, peer.connection, scope, DeviceSessionWindowPlan.fromMemory(), peer::rpc,
        ) { authorized }

        suspend fun register(peer: DeviceSessionPeer, server: Boolean) {
            peer.attachments = session
            peer.setRequestHandler { session.handle(it, allowSubscribe = server) }
            registry.register(DeviceMessageLiveEndpoint(identity, SessionDeviceMessageClient(peer, identity)) { authorized })
        }

        override suspend fun onOffer(
            identity: DeviceMessageEndpointIdentity, items: List<DeviceAttachment>, session: ShareSession,
        ) {
            check(identity == this.identity)
            offered.addAll(items)
            shares[items.first().batchId] = session
        }

        override suspend fun onReport(identity: DeviceMessageEndpointIdentity, item: DeviceAttachment): Boolean {
            if (receipts.any { it.itemId == item.itemId && it.sequence >= item.sequence }) return false
            receipts.add(item)
            return item.status == DeviceAttachmentStatus.Saved
        }

        override suspend fun onQuery(identity: DeviceMessageEndpointIdentity, batchId: String, itemId: String) =
            offered.singleOrNull { it.batchId == batchId && it.itemId == itemId }
    }

    @Test
    fun unapprovedEndpointsAndMalformedOffersAreRejected() = runBlocking {
        val key = AttachmentKey(newDeviceMessageId(), newDeviceMessageId())
        for (name in listOf("../other", "..", "bad\\name", "/absolute", "C:local", "line\nbreak", "x\u0000y")) {
            assertFailsWith<IllegalArgumentException> { AttachmentDescriptor(key, name, 1) }
        }
        val item = AttachmentDescriptor(key, "name", 1)
        assertFailsWith<IllegalArgumentException> { AttachmentOffer(listOf(item, item)) }
        assertFailsWith<IllegalArgumentException> {
            AttachmentOffer(listOf(item, item.copy(key = key.copy(batchId = newDeviceMessageId()))))
        }
        DeviceSessionPeerTestPair().use { client, server ->
            val side = Side(server, this)
            server.setRequestHandler { side.session.handle(it, true) }
            assertFalse(client.rpc(ATTACHMENT_SUBSCRIBE, byteArrayOf()).isSuccess)
            side.register(server, true)
            val offer = ProtoBufCodec.encode(AttachmentOffer(listOf(item)))
            assertFalse(client.rpc(ATTACHMENT_OFFER, offer).isSuccess)
            assertNull(side.registry.attachmentSession(side.identity))
            side.authorized = false
            assertFalse(client.rpc(ATTACHMENT_SUBSCRIBE, byteArrayOf()).isSuccess)
            assertTrue(side.offered.isEmpty())
        }
    }

    @Test
    fun bidirectionalOffersUseIndependentReadOnlyGrantsAndVerifyFileIdentity() =
        transferAttachments(TestDeviceSessionCarrier.ContinuousByteStream)

    @Test
    fun fragmentedOffersUseTheSameReadOnlyGrantsAndReceiptChecks() =
        transferAttachments(TestDeviceSessionCarrier.FragmentedBytes)

    private fun transferAttachments(carrier: TestDeviceSessionCarrier) = runBlocking {
        val root = Files.createTempDirectory("conversation-").toFile()
        try {
            val first = root.resolve("private-first")
            val second = root.resolve("private-second")
            val bytes = ByteArray(320 * 1024) { (it % 211).toByte() }
            first.writeBytes(bytes)
            second.writeText("other")
            val one = DeviceAttachment(newDeviceMessageId(), newDeviceMessageId(), "same.txt", first.length())
                .withLocalFile(first.path)
            val two = DeviceAttachment(newDeviceMessageId(), newDeviceMessageId(), "same.txt", second.length())
                .withLocalFile(second.path)
            DeviceSessionPeerTestPair(carrier).use { client, server ->
                withTimeout(15_000) {
                    val a = Side(client, this).also { it.register(client, false) }
                    val b = Side(server, this).also { it.register(server, true) }
                    a.session.subscribe()
                    a.session.offer(listOf(one))
                    a.session.offer(listOf(two))
                    b.session.offer(listOf(one))
                    assertTrue(b.offered.all { it.localPath == null && it.modifiedAtMillis == null && it.sha256 == null })
                    val onePath = "/${one.itemId}"
                    val twoPath = "/${two.itemId}"
                    val share = b.shares.getValue(one.batchId)
                    assertEquals(onePath, share.listRoots().getOrThrow().single().path)
                    assertTrue(share.readBytes(twoPath, 0, 1).isFailure)
                    assertTrue(share.readBytes(first.path, 0, 1).isFailure)
                    assertTrue(share.readBytes(onePath, 0, one.size + 1).isFailure)
                    assertContentEquals(bytes, share.readBytes(onePath, 0, one.size).getOrThrow())
                    assertContentEquals(bytes.sliceArray(1..4), a.shares.getValue(one.batchId).readBytes(onePath, 1, 5).getOrThrow())
                    b.session.report(one.copy(status = DeviceAttachmentStatus.Saving, sequence = 2))
                    b.session.report(one.copy(status = DeviceAttachmentStatus.Saved, bytesTransferred = one.size, sequence = 1))
                    assertContentEquals(bytes.sliceArray(0..3), share.readBytes(onePath, 0, 4).getOrThrow())
                    b.session.report(one.copy(status = DeviceAttachmentStatus.Saved, bytesTransferred = one.size, sequence = 3))
                    assertEquals(DeviceAttachmentStatus.Saved, a.receipts.last().status)
                    assertNull(a.receipts.last().localPath)
                    assertEquals(two.itemId, a.session.query(two.batchId, two.itemId)?.itemId)
                    assertTrue(share.readBytes(onePath, 0, 1).isFailure)
                    val otherShare = b.shares.getValue(two.batchId)
                    assertEquals("other", otherShare.readBytes(twoPath, 0, two.size).getOrThrow().decodeToString())
                    second.writeText("third")
                    Files.setLastModifiedTime(second.toPath(), FileTime.fromMillis(checkNotNull(two.modifiedAtMillis)))
                    assertTrue(otherShare.readBytes(twoPath, 0, 1).isFailure)
                    a.authorized = false
                    assertTrue(a.shares.getValue(one.batchId).readBytes(onePath, 0, 1).isFailure)
                    assertTrue(runCatching { b.session.query(one.batchId, one.itemId) }.isFailure)
                    b.registry.unregister(b.identity)
                    assertFalse(share.isActive)
                }
            }
        } finally {
            root.deleteRecursively()
        }
        Unit
    }
}
