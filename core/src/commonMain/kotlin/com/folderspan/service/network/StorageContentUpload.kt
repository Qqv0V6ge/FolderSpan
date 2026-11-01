package com.folderspan.service.network

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Editors and other foreground writes use the same format without creating a background task. */
internal suspend fun uploadManagedStorageContent(
    provider: StorageProvider,
    config: NetworkConnectionConfig,
    target: StoragePath,
    size: Long,
    source: FileSimpleInfo? = null,
    onProgress: (Long, Long) -> Unit,
    readChunk: suspend () -> ByteArray?,
): Result<Boolean>? {
    val state = StorageContentPlatform.status(config).getOrElse { return Result.failure(it) }
    if (!state.enabled) {
        StorageContentPlatform.beginUpload(config, 0, "ordinary", target).getOrElse { return Result.failure(it) }
        return null
    }
    val taskKey = Random.nextLong()
    var writeStarted = false
    var completed = false
    return try {
        check(state.unlocked) { "Content encryption is locked; unlock or recover it" }
        require(size >= 0) { "Encrypted upload requires a known source size" }
        val stage = StorageContentPlatform.createStage(taskKey, "foreground").getOrThrow()
        var offset = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val bytes = readChunk() ?: break
            check(bytes.isNotEmpty() && bytes.size.toLong() <= size - offset) { "Upload source length changed" }
            check(FileUtils.writeBytes(FileAccessPermission.Allowed, stage, size, bytes, offset).getOrThrow()) {
                "Failed to stage encrypted upload"
            }
            offset += bytes.size
        }
        check(offset == size) { "Upload source length changed" }
        val identity = source ?: FileSimpleInfo.nullFileSimpleInfo().copy(path = target.path, size = size)
        val prepared = StorageContentPlatform.prepareUpload(config, taskKey, "foreground", identity, stage).getOrThrow()
            ?: error("Content encryption was disabled while preparing this upload")
        StorageContentPlatform.beginUpload(config, taskKey, "foreground", target).getOrThrow()
        writeStarted = true
        val result = provider.upload(prepared.path, target, prepared.size, onProgress)
        if (result.getOrDefault(false)) {
            completed = true
            StorageContentPlatform.recordUploaded(config, taskKey, "foreground", provider.stat(target).getOrThrow()).getOrThrow()
        }
        result
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    } finally {
        if (!writeStarted || completed) withContext(NonCancellable) { StorageContentPlatform.cleanup(taskKey) }
    }
}
