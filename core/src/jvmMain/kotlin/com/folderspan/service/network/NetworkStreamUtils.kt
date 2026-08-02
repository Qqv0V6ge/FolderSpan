package com.folderspan.service.network

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.checkedTransferEndOffset
import com.folderspan.security.requireDeclaredTransferBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

private const val NETWORK_STREAM_BUFFER_SIZE = 64 * 1024

internal fun copyStreamWithProgress(
    input: InputStream,
    output: OutputStream,
    totalBytes: Long,
    onProgress: (Long, Long) -> Unit
) {
    val expectedBytes = totalBytes.takeIf { it >= 0L }?.let { declared ->
        requireDeclaredTransferBytes(declared)
    }
    val buffer = ByteArray(NETWORK_STREAM_BUFFER_SIZE)
    var doneBytes = 0L
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        val nextDoneBytes = checkedTransferEndOffset(
            offset = doneBytes,
            chunkBytes = read,
            maxBytes = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
        )
        if (expectedBytes != null && nextDoneBytes > expectedBytes) {
            throw SecurityBoundaryException(
                code = "TRANSFER_FILE_BYTES",
                message = "网络流超过声明的文件大小",
            )
        }
        output.write(buffer, 0, read)
        doneBytes = nextDoneBytes
        onProgress(doneBytes, totalBytes)
    }
    if (expectedBytes != null && doneBytes != expectedBytes) {
        throw SecurityBoundaryException(
            code = "TRANSFER_FILE_BYTES",
            message = "网络流在声明的文件大小之前提前结束",
        )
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
    val expectedBytes = runCatching {
        totalBytes.takeIf { it >= 0L }?.let { declared ->
            requireDeclaredTransferBytes(declared)
        }
    }.getOrElse { error ->
        return Result.failure(error)
    }
    val buffer = ByteArray(NETWORK_STREAM_BUFFER_SIZE)
    var doneBytes = 0L
    while (true) {
        val read = withContext(Dispatchers.IO) {
            input.read(buffer)
        }
        if (read <= 0) break
        val nextDoneBytes = runCatching {
            checkedTransferEndOffset(
                offset = doneBytes,
                chunkBytes = read,
                maxBytes = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
            )
        }.getOrElse { error ->
            return Result.failure(error)
        }
        if (expectedBytes != null && nextDoneBytes > expectedBytes) {
            return Result.failure(
                SecurityBoundaryException(
                    code = "TRANSFER_FILE_BYTES",
                    message = "网络流超过声明的文件大小",
                ),
            )
        }
        val chunkResult = onChunk(buffer.copyOf(read), totalBytes)
        if (chunkResult.isFailure) {
            return Result.failure(chunkResult.exceptionOrNull() ?: Exception("流式传输失败"))
        }
        doneBytes = nextDoneBytes
    }
    if (expectedBytes != null && doneBytes != expectedBytes) {
        return Result.failure(
            SecurityBoundaryException(
                code = "TRANSFER_FILE_BYTES",
                message = "网络流在声明的文件大小之前提前结束",
            ),
        )
    }
    return Result.success(true)
}
