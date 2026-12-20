package com.folderspan.service.message

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.file.FileFilterSort
import com.folderspan.data.file.FileFilterType
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.db.Device
import com.folderspan.db.DeviceConnect
import com.folderspan.db.DeviceReceiveShare
import com.folderspan.db.FileBookmark
import com.folderspan.db.FileFavorite
import com.folderspan.db.FileFilter
import com.folderspan.db.FilePathPreference
import com.folderspan.db.FileRecent
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.utils.DatabaseReady
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SqlDelightDeviceMessageStoreTest {
    @Test
    fun freshSchemaPersistsHistoryAcrossRepositoryRestart(): Unit = runBlocking {
        val testDatabase = createInMemoryDatabase()
        val firstStore = testDatabase.store()
        val outgoing = message("outgoing-message-0001", "hello", 100L)
        val incoming = message("incoming-message-0001", "world", 200L)

        firstStore.insertOutgoing(PEER, outgoing, createdAtMillis = 101L)
        firstStore.updateOutgoingStatus(
            peerDeviceId = PEER,
            messageId = outgoing.metadata.messageId,
            status = DeviceMessageStatus.Delivered,
            receivedAtMillis = 150L,
        )
        firstStore.persistIncoming(PEER, incoming, receivedAtMillis = 250L, isRead = false)

        val restartedStore = testDatabase.store()
        val history = restartedStore.page(PEER, limit = 20)

        assertEquals(listOf("world", "hello"), history.map(DeviceStoredMessage::body))
        assertEquals(DeviceMessageStatus.Delivered, history.last().status)
        assertEquals(DeviceMessageStatus.Received, history.first().status)
        assertEquals(1L, restartedStore.conversation(PEER)?.unreadCount)
    }

    @Test
    fun historyIsAggregatedByStablePeerRegardlessOfTransport(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()

        store.insertOutgoing(PEER, message("session-message-0001", "session", 100L), 100L)
        store.insertOutgoing(PEER, message("webrtc-message-0001", "webrtc", 200L), 200L)

        assertEquals(listOf("webrtc", "session"), store.page(PEER, 20).map(DeviceStoredMessage::body))
        assertEquals(1, store.conversations().size)
    }

    @Test
    fun incomingRetryIsIdempotentAndDoesNotDoubleUnreadCount(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()
        val incoming = message("incoming-retry-00001", "once", 100L)

        val first = store.persistIncoming(PEER, incoming, receivedAtMillis = 150L, isRead = false)
        val duplicate = store.persistIncoming(PEER, incoming, receivedAtMillis = 300L, isRead = false)

        assertFalse(first.duplicate)
        assertTrue(duplicate.duplicate)
        assertEquals(first.message.localId, duplicate.message.localId)
        assertEquals(1L, store.count(PEER))
        assertEquals(1L, store.conversation(PEER)?.unreadCount)
    }

    @Test
    fun duplicateIdWithDifferentPayloadIsRejected(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()
        val first = message("incoming-conflict-001", "first", 100L)
        val conflict = message("incoming-conflict-001", "second", 100L)

        store.persistIncoming(PEER, first, receivedAtMillis = 150L, isRead = false)

        assertFailsWith<DeviceMessagePersistenceException> {
            store.persistIncoming(PEER, conflict, receivedAtMillis = 200L, isRead = false)
        }
        assertEquals(1L, store.count(PEER))
    }

    @Test
    fun markReadAndLocalDeleteUpdateDurableConversationState(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()
        store.persistIncoming(
            PEER,
            message("incoming-unread-0001", "unread", 100L),
            receivedAtMillis = 120L,
            isRead = false,
        )

        store.markConversationRead(PEER)

        assertEquals(0L, store.conversation(PEER)?.unreadCount)
        assertTrue(store.page(PEER, 20).single().isRead)

        store.deleteConversation(PEER)

        assertEquals(0L, store.count(PEER))
        assertNull(store.conversation(PEER))
    }

    @Test
    fun startupRecoveryChangesSendingToUnconfirmedWithoutResend(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()
        val outgoing = message("interrupted-send-0001", "pending", 100L)
        store.insertOutgoing(PEER, outgoing, createdAtMillis = 100L)

        assertEquals(1L, store.recoverInterruptedSends())

        val recovered = assertNotNull(store.find(PEER, outgoing.metadata.messageId, DeviceMessageDirection.Outgoing))
        assertEquals(DeviceMessageStatus.Unconfirmed, recovered.status)
        assertEquals(1L, store.count(PEER))
    }

    @Test
    fun explicitRetryReusesStableIdOnlyForFailedOrUnconfirmedMessages(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()
        val outgoing = message("explicit-retry-00001", "retry", 100L)
        store.insertOutgoing(PEER, outgoing, createdAtMillis = 100L)
        store.updateOutgoingStatus(PEER, outgoing.metadata.messageId, DeviceMessageStatus.Failed)

        val retry = store.prepareExplicitRetry(PEER, outgoing.metadata.messageId)

        assertEquals(outgoing.metadata.messageId, retry.messageId)
        assertEquals(DeviceMessageStatus.Sending, retry.status)
        assertEquals(1L, store.count(PEER))
        assertFailsWith<DeviceMessagePersistenceException> {
            store.prepareExplicitRetry(PEER, outgoing.metadata.messageId)
        }
    }

    @Test
    fun pagesUseTimestampAndLocalIdAsStableOrder(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()
        store.insertOutgoing(PEER, message("paging-message-00001", "one", 100L), 100L)
        store.insertOutgoing(PEER, message("paging-message-00002", "two", 100L), 101L)
        store.insertOutgoing(PEER, message("paging-message-00003", "three", 200L), 200L)

        val firstPage = store.page(PEER, limit = 2)
        val secondPage = store.pageBefore(
            peerDeviceId = PEER,
            beforeSentAtMillis = firstPage.last().sentAtMillis,
            beforeLocalId = firstPage.last().localId,
            limit = 2,
        )

        assertEquals(listOf("three", "two"), firstPage.map(DeviceStoredMessage::body))
        assertEquals(listOf("one"), secondPage.map(DeviceStoredMessage::body))
    }

    @Test
    fun schemaCanBeCreatedInAFileAndReopened(): Unit = runBlocking {
        val databaseFile = Files.createTempFile("folderspan-message-schema-", ".db")
        try {
            val firstDriver = JdbcSqliteDriver("jdbc:sqlite:$databaseFile")
            FolderSpanDatabase.Schema.create(firstDriver)
            val firstStore = SqlDelightDeviceMessageStore(createDatabase(firstDriver), firstDriver)
            firstStore.insertOutgoing(PEER, message("restart-message-00001", "durable", 100L), 100L)
            firstDriver.close()

            val secondDriver = JdbcSqliteDriver("jdbc:sqlite:$databaseFile")
            val secondStore = SqlDelightDeviceMessageStore(createDatabase(secondDriver), secondDriver)
            assertEquals("durable", secondStore.page(PEER, 20).single().body)
            secondDriver.close()
        } finally {
            Files.deleteIfExists(databaseFile)
        }
    }

    @Test
    fun migrationKeepsUnreadAndInterruptedTextAndAddsAttachments(): Unit = runBlocking {
        val old = createInMemoryDatabase()
        val driver = old.driver
        try {
            driver.execute(null, "DROP VIEW DeviceTimeline", 0)
            driver.execute(null, "DROP TABLE DeviceConversationAttachment", 0)
            val store = old.store()
            store.persistIncoming(PEER, message("old-incoming-0001", "unread", 100), 110, false)
            val failed = store.insertOutgoing(PEER, message("old-outgoing-0001", "failed", 200), 210)
            store.updateOutgoingStatus(PEER, failed.messageId, DeviceMessageStatus.Failed)
            val pending = store.insertOutgoing(PEER, message("old-outgoing-0002", "pending", 300), 310)
            store.updateOutgoingStatus(PEER, pending.messageId, DeviceMessageStatus.Unconfirmed)

            repeat(2) { FolderSpanDatabase.Schema.migrate(driver, 3L, FolderSpanDatabase.Schema.version) }
            val migrated = old.store()
            val item = DeviceAttachment("batch", "item", "photo.png", 25L)
            migrated.insertAttachment(PEER, DeviceMessageDirection.Incoming, item, 400)
            val rows = migrated.page(PEER, 10)
            assertEquals(item, rows.first().attachment)
            assertEquals(listOf("photo.png", "pending", "failed", "unread"), rows.map { it.body })
            assertEquals(DeviceMessageStatus.Unconfirmed, rows[1].status)
            assertEquals(DeviceMessageStatus.Failed, rows[2].status)
            assertFalse(rows.last().isRead)
            assertEquals(2L, migrated.conversation(PEER)?.unreadCount)
        } finally {
            driver.close()
        }
    }

    @Test
    fun conflictingBatchRollsBackEarlierItemsAndUnreadChanges(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()
        val incoming = DeviceMessageDirection.Incoming
        val first = DeviceAttachment("batch", "first", "one", 12)
        val second = DeviceAttachment("batch", "second", "two", 18)
        store.insertAttachment(PEER, incoming, second, 100)
        assertFailsWith<DeviceMessagePersistenceException> {
            store.insertAttachments(PEER, incoming, listOf(first, second.copy(size = 19)), 100)
        }
        assertNull(store.findAttachment(PEER, incoming, first.batchId, first.itemId))
        assertEquals(1L, store.conversation(PEER)?.unreadCount)
        store.insertAttachments(PEER, incoming, listOf(first, second), 100)
        assertEquals(2L, store.count(PEER))
        assertEquals(2L, store.conversation(PEER)?.unreadCount)
    }

    @Test
    fun mixedHistoryPaginatesAndLocatesLiteralMatchesOffline(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()
        val direction = DeviceMessageDirection.Incoming
        val photo = DeviceAttachment("same-batch", "one", "100%_原文.JPG", 5)
        store.insertAttachment(PEER, direction, photo, 100)
        store.insertAttachment(PEER, direction, photo.copy(itemId = "two", name = "100aa原文.JPG"), 100)
        val text = "x".repeat(600) + "\nhttps://example.com/100%_原文"
        store.persistIncoming(PEER, message("incoming-mixed-001", text, 100), 110, false)
        store.insertOutgoing(PEER, message("outgoing-newer-001", "recent", 150), 160)
        store.insertAttachment("other", direction, photo, 200)

        val rows = store.page(PEER, 4)
        assertEquals(4L, store.count(PEER))
        assertEquals(4, rows.map { it.localId }.distinct().size)
        assertEquals(150L, store.conversation(PEER)?.lastMessageAtMillis)
        assertEquals(3L, store.conversation(PEER)?.unreadCount)
        rows.forEachIndexed { index, row ->
            val offset = store.pageOffset(PEER, row.sentAtMillis, row.localId)
            assertEquals(index.toLong(), offset)
            assertEquals(row, store.page(PEER, 1, offset).single())
            assertEquals(rows.drop(index + 1), store.pageBefore(PEER, row.sentAtMillis, row.localId, 10))
        }
        assertEquals(listOf(text, photo.name), store.search(PEER, "%_原文").map { it.body })
        assertEquals(photo, store.search(PEER, "%_原文", limit = 1, offset = 1).single().attachment)
        assertEquals(text, store.search(PEER, "EXAMPLE.COM").single().body)
        assertEquals(2, store.search(PEER, ".jpg").size)
    }

    @Test
    fun customTimeRangeIncludesBothMinutesBeforeSortingAndPaging() = runBlocking {
        val store = createInMemoryDatabase().store()
        val start = LocalDateTime(2026, 11, 30, 23, 59)
        val end = LocalDateTime(2026, 12, 1, 0, 0)
        val range = DeviceHistoryRange(start, end)
        val bounds = requireNotNull(range.millis())
        val filter = DeviceMessageFilter(timeRange = range)
        store.insertOutgoing(PEER, message("before-range-0001", "report before", bounds.first - 1), bounds.first)
        store.insertOutgoing(PEER, message("start-range-00001", "report start", bounds.first), bounds.first)
        store.insertAttachment(PEER, DeviceMessageDirection.Incoming,
            DeviceAttachment("batch", "item", "report.txt", 10), bounds.last)
        store.insertOutgoing(PEER, message("after-range-00001", "report after", bounds.last + 1), bounds.last + 1)
        assertEquals(listOf("report.txt", "report start"), store.search(PEER, "", filter = filter).map { it.body })
        assertEquals("report start", store.search(PEER, "report", limit = 1, offset = 1, filter = filter).single().body)
        assertEquals("report.txt", store.search(PEER, "report", filter = filter.copy(kind = DeviceMessageKind.File)).single().body)
        assertEquals("report start", store.search(PEER, "", limit = 1, filter = filter.copy(oldestFirst = true)).single().body)
    }

    @Test
    fun searchFiltersBeforePagingAndCountsLiteralMatchesPerConversation(): Unit = runBlocking {
        val store = createInMemoryDatabase().store()
        val incoming = DeviceMessageDirection.Incoming
        val outgoing = DeviceMessageDirection.Outgoing
        val image = DeviceAttachment("batch", "image", "100%_photo.WeBP", 5)
        store.insertAttachment(PEER, incoming, image, 100)
        store.insertAttachment(PEER, outgoing, image.copy(itemId = "sent", status = DeviceAttachmentStatus.Saved), 100)
        store.insertAttachment("other", incoming, image, 100)
        val file = image.copy(itemId = "file", name = "100aaPHOTO.webp.zip", status = DeviceAttachmentStatus.Failed)
        store.insertAttachment(PEER, incoming, file, 101)
        val link = "link\nHTTPS://example.com/100%_photo"
        store.persistIncoming(PEER, message("incoming-link-0001", link, 102), 110, false)
        repeat(54) { i -> store.insertOutgoing(PEER, message("outgoing-plain-000$i", "note $i", 120), 130) }

        val photos = DeviceMessageFilter(DeviceMessageKind.Image)
        val waiting = photos.copy(direction = incoming, status = DeviceHistoryStatus.Waiting)
        val active = setOf("Incoming:batch")
        val match = store.search(PEER, "%_PHOTO", filter = waiting, activeBatches = active).single()
        assertTrue(store.search(PEER, "", filter = waiting, activeBatches = setOf("Outgoing:batch")).isEmpty())
        assertEquals(match, store.search(PEER, "", filter = waiting.copy(status = DeviceHistoryStatus.Failed)).single())
        assertEquals(image, match.attachment)
        assertEquals(56L, store.pageOffset(PEER, match.sentAtMillis, match.localId))
        assertTrue(store.search(PEER, "", filter = waiting.copy(period = DeviceHistoryPeriod.Today), activeBatches = active).isEmpty())
        assertTrue(store.search(PEER, "", filter = waiting.copy(direction = outgoing), activeBatches = active).isEmpty())
        assertEquals(file, store.search(PEER, "", filter = DeviceMessageFilter(
            DeviceMessageKind.File, incoming, DeviceHistoryStatus.Failed,
        )).single().attachment)
        assertEquals(link, store.search(PEER, "", filter = DeviceMessageFilter(
            DeviceMessageKind.Link, incoming, DeviceHistoryStatus.Complete,
        )).single().body)
        val oldestText = DeviceMessageFilter(DeviceMessageKind.Text, outgoing, DeviceHistoryStatus.Active, oldestFirst = true)
        val pages = store.search(PEER, "", filter = oldestText) + store.search(PEER, "", offset = 50, filter = oldestText)
        assertEquals(List(54) { "note $it" }, pages.map { it.body })
        assertEquals(store.search(PEER, "", filter = photos).reversed(),
            store.search(PEER, "", filter = photos.copy(oldestFirst = true)))
        assertEquals(mapOf(PEER to 3L, "other" to 1L), store.conversationMatches("%_PHOTO"))
        assertTrue(store.conversationMatches(" ").isEmpty())
    }

    @Test
    fun attachmentEventsAreScopedOrderedAndDoNotReviveClearedHistory(): Unit = runBlocking {
        val db = createInMemoryDatabase()
        val store = db.store()
        val incoming = DeviceMessageDirection.Incoming
        val outgoing = DeviceMessageDirection.Outgoing
        val item = DeviceAttachment("batch1", "file", "same.bin", 100)
        val original = store.insertAttachment(PEER, incoming, item, 100)
        assertEquals(original, store.insertAttachment(PEER, incoming, item, 100, isRead = true))
        assertFailsWith<DeviceMessagePersistenceException> {
            store.insertAttachment(PEER, incoming, item.copy(size = 200), 100)
        }
        store.insertAttachment(PEER, outgoing, item, 100)
        store.insertAttachment(PEER, incoming, item.copy(batchId = "batch2"), 100, isRead = true)
        store.insertAttachment("other", incoming, item, 100)
        val viewed = item.copy(status = DeviceAttachmentStatus.Viewed, sequence = 1)
        assertTrue(store.updateAttachment(PEER, incoming, viewed))
        val saving = item.copy(status = DeviceAttachmentStatus.Saving, sequence = 2, taskKey = 42, bytesTransferred = 5)
        assertTrue(store.updateAttachment(PEER, incoming, saving))
        assertFalse(store.updateAttachment(PEER, incoming, viewed))
        assertFalse(store.updateAttachment(PEER, incoming, saving))
        assertFalse(store.updateAttachment(PEER, incoming, saving.copy(sequence = 3, name = "modified")))
        assertEquals(1L, store.conversation(PEER)?.unreadCount)
        assertEquals(item, store.findAttachment(PEER, outgoing, item.batchId, item.itemId)?.attachment)
        assertEquals(item, store.findAttachment("other", incoming, item.batchId, item.itemId)?.attachment)
        assertEquals(3L, store.count(PEER))
        store.markConversationRead(PEER)
        assertTrue(store.page(PEER, 3).all { it.isRead })
        assertEquals(0L, store.conversation(PEER)?.unreadCount)
        val saved = saving.copy(status = DeviceAttachmentStatus.Saved, sequence = 3, bytesTransferred = 100)
        assertTrue(store.updateAttachment(PEER, incoming, saved))
        assertFalse(store.updateAttachment(PEER, incoming, saving.copy(sequence = 4)))
        store.deleteConversation(PEER)
        val restarted = db.store()
        assertFalse(restarted.updateAttachment(PEER, outgoing, saved))
        assertTrue(restarted.search(PEER, "same").isEmpty())
        assertNull(restarted.conversation(PEER))
        assertEquals(1L, restarted.count("other"))
    }

    @Test
    fun reconnectRetainsLocalIdentityAndOnlyQueriesOutstandingOutgoingItems(): Unit = runBlocking {
        val db = createInMemoryDatabase()
        val store = db.store()
        val outgoing = DeviceMessageDirection.Outgoing
        val item = DeviceAttachment(
            "batch", "one", "local.bin", 50, DeviceAttachmentStatus.Saving,
            localPath = "/local.bin", modifiedAtMillis = 17, taskKey = 55, bytesTransferred = 20, sequence = 3,
        )
        store.insertAttachment(PEER, outgoing, item, 100)
        store.insertAttachment(PEER, DeviceMessageDirection.Incoming, item, 100)
        store.insertAttachment(PEER, outgoing, item.copy(itemId = "two", status = DeviceAttachmentStatus.Viewed), 100)
        store.insertAttachment(PEER, outgoing, item.copy(itemId = "three", status = DeviceAttachmentStatus.Failed), 100)
        val restarted = db.store()
        restarted.recoverInterruptedSends()
        val pending = restarted.reconcileAttachments(PEER)
        assertEquals(2, pending.size)
        assertEquals(pending.drop(1), restarted.reconcileAttachments(PEER, limit = 1, offset = 1))
        val expected = item.copy(status = DeviceAttachmentStatus.Unconfirmed)
        assertEquals(expected, pending.last().attachment)
        assertEquals(expected, restarted.findAttachment(PEER, DeviceMessageDirection.Incoming, "batch", "one")?.attachment)
        assertTrue(restarted.updateAttachment(PEER, outgoing, item.copy(sequence = 4, status = DeviceAttachmentStatus.Saved, bytesTransferred = 50)))
        assertEquals("two", restarted.reconcileAttachments(PEER).single().attachment?.itemId)
    }

    @Test
    fun historyAwaitsAsynchronousDriverTransactions(): Unit = runBlocking {
        val db = createInMemoryDatabase()
        val driver = object : SqlDriver by db.driver {
            override fun newTransaction() = QueryResult.AsyncValue { db.driver.newTransaction().await() }
        }
        var driverRequests = 0
        val store = SqlDelightDeviceMessageStore(createDatabase(driver)) {
            driverRequests++
            driver
        }
        assertEquals(0, driverRequests)
        store.insertAttachment(PEER, DeviceMessageDirection.Incoming, DeviceAttachment("batch", "one", "a", 0), 10)
        store.persistIncoming(PEER, message("async-incoming-001", "text", 20), 30, false)
        assertEquals(1, driverRequests)
        assertEquals(2, store.page(PEER, 10).size)
        store.deleteConversation(PEER)
        assertTrue(store.page(PEER, 10).isEmpty())
    }

    @Test
    fun closedStorageRejectsIncomingPersistence(): Unit = runBlocking {
        val testDatabase = createInMemoryDatabase()
        val store = testDatabase.store()
        testDatabase.driver.close()

        assertFails {
            store.persistIncoming(
                PEER,
                message("storage-failure-0001", "not accepted", 100L),
                receivedAtMillis = 150L,
                isRead = false,
            )
        }
    }

    private fun message(messageId: String, body: String, sentAtMillis: Long): ValidatedDeviceMessage =
        prepareDeviceMessage(body, messageId, sentAtMillis, sentAtMillis)

    private companion object {
        const val PEER = "peer-device-1"
    }
}

