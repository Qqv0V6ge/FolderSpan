package app.filemanager.ui.state.file

import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.service.data.RenameInfo
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class FileStateBasicOperations(
    private val currentDesk: () -> DiskBase,
    private val updateFileAndFolder: suspend () -> Unit,
) {
    suspend fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            val result = when (val desk = currentDesk()) {
                is Local -> FileUtils.rename(path, oldName, newName)
                is Device -> {
                    val renameResults = desk.files.rename(listOf(RenameInfo(path, oldName, newName)))
                    renameResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("重命名失败"))
                        },
                        onFailure = { throwable -> Result.failure(throwable) },
                    )
                }

                is NetworkAccess -> desk.rename(path, oldName, newName)

                else -> Result.failure(Exception("修改失败"))
            }
            if (result.getOrNull() == true) {
                updateFileAndFolder()
            }
            result
        }
    }

    suspend fun createFolder(path: String, name: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            when (val desk = currentDesk()) {
                is Local -> FileUtils.createFolder("$path${PathUtils.getPathSeparator()}$name")
                is Device -> {
                    val createResults = desk.files.createFolders(listOf("$path${desk.pathSeparator}$name"))
                    createResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("创建文件夹失败"))
                        },
                        onFailure = { throwable -> Result.failure(throwable) },
                    )
                }

                is NetworkAccess -> desk.createFolder(path, name)

                else -> Result.failure(Exception("创建文件夹失败"))
            }
        }
    }

    suspend fun createFile(path: String, name: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            when (val desk = currentDesk()) {
                is Local -> FileUtils.createFile("$path${PathUtils.getPathSeparator()}$name")
                is Device -> {
                    val createResults = desk.files.createFiles(listOf("$path${desk.pathSeparator}$name"))
                    createResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("创建文件失败"))
                        },
                        onFailure = { throwable -> Result.failure(throwable) },
                    )
                }

                is NetworkAccess -> desk.createFile(path, name)

                else -> Result.failure(Exception("创建文件失败"))
            }
        }
    }
}
