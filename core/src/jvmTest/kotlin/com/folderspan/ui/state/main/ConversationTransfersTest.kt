package com.folderspan.ui.state.main

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.service.message.DeviceAttachment
import com.folderspan.service.message.DeviceAttachmentStatus.*
import com.folderspan.service.message.checkConversationDestination
import com.folderspan.service.message.planConversationSave
import com.folderspan.service.message.withLocalFile
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.*

class ConversationTransfersTest {
    private val item = DeviceAttachment("a", "one", "note.txt", 3L)
    private val source = FileSimpleInfo.nullFileSimpleInfo().copy(
        name = item.name, path = "/one", size = item.size, protocol = FileProtocol.Share, protocolId = "batch-a",
    )
    private val folder = FileSimpleInfo.pathFileSimpleInfo("/receive")

    @Test
    fun honorsReceivePolicy() {
        assertFalse(canReceiveAttachments(null, false))
        assertFalse(canReceiveAttachments(DeviceConnectType.PERMANENTLY_BANNED, true))
        assertTrue(canReceiveAttachments(DeviceConnectType.AUTO_CONNECT, false))
        assertTrue(canReceiveAttachments(null, true))
    }

    @Test
    fun filesWithTheSameNameKeepIndependentDestinations() {
        val first = planConversationSave(source, folder, emptyList(), "/")
        val second = planConversationSave(source.copy(path = "/two"), folder, listOf(first.dest), "/")
        val third = planConversationSave(source, folder, listOf(first.dest, second.dest), "/")
        assertEquals("/receive/note.txt", first.dest.path)
        assertEquals("/receive/note(2).txt", second.dest.path)
        assertEquals("/receive/note(3).txt", third.dest.path)
        assertNull(second.replaceTarget)
        for (name in listOf("..", "../other", "a\\b", "d:name", "a\nb")) {
            assertFails { planConversationSave(source.copy(name = name), folder, emptyList(), "/") }
        }
    }

    @Test
    fun receiptCannotReplaceLocalMetadataRegressOrChangeTerminalState() {
        val sending = item.copy(localPath = "/local", taskKey = 8, status = Saving, sequence = 3, bytesTransferred = 2)
        val receipt = item.copy(status = Saved, bytesTransferred = 3, sequence = 4, localPath = "/remote")
        assertNull(sending.withReceipt(receipt.copy(batchId = "b")))
        assertNull(sending.withReceipt(receipt.copy(itemId = "two")))
        assertNull(sending.withReceipt(receipt.copy(sequence = 3)))
        assertNull(sending.withReceipt(receipt.copy(bytesTransferred = 1)))
        assertNull(sending.withReceipt(receipt.copy(bytesTransferred = 2)))
        val saved = assertNotNull(sending.withReceipt(receipt))
        assertEquals("/local", saved.localPath)
        assertEquals(8L, saved.taskKey)
        assertNull(saved.withReceipt(receipt.copy(status = Failed, sequence = 5)))
    }

    @Test
    fun changedOrMissingFilesCannotBeForwardedAndExistingDestinationsAreProtected() = runBlocking {
        val root = Files.createTempDirectory("conversation-save")
        val file = root.resolve(item.name)
        try {
            checkConversationDestination(root.toString(), file.toString())
            Files.writeString(file, "abc")
            assertFails { checkConversationDestination(root.toString(), file.toString()) }
            assertFails { checkConversationDestination(root.toString(), root.resolve("../outside").toString()) }
            val before = Files.getLastModifiedTime(file)
            val saved = item.withLocalFile(file.toString())
            assertEquals(saved, saved.withLocalFile(file.toString()))
            Files.writeString(file, "xyz")
            Files.setLastModifiedTime(file, before)
            assertFails { saved.withLocalFile(file.toString()) }
            Files.delete(file)
            assertFails { saved.withLocalFile(file.toString()) }
        } finally {
            root.toFile().deleteRecursively()
        }
        Unit
    }
}
