package com.folderspan.ui.state.file

import strings.AppStrings

import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.extensions.parentPath
import com.folderspan.ui.state.main.DeviceEndpointUnavailableException
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskEndpointUnavailableException
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import com.folderspan.ui.state.main.resolveTaskFailureMessage
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal class FilePasteTaskExecutor(
    private val taskState: TaskState,
    private val webRtcBrowserZipDownloader: FileStateWebRtcBrowserZipDownloader,
    private val pasteOperationPlanner: FilePasteOperationPlanner,
    private val getFileAndFolder: suspend (String) -> Result<List<FileSimpleInfo>>,
    private val getFile: suspend (String) -> Result<FileSimpleInfo>,
    private val executeCopyTask: suspend (Task, FileSimpleInfo, FileSimpleInfo) -> Result<Boolean>,
    private val executeMoveTask: suspend (Task, FileSimpleInfo, FileSimpleInfo) -> Result<Boolean>,
    private val finishSuccessfulTask: (Task) -> Unit,
    private val updateFileAndFolder: suspend () -> Unit,
    private val currentDesk: () -> DiskBase,
    private val resolveDevice: (DiskBase?, String) -> Device?,
    private val resolveNetworkAccess: (DiskBase?, String) -> NetworkAccess?,
) {
    suspend fun pasteCopyFile(
        destFileInfo: FileSimpleInfo,
        srcFiles: List<FileSimpleInfo>,
        fileOperationState: FileOperationState,
    ) {
        if (webRtcBrowserZipDownloader.shouldUseBrowserZipDownloadForPaste(destFileInfo, srcFiles)) {
            val destDirectory = if (destFileInfo.isDirectory) {
                destFileInfo.path
            } else {
                destFileInfo.path.parentPath(PathUtils.getPathSeparator())
            }
            if (srcFiles.size == 1 && srcFiles.single().isDirectory) {
                webRtcBrowserZipDownloader.startFolderZipDownload(srcFiles.single(), destDirectory)
            } else {
                webRtcBrowserZipDownloader.startMultiZipDownload(srcFiles, destDirectory)
            }
            return
        }

        val fileOperations = resolvePasteOperations(destFileInfo, srcFiles, fileOperationState) ?: return
        enqueuePasteOperations(
            fileOperations = fileOperations,
            taskType = TaskType.Copy,
            fallbackMessage = AppStrings.ui_file_copy_failed,
            execute = executeCopyTask,
        )
    }

    suspend fun pasteMoveFile(
        destPath: String,
        srcFiles: List<FileSimpleInfo>,
        fileOperationState: FileOperationState,
    ) {
        val destFileInfo = getFile(destPath).getOrNull() ?: return
        val fileOperations = resolvePasteOperations(destFileInfo, srcFiles, fileOperationState) ?: return
        enqueuePasteOperations(
            fileOperations = fileOperations,
            taskType = TaskType.Move,
            fallbackMessage = AppStrings.ui_file_move_failed,
            execute = executeMoveTask,
        )
    }

    private suspend fun resolvePasteOperations(
        destFileInfo: FileSimpleInfo,
        srcFiles: List<FileSimpleInfo>,
        fileOperationState: FileOperationState,
    ): List<PendingFileOperation>? {
        val fileAndFolders = getFileAndFolder(destFileInfo.path).getOrDefault(listOf())

        fileOperationState.updateWarningOperationDialog(
            pasteOperationPlanner.updateConflictOperations(
                srcFileInfos = srcFiles,
                destFileInfo = destFileInfo,
                fileAndFolders = fileAndFolders,
                fileOperationState = fileOperationState,
            )
        )
        fileOperationState.isWarningOperationDialog.first { item -> !item }
        if (fileOperationState.files.isEmpty()) return null

        return pasteOperationPlanner.buildPendingOperations(
            selectedOperations = fileOperationState.files,
            destFileInfo = destFileInfo,
            fileAndFolders = fileAndFolders,
        )
    }

    private fun enqueuePasteOperations(
        fileOperations: List<PendingFileOperation>,
        taskType: TaskType,
        fallbackMessage: String,
        execute: suspend (Task, FileSimpleInfo, FileSimpleInfo) -> Result<Boolean>,
    ) {
        val tasks = fileOperations.map { operation ->
            Task(
                taskType = taskType,
                status = StatusEnum.LOADING,
                values = mapOf("path" to operation.src.path),
                protocol = operation.src.protocol,
                protocolId = operation.src.protocolId,
            ) to operation
        }

        tasks.forEach { (task, operation) ->
            taskState.addOrUpdate(task)
            taskState.registerTaskHandler(task) {
                try {
                    val replaceResult = deleteReplaceTargetIfNeeded(task, operation.replaceTarget)
                    if (replaceResult.isFailure || !replaceResult.getOrDefault(true)) {
                        val message = taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = operation.replaceTarget?.path ?: operation.dest.path,
                            error = replaceResult.exceptionOrNull(),
                            fallback = AppStrings.ui_file_replacement_failed,
                        )
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                        taskState.putResult(task, operation.dest.path, message)
                        return@registerTaskHandler
                    }

                    val result = execute(task, operation.src, operation.dest)
                    if (result.isSuccess && result.getOrDefault(false)) {
                        finishSuccessfulTask(task)
                        updateFileAndFolder()
                    } else {
                        val message = taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = operation.dest.path,
                            error = result.exceptionOrNull(),
                            fallback = fallbackMessage,
                        )
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                        taskState.putResult(task, operation.dest.path, message)
                    }
                } finally {
                    taskState.clearSignals(task.key)
                }
            }
        }
    }

    private suspend fun deleteReplaceTargetIfNeeded(
        task: Task,
        target: FileSimpleInfo?,
    ): Result<Boolean> {
        if (target == null) return Result.success(true)
        if (!taskState.awaitIfPaused(task.key) || taskState.isTaskCancelled(task.key)) {
            return Result.failure(CancellationException("任务已取消"))
        }

        taskState.putResult(task, target.path, AppStrings.ui_replacing_existing_project)
        return deleteReplaceTarget(target).onSuccess {
            taskState.removeResult(task, target.path)
        }.onFailure { failure ->
            taskState.putResult(task, target.path, failure.message.orEmpty().ifBlank { AppStrings.ui_failed_delete_old_target })
        }
    }

    private suspend fun deleteReplaceTarget(target: FileSimpleInfo): Result<Boolean> {
        return when (target.protocol) {
            FileProtocol.Local -> withContext(Dispatchers.Default) {
                runCatching {
                    if (target.isDirectory) {
                        PathUtils.deleteDirectory(FileAccessPermission.Allowed, target.path)
                        true
                    } else {
                        FileUtils.deleteFile(FileAccessPermission.Allowed, target.path)
                            .getOrElse { failure -> throw failure }
                    }
                }.fold(
                    onSuccess = { Result.success(it) },
                    onFailure = { failure -> Result.failure(failure) },
                )
            }

            FileProtocol.Device -> {
                val device = resolveDevice(currentDesk(), target.protocolId)
                    ?: return Result.failure(
                        DeviceEndpointUnavailableException(AppStrings.message_task_target_device_disconnected)
                    )
                if (target.isDirectory) {
                    device.paths.deleteDirectory(target.path)
                } else {
                    device.files.delete(listOf(target.path)).fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("删除旧目标失败"))
                        },
                        onFailure = { failure -> Result.failure(failure) },
                    )
                }
            }

            FileProtocol.Network -> {
                val networkAccess = resolveNetworkAccess(currentDesk(), target.protocolId)
                    ?: return Result.failure(
                        TaskEndpointUnavailableException(AppStrings.message_task_target_network_disconnected)
                    )
                networkAccess.delete(target.path, target.isDirectory)
            }

            FileProtocol.Share -> Result.failure(Exception("共享目标不支持替换"))
        }
    }
}
