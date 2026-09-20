package com.folderspan.ui.state.file

import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.service.data.RenameInfo
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.webUiEndpoint
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import strings.AppStrings

internal class FileStateBasicOperations(
    private val currentDesk: () -> DiskBase,
    private val updateFileAndFolder: suspend () -> Unit,
) {
    suspend fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            val desk = currentDesk()
            WebUiAttachment.activeHost()?.let { host ->
                val endpoint = desk.webUiEndpoint()
                val renamed = host.rename(path, oldName, newName, endpoint.protocol.name, endpoint.sourceId)
                if (renamed.getOrNull() == true) updateFileAndFolder()
                return@withContext renamed
            }
            val result = when (desk) {
                is Local -> FileUtils.rename(FileAccessPermission.Allowed, path, oldName, newName)
                is Device -> {
                    val renameResults = desk.files.rename(listOf(RenameInfo(path, oldName, newName)))
                    renameResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception(AppStrings.ui_rename_failed))
                        },
                        onFailure = { throwable -> Result.failure(throwable) },
                    )
                }

                is NetworkAccess -> desk.rename(path, oldName, newName)

                else -> Result.failure(Exception(AppStrings.ui_failed_to_modify))
            }
            if (result.getOrNull() == true) {
                updateFileAndFolder()
            }
            result
        }
    }

    suspend fun createFolder(path: String, name: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            val desk = currentDesk()
            WebUiAttachment.activeHost()?.let { host ->
                val endpoint = desk.webUiEndpoint()
                return@withContext host.createDirectory(path, name, endpoint.protocol.name, endpoint.sourceId)
            }
            when (desk) {
                is Local -> FileUtils.createFolder(
                        FileAccessPermission.Allowed,
                        "$path${PathUtils.getPathSeparator()}$name",
                    )
                is Device -> {
                    val createResults = desk.files.createFolders(listOf("$path${desk.pathSeparator}$name"))
                    createResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception(AppStrings.ui_create_folder_failed))
                        },
                        onFailure = { throwable -> Result.failure(throwable) },
                    )
                }

                is NetworkAccess -> desk.createFolder(path, name)

                else -> Result.failure(Exception(AppStrings.ui_create_folder_failed))
            }
        }
    }

    suspend fun createFile(path: String, name: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            val desk = currentDesk()
            WebUiAttachment.activeHost()?.let { host ->
                val endpoint = desk.webUiEndpoint()
                return@withContext host.createFile(path, name, endpoint.protocol.name, endpoint.sourceId)
            }
            when (desk) {
                is Local -> FileUtils.createFile(
                        FileAccessPermission.Allowed,
                        "$path${PathUtils.getPathSeparator()}$name",
                    )
                is Device -> {
                    val createResults = desk.files.createFiles(listOf("$path${desk.pathSeparator}$name"))
                    createResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception(AppStrings.ui_create_file_failure))
                        },
                        onFailure = { throwable -> Result.failure(throwable) },
                    )
                }

                is NetworkAccess -> desk.createFile(path, name)

                else -> Result.failure(Exception(AppStrings.ui_create_file_failure))
            }
        }
    }
}
