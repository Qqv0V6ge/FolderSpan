package com.folderspan.ui.state.file

import com.folderspan.service.http.clipboard.sanitizeClipboardDownloadFileName
import com.folderspan.service.network.StorageContentFileProtection
import com.folderspan.ui.state.main.TaskRuntimeStoreLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.ByteString
import okio.FileSystem
import okio.HashingSink
import okio.HashingSource
import okio.Path
import okio.blackholeSink
import okio.buffer
import okio.use

internal data class UrlDownloadLocalPublication(
    val temporaryFile: Path,
    val destination: Path,
    val fileIdentity: String,
    val bytes: Long,
    val sha256: ByteString,
) {
    // Persist this publication's identity before asking the filesystem to make it visible.
    fun publish(replaceIdentity: String? = null): Boolean {
        publicationLock.lock()
        try {
            check(FileSystem.SYSTEM.canonicalize(requireNotNull(destination.parent)) == destination.parent)
            check(matchesPayload(temporaryFile)) { "Download publication staging changed" }
            if (replaceIdentity == null) {
                return publishNewDownloadFile(temporaryFile, destination)
            }
            if (StorageContentFileProtection.fileIdentity(destination) != replaceIdentity) return false
            StorageContentFileProtection.atomicMove(temporaryFile, destination)
            return true
        } finally {
            publicationLock.unlock()
        }
    }

    fun hasCommitted(): Boolean = matchesPayload(destination)

    fun discardTemporaryFile() {
        if (StorageContentFileProtection.fileIdentity(temporaryFile) == fileIdentity) {
            FileSystem.SYSTEM.delete(temporaryFile, mustExist = false)
        }
    }

    private fun matchesPayload(path: Path): Boolean =
        StorageContentFileProtection.fileIdentity(path) == fileIdentity &&
            FileSystem.SYSTEM.metadataOrNull(path)?.size == bytes &&
            urlDownloadFileHash(path) == sha256

    companion object {
        private val publicationLock = TaskRuntimeStoreLock()

        suspend fun prepare(
            source: Path,
            bytes: Long,
            sha256: ByteString,
            directory: Path,
            fileName: String,
            onStaged: suspend (UrlDownloadLocalPublication) -> Unit = {},
            onProgress: suspend (Long) -> Unit = {},
        ): UrlDownloadLocalPublication = withContext(Dispatchers.IO) {
            require(bytes >= 0 && fileName == sanitizeClipboardDownloadFileName(fileName))
            require(directory.isAbsolute && FileSystem.SYSTEM.canonicalize(directory) == directory)
            require(FileSystem.SYSTEM.metadata(directory).isDirectory)
            val output = createDownloadPublicationTempFile(directory)
            val identity = requireNotNull(StorageContentFileProtection.fileIdentity(output))
            val staged = UrlDownloadLocalPublication(output, directory / fileName, identity, bytes, sha256)
            try {
                onStaged(staged)
                val sink = HashingSink.sha256(FileSystem.SYSTEM.sink(output))
                var copied = 0L
                sink.buffer().use { writer ->
                    FileSystem.SYSTEM.source(source).use { reader ->
                        val buffer = Buffer()
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = reader.read(buffer, 64 * 1024)
                            if (count == -1L) break
                            check(count <= bytes - copied) { "Download staging size changed" }
                            writer.write(buffer, count)
                            copied += count
                            onProgress(copied)
                        }
                    }
                }
                check(copied == bytes && sink.hash == sha256) { "Download staging content changed" }
                FileSystem.SYSTEM.openReadWrite(output, mustExist = true).use { it.flush() }
                staged
            } catch (error: Throwable) {
                runCatching { staged.discardTemporaryFile() }
                throw error
            }
        }
    }
}

internal expect fun createDownloadPublicationTempFile(directory: Path): Path
internal expect fun publishNewDownloadFile(source: Path, destination: Path): Boolean

internal fun urlDownloadFileHash(path: Path): ByteString {
    val source = HashingSource.sha256(FileSystem.SYSTEM.source(path))
    source.buffer().use { it.readAll(blackholeSink()) }
    return source.hash
}
