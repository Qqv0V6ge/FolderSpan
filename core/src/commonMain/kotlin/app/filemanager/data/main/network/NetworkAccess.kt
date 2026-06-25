package app.filemanager.data.main.network

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.ui.state.main.Task
import kotlinx.coroutines.flow.Flow

interface NetworkAccess {
    val protocolId: String
    suspend fun getList(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<FileSimpleInfo>>

    fun traverse(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Flow<Result<List<FileSimpleInfo>>>

    fun getRootPaths(): List<PathInfo>

    fun getFile(path: String): Result<FileSimpleInfo>

    suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean>

    suspend fun rename(path: String, oldName: String, newName: String): Result<Boolean>

    suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean>

    suspend fun createFolder(path: String, name: String): Result<Boolean>

    suspend fun createFile(path: String, name: String): Result<Boolean>

    fun disconnect(): Boolean = true

    suspend fun cancelBatch(batchId: String, reason: String = "取消列表请求"): Int = 0
}

internal interface ChunkReadableNetworkAccess {
    suspend fun downloadFileByChunks(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        onChunk: suspend (chunk: ByteArray, totalBytes: Long) -> Result<Unit>,
    ): Result<Boolean>
}
