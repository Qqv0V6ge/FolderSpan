package com.folderspan.service.browser.download

interface IncomingFileChunkWriter {
    suspend fun prepare(path: String, fileSize: Long): Result<Boolean> = Result.success(true)

    suspend fun writeChunk(
        path: String,
        fileSize: Long,
        data: ByteArray,
        offset: Long,
    ): Result<Boolean>

    suspend fun commit(path: String, fileSize: Long): Result<Boolean> = Result.success(true)

    fun cleanup(path: String) = Unit
}