private data class MessageTestDatabase(
    val database: FolderSpanDatabase,
    val driver: JdbcSqliteDriver,
) {
    fun store() = SqlDelightDeviceMessageStore(database, driver)
}

private fun createInMemoryDatabase(): MessageTestDatabase {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    FolderSpanDatabase.Schema.create(driver)
    DatabaseReady.markReady()
    return MessageTestDatabase(createDatabase(driver), driver)
}

private fun createDatabase(driver: SqlDriver): FolderSpanDatabase = FolderSpanDatabase(
    driver = driver,
    DeviceAdapter = Device.Adapter(typeAdapter = messageDeviceTypeAdapter),
    DeviceConnectAdapter = DeviceConnect.Adapter(
        connectionTypeAdapter = messageDeviceConnectTypeAdapter,
        categoryAdapter = messageDeviceCategoryAdapter,
    ),
    FileBookmarkAdapter = FileBookmark.Adapter(
        typeAdapter = messageDrawerBookmarkTypeAdapter,
        protocolAdapter = messageFileProtocolAdapter,
    ),
    FileFavoriteAdapter = FileFavorite.Adapter(protocolAdapter = messageFileProtocolAdapter),
    FileRecentAdapter = FileRecent.Adapter(protocolAdapter = messageFileProtocolAdapter),
    FileFilterAdapter = FileFilter.Adapter(
        typeAdapter = messageFileFilterTypeAdapter,
        extensionsAdapter = messageListOfStringsAdapter,
    ),
    DeviceReceiveShareAdapter = DeviceReceiveShare.Adapter(
        connectionTypeAdapter = messageDeviceConnectTypeAdapter,
    ),
    FilePathPreferenceAdapter = FilePathPreference.Adapter(
        protocolAdapter = messageFileProtocolAdapter,
        sortAdapter = messageFileFilterSortAdapter,
        ignoreFilesAdapter = messageListOfStringsAdapter,
    ),
)

private val messageDeviceTypeAdapter = enumAdapter<DeviceType>()
private val messageDeviceConnectTypeAdapter = enumAdapter<DeviceConnectType>()
private val messageDeviceCategoryAdapter = enumAdapter<DeviceCategory>()
private val messageDrawerBookmarkTypeAdapter = enumAdapter<DrawerBookmarkType>()
private val messageFileProtocolAdapter = enumAdapter<FileProtocol>()
private val messageFileFilterTypeAdapter = enumAdapter<FileFilterType>()
private val messageFileFilterSortAdapter = enumAdapter<FileFilterSort>()

private inline fun <reified T : Enum<T>> enumAdapter(): ColumnAdapter<T, String> =
    object : ColumnAdapter<T, String> {
        override fun decode(databaseValue: String): T = enumValueOf(databaseValue)
        override fun encode(value: T): String = value.name
    }

private val messageListOfStringsAdapter = object : ColumnAdapter<List<String>, String> {
    override fun decode(databaseValue: String): List<String> =
        databaseValue.split(',').filter(String::isNotEmpty)

    override fun encode(value: List<String>): String = value.joinToString(",")
}
