package com.folderspan.service.network

import com.folderspan.data.main.network.Network
import com.folderspan.exception.NetworkUnsupportedException
import strings.AppStrings

// Protocol-level client interface.
data class NetworkFileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long = 0L,
    val createdDate: Long = 0L,
    val updatedDate: Long = 0L,
    val isHidden: Boolean = false,
)

interface NetworkClient {
    suspend fun list(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<NetworkFileEntry>>

    suspend fun download(
        remotePath: String,
        localPath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Result<Boolean>

    suspend fun upload(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Result<Boolean>

    suspend fun copyFile(sourcePath: String, targetPath: String): Result<Boolean> =
        Result.failure(
            NetworkUnsupportedException(
                AppStrings.ui_current_network_protocol_does_not_support_remote_single_file_replication.format(arg0 = (sourcePath).toString(), arg1 = (targetPath).toString())
            )
        )

    suspend fun rename(path: String, newPath: String): Result<Boolean>

    suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean>

    suspend fun createFolder(path: String): Result<Boolean>

    suspend fun createFile(path: String): Result<Boolean>
}

internal interface ChunkReadableNetworkClient {
    suspend fun downloadByChunks(
        remotePath: String,
        size: Long,
        onChunk: suspend (chunk: ByteArray, totalBytes: Long) -> Result<Unit>,
    ): Result<Boolean>
}

class UnsupportedNetworkClient(
    private val message: String
) : NetworkClient {
    private fun failure(): Result<Boolean> = Result.failure(NetworkUnsupportedException(message))
    private fun listFailure(): Result<List<NetworkFileEntry>> = Result.failure(NetworkUnsupportedException(message))

    override suspend fun list(
        path: String,
        requestId: String?,
        batchId: String?
    ): Result<List<NetworkFileEntry>> = listFailure()

    override suspend fun download(
        remotePath: String,
        localPath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> = failure()

    override suspend fun upload(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<Boolean> = failure()

    override suspend fun rename(path: String, newPath: String): Result<Boolean> = failure()

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> = failure()

    override suspend fun createFolder(path: String): Result<Boolean> = failure()

    override suspend fun createFile(path: String): Result<Boolean> = failure()
}

expect object NetworkClientFactory {
    fun create(network: Network): NetworkClient
}
