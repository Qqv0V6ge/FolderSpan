package app.filemanager.service.file

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.data.CopyPathControlAction
import app.filemanager.service.data.CopyPathProgress
import app.filemanager.service.data.RenameInfo
import app.filemanager.service.operation.HttpTransferStatus
import app.filemanager.utils.FileUtils

interface DeviceFileClient {
    fun transferStatus(): HttpTransferStatus = HttpTransferStatus.default()

    suspend fun renames(renameInfos: List<RenameInfo>): Result<List<Result<Boolean>>>

    suspend fun createFolders(paths: List<String>): Result<List<Result<Boolean>>>

    suspend fun createFiles(paths: List<String>): Result<List<Result<Boolean>>>

    suspend fun deletes(paths: List<String>): Result<List<Result<Boolean>>>

    suspend fun writeBytes(
        fileSize: Long,
        blockIndex: Long,
        blockLength: Long,
        path: String,
        byteArray: ByteArray,
        startOffset: Long = -1L,
    ): Result<Boolean>

    suspend fun readBytes(
        path: String,
        startOffset: Long,
        endOffset: Long,
    ): Result<ByteArray>

    suspend fun downloadRangeToFile(
        remotePath: String,
        startOffset: Long,
        endOffset: Long,
        localPath: String,
        fileSize: Long,
        localOffset: Long = startOffset,
        onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit,
    ): Result<Boolean> {
        val expectedBytes = (endOffset - startOffset).coerceAtLeast(0L)
        val bytes = readBytes(remotePath, startOffset, endOffset).getOrElse { error ->
            return Result.failure(error)
        }
        if (bytes.size.toLong() != expectedBytes) {
            return Result.failure(IllegalStateException("读取的数据长度与请求范围不匹配"))
        }
        val write = FileUtils.writeBytes(
            path = localPath,
            fileSize = fileSize,
            data = bytes,
            offset = localOffset,
        )
        if (write.isFailure || !write.getOrDefault(false)) {
            return Result.failure(write.exceptionOrNull() ?: IllegalStateException("写入失败"))
        }
        onBytesWritten(localOffset, bytes.size)
        return Result.success(true)
    }

    suspend fun getFileByPath(path: String): Result<FileSimpleInfo>

    suspend fun getFileByPathAndName(path: String, name: String): Result<FileSimpleInfo>

    suspend fun getFileInfoByPath(path: String): Result<FileInfo>

    suspend fun getFileInfoByPathAndName(path: String, name: String): Result<FileInfo>

    suspend fun readFileLines(path: String): Result<List<String>>

    suspend fun appendToFile(path: String, content: String): Result<Boolean>

    suspend fun copyPath(
        srcPath: String,
        destPath: String,
        onProgress: (suspend (CopyPathProgress) -> Unit)? = null,
        requestId: String? = null,
    ): Result<Boolean>

    suspend fun controlCopy(
        requestId: String,
        action: CopyPathControlAction,
    ): Result<Boolean>
}
