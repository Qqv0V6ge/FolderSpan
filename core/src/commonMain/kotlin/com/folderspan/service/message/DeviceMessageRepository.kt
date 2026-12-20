package com.folderspan.service.message

import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.db.SqlDriver
import com.folderspan.db.DeviceConversation
import com.folderspan.db.DeviceConversationAttachment
import com.folderspan.db.DeviceMessage
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.executeAsListAwait
import com.folderspan.utils.executeAsOneAwait
import com.folderspan.utils.executeAsOneOrNullAwait
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class IncomingDeviceMessagePersistence(
    val message: DeviceStoredMessage,
    val duplicate: Boolean,
)

class DeviceMessagePersistenceException(message: String) : IllegalStateException(message)

interface DeviceMessageStore {
    suspend fun insertOutgoing(
        peerDeviceId: String,
        message: ValidatedDeviceMessage,
        createdAtMillis: Long,
    ): DeviceStoredMessage

    suspend fun updateOutgoingStatus(
        peerDeviceId: String,
        messageId: String,
        status: DeviceMessageStatus,
        receivedAtMillis: Long? = null,
    ): DeviceStoredMessage

    suspend fun prepareExplicitRetry(peerDeviceId: String, messageId: String): DeviceStoredMessage

    suspend fun persistIncoming(
        peerDeviceId: String,
        message: ValidatedDeviceMessage,
        receivedAtMillis: Long,
        isRead: Boolean,
    ): IncomingDeviceMessagePersistence

    suspend fun recoverInterruptedSends(): Long

    suspend fun page(peerDeviceId: String, limit: Long, offset: Long = 0L): List<DeviceStoredMessage>

    suspend fun pageBefore(
        peerDeviceId: String,
        beforeSentAtMillis: Long,
        beforeLocalId: Long,
        limit: Long,
    ): List<DeviceStoredMessage>

    suspend fun conversations(): List<DeviceConversationSummary>

    suspend fun conversation(peerDeviceId: String): DeviceConversationSummary?

    suspend fun count(peerDeviceId: String): Long

    suspend fun find(
        peerDeviceId: String,
        messageId: String,
        direction: DeviceMessageDirection,
    ): DeviceStoredMessage?

    suspend fun markConversationRead(peerDeviceId: String)

    suspend fun deleteConversation(peerDeviceId: String)
}

