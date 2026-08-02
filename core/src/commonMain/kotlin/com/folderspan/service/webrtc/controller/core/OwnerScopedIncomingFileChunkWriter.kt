package com.folderspan.service.webrtc.controller.core

import com.folderspan.security.secureRandomToken
import com.folderspan.security.ContainedDestination
import com.folderspan.security.DestinationOperation
import com.folderspan.security.platformHandleBoundLocalPathAccess
import com.folderspan.security.trustedParentContainedDestination
import com.folderspan.security.withRelativeLeaf
import com.folderspan.utils.LogKit
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * 将文件系统接收内容写入 owner 独占的同目录暂存文件，只在传输 owner 完成最终提交时发布。
 *
 * 暂存文件名不包含对端提供的 transfer ID，避免旧连接中已进入 IO 调度的 chunk 在换代后
 * 重新创建或覆盖新连接使用的最终路径。
 */
@OptIn(ExperimentalAtomicApi::class)
internal class OwnerScopedFileSystemIncomingFileChunkWriter(
    private val finalDestination: ContainedDestination,
    private val expectedBytes: Long,
    ownerToken: String = secureRandomToken(18),
    private val deleteDestination: (ContainedDestination) -> Result<Boolean> = { destination ->
        platformHandleBoundLocalPathAccess().deleteFile(destination)
    },
) : IncomingFileChunkWriter {
    constructor(
        finalPath: String,
        expectedBytes: Long,
        ownerToken: String = secureRandomToken(18),
        deleteFile: ((String) -> Result<Boolean>)? = null,
    ) : this(
        finalDestination = trustedParentContainedDestination(finalPath, DestinationOperation.Write),
        expectedBytes = expectedBytes,
        ownerToken = ownerToken,
        deleteDestination = { destination ->
            deleteFile?.invoke(destination.targetPath)
                ?: platformHandleBoundLocalPathAccess().deleteFile(destination)
        },
    )

    private val finalPath = finalDestination.targetPath
    private val finalName = finalDestination.relativePath.segments.lastOrNull().orEmpty()
    private val stagingName = ".folderspan-webrtc-$ownerToken.part"
    private val backupName = ".folderspan-webrtc-$ownerToken.backup"
    private val stagingDestination = finalDestination.withRelativeLeaf(stagingName, DestinationOperation.Write)
    private val backupDestination = finalDestination.withRelativeLeaf(backupName, DestinationOperation.Write)
    private val stagingPath = stagingDestination.targetPath
    private val backupPath = backupDestination.targetPath
    private val access = platformHandleBoundLocalPathAccess()
    private val cleanupRequested = AtomicBoolean(false)
    private var published = false
    private var backupActive = false

    init {
        require(finalPath.isNotBlank()) { "文件接收目标不能为空" }
        require(finalName.isNotBlank()) { "文件接收目标必须包含文件名" }
        require(expectedBytes >= 0L) { "文件接收大小无效" }
    }

    override suspend fun prepare(path: String, fileSize: Long): Result<Boolean> {
        validateTarget(path, fileSize)?.let { return Result.failure(it) }
        deleteIfExists(stagingDestination).getOrElse { return Result.failure(it) }
        deleteIfExists(backupDestination).getOrElse { return Result.failure(it) }
        cleanupRequested.store(false)
        published = false
        backupActive = false
        return Result.success(true)
    }

    override suspend fun writeChunk(
        path: String,
        fileSize: Long,
        data: ByteArray,
        offset: Long,
    ): Result<Boolean> {
        validateTarget(path, fileSize)?.let { return Result.failure(it) }
        if (published) {
            return Result.failure(IllegalStateException("文件接收目标已经提交"))
        }
        if (cleanupRequested.load()) {
            return Result.failure(IllegalStateException("文件接收目标已经撤销"))
        }
        val result = access.writeRange(
            destination = stagingDestination,
            fileSize = fileSize,
            data = data,
            offset = offset,
        )
        if (cleanupRequested.load()) {
            deleteIfExists(stagingDestination)
            return Result.failure(IllegalStateException("文件接收目标已经撤销"))
        }
        return result
    }

    override suspend fun commit(path: String, fileSize: Long): Result<Boolean> {
        validateTarget(path, fileSize)?.let { return Result.failure(it) }
        if (cleanupRequested.load()) {
            return Result.failure(IllegalStateException("文件接收目标已经撤销"))
        }
        if (published) return Result.success(true)
        val stagingExists = access.exists(stagingDestination).getOrElse { return Result.failure(it) }
        if (!stagingExists) {
            if (fileSize != 0L) {
                return Result.failure(IllegalStateException("文件接收暂存内容不存在"))
            }
            requireSuccessful(
                result = access.createFile(stagingDestination),
                failureMessage = "无法创建空文件接收暂存内容",
            ).getOrElse { return Result.failure(it) }
        }

        val finalExists = access.exists(finalDestination).getOrElse { return Result.failure(it) }
        if (finalExists) {
            requireSuccessful(
                result = access.move(finalDestination, backupDestination, replaceExisting = false),
                failureMessage = "无法保护已有接收目标",
            )
                .getOrElse { return Result.failure(it) }
            backupActive = true
        }

        val publishResult = requireSuccessful(
            result = access.move(stagingDestination, finalDestination),
            failureMessage = "无法发布文件接收暂存内容",
        )
        if (publishResult.isFailure) {
            restoreBackup()
            return publishResult
        }

        published = true
        if (backupActive) {
            cleanupPublishedBackup()
        }
        return Result.success(true)
    }

    override fun requestCleanup(path: String) {
        cleanupRequested.store(true)
    }

    override fun cleanup(path: String) {
        cleanupRequested.store(true)
        if (!published) {
            deleteIfExists(stagingDestination)
        }
        if (backupActive) {
            if (published) {
                cleanupPublishedBackup()
            } else if (!access.exists(finalDestination).getOrDefault(false)) {
                restoreBackup()
            }
        }
    }

    private fun validateTarget(path: String, fileSize: Long): Throwable? {
        return when {
            path != finalPath -> IllegalStateException("文件接收目标已变化")
            fileSize != expectedBytes -> IllegalStateException("文件接收大小已变化")
            else -> null
        }
    }

    private fun deleteIfExists(destination: ContainedDestination): Result<Boolean> {
        if (!access.exists(destination).getOrElse { return Result.failure(it) }) return Result.success(true)
        return requireSuccessful(
            result = deleteDestination(destination),
            failureMessage = "无法清理文件接收暂存内容",
        )
    }

    /**
     * 发布成功后，备份只剩清理职责；清理失败不能把已经完成的发布回滚成提交失败。
     *
     * 失败时保留 [backupActive]，让后续 [cleanup] 安全重试。此路径绝不恢复备份，
     * 避免旧文件覆盖已经发布的新文件。
     */
    private fun cleanupPublishedBackup() {
        val cleanupResult = deleteIfExists(backupDestination)
        if (cleanupResult.isSuccess) {
            backupActive = false
        } else {
            LogKit.w(
                "已发布的 WebRTC 接收文件备份等待后续清理: " +
                    "finalPath=$finalPath backupPath=$backupPath " +
                    "msg=${cleanupResult.exceptionOrNull()?.message}"
            )
        }
    }

    private fun requireSuccessful(
        result: Result<Boolean>,
        failureMessage: String,
    ): Result<Boolean> {
        return result.fold(
            onSuccess = { succeeded ->
                if (succeeded) {
                    Result.success(true)
                } else {
                    Result.failure(IllegalStateException(failureMessage))
                }
            },
            onFailure = { error -> Result.failure(error) },
        )
    }

    private fun restoreBackup() {
        if (
            !backupActive ||
            access.exists(finalDestination).getOrDefault(false) ||
            !access.exists(backupDestination).getOrDefault(false)
        ) return
        val restored = access.move(backupDestination, finalDestination)
        if (restored.isSuccess && restored.getOrDefault(false)) {
            backupActive = false
        }
    }
}
