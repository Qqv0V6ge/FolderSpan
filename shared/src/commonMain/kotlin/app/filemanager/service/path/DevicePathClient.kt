package app.filemanager.service.path

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.service.data.ListRequest
import kotlinx.coroutines.flow.Flow

interface DevicePathClient {
    suspend fun getRootPaths(
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<PathInfo>>

    suspend fun listPath(
        request: ListRequest,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<FileSimpleInfo>>

    fun traversePath(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Flow<Result<List<FileSimpleInfo>>>

    suspend fun exists(path: String): Result<Boolean>

    suspend fun createDirectory(path: String): Result<Boolean>

    suspend fun deleteDirectory(path: String): Result<Boolean>
}

internal fun normalizeDeviceTraversePath(path: String): String {
    val trimmed = path.trim()
    if (trimmed.isEmpty() || trimmed == "/") return "/"
    if (trimmed.matches(Regex("^[A-Za-z]:[/\\\\]$"))) return trimmed
    return trimmed.trimEnd('/', '\\')
}
