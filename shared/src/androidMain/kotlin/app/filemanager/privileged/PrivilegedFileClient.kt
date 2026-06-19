package app.filemanager.privileged

import android.os.ParcelFileDescriptor
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo

interface PrivilegedFileClient {
    val backendName: String

    fun list(path: String): Result<List<FileSimpleInfo>>
    fun getFile(path: String): Result<FileSimpleInfo>
    fun getFile(directory: String, fileName: String): Result<FileSimpleInfo>
    fun getFileInfo(path: String): Result<FileInfo>
    fun delete(path: String): Result<Boolean>
    fun createDirectory(path: String): Result<Boolean>
    fun createFile(path: String): Result<Boolean>
    fun rename(path: String, oldName: String, newName: String): Result<Boolean>
    fun totalSpace(path: String): Result<Long>
    fun freeSpace(path: String): Result<Long>
    fun exists(path: String): Result<Boolean>
    fun deleteDirectory(path: String): Result<Boolean>
    fun openFile(path: String, mode: Int): Result<ParcelFileDescriptor>
}

interface PrivilegedFileBackend {
    fun isAuthorized(): Boolean = true

    fun usesBeforeLocalIo(): Boolean = false

    fun <T> withClient(operation: (PrivilegedFileClient) -> Result<T>): Result<T>
}
