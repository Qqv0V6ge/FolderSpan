package app.filemanager.service.file

import app.filemanager.exception.AuthorityException
import app.filemanager.extensions.parentPath
import app.filemanager.extensions.parsePath
import app.filemanager.extensions.randomString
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

        fun pathName(path: String): String {
            val normalized = if (path.endsWith(separator) && path.length > separator.length) {
                path.dropLast(separator.length)
            } else {
                path
            }
            return normalized.parsePath().lastOrNull()
                ?: throw Exception("目标路径无效")
        }

        fun joinPath(parent: String, child: String): String {
            return when {
                parent.isEmpty() -> child
                parent.endsWith(separator) -> parent + child
                parent == separator -> parent + child
                else -> parent + separator + child
            }
        }

        fun cleanupPath(path: String) {
            if (!PathUtils.exists(path)) return
            val file = FileUtils.getFile(path).getOrNull() ?: return
            if (file.isDirectory) {
                PathUtils.deleteDirectory(path)
            } else {
                val deleted = FileUtils.deleteFile(path)
                if (deleted.isFailure || !deleted.getOrDefault(false)) {
                    throw deleted.exceptionOrNull() ?: Exception("删除临时文件失败")
                }
            }
        }

        fun renamePath(oldPath: String, newPath: String): Result<Boolean> {
            val oldParent = oldPath.parentPath(separator)
            val newParent = newPath.parentPath(separator)
            if (oldParent != newParent) {
                return Result.failure(Exception("仅支持同目录重命名"))
            }
            return FileUtils.rename(oldParent, pathName(oldPath), pathName(newPath))
        }

        fun mapProgressPath(rawPath: String, stagingPath: String, destPath: String): String {
            if (rawPath.isBlank()) return destPath
            return if (rawPath == stagingPath) {
                destPath
            } else {
                val normalizedPrefix = "$stagingPath${PathUtils.getPathSeparator()}"
                if (rawPath.startsWith(normalizedPrefix)) {
                    destPath + rawPath.removePrefix(stagingPath)
                } else {
                    destPath
                }
            }
        }

        var latestProgress = CopyPathProgress(path = request.destPath)
        val destName = pathName(request.destPath)
        val parentDir = request.destPath.parentPath(separator)
        val stagePath = joinPath(parentDir, ".${destName}.copying-${16.randomString(includeSpecial = false)}")
        val backupPath = joinPath(parentDir, ".${destName}.backup-${16.randomString(includeSpecial = false)}")
        val destExists = PathUtils.exists(request.destPath)
        var backupCreated = false

        suspend fun emitProgress(progress: CopyPathProgress) {
            latestProgress = progress
            onProgress(progress)
        }

        runCatching { cleanupPath(stagePath) }
        runCatching { cleanupPath(backupPath) }
        RemoteCopyControlRegistry.register(request.requestId)

        val copyResult = try {
            sourceInfo.getOrThrow().copyTo(
                destPath = stagePath,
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
                    emitProgress(
                        progress.copy(
                            path = mapProgressPath(progress.path, stagePath, request.destPath)
                        )
                    )
                }
            ).fold(
                onSuccess = { copied ->
                    if (!copied) {
                        Result.failure(Exception("复制失败"))
                    } else if (!currentCoroutineContext().isActive) {
                        cleanupPath(stagePath)
                        Result.failure(Exception("任务已取消"))
                    } else {
                        emitProgress(
                            CopyPathProgress(
                                progressCur = latestProgress.progressCur,
                                progressMax = latestProgress.progressMax,
                                path = request.destPath,
                                message = "正在提交复制结果"
                            )
                        )

                        if (destExists) {
                            val backupResult = renamePath(request.destPath, backupPath)
                            if (backupResult.isFailure || !backupResult.getOrDefault(false)) {
                                cleanupPath(stagePath)
                                return@fold Result.failure(
                                    backupResult.exceptionOrNull() ?: Exception("备份目标失败")
                                )
                            }
                            backupCreated = true
                        }

                        val commitResult = renamePath(stagePath, request.destPath)
                        if (commitResult.isFailure || !commitResult.getOrDefault(false)) {
                            runCatching { cleanupPath(stagePath) }
                            if (backupCreated) {
                                runCatching { renamePath(backupPath, request.destPath) }
                                backupCreated = false
                            }
                            Result.failure(
                                commitResult.exceptionOrNull() ?: Exception("提交复制结果失败")
                            )
                        } else {
                            if (backupCreated) {
                                runCatching { cleanupPath(backupPath) }
                                backupCreated = false
                            }
                            Result.success(true)
                        }
                    }
                },
                onFailure = { error ->
                    runCatching { cleanupPath(stagePath) }
                    Result.failure(error)
                }
            )
        } finally {
            RemoteCopyControlRegistry.remove(request.requestId)
            if (backupCreated && !PathUtils.exists(request.destPath)) {
                runCatching { renamePath(backupPath, request.destPath) }
            }
            if (PathUtils.exists(stagePath)) {
                runCatching { cleanupPath(stagePath) }
            }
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
