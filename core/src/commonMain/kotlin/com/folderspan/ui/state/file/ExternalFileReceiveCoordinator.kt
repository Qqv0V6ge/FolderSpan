package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.share.SYSTEM_SHARE_DESK_ID
import com.folderspan.data.main.share.buildSystemShareDesk
import com.folderspan.service.http.clipboard.ClipboardStagedDownload
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.TaskRuntimeStoreLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock
import strings.AppStrings

enum class ExternalReceiveSourceType {
    ClipboardUrlDownload,
    AndroidShareIntent,
    IosDocumentOpen,
    IosShareExtension,
    DesktopExternalPath,
    WebExternalFile,
}

data class ExternalReceiveEntry(
    val sourceIdentity: String,
    val path: String,
    val displayName: String,
    val size: Long = 0L,
    val contentType: String? = null,
    val sourceType: ExternalReceiveSourceType,
)

data class ExternalReceiveBatch(
    val id: String,
    val entries: List<ExternalReceiveEntry>,
    val sourceType: ExternalReceiveSourceType,
    val release: () -> Unit = {},
)

data class ExternalReceiveLease(
    val batchId: String,
    val consumerId: String,
)

enum class ExternalReceiveSubmitFailure {
    Empty,
    AlreadyRegistered,
}

data class ExternalReceiveSubmitResult(
    val acceptedCount: Int,
    val duplicateCount: Int,
    val unreadableCount: Int,
    val failure: ExternalReceiveSubmitFailure? = null,
)

object ExternalReceiveResourceRegistry {
    private data class Entry(
        val batch: ExternalReceiveBatch,
        var producerHeld: Boolean,
        val consumers: MutableSet<String>,
        var released: Boolean,
    )

    private val lock = TaskRuntimeStoreLock()
    private val batches = mutableMapOf<String, Entry>()

    fun register(batch: ExternalReceiveBatch): Boolean = withLock {
        if (batch.id.isBlank() || batches.containsKey(batch.id)) return@withLock false
        batches[batch.id] = Entry(
            batch = batch,
            producerHeld = true,
            consumers = mutableSetOf(),
            released = false,
        )
        true
    }

    fun acquire(batchId: String, consumerId: String): ExternalReceiveLease? = withLock {
        if (consumerId.isBlank()) return@withLock null
        val entry = batches[batchId] ?: return@withLock null
        entry.consumers += consumerId
        ExternalReceiveLease(batchId, consumerId)
    }

    fun releaseProducer(batchId: String) {
        val release = withLock {
            val entry = batches[batchId] ?: return@withLock null
            if (!entry.producerHeld) return@withLock null
            entry.producerHeld = false
            releaseIfUnusedLocked(batchId, entry)
        }
        release?.invoke()
    }

    fun release(lease: ExternalReceiveLease) {
        val release = withLock {
            val entry = batches[lease.batchId] ?: return@withLock null
            entry.consumers.remove(lease.consumerId)
            releaseIfUnusedLocked(lease.batchId, entry)
        }
        release?.invoke()
    }

    fun batch(batchId: String): ExternalReceiveBatch? = withLock { batches[batchId]?.batch }

    fun referenceCount(batchId: String): Int = withLock {
        val entry = batches[batchId] ?: return@withLock 0
        entry.consumers.size + if (entry.producerHeld) 1 else 0
    }

    fun releaseAll() {
        val releases = withLock {
            batches.values.mapNotNull { entry ->
                if (entry.released) null else entry.batch.release.also { entry.released = true }
            }.also { batches.clear() }
        }
        releases.forEach { release -> runCatching(release) }
    }

    internal fun clearForTest() = releaseAll()

    private fun releaseIfUnusedLocked(batchId: String, entry: Entry): (() -> Unit)? {
        if (entry.producerHeld || entry.consumers.isNotEmpty() || entry.released) return null
        entry.released = true
        batches.remove(batchId)
        return entry.batch.release
    }

    private inline fun <T> withLock(block: () -> T): T {
        lock.lock()
        return try {
            block()
        } finally {
            lock.unlock()
        }
    }
}

