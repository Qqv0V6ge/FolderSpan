package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import app.cash.sqldelight.db.SqlDriver
import com.folderspan.download.db.DownloadDatabase
import com.folderspan.download.db.Download_task
import com.folderspan.service.http.clipboard.UrlDownloadRangeStore
import com.folderspan.service.network.StorageReference
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef
import com.folderspan.utils.ProtoBufCodec
import okio.FileSystem
import okio.Path
import kotlin.uuid.Uuid
import kotlinx.serialization.json.Json

internal class UrlDownloadRecordStore(
    private val fileSystem: FileSystem,
    private val directory: Path,
    private val sources: UrlDownloadSourceStore = UrlDownloadSourceStore.forPlatform(),
    driver: SqlDriver? = null,
) {
    private val openedDriver = lazy { driver ?: openDownloadDatabaseDriver(directory) }
    private val database by lazy {
        DownloadDatabase(openedDriver.value).also { it.downloadsQueries.protectDelegatedTasks() }
    }
    private val queries get() = database.downloadsQueries

    fun close() = DownloadDatabaseLock.withLock { if (openedDriver.isInitialized()) openedDriver.value.close() }

    fun create(
        id: Long,
        destination: UrlDownloadDestination,
        startImmediately: Boolean,
        source: UrlDownloadSource,
        mcpLease: McpDownloadLease? = null,
    ): UrlDownloadRecord = DownloadDatabaseLock.withLock {
        val record = UrlDownloadRecord(
            id = id,
            destination = destination,
            mcpLease = mcpLease,
            status = if (startImmediately) UrlDownloadStatus.Queued else UrlDownloadStatus.WaitingToStart,
            sourceRevision = Uuid.random().toString(),
        )
        val target = record.destination
        queries.insertTask(id, target.runtimeId, target.directory.protocol.name, target.directory.protocolId,
            target.directory.path, target.directory.storageReference?.let { ProtoBufCodec.encode(it) },
            target.pathNamespace, target.destinationLabel, target.fileName, target.conflictMode.name,
            record.compatibleStatus(), record.phase.name, record.sourceRevision, target.fileName.downloadSearchKey(),
            target.destinationLabel.downloadSearchKey(), target.directory.path.downloadSearchKey(),
            record.storedLease(), mcpLease?.leaseId)
        sources.save(record, source)
        record
    }

    fun findLease(leaseId: String): UrlDownloadRecord? = DownloadDatabaseLock.withLock {
        queries.byLease(leaseId).executeAsOneOrNull()?.toRecord()
    }

    fun supplySource(id: Long, source: UrlDownloadSource): UrlDownloadRecord? = DownloadDatabaseLock.withLock {
        val record = find(id) ?: return@withLock null
        if (record.status != UrlDownloadStatus.NeedsSource && record.status != UrlDownloadStatus.NeedsRestart) return@withLock null
        val updated = record.copy(sourceRevision = Uuid.random().toString())
        write(updated)
        sources.save(updated, source)
        updated
    }

    fun loadSource(id: Long): UrlDownloadSource? = DownloadDatabaseLock.withLock {
        val record = find(id) ?: return@withLock null
        if (record.phase != UrlDownloadPhase.Download || (record.status != UrlDownloadStatus.Running && record.status != UrlDownloadStatus.Queued)
        ) {
            return@withLock null
        }
        sources.load(record)
    }

    fun rememberStaging(id: Long, receipt: UrlDownloadPublicationReceipt): UrlDownloadRecord? = DownloadDatabaseLock.withLock {
        val record = find(id) ?: return@withLock null
        if (record.phase != UrlDownloadPhase.Delivery) return@withLock null
        if (record.status != UrlDownloadStatus.Running &&
            (record.status !in setOf(UrlDownloadStatus.Paused, UrlDownloadStatus.Cancelled, UrlDownloadStatus.Queued) ||
                record.publication?.copy(fileIdentity = receipt.fileIdentity) != receipt)
        ) return@withLock null
        record.copy(publication = receipt, stagingDiscarded = false).also(::write)
    }

    fun transition(
        id: Long,
        action: UrlDownloadAction,
        publication: UrlDownloadPublicationReceipt? = null,
    ): UrlDownloadRecord? = DownloadDatabaseLock.withLock {
        require(publication == null || action == UrlDownloadAction.BeginPublication)
        val record = find(id) ?: return@withLock null
        val effective = if (action == UrlDownloadAction.Dispatch &&
            record.status == UrlDownloadStatus.Queued &&
            record.phase == UrlDownloadPhase.Download &&
            sources.load(record) == null
        ) UrlDownloadAction.WaitForSource else action
        val changed = record.transition(effective) ?: return@withLock null
        val next = publication?.let { changed.copy(publication = it) } ?: changed
        if (effective == UrlDownloadAction.ConfirmRestart) {
            fileSystem.deleteRecursively(workspace(id), mustExist = false)
            database.transaction {
                clearStaging(id)
                write(next)
            }
        } else {
            write(next)
        }
        if (action == UrlDownloadAction.SourceVerified || next.status == UrlDownloadStatus.Cancelled) {
            sources.remove(id)
        }
        next
    }

    fun resolveNameConflict(id: Long, mode: DownloadConflictMode): UrlDownloadRecord? = DownloadDatabaseLock.withLock {
        val record = find(id) ?: return@withLock null
        if (!record.nameConflict || record.status != UrlDownloadStatus.NeedsDestination ||
            mode == DownloadConflictMode.Ask ||
            mode == DownloadConflictMode.Overwrite && record.destination.directory.protocol != FileProtocol.Local
        ) return@withLock null
        record.copy(
            destination = record.destination.copy(conflictMode = mode),
            nameConflict = false,
            status = UrlDownloadStatus.Queued,
        ).also(::write)
    }

    fun rangeStore(id: Long): UrlDownloadRangeStore {
        require(id > 0)
        return UrlDownloadRangeStore(fileSystem, workspace(id), database, id)
    }

    fun restore(): List<UrlDownloadRecord> = DownloadDatabaseLock.withLock {
        queries.restoreTasks().executeAsList().mapNotNull { row ->
            val record = row.toRecord() ?: return@mapNotNull null
            record.afterRestart().also { recovered ->
                if (recovered != record) write(recovered)
                if (record.phase == UrlDownloadPhase.Delivery) sources.remove(record.id)
            }
        }
    }

    fun find(id: Long): UrlDownloadRecord? = DownloadDatabaseLock.withLock { queries.task(id).executeAsOneOrNull()?.toRecord() }

    fun pendingCleanup(): List<UrlDownloadRecord> = DownloadDatabaseLock.withLock {
        queries.pendingCleanup().executeAsList().mapNotNull(::find)
    }

    fun history(filter: UrlDownloadHistoryFilter, before: Long?, limit: Int): UrlDownloadRecordPage = DownloadDatabaseLock.withLock {
        require(limit in 1..100)
        val rows = queries.history(
            before ?: Long.MAX_VALUE, filter.statuses.isEmpty(), filter.statuses.map { it.name },
            filter.protocols.isEmpty(), filter.protocols.map { it.name }, filter.query.trim().downloadSearchKey(),
            limit.toLong() + 1,
        ).executeAsList()
        val page = rows.take(limit)
        UrlDownloadRecordPage(page.mapNotNull { it.toRecord() }, page.lastOrNull()?.history_order.takeIf { rows.size > limit })
    }

    fun historyCounts(): UrlDownloadHistoryCounts = DownloadDatabaseLock.withLock {
        UrlDownloadHistoryCounts(
            completed = queries.historyCount(UrlDownloadStatus.Completed.name).executeAsOne(),
            cancelled = queries.historyCount(UrlDownloadStatus.Cancelled.name).executeAsOne(),
        )
    }

    fun cleanupTerminal(id: Long) = DownloadDatabaseLock.withLock {
        val row = queries.task(id).executeAsOneOrNull() ?: return@withLock
        if (row.history_order != null && row.local_cleanup_done == 0L) {
            fileSystem.deleteRecursively(workspace(id), mustExist = false)
            sources.remove(id)
            database.transaction {
                clearStaging(id)
                queries.markLocalCleanup(id)
            }
        }
    }

    fun markStagingDiscarded(id: Long, receipt: UrlDownloadPublicationReceipt): UrlDownloadRecord? = DownloadDatabaseLock.withLock {
        val record = find(id) ?: return@withLock null
        if (record.publication != receipt ||
            record.status !in setOf(UrlDownloadStatus.Completed, UrlDownloadStatus.Cancelled)
        ) return@withLock null
        record.copy(stagingDiscarded = true).also(::write)
    }

    private fun workspace(id: Long): Path = directory / id.toString()

    private fun clearStaging(id: Long) {
        queries.clearSegments(id)
        queries.clearRepresentation(id)
        queries.clearArtifact(id)
    }

    private fun write(record: UrlDownloadRecord) {
        val receipt = record.publication
        database.transaction {
            val terminal = record.status == UrlDownloadStatus.Completed || record.status == UrlDownloadStatus.Cancelled
            val historyOrder = if (terminal && queries.task(record.id).executeAsOne().history_order == null) {
                queries.nextHistoryOrder().executeAsOne()
            } else null
            queries.updateTask(
                record.destination.conflictMode.name, record.compatibleStatus(), record.phase.name, record.sourceRevision,
                receipt?.finalName, receipt?.temporaryName, receipt?.fileIdentity, receipt?.size, receipt?.sha256,
                receipt?.replacedIdentity, if (record.stagingDiscarded) 1 else 0, if (record.nameConflict) 1 else 0,
                (receipt?.finalName ?: record.destination.fileName).downloadSearchKey(), record.storedLease(),
                historyOrder, record.id,
            )
        }
    }

    // Legacy queues understand Cancelled but cannot start, retry or publish it. An unfinished
    // delegated row has no history order, so it never enters legacy terminal cleanup either.
    private fun UrlDownloadRecord.protectedActive() =
        mcpLease != null && status != UrlDownloadStatus.Completed && status != UrlDownloadStatus.Cancelled

    private fun UrlDownloadRecord.compatibleStatus() =
        if (protectedActive()) UrlDownloadStatus.Cancelled.name else status.name

    private fun UrlDownloadRecord.storedLease() = mcpLease?.let { lease ->
        val encoded = Json.encodeToString(lease)
        if (protectedActive()) status.name + ":" + encoded else encoded
    }

    private fun Download_task.toRecord(): UrlDownloadRecord? = try {
        decodeRecord()
    } catch (error: Exception) {
        // Leave an unreadable delegation untouched on disk. Never reinterpret it as ordinary work.
        if (mcp_lease == null && mcp_lease_id == null) throw error
        null
    }

    private fun Download_task.decodeRecord(): UrlDownloadRecord {
        val delegatedActive = mcp_lease != null && history_order == null
        val rawLease = mcp_lease
        if (delegatedActive) check(status == UrlDownloadStatus.Cancelled.name)
        val effectiveStatus = if (delegatedActive) checkNotNull(rawLease).substringBefore(':') else status
        val lease = rawLease?.let {
            Json.decodeFromString<McpDownloadLease>(if (delegatedActive) it.substringAfter(':') else it)
        }
        check(lease?.leaseId == mcp_lease_id)
        return UrlDownloadRecord(
            id = id,
            destination = UrlDownloadDestination(
                runtimeId = runtime_id,
                directory = TaskRuntimeEndpointRef(
                    FileProtocol.valueOf(protocol), protocol_id, target_path,
                    storage_reference?.let { ProtoBufCodec.decode<StorageReference>(it) },
                ),
                fileName = file_name,
                pathNamespace = target_namespace,
                destinationLabel = target_label,
                conflictMode = DownloadConflictMode.valueOf(conflict_mode),
            ),
            status = UrlDownloadStatus.valueOf(effectiveStatus),
            phase = UrlDownloadPhase.valueOf(phase),
            sourceRevision = source_revision,
            mcpLease = lease,
            publication = final_name?.let {
                UrlDownloadPublicationReceipt(it, checkNotNull(temporary_name), file_identity,
                    checkNotNull(file_size), checkNotNull(file_hash), replaced_identity)
            },
            stagingDiscarded = staging_discarded != 0L,
            nameConflict = name_conflict != 0L,
        )
    }
}