class SqlDelightDeviceMessageStore internal constructor(
    private val database: FolderSpanDatabase,
    driver: () -> SqlDriver,
) : DeviceMessageStore {
    constructor(database: FolderSpanDatabase, driver: SqlDriver) : this(database, { driver })

    private val queries
        get() = database.deviceMessageQueries
    private val transactions by lazy { object : SuspendingTransacterImpl(driver()) {} }
    private val mutex = Mutex()

    private suspend fun <T> transaction(block: suspend () -> T): T = mutex.withLock {
        DatabaseReady.await()
        transactions.transactionWithResult { block() }
    }

    override suspend fun insertOutgoing(
        peerDeviceId: String,
        message: ValidatedDeviceMessage,
        createdAtMillis: Long,
    ): DeviceStoredMessage {
        requirePeerDeviceId(peerDeviceId)
        return transaction {
            val inserted = queries.insertOutgoing(
                messageId = message.metadata.messageId,
                peerDeviceId = peerDeviceId,
                body = message.body,
                bodyUtf8Length = message.metadata.utf8Length.toLong(),
                bodySha256 = message.metadata.sha256,
                sentAtMillis = message.metadata.sentAtEpochMillis,
                createdAtMillis = createdAtMillis,
            ).await()
            val stored = queries.selectByIdentity(
                peerDeviceId = peerDeviceId,
                messageId = message.metadata.messageId,
                direction = DeviceMessageDirection.Outgoing.name,
            ).executeAsOneAwait()
            verifyStoredPayload(stored, message)
            if (inserted > 0L) {
                queries.upsertConversationOutgoing(
                    peerDeviceId = peerDeviceId,
                    messageAtMillis = message.metadata.sentAtEpochMillis,
                ).await()
            }
            stored.toDomain()
        }
    }

    override suspend fun updateOutgoingStatus(
        peerDeviceId: String,
        messageId: String,
        status: DeviceMessageStatus,
        receivedAtMillis: Long?,
    ): DeviceStoredMessage {
        require(status != DeviceMessageStatus.Received && status != DeviceMessageStatus.Sending) {
            "Outgoing completion status must be Delivered, Failed, or Unconfirmed"
        }
        DatabaseReady.await()
        queries.updateOutgoingStatus(
            status = status.name,
            receivedAtMillis = receivedAtMillis,
            peerDeviceId = peerDeviceId,
            messageId = messageId,
        ).await()
        return find(peerDeviceId, messageId, DeviceMessageDirection.Outgoing)
            ?: throw DeviceMessagePersistenceException("Outgoing message does not exist")
    }

    override suspend fun prepareExplicitRetry(peerDeviceId: String, messageId: String): DeviceStoredMessage {
        return transaction {
            val existing = queries.selectByIdentity(
                peerDeviceId = peerDeviceId,
                messageId = messageId,
                direction = DeviceMessageDirection.Outgoing.name,
            ).executeAsOneOrNullAwait() ?: throw DeviceMessagePersistenceException("Outgoing message does not exist")
            val status = existing.status.toDeviceMessageStatus()
            if (status != DeviceMessageStatus.Failed && status != DeviceMessageStatus.Unconfirmed) {
                throw DeviceMessagePersistenceException("Only failed or unconfirmed messages may be retried")
            }
            queries.updateOutgoingForExplicitRetry(peerDeviceId, messageId).await()
            existing.copy(status = DeviceMessageStatus.Sending.name, receivedAtMillis = null).toDomain()
        }
    }

    override suspend fun persistIncoming(
        peerDeviceId: String,
        message: ValidatedDeviceMessage,
        receivedAtMillis: Long,
        isRead: Boolean,
    ): IncomingDeviceMessagePersistence {
        requirePeerDeviceId(peerDeviceId)
        return transaction {
            val inserted = queries.insertIncoming(
                messageId = message.metadata.messageId,
                peerDeviceId = peerDeviceId,
                body = message.body,
                bodyUtf8Length = message.metadata.utf8Length.toLong(),
                bodySha256 = message.metadata.sha256,
                sentAtMillis = message.metadata.sentAtEpochMillis,
                receivedAtMillis = receivedAtMillis,
                isRead = isRead,
                createdAtMillis = receivedAtMillis,
            ).await()
            val stored = queries.selectByIdentity(
                peerDeviceId = peerDeviceId,
                messageId = message.metadata.messageId,
                direction = DeviceMessageDirection.Incoming.name,
            ).executeAsOneAwait()
            verifyStoredPayload(stored, message)
            if (inserted > 0L) {
                recordIncoming(peerDeviceId, message.metadata.sentAtEpochMillis, isRead)
            }
            IncomingDeviceMessagePersistence(stored.toDomain(), duplicate = inserted == 0L)
        }
    }

    private suspend fun recordIncoming(peerDeviceId: String, sentAtMillis: Long, isRead: Boolean) {
        if (isRead) {
            queries.upsertConversationIncomingRead(peerDeviceId, sentAtMillis).await()
        } else {
            queries.upsertConversationIncomingUnread(peerDeviceId, sentAtMillis).await()
        }
    }

    override suspend fun recoverInterruptedSends(): Long = transaction {
        queries.recoverAttachments().await()
        queries.recoverSendingAsUnconfirmed().await()
    }

    suspend fun insertAttachments(
        peerDeviceId: String,
        direction: DeviceMessageDirection,
        items: List<DeviceAttachment>,
        sentAtMillis: Long,
        isRead: Boolean = false,
    ) {
        require(items.size in 1..256)
        require(items.all { it.batchId == items.first().batchId })
        require(items.distinctBy { it.itemId }.size == items.size)
        transaction {
            for (item in items) insertAttachmentRow(peerDeviceId, direction, item, sentAtMillis, isRead)
        }
    }

    suspend fun insertAttachment(
        peerDeviceId: String,
        direction: DeviceMessageDirection,
        attachment: DeviceAttachment,
        sentAtMillis: Long,
        isRead: Boolean = false,
    ): DeviceStoredMessage = transaction {
        insertAttachmentRow(peerDeviceId, direction, attachment, sentAtMillis, isRead)
    }

    private suspend fun insertAttachmentRow(
        peerDeviceId: String,
        direction: DeviceMessageDirection,
        attachment: DeviceAttachment,
        sentAtMillis: Long,
        isRead: Boolean,
    ): DeviceStoredMessage {
        requirePeerDeviceId(peerDeviceId)
        require(attachment.batchId.isNotBlank() && attachment.itemId.isNotBlank() && attachment.name.isNotBlank())
        require(attachment.bytesTransferred in 0L..attachment.size && attachment.sequence >= 0L)
        val outgoing = direction == DeviceMessageDirection.Outgoing
        val inserted = queries.insertAttachment(
            peerDeviceId, direction.name, attachment.batchId, attachment.itemId, attachment.name,
            attachment.size, attachment.status.name, attachment.localPath, attachment.modifiedAtMillis,
            attachment.sha256, attachment.taskKey, attachment.bytesTransferred, attachment.sequence,
            sentAtMillis, outgoing || isRead,
        ).await()
        val stored = queries.selectAttachment(peerDeviceId, direction.name, attachment.batchId, attachment.itemId)
            .executeAsOneAwait()
        if (stored.name != attachment.name || stored.size != attachment.size || stored.sentAtMillis != sentAtMillis) {
            throw DeviceMessagePersistenceException("Attachment ID already exists with different content")
        }
        if (inserted > 0L) {
            if (outgoing) queries.upsertConversationOutgoing(peerDeviceId, sentAtMillis).await()
            else recordIncoming(peerDeviceId, sentAtMillis, isRead)
        }
        return stored.toDomain()
    }

    suspend fun updateAttachment(
        peerDeviceId: String,
        direction: DeviceMessageDirection,
        attachment: DeviceAttachment,
    ): Boolean {
        require(attachment.bytesTransferred in 0L..attachment.size && attachment.sequence >= 0L)
        DatabaseReady.await()
        return queries.updateAttachment(
            attachment.status.name, attachment.localPath, attachment.modifiedAtMillis, attachment.sha256,
            attachment.taskKey, attachment.bytesTransferred, attachment.sequence, peerDeviceId,
            direction.name, attachment.batchId, attachment.itemId, attachment.name, attachment.size,
        ).await() > 0L
    }

    suspend fun findAttachment(
        peerDeviceId: String,
        direction: DeviceMessageDirection,
        batchId: String,
        itemId: String,
    ): DeviceStoredMessage? = queries.selectAttachment(peerDeviceId, direction.name, batchId, itemId)
        .executeAsOneOrNullAwait()?.toDomain()

    suspend fun reconcileAttachments(
        peerDeviceId: String,
        limit: Long = 50L,
        offset: Long = 0L,
    ): List<DeviceStoredMessage> {
        requirePage(limit, offset)
        return queries.selectPendingAttachments(peerDeviceId, limit, offset)
            .executeAsListAwait().map(DeviceConversationAttachment::toDomain)
    }

    override suspend fun page(peerDeviceId: String, limit: Long, offset: Long): List<DeviceStoredMessage> =
        search(peerDeviceId, "", limit, offset)

    suspend fun search(
        peerDeviceId: String,
        query: String,
        limit: Long = 50L,
        offset: Long = 0L,
        filter: DeviceMessageFilter = DeviceMessageFilter(),
        activeBatches: Set<String> = emptySet(),
    ): List<DeviceStoredMessage> {
        requirePage(limit, offset)
        return transaction {
            val page = if (filter == DeviceMessageFilter()) {
                queries.selectPage(peerDeviceId, query, limit, offset)
            } else {
                val range = filter.timeRange?.let { requireNotNull(it.millis()) }
                queries.selectFilteredPage(
                    peerDeviceId = peerDeviceId, search = query, direction = filter.direction?.name.orEmpty(),
                    sinceMillis = range?.first ?: filter.period.sinceMillis(),
                    throughMillis = range?.last ?: Long.MAX_VALUE,
                    kind = filter.kind.name, state = filter.status.name,
                    activeBatches = activeBatches, oldestFirst = if (filter.oldestFirst) 1L else 0L,
                    pageSize = limit, pageOffset = offset,
                )
            }
            timeline(page.executeAsListAwait())
        }
    }

    suspend fun conversationMatches(query: String): Map<String, Long> {
        if (query.isBlank()) return emptyMap()
        DatabaseReady.await()
        return queries.selectConversationMatches(query).executeAsListAwait().associate { it.peerDeviceId to it.matches }
    }

    override suspend fun pageBefore(
        peerDeviceId: String,
        beforeSentAtMillis: Long,
        beforeLocalId: Long,
        limit: Long,
    ): List<DeviceStoredMessage> {
        requirePage(limit, 0L)
        return transaction {
            val ids = queries.selectPageBefore(peerDeviceId, beforeSentAtMillis, beforeLocalId, limit)
            timeline(ids.executeAsListAwait())
        }
    }

    suspend fun pageOffset(peerDeviceId: String, sentAtMillis: Long, localId: Long): Long =
        queries.countNewer(peerDeviceId, sentAtMillis, localId).executeAsOneAwait()

    private suspend fun timeline(ids: List<Long>): List<DeviceStoredMessage> {
        val (text, attachments) = ids.partition { it > 0 }
        val entries = mutableMapOf<Long, DeviceStoredMessage>()
        if (text.isNotEmpty()) {
            queries.selectMessagesByIds(text).executeAsListAwait().forEach { entries[it.localId] = it.toDomain() }
        }
        if (attachments.isNotEmpty()) {
            queries.selectAttachmentsByIds(attachments.map { -it }).executeAsListAwait()
                .forEach { entries[-it.localId] = it.toDomain() }
        }
        return ids.map(entries::getValue)
    }

    override suspend fun conversations(): List<DeviceConversationSummary> {
        DatabaseReady.await()
        return queries.selectConversations().executeAsListAwait().map(DeviceConversation::toDomain)
    }

    override suspend fun conversation(peerDeviceId: String): DeviceConversationSummary? {
        DatabaseReady.await()
        return queries.selectConversationByPeer(peerDeviceId).executeAsOneOrNullAwait()?.toDomain()
    }

    override suspend fun count(peerDeviceId: String): Long {
        DatabaseReady.await()
        return queries.countByPeer(peerDeviceId).executeAsOneAwait()
    }

    override suspend fun find(
        peerDeviceId: String,
        messageId: String,
        direction: DeviceMessageDirection,
    ): DeviceStoredMessage? {
        DatabaseReady.await()
        return queries.selectByIdentity(peerDeviceId, messageId, direction.name)
            .executeAsOneOrNullAwait()
            ?.toDomain()
    }

    override suspend fun markConversationRead(peerDeviceId: String) {
        transaction {
            queries.markPeerRead(peerDeviceId).await()
            queries.markAttachmentsRead(peerDeviceId).await()
            queries.clearConversationUnread(peerDeviceId).await()
        }
    }

    override suspend fun deleteConversation(peerDeviceId: String) {
        transaction {
            queries.deleteByPeer(peerDeviceId).await()
            queries.deleteAttachments(peerDeviceId).await()
            queries.deleteConversationByPeer(peerDeviceId).await()
        }
    }
}

