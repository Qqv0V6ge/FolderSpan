package com.folderspan.service.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import strings.AppStrings

private const val NETWORK_STREAM_BUFFER_SIZE = 64 * 1024

internal fun copyStreamWithProgress(
    input: InputStream,
    output: OutputStream,
    totalBytes: Long,
    onProgress: (Long, Long) -> Unit
) {
    val buffer = ByteArray(NETWORK_STREAM_BUFFER_SIZE)
    var doneBytes = 0L
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        output.write(buffer, 0, read)
        doneBytes += read
        onProgress(doneBytes, totalBytes)
    }
    if (doneBytes > 0L) {
        onProgress(doneBytes, totalBytes)
    }
}

internal suspend fun relayStreamByChunks(
    input: InputStream,
    totalBytes: Long,
    onChunk: suspend (chunk: ByteArray, totalBytes: Long) -> Result<Unit>,
): Result<Boolean> {
    val buffer = ByteArray(NETWORK_STREAM_BUFFER_SIZE)
    while (true) {
        val read = withContext(Dispatchers.IO) {
            input.read(buffer)
        }
        if (read <= 0) break
        val chunkResult = onChunk(buffer.copyOf(read), totalBytes)
        if (chunkResult.isFailure) {
            return Result.failure(chunkResult.exceptionOrNull() ?: Exception(AppStrings.ui_flowing_transmission_failed))
        }
    }
    return Result.success(true)
}
