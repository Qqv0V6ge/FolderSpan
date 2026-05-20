package app.filemanager.service.file

import app.filemanager.exception.AuthorityException
import app.filemanager.extensions.parentPath
import app.filemanager.service.data.CopyPathControlAction
import app.filemanager.service.data.CopyPathControlRequest
import app.filemanager.service.data.CopyPathProgress
import app.filemanager.service.data.CopyPathRequest
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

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
        if (deviceCertificateState.checkPermission(authToken, request.srcPath, "read")) {
            return Result.failure(AuthorityException("没有权限读取该路径"))
        }

        val separator = PathUtils.getPathSeparator()
        val destParentPath = request.destPath.parentPath(separator)
        if (deviceCertificateState.checkPermission(authToken, destParentPath, "write")) {
            return Result.failure(AuthorityException("没有权限写入该路径"))
        }

        val sourceInfo = FileUtils.getFile(request.srcPath)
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
                                    message = "已暂停，等待继续复制"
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
                                message = "正在完成复制结果"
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
                    ?: if (copyResult.getOrDefault(false)) "复制完成" else "复制失败",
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
