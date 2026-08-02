package com.folderspan.service.file

import com.folderspan.exception.AuthorityException
import com.folderspan.extensions.parentPath
import com.folderspan.security.ContainedDestination
import com.folderspan.security.DestinationOperation
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.security.platformDestinationContainment
import com.folderspan.security.platformHandleBoundLocalPathAccess
import com.folderspan.service.data.CopyPathControlAction
import com.folderspan.service.data.CopyPathControlRequest
import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.data.CopyPathRequest
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.utils.PathUtils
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
        val containedSourcePath = resolveAuthorizedPath(
            authToken = authToken,
            permissionPath = request.srcPath,
            targetPath = request.srcPath,
            permission = "read",
            operation = DestinationOperation.Read,
        ).getOrElse { return Result.failure(it) }

        val separator = PathUtils.getPathSeparator()
        val destParentPath = request.destPath.parentPath(separator)
        val containedDestinationPath = resolveAuthorizedPath(
            authToken = authToken,
            permissionPath = destParentPath,
            targetPath = request.destPath,
            permission = "write",
            operation = DestinationOperation.Create,
        ).getOrElse { return Result.failure(it) }

        val sourceInfo = platformHandleBoundLocalPathAccess().fileInfo(containedSourcePath)
        if (sourceInfo.isFailure) {
            return Result.failure(sourceInfo.exceptionOrNull() ?: Exception("源文件不存在"))
        }

        var latestProgress = CopyPathProgress(path = request.destPath)

        suspend fun emitProgress(progress: CopyPathProgress) {
            latestProgress = progress
            onProgress(progress)
        }

        if (!RemoteCopyControlRegistry.register(request.requestId, authToken)) {
            return Result.failure(IllegalStateException("复制请求标识已存在或待处理复制已达上限"))
        }

        val copyResult = try {
            sourceInfo.getOrThrow().copyTo(
                destPath = containedDestinationPath.targetPath,
                resolveSourcePath = { sourcePath ->
                    resolveAuthorizedPath(
                        authToken = authToken,
                        permissionPath = sourcePath,
                        targetPath = sourcePath,
                        permission = "read",
                        operation = DestinationOperation.Read,
                    )
                },
                resolveDestinationPath = { destinationPath, operation ->
                    resolveAuthorizedPath(
                        authToken = authToken,
                        permissionPath = destinationPath,
                        targetPath = destinationPath,
                        permission = "write",
                        operation = operation,
                    )
                },
                shouldContinue = {
                    currentCoroutineContext().isActive &&
                        deviceCertificateState.isTokenValid(authToken) &&
                        RemoteCopyControlRegistry.awaitRunning(request.requestId, authToken) {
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
            RemoteCopyControlRegistry.remove(request.requestId, authToken)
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
            CopyPathControlAction.Pause -> {
                RemoteCopyControlRegistry.update(request.requestId, authToken, RemoteCopyStatus.Paused)
            }
            CopyPathControlAction.Resume -> {
                RemoteCopyControlRegistry.update(request.requestId, authToken, RemoteCopyStatus.Running)
            }
            CopyPathControlAction.Cancel -> {
                RemoteCopyControlRegistry.update(request.requestId, authToken, RemoteCopyStatus.Cancelled)
            }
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

    private suspend fun resolveAuthorizedPath(
        authToken: String,
        permissionPath: String,
        targetPath: String,
        permission: String,
        operation: DestinationOperation,
    ): Result<ContainedDestination> = runCatching {
        val authorizedPath = deviceCertificateState.authorizedRootFor(
            token = authToken,
            path = permissionPath,
            permission = permission,
        ) ?: throw AuthorityException("没有权限")
        val separator = PathUtils.getPathSeparator().ifBlank { "/" }
        val rootWithForwardSeparators = authorizedPath.replace('\\', '/')
        val normalizedRoot = rootWithForwardSeparators.trimEnd('/').ifBlank {
            if (rootWithForwardSeparators.startsWith('/')) "/" else ""
        }
        val normalizedTarget = targetPath.replace('\\', '/').trimEnd('/')
        val ignoreCase = separator == "\\"
        val rootForContainment: String
        val relative: String
        if (normalizedTarget.equals(normalizedRoot, ignoreCase = ignoreCase)) {
            val parent = normalizedRoot
                .substringBeforeLast('/', missingDelimiterValue = "")
                .let { candidate ->
                    if (candidate.length == 2 && candidate[1] == ':') "$candidate/" else candidate
                }
            if (parent.isBlank()) {
                throw SecurityBoundaryException(
                    code = "INVALID_AUTHORIZED_ROOT",
                    message = "A filesystem root cannot be used as a direct copy target",
                )
            }
            rootForContainment = parent.replace("/", separator)
            relative = normalizedRoot.substringAfterLast('/')
        } else {
            val prefix = if (normalizedRoot == "/") "/" else "$normalizedRoot/"
            if (!normalizedTarget.startsWith(prefix, ignoreCase = ignoreCase)) {
                throw SecurityBoundaryException(
                    code = "DESTINATION_ESCAPE",
                    message = "Copy path escapes the authorized permission root",
                )
            }
            rootForContainment = authorizedPath
            relative = normalizedTarget.substring(prefix.length)
        }
        platformDestinationContainment()
            .resolve(
                authorizedRoot = rootForContainment,
                relativePath = UntrustedRelativePath.parse(relative),
                operation = operation,
            )
            .getOrThrow()
    }
}
