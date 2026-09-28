package com.folderspan.utils

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

actual object FileUtils {
    actual fun getFile(permission: FileAccessPermission, path: String): Result<FileSimpleInfo> = unsupported(permission)
    actual fun getFile(permission: FileAccessPermission, path: String, fileName: String): Result<FileSimpleInfo> = unsupported(permission)
    actual fun getFileInfo(permission: FileAccessPermission, path: String): Result<FileInfo> = unsupported(permission)
    actual fun openFile(permission: FileAccessPermission, file: String): Unit = reject(permission)
    actual fun deleteFile(permission: FileAccessPermission, path: String): Result<Boolean> = unsupported(permission)
    actual fun totalSpace(permission: FileAccessPermission, path: String): Long = reject(permission)
    actual fun freeSpace(permission: FileAccessPermission, path: String): Long = reject(permission)
    actual fun createFolder(permission: FileAccessPermission, path: String): Result<Boolean> = unsupported(permission)
    actual fun rename(permission: FileAccessPermission, path: String, oldName: String, newName: String): Result<Boolean> = unsupported(permission)
    actual fun readFile(permission: FileAccessPermission, path: String): Result<ByteArray> = unsupported(permission)
    actual fun readFileRange(permission: FileAccessPermission, path: String, start: Long, end: Long): Result<ByteArray> = unsupported(permission)
    actual fun readFileChunks(permission: FileAccessPermission, path: String, chunkSize: Long): Flow<Result<Pair<Long, ByteArray>>> = flowOf(unsupported(permission))
    actual fun readFileRangeChunks(permission: FileAccessPermission, path: String, start: Long, end: Long, chunkSize: Long): Flow<Result<Pair<Long, ByteArray>>> = flowOf(unsupported(permission))
    actual suspend fun writeBytes(permission: FileAccessPermission, path: String, fileSize: Long, data: ByteArray, offset: Long): Result<Boolean> = unsupported(permission)
    actual suspend fun writeByteRanges(permission: FileAccessPermission, path: String, fileSize: Long, ranges: Flow<Pair<Long, ByteArray>>, onRangeWritten: suspend (offset: Long, bytesWritten: Int) -> Unit): Result<Boolean> = unsupported(permission)
    actual suspend fun writeByteStream(permission: FileAccessPermission, path: String, fileSize: Long, startOffset: Long, expectedBytes: Long, bufferSize: Int, readNext: suspend (buffer: ByteArray, length: Int) -> Int, onBytesWritten: suspend (offset: Long, bytesWritten: Int) -> Unit): Result<Boolean> = unsupported(permission)
    actual fun createFile(permission: FileAccessPermission, path: String): Result<Boolean> = unsupported(permission)
    actual fun readFileLines(permission: FileAccessPermission, path: String): List<String> = reject(permission)
    actual fun appendToFile(permission: FileAccessPermission, path: String, content: String): Unit = reject(permission)
}

private fun <T> unsupported(permission: FileAccessPermission): Result<T> =
    if (hasFileAccess(permission)) Result.failure(UnsupportedOperationException(BROWSER_FILE_OPERATION_MESSAGE)) else deniedFileAccessResult()

private fun reject(permission: FileAccessPermission): Nothing {
    requireFileAccess(permission)
    throw UnsupportedOperationException(BROWSER_FILE_OPERATION_MESSAGE)
}

private const val BROWSER_FILE_OPERATION_MESSAGE =
    "Browser file operations must be executed by the attached runtime"