private fun DeviceMessage.toDomain(): DeviceStoredMessage = DeviceStoredMessage(
    localId = localId,
    messageId = messageId,
    peerDeviceId = peerDeviceId,
    direction = direction.toDeviceMessageDirection(),
    body = body,
    bodyUtf8Length = bodyUtf8Length.toInt(),
    bodySha256 = bodySha256,
    sentAtMillis = sentAtMillis,
    receivedAtMillis = receivedAtMillis,
    status = status.toDeviceMessageStatus(),
    isRead = isRead,
    createdAtMillis = createdAtMillis,
)

private fun DeviceConversationAttachment.toDomain(): DeviceStoredMessage {
    val attachment = DeviceAttachment(
        batchId, itemId, name, size, DeviceAttachmentStatus.valueOf(status),
        localPath, modifiedAtMillis, sha256, taskKey, bytesTransferred, eventSequence,
    )
    val direction = direction.toDeviceMessageDirection()
    return DeviceStoredMessage(
        localId = -localId,
        messageId = "attachment:$localId",
        peerDeviceId = peerDeviceId,
        direction = direction,
        body = name,
        bodyUtf8Length = 0,
        bodySha256 = "",
        sentAtMillis = sentAtMillis,
        receivedAtMillis = null,
        status = if (direction == DeviceMessageDirection.Incoming) DeviceMessageStatus.Received else when (attachment.status) {
            DeviceAttachmentStatus.Viewed, DeviceAttachmentStatus.Saved -> DeviceMessageStatus.Delivered
            DeviceAttachmentStatus.Failed, DeviceAttachmentStatus.Cancelled, DeviceAttachmentStatus.Rejected -> DeviceMessageStatus.Failed
            DeviceAttachmentStatus.Unconfirmed -> DeviceMessageStatus.Unconfirmed
            else -> DeviceMessageStatus.Sending
        },
        isRead = isRead,
        createdAtMillis = sentAtMillis,
        attachment = attachment,
    )
}

