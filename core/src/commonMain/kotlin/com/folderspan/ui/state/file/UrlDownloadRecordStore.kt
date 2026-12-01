package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.http.clipboard.UrlDownloadRangeStore
import com.folderspan.ui.state.main.TaskRuntimeStoreLock
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import kotlin.uuid.Uuid

internal class UrlDownloadRecordStore(
    private val fileSystem: FileSystem,
    private val directory: Path,
    private val sources: UrlDownloadSourceStore = UrlDownloadSourceStore.forPlatform(),
) {
    private companion object {
        val lock = TaskRuntimeStoreLock()
        val json = Json { encodeDefaults = true }
    }

    fun create(
        id: Long,
        destination: UrlDownloadDestination,
        startImmediately: Boolean,
        source: UrlDownloadSource,
    ): UrlDownloadRecord = locked {
        val record = UrlDownloadRecord(
            id = id,
            destination = destination,
            status = if (startImmediately) UrlDownloadStatus.Queued else UrlDownloadStatus.WaitingToStart,
            sourceRevision = Uuid.random().toString(),
        )
        check(!fileSystem.exists(recordPath(id))) { "URL download record already exists" }
        write(record)
        sources.save(record, source)
        record
    }

    fun supplySource(id: Long, source: UrlDownloadSource): UrlDownloadRecord? = locked {
        val path = recordPath(id)
        if (!fileSystem.exists(path)) return@locked null
        val record = read(id, path)
        if (record.status != UrlDownloadStatus.NeedsSource && record.status != UrlDownloadStatus.NeedsRestart) return@locked null
        val updated = record.copy(sourceRevision = Uuid.random().toString())
        write(updated)
        sources.save(updated, source)
        updated
    }

    fun loadSource(id: Long): UrlDownloadSource? = locked {
        val path = recordPath(id)
        if (!fileSystem.exists(path)) return@locked null
        val record = read(id, path)
        if (record.phase != UrlDownloadPhase.Download || (record.status != UrlDownloadStatus.Running && record.status != UrlDownloadStatus.Queued)
        ) {
            return@locked null
        }
        sources.load(record)
    }

    fun rememberStaging(id: Long, receipt: UrlDownloadPublicationReceipt): UrlDownloadRecord? = locked {
        val path = recordPath(id)
        if (!fileSystem.exists(path)) return@locked null
        val record = read(id, path)
        if (record.phase != UrlDownloadPhase.Delivery) return@locked null
        if (record.status != UrlDownloadStatus.Running &&
            (record.status !in setOf(UrlDownloadStatus.Paused, UrlDownloadStatus.Cancelled, UrlDownloadStatus.Queued) ||
                record.publication?.copy(fileIdentity = receipt.fileIdentity) != receipt)
        ) return@locked null
        record.copy(publication = receipt, stagingDiscarded = false).also(::write)
    }

    fun transition(
        id: Long,
        action: UrlDownloadAction,
        publication: UrlDownloadPublicationReceipt? = null,
    ): UrlDownloadRecord? = locked {
        require(publication == null || action == UrlDownloadAction.BeginPublication)
        val path = recordPath(id)
        if (!fileSystem.exists(path)) return@locked null
        val record = read(id, path)
        val effective = if (action == UrlDownloadAction.Dispatch &&
            record.status == UrlDownloadStatus.Queued &&
            record.phase == UrlDownloadPhase.Download &&
            sources.load(record) == null
        ) UrlDownloadAction.WaitForSource else action
        val changed = record.transition(effective) ?: return@locked null
        val next = publication?.let { changed.copy(publication = it) } ?: changed
        if (effective == UrlDownloadAction.ConfirmRestart) {
            fileSystem.deleteRecursively(workspace(id), mustExist = false)
        }
        write(next)
        if (action == UrlDownloadAction.SourceVerified || next.status == UrlDownloadStatus.Cancelled) {
            sources.remove(id)
        }
        next
    }

    fun resolveNameConflict(id: Long, mode: DownloadConflictMode): UrlDownloadRecord? = locked {
        val path = recordPath(id)
        if (!fileSystem.exists(path)) return@locked null
        val record = read(id, path)
        if (!record.nameConflict || record.status != UrlDownloadStatus.NeedsDestination ||
            mode == DownloadConflictMode.Ask ||
            mode == DownloadConflictMode.Overwrite && record.destination.directory.protocol != FileProtocol.Local
        ) return@locked null
        record.copy(
            destination = record.destination.copy(conflictMode = mode),
            nameConflict = false,
            status = UrlDownloadStatus.Queued,
        ).also(::write)
    }

    fun rangeStore(id: Long): UrlDownloadRangeStore {
        require(id > 0)
        return UrlDownloadRangeStore(fileSystem, workspace(id))
    }

    fun restore(): List<UrlDownloadRecord> = locked {
        fileSystem.listOrNull(directory).orEmpty().mapNotNull { path ->
            if (!path.name.endsWith(".json")) return@mapNotNull null
            val id = path.name.removeSuffix(".json").toLongOrNull() ?: return@mapNotNull null
            if (id <= 0 || path != recordPath(id)) return@mapNotNull null
            val record = read(id, path)
            record.afterRestart().also { recovered ->
                if (recovered != record) write(recovered)
                if (record.phase == UrlDownloadPhase.Delivery || record.status == UrlDownloadStatus.Cancelled) {
                    sources.remove(id)
                }
            }
        }.sortedBy(UrlDownloadRecord::id)
    }

    fun cleanupTerminal(id: Long) = locked {
        val path = recordPath(id)
        if (!fileSystem.exists(path)) return@locked
        val record = read(id, path)
        if (record.status == UrlDownloadStatus.Completed || record.status == UrlDownloadStatus.Cancelled) {
            fileSystem.deleteRecursively(workspace(id), mustExist = false)
        }
    }

    fun markStagingDiscarded(id: Long, receipt: UrlDownloadPublicationReceipt): UrlDownloadRecord? = locked {
        val path = recordPath(id)
        if (!fileSystem.exists(path)) return@locked null
        val record = read(id, path)
        if (record.publication != receipt ||
            record.status !in setOf(UrlDownloadStatus.Completed, UrlDownloadStatus.Cancelled)
        ) return@locked null
        record.copy(stagingDiscarded = true).also(::write)
    }

    private fun workspace(id: Long): Path = directory / id.toString()

    private fun recordPath(id: Long): Path {
        require(id > 0)
        return directory / "$id.json"
    }

    private fun read(id: Long, path: Path): UrlDownloadRecord =
        json.decodeFromString(UrlDownloadRecord.serializer(), fileSystem.read(path) { readUtf8() }).also {
            check(it.id == id) { "URL download record identity mismatch" }
        }

    private fun write(record: UrlDownloadRecord) {
        fileSystem.createDirectories(directory)
        val target = recordPath(record.id)
        val pending = directory / "${target.name}.tmp"
        fileSystem.write(pending) { writeUtf8(json.encodeToString(UrlDownloadRecord.serializer(), record)) }
        fileSystem.atomicMove(pending, target)
    }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}
