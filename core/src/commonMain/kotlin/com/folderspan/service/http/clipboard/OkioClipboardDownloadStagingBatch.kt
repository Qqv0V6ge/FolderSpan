package com.folderspan.service.http.clipboard

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use
import strings.AppStrings

internal class OkioClipboardDownloadStagingBatch(
    private val id: String,
    private val root: Path,
    private val fileSystem: FileSystem,
    private val rangeStore: UrlDownloadRangeStore? = null,
) : ClipboardDownloadStagingBatch {
    private val mutex = Mutex()
    private var published = false
    private var cleaned = false

    override suspend fun resetPart(index: Int) = mutex.withLock {
        ensureActive()
        val path = partPath(index)
        if (fileSystem.exists(path)) fileSystem.delete(path)
        Unit
    }

    override suspend fun append(index: Int, bytes: ByteArray): Unit = mutex.withLock {
        ensureActive()
        fileSystem.appendingSink(partPath(index), mustExist = false).buffer().use { sink ->
            sink.write(bytes)
        }
    }

    override suspend fun partSize(index: Int): Long = mutex.withLock { sizeOfPart(index) }

    override suspend fun publish(
        partIndices: List<Int>,
        displayName: String,
        contentType: String?,
        expectedBytes: Long,
    ): ClipboardStagedDownload = mutex.withLock {
        ensureActive()
        val actualBytes = partIndices.sumOf(::sizeOfPart)
        if (actualBytes != expectedBytes) throw ClipboardDownloadLengthMismatchException()
        val safeName = sanitizeClipboardDownloadFileName(displayName) ?: "download-$id"
        val outputDirectory = root / "output"
        fileSystem.createDirectories(outputDirectory)
        val mergedPart = root / "merged.tmp"
        if (fileSystem.exists(mergedPart)) fileSystem.delete(mergedPart)
        fileSystem.sink(mergedPart).buffer().use { sink ->
            partIndices.forEach { index ->
                val part = partPath(index)
                fileSystem.source(part).buffer().use { source -> sink.writeAll(source) }
            }
        }
        if (fileSystem.metadata(mergedPart).size != expectedBytes) {
            throw ClipboardDownloadLengthMismatchException()
        }
        val finalPath = outputDirectory / safeName
        if (rangeStore != null) {
            fileSystem.openReadWrite(mergedPart, mustExist = true).use { it.flush() }
        }
        fileSystem.atomicMove(mergedPart, finalPath)
        if (rangeStore == null) {
            partIndices.forEach { index -> fileSystem.delete(partPath(index)) }
        }
        published = true
        ClipboardStagedDownload(
            id = id,
            displayName = safeName,
            size = expectedBytes,
            contentType = contentType,
            localPath = finalPath.toString(),
            release = {
                runCatching { fileSystem.deleteRecursively(root, mustExist = false) }
            },
        )
    }

    override suspend fun cleanup() = mutex.withLock {
        if (rangeStore == null && !published && !cleaned) {
            fileSystem.deleteRecursively(root, mustExist = false)
        }
        cleaned = true
    }

    private fun partPath(index: Int): Path =
        clipboardDownloadPartPath(rangeStore?.partsDirectory ?: root, index)

    private fun sizeOfPart(index: Int): Long = fileSystem.metadataOrNull(partPath(index))?.size ?: 0L

    private fun ensureActive() {
        check(!cleaned && !published) { AppStrings.ui_batch_storage_cannot_be_written }
    }
}