class ExternalFileReceiveCoordinator(
    private val registry: ExternalReceiveResourceRegistry = ExternalReceiveResourceRegistry,
) {
    private val mutableCurrentBatch = MutableStateFlow<ExternalReceiveBatch?>(null)
    private var deskLease: ExternalReceiveLease? = null

    val currentBatch: StateFlow<ExternalReceiveBatch?> = mutableCurrentBatch.asStateFlow()

    fun submit(batch: ExternalReceiveBatch): ExternalReceiveSubmitResult {
        val seen = mutableSetOf<String>()
        var duplicates = 0
        var unreadable = 0
        val normalized = batch.entries.mapIndexedNotNull { index, entry ->
            if (entry.path.isBlank()) {
                unreadable++
                return@mapIndexedNotNull null
            }
            val identity = entry.sourceIdentity.ifBlank { "${entry.sourceType}:${entry.path}" }
            if (!seen.add(identity)) {
                duplicates++
                return@mapIndexedNotNull null
            }
            entry.copy(
                sourceIdentity = identity,
                displayName = entry.displayName.ifBlank { "external-file-${index + 1}" },
                size = entry.size.coerceAtLeast(0L),
            )
        }
        if (normalized.isEmpty()) {
            runCatching(batch.release)
            return ExternalReceiveSubmitResult(0, duplicates, unreadable, ExternalReceiveSubmitFailure.Empty)
        }
        val acceptedBatch = batch.copy(entries = normalized)
        if (!registry.register(acceptedBatch)) {
            runCatching(batch.release)
            return ExternalReceiveSubmitResult(0, duplicates, unreadable, ExternalReceiveSubmitFailure.AlreadyRegistered)
        }
        val newLease = requireNotNull(registry.acquire(acceptedBatch.id, DESK_CONSUMER_ID))
        deskLease?.let(registry::release)
        deskLease = newLease
        mutableCurrentBatch.value = acceptedBatch
        registry.releaseProducer(acceptedBatch.id)
        return ExternalReceiveSubmitResult(normalized.size, duplicates, unreadable)
    }

    fun acquireCurrent(consumerId: String): ExternalReceiveLease? =
        mutableCurrentBatch.value?.id?.let { batchId -> registry.acquire(batchId, consumerId) }

    fun release(lease: ExternalReceiveLease) = registry.release(lease)

    fun releaseCurrent() {
        deskLease?.let(registry::release)
        deskLease = null
        mutableCurrentBatch.value = null
    }

    fun teardown() {
        releaseCurrent()
        registry.releaseAll()
    }

    private companion object {
        const val DESK_CONSUMER_ID = "external-receive-desk"
    }
}

object ExternalReceiveDeskRegistry {
    private val lock = TaskRuntimeStoreLock()
    private val roots = mutableMapOf<String, List<FileSimpleInfo>>()

    fun register(batch: ExternalReceiveBatch): String = withLock {
        val root = "external-receive://${batch.id}"
        val now = Clock.System.now().toEpochMilliseconds()
        roots[root] = batch.entries.map { entry ->
            FileSimpleInfo(
                name = entry.displayName,
                description = "",
                isDirectory = false,
                isHidden = false,
                path = entry.path,
                mineType = entry.contentType.orEmpty(),
                size = entry.size,
                createdDate = now,
                updatedDate = now,
                protocol = FileProtocol.Share,
                protocolId = SYSTEM_SHARE_DESK_ID,
            )
        }
        root
    }

    fun list(root: String): List<FileSimpleInfo>? = withLock { roots[root] }

    fun find(path: String): FileSimpleInfo? = withLock {
        roots.values.asSequence().flatten().firstOrNull { item -> item.path == path }
    }

    fun isRoot(path: String): Boolean = withLock { roots.containsKey(path) }

    fun unregister(root: String) = withLock {
        roots.remove(root)
        Unit
    }

    fun clear() = withLock { roots.clear() }

    private inline fun <T> withLock(block: () -> T): T {
        lock.lock()
        return try {
            block()
        } finally {
            lock.unlock()
        }
    }
}

interface ExternalReceivePresenter {
    fun open(batch: ExternalReceiveBatch)
    fun teardown()
}

class ExternalReceiveFileStatePresenter(
    private val fileState: FileState,
    private val deviceState: DeviceState,
) : ExternalReceivePresenter {
    private var currentRoot: String? = null

    override fun open(batch: ExternalReceiveBatch) {
        currentRoot?.let(ExternalReceiveDeskRegistry::unregister)
        val root = ExternalReceiveDeskRegistry.register(batch)
        currentRoot = root
        val desk = deviceState.shares.firstOrNull { item -> item.id == SYSTEM_SHARE_DESK_ID }
            ?: buildSystemShareDesk().also { item -> deviceState.shares.add(item) }
        fileState.updateDesk(FileProtocol.Share, desk, pathOverride = root)
    }

    override fun teardown() {
        currentRoot = null
        ExternalReceiveDeskRegistry.clear()
    }
}

fun ClipboardStagedDownload.toExternalReceiveBatch(): ExternalReceiveBatch {
    val sourceType = ExternalReceiveSourceType.ClipboardUrlDownload
    return ExternalReceiveBatch(
        id = "url-download-$id",
        entries = listOf(
            ExternalReceiveEntry(
                sourceIdentity = "url-download:$id",
                path = requireNotNull(localPath) { AppStrings.ui_download_result_missing_published_path },
                displayName = displayName,
                size = size,
                contentType = contentType,
                sourceType = sourceType,
            )
        ),
        sourceType = sourceType,
        release = release,
    )
}

fun newExternalReceiveBatchId(prefix: String = "external"): String =
    "$prefix-${Clock.System.now().toEpochMilliseconds()}-${kotlin.random.Random.nextInt().toUInt().toString(16)}"
