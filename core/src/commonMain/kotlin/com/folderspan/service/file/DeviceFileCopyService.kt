package com.folderspan.service.file

import com.folderspan.utils.FileAccessPermission
import com.folderspan.exception.AuthorityException
import com.folderspan.extensions.parentPath
import com.folderspan.service.data.CopyPathControlAction
import com.folderspan.service.data.CopyPathControlRequest
import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.data.CopyPathRequest
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import strings.AppStrings

class DeviceFileCopyService(
    private val deviceCertificateState: DeviceCertificateState,
) {
    suspend fun copyPath(
        authToken: String,
        request: CopyPathRequest,
        onProgress: suspend (CopyPathProgress) -> Unit,
    ): Result<Boolean> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)

        if (request.srcPath.isBlank() || request.destPath.isBlank()) {
            return Result.failure(IllegalArgumentException("复制路径不能为空"))
        }
        if (deviceCertificateState.checkPermission(FileAccessPermission.Denied, authToken, request.srcPath, "read")) {
            return Result.failure(AuthorityException("没有权限读取该路径"))
        }

        val separator = PathUtils.getPathSeparator()
        val destParentPath = request.destPath.parentPath(separator)
        if (deviceCertificateState.checkPermission(FileAccessPermission.Denied, authToken, destParentPath, "write")) {
            return Result.failure(AuthorityException("没有权限写入该路径"))
        }

        val sourceInfo = FileUtils.getFile(FileAccessPermission.Denied, request.srcPath)
        if (sourceInfo.isFailure) {
            return Result.failure(sourceInfo.exceptionOrNull() ?: Exception("源文件不存在"))
        }

        var latestProgress = CopyPathProgress(path = request.destPath)

        suspend fun emitProgress(progress: CopyPathProgress) {
            latestProgress = progress
            onProgress(progress)
        }

        RemoteCopyControlRegistry.register(request.requestId)

        val copyResult = try {
            sourceInfo.getOrThrow().copyTo(
                destPath = request.destPath,
                shouldContinue = {
                    currentCoroutineContext().isActive &&
                        RemoteCopyControlRegistry.awaitRunning(request.requestId) {
                            emitProgress(
                                CopyPathProgress(
                                    progressCur = latestProgress.progressCur,
                                    progressMax = latestProgress.progressMax,
                                    path = latestProgress.path.ifBlank { request.destPath },
                                    message = AppStrings.task_copy_paused_waiting
                                )
                            )
                        }
                },
                onProgress = { progress ->
                    emitProgress(progress)
                }
            ).fold(
                onSuccess = { copied ->
                    if (!copied) {
                        Result.failure(Exception("复制失败"))
                    } else if (!currentCoroutineContext().isActive) {
                        Result.failure(Exception("任务已取消"))
                    } else {
                        emitProgress(
                            CopyPathProgress(
                                progressCur = latestProgress.progressCur,
                                progressMax = latestProgress.progressMax,
                                path = request.destPath,
                                message = AppStrings.task_copy_finalizing
                            )
                        )

                        Result.success(true)
                    }
                },
                onFailure = { error ->
                    Result.failure(error)
                }
            )
        } finally {
            RemoteCopyControlRegistry.remove(request.requestId)
        }

        emitProgress(
            CopyPathProgress(
                progressCur = latestProgress.progressCur,
                progressMax = latestProgress.progressMax,
                path = request.destPath,
                message = copyResult.exceptionOrNull()?.message
                    ?: if (copyResult.getOrDefault(false)) AppStrings.ui_copy_completed else AppStrings.ui_copy_failed,
                done = true,
                success = copyResult.isSuccess && copyResult.getOrDefault(false),
            )
        )

        return copyResult
    }

    suspend fun controlCopy(
        authToken: String,
        request: CopyPathControlRequest,
    ): Result<Boolean> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (request.requestId.isBlank()) {
            return Result.failure(IllegalArgumentException("请求标识不能为空"))
        }
        val updated = when (request.action) {
            CopyPathControlAction.Pause -> RemoteCopyControlRegistry.update(request.requestId, RemoteCopyStatus.Paused)
            CopyPathControlAction.Resume -> RemoteCopyControlRegistry.update(request.requestId, RemoteCopyStatus.Running)
            CopyPathControlAction.Cancel -> RemoteCopyControlRegistry.update(request.requestId, RemoteCopyStatus.Cancelled)
        }
        return Result.success(updated)
    }

    private fun ensureAuthorized(authToken: String): Result<Unit> {
        if (authToken.isBlank()) return Result.failure(AuthorityException("无效的认证令牌"))
        if (!deviceCertificateState.isTokenValid(authToken)) {
            return Result.failure(AuthorityException("无效的认证令牌"))
        }
        return Result.success(Unit)
    }
}
