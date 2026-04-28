package app.filemanager.service.file

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.data.CopyPathControlAction
import app.filemanager.service.data.CopyPathProgress
import app.filemanager.service.data.RenameInfo
import app.filemanager.service.http.transfer.HttpFileTransferStatus

interface DeviceFileClient {
    fun transferStatus(): HttpFileTransferStatus = HttpFileTransferStatus.default()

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
