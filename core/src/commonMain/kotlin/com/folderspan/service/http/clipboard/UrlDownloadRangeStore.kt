package com.folderspan.service.http.clipboard

import io.ktor.http.Url
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.HashingSource
import okio.Path
import okio.blackholeSink
import okio.buffer
import okio.use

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

@Serializable
private data class UrlDownloadRangeJournal(
    val representation: UrlDownloadRepresentation,
    val ranges: List<VerifiedDownloadRange> = emptyList(),
    val version: Int = 1,
)

@Serializable
private data class VerifiedDownloadRange(
    val index: Int,
    val first: Long,
    val last: Long,
    val sha256: String,
) {
    fun range() = ClipboardByteRange(index, first, last)
}

@Serializable
internal data class UrlDownloadArtifact(
    val fileName: String,
    val size: Long,
    val sha256: String,
)

internal class UrlDownloadRangeStore(
    private val fileSystem: FileSystem,
    private val directory: Path,
) {
    private val mutex = Mutex()
    private val journalPath = directory / "ranges.json"
    val partsDirectory = directory / "parts"

    suspend fun retainArtifact(staged: ClipboardStagedDownload): UrlDownloadArtifact = mutex.withLock {
        val name = staged.displayName
        val path = artifactPath(name)
        check(path.toString() == staged.localPath && fileSystem.metadata(path).size == staged.size)
        val artifact = UrlDownloadArtifact(name, staged.size, hash(path))
        replaceJson(directory / "finished.json", Json.encodeToString(artifact))
        artifact
    }

    suspend fun artifact(): Pair<Path, UrlDownloadArtifact>? = mutex.withLock {
        val marker = directory / "finished.json"
        if (!fileSystem.exists(marker)) return@withLock null
        val artifact = fileSystem.read(marker) { Json.decodeFromString<UrlDownloadArtifact>(readUtf8()) }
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
        read()?.ranges.orEmpty().sortedBy(VerifiedDownloadRange::first).map(VerifiedDownloadRange::range)
    }

    suspend fun recover(expected: UrlDownloadRepresentation?): List<ClipboardByteRange> = mutex.withLock {
        val journal = read() ?: return@withLock emptyList()
        if (journal.representation != expected) throw UrlDownloadRepresentationChanged()
        var nextOffset = 0L
        val indices = mutableSetOf<Int>()
        val usable = journal.ranges.sortedBy(VerifiedDownloadRange::first).onEach { entry ->
            check(entry.index >= 0 && indices.add(entry.index))
            check(entry.first >= nextOffset && entry.last >= entry.first && entry.last < journal.representation.size)
            nextOffset = entry.last + 1
        }.filter { entry ->
            val range = entry.range()
            val part = partPath(range.index)
            fileSystem.metadataOrNull(part)?.size == range.length && hash(part) == entry.sha256
        }
        if (usable != journal.ranges) write(journal.copy(ranges = usable))
        usable.map(VerifiedDownloadRange::range)
    }

    suspend fun confirm(representation: UrlDownloadRepresentation, range: ClipboardByteRange, transportFile: Path? = null) = mutex.withLock {
        val journal = read() ?: UrlDownloadRangeJournal(representation)
        check(journal.representation == representation)
        check(journal.ranges.none { it.index == range.index || (it.first <= range.last && it.last >= range.first) })
        val path = partPath(range.index)
        if (transportFile != null) {
            check(fileSystem.metadata(transportFile).size == range.length)
            fileSystem.atomicMove(transportFile, path)
        }
        check(fileSystem.metadata(path).size == range.length)
        fileSystem.openReadWrite(path, mustExist = true).use { it.flush() }
        val entry = VerifiedDownloadRange(range.index, range.first, range.last, hash(path))
        write(journal.copy(ranges = journal.ranges + entry))
    }

    private fun partPath(index: Int): Path = clipboardDownloadPartPath(partsDirectory, index)

    private fun hash(path: Path): String {
        val source = HashingSource.sha256(fileSystem.source(path))
        source.buffer().use { it.readAll(blackholeSink()) }
        return source.hash.hex()
    }

    private fun read(): UrlDownloadRangeJournal? {
        if (!fileSystem.exists(journalPath)) return null
        return fileSystem.read(journalPath) {
            Json.decodeFromString<UrlDownloadRangeJournal>(readUtf8()).also {
                check(it.version == 1) { "Unsupported download range journal version" }
            }
        }
    }

    private fun write(journal: UrlDownloadRangeJournal) =
        replaceJson(journalPath, Json.encodeToString(journal))

    private fun replaceJson(path: Path, contents: String) {
        val pending = directory / "${path.name}.tmp"
        fileSystem.write(pending) { writeUtf8(contents) }
        fileSystem.openReadWrite(pending, mustExist = true).use { it.flush() }
        fileSystem.atomicMove(pending, path)
    }
}

internal fun clipboardDownloadPartPath(directory: Path, index: Int): Path =
    directory / "download.part.$index"

internal class UrlDownloadRepresentationChanged : Exception()
