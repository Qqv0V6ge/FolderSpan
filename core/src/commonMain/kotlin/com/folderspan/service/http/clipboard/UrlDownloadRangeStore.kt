package com.folderspan.service.http.clipboard

import com.folderspan.download.db.DownloadDatabase
import com.folderspan.ui.state.file.DownloadDatabaseLock
import io.ktor.http.Url
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.HashingSource
import okio.Path
import okio.blackholeSink
import okio.buffer
import okio.use

// The iOS background URLSession receipt serializes this identity.
@Serializable
internal data class UrlDownloadRepresentation(
    val resourceHash: String,
    val validatorHash: String,
    val size: Long,
) {
    companion object {
        fun from(url: String, validator: ClipboardRangeValidator, size: Long): UrlDownloadRepresentation? {
            // A strong ETag is scoped to the resource it identifies.
            val etag = validator.etag?.takeIf { tag ->
                tag.length >= 2 && tag.first() == '"' && tag.last() == '"' &&
                    tag.substring(1, tag.lastIndex).all { it != '"' && it.code >= 0x21 && it.code != 0x7f }
            }
                ?: return null
            val resource = Url(url.substringBefore('#')).toString()
            return UrlDownloadRepresentation(resource.encodeUtf8().sha256().hex(), etag.encodeUtf8().sha256().hex(), size)
        }
    }
}

internal data class UrlDownloadArtifact(
    val fileName: String,
    val size: Long,
    val sha256: String,
)

internal class UrlDownloadRangeStore(
    private val fileSystem: FileSystem,
    private val directory: Path,
    private val database: DownloadDatabase,
    private val taskId: Long,
) {
    private val mutex = Mutex()
    private val queries = database.downloadsQueries
    val partsDirectory = directory / "parts"

    suspend fun retainArtifact(staged: ClipboardStagedDownload): UrlDownloadArtifact = mutex.withLock {
        val name = staged.displayName
        val path = artifactPath(name)
        check(path.toString() == staged.localPath && fileSystem.metadata(path).size == staged.size)
        val artifact = UrlDownloadArtifact(name, staged.size, hash(path))
        DownloadDatabaseLock.withLock {
            queries.saveArtifact(taskId, artifact.fileName, artifact.size, artifact.sha256)
        }
        artifact
    }

    suspend fun artifact(): Pair<Path, UrlDownloadArtifact>? = mutex.withLock {
        val row = queries.artifact(taskId).executeAsOneOrNull() ?: return@withLock null
        val artifact = UrlDownloadArtifact(row.file_name, row.size, row.hash)
        val path = artifactPath(artifact.fileName)
        check(fileSystem.metadata(path).size == artifact.size && hash(path) == artifact.sha256) {
            "Verified download content changed"
        }
        path to artifact
    }

    private fun artifactPath(fileName: String): Path {
        require(sanitizeClipboardDownloadFileName(fileName) == fileName)
        return directory / "output" / fileName
    }

    fun createBatch(): ClipboardDownloadStagingBatch {
        fileSystem.createDirectories(partsDirectory)
        return OkioClipboardDownloadStagingBatch(directory.name, directory, fileSystem, this)
    }

    suspend fun confirmedRanges(): List<ClipboardByteRange> = mutex.withLock {
        queries.segments(taskId).executeAsList().map { segment ->
            ClipboardByteRange(segment.segment_index.toInt(), segment.first_byte, segment.last_byte)
        }
    }

    suspend fun recover(expected: UrlDownloadRepresentation?): List<ClipboardByteRange> = mutex.withLock {
        val representation = readRepresentation() ?: return@withLock emptyList()
        if (representation != expected) throw UrlDownloadRepresentationChanged()
        val segments = queries.segments(taskId).executeAsList()
        var nextOffset = 0L
        val invalid = mutableListOf<Long>()
        val recovered = segments.mapNotNull { segment ->
            check(segment.segment_index in 0..Int.MAX_VALUE.toLong())
            check(segment.first_byte >= nextOffset && segment.last_byte >= segment.first_byte &&
                segment.last_byte < representation.size)
            nextOffset = segment.last_byte + 1
            val range = ClipboardByteRange(segment.segment_index.toInt(), segment.first_byte, segment.last_byte)
            val part = partPath(range.index)
            if (fileSystem.metadataOrNull(part)?.size == range.length && hash(part) == segment.hash) {
                range
            } else {
                invalid.add(segment.segment_index)
                null
            }
        }
        if (invalid.isNotEmpty()) DownloadDatabaseLock.withLock {
            database.transaction {
                invalid.forEach { index -> queries.deleteSegment(taskId, index) }
            }
        }
        recovered
    }

    suspend fun confirm(representation: UrlDownloadRepresentation, range: ClipboardByteRange, transportFile: Path? = null) =
        mutex.withLock {
            val current = readRepresentation()
            check(current == null || current == representation)
            check(range.index >= 0 && range.first >= 0 && range.last >= range.first && range.last < representation.size)
            check(queries.findConflictingSegment(taskId, range.index.toLong(), range.last, range.first)
                .executeAsOneOrNull() == null)

            val path = partPath(range.index)
            if (transportFile != null) {
                check(fileSystem.metadata(transportFile).size == range.length)
                fileSystem.atomicMove(transportFile, path)
            }
            check(fileSystem.metadata(path).size == range.length)
            fileSystem.openReadWrite(path, mustExist = true).use { it.flush() }
            val hash = hash(path)
            DownloadDatabaseLock.withLock {
                database.transaction {
                    if (current == null) {
                        queries.insertRepresentation(taskId, representation.resourceHash, representation.validatorHash, representation.size)
                    }
                    queries.insertSegment(taskId, range.index.toLong(), range.first, range.last, hash)
                }
            }
        }

    private fun partPath(index: Int): Path = clipboardDownloadPartPath(partsDirectory, index)

    private fun hash(path: Path): String {
        val source = HashingSource.sha256(fileSystem.source(path))
        source.buffer().use { it.readAll(blackholeSink()) }
        return source.hash.hex()
    }

    private fun readRepresentation(): UrlDownloadRepresentation? =
        queries.representation(taskId).executeAsOneOrNull()?.let {
            UrlDownloadRepresentation(it.resource_hash, it.validator_hash, it.size)
        }
}

internal fun clipboardDownloadPartPath(directory: Path, index: Int): Path =
    directory / "download.part.$index"

internal class UrlDownloadRepresentationChanged : Exception()
