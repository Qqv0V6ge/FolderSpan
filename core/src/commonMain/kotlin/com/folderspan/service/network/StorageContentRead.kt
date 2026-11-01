package com.folderspan.service.network

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** No consumer sees bytes until the complete managed file has been authenticated. */
internal suspend fun downloadVerifiedStorageChunks(
    provider: StorageProvider,
    config: NetworkConnectionConfig,
    taskKey: Long,
    file: FileSimpleInfo,
    ensureRunning: suspend () -> Unit,
    onChunk: suspend (ByteArray, Long) -> Result<Unit>,
    content: StorageContentOperations = StorageContentPlatform,
): Result<Boolean> {
    var ciphertext: String? = null
    var plaintext: String? = null
    return try {
        ensureRunning()
        ciphertext = content.createStage(taskKey, "download-input:" + file.path).getOrThrow()
        plaintext = content.createStage(taskKey, "verified-output:" + file.path).getOrThrow()
        check(provider.download(file.storagePath, ciphertext, file.size).getOrThrow()) { "Content download failed" }
        ensureRunning()
        check(content.publishDownload(config, taskKey, file, ciphertext, plaintext).getOrThrow()) { "Content verification failed" }
        val size = FileUtils.getFile(FileAccessPermission.Allowed, plaintext).getOrThrow().size
        var offset = 0L
        while (offset < size) {
            ensureRunning()
            val end = minOf(offset + 1024 * 1024, size)
            val bytes = FileUtils.readFileRange(FileAccessPermission.Allowed, plaintext, offset, end).getOrThrow()
            check(bytes.size.toLong() == end - offset) { "Verified content cache changed" }
            onChunk(bytes, size).getOrThrow()
            offset = end
        }
        Result.success(true)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    } finally {
        withContext(NonCancellable) {
            ciphertext?.let { FileUtils.deleteFile(FileAccessPermission.Allowed, it) }
            plaintext?.let { FileUtils.deleteFile(FileAccessPermission.Allowed, it) }
        }
    }
}