private fun DeviceConversation.toDomain(): DeviceConversationSummary = DeviceConversationSummary(
    peerDeviceId = peerDeviceId,
    lastMessageAtMillis = lastMessageAtMillis,
    unreadCount = unreadCount,
)

private fun verifyStoredPayload(stored: DeviceMessage, message: ValidatedDeviceMessage) {
    if (stored.body != message.body ||
        stored.bodyUtf8Length != message.metadata.utf8Length.toLong() ||
        stored.bodySha256 != message.metadata.sha256 ||
        stored.sentAtMillis != message.metadata.sentAtEpochMillis
    ) {
        throw DeviceMessagePersistenceException("Message ID already exists with different content")
    }
}

private fun String.toDeviceMessageDirection(): DeviceMessageDirection =
    runCatching { DeviceMessageDirection.valueOf(this) }
        .getOrElse { throw DeviceMessagePersistenceException("Unknown message direction") }

private fun String.toDeviceMessageStatus(): DeviceMessageStatus =
    runCatching { DeviceMessageStatus.valueOf(this) }
        .getOrElse { throw DeviceMessagePersistenceException("Unknown message status") }

private fun requirePeerDeviceId(peerDeviceId: String) {
    require(peerDeviceId.isNotBlank()) { "Peer device ID must not be blank" }
}

private fun requirePage(limit: Long, offset: Long) {
    require(limit in 1L..200L) { "Page size must be between 1 and 200" }
    require(offset >= 0L) { "Page offset must not be negative" }
}
