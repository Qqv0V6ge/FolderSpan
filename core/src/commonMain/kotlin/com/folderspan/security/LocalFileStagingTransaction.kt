package com.folderspan.security

/** 同目录暂存下载；只有完整长度校验通过后才替换最终文件。 */
internal class LocalFileStagingTransaction(
    private val finalDestination: ContainedDestination,
    private val expectedBytes: Long,
    token: String = secureRandomToken(18),
) {
    constructor(
        finalPath: String,
        expectedBytes: Long,
        token: String = secureRandomToken(18),
    ) : this(
        finalDestination = trustedParentContainedDestination(finalPath, DestinationOperation.Write),
        expectedBytes = expectedBytes,
        token = token,
    )

    private val finalPath = finalDestination.targetPath
    private val finalName = finalDestination.relativePath.segments.lastOrNull().orEmpty()
    private val stagingName = ".folderspan-download-$token.part"
    private val backupName = ".folderspan-download-$token.backup"
    val stagingDestination = finalDestination.withRelativeLeaf(stagingName, DestinationOperation.Write)
    private val backupDestination = finalDestination.withRelativeLeaf(backupName, DestinationOperation.Write)
    val stagingPath: String = stagingDestination.targetPath
    private val access = platformHandleBoundLocalPathAccess()
    private var backupActive = false
    private var committed = false

    init {
        require(finalPath.isNotBlank() && finalName.isNotBlank()) { "下载目标路径无效" }
        requireDeclaredTransferBytes(expectedBytes)
    }

    fun prepare(): Result<Unit> = runCatching {
        deleteIfExists(stagingDestination)
        deleteIfExists(backupDestination)
        backupActive = false
        committed = false
    }

    fun commit(): Result<Boolean> = runCatching {
        if (committed) return@runCatching true
        if (!access.exists(stagingDestination).getOrThrow() && expectedBytes == 0L) {
            requireSuccessful(access.createFile(stagingDestination), "无法创建空下载暂存文件")
        }
        val staged = access.fileInfo(stagingDestination).getOrThrow()
        require(!staged.isDirectory && staged.size == expectedBytes) {
            "下载暂存文件长度与远端声明不一致"
        }

        if (access.exists(finalDestination).getOrThrow()) {
            requireSuccessful(
                access.move(finalDestination, backupDestination, replaceExisting = false),
                "无法保护原下载目标",
            )
            backupActive = true
        }
        val activated = access.move(stagingDestination, finalDestination)
        if (activated.isFailure || !activated.getOrDefault(false)) {
            restoreBackup()
            throw activated.exceptionOrNull() ?: IllegalStateException("无法发布完整下载文件")
        }
        committed = true
        if (backupActive) {
            deleteIfExists(backupDestination)
            backupActive = false
        }
        true
    }.onFailure {
        if (!committed) rollback()
    }

    fun rollback() {
        if (!committed) runCatching { deleteIfExists(stagingDestination) }
        if (backupActive) restoreBackup()
    }

    private fun restoreBackup() {
        if (!backupActive) return
        if (!access.exists(finalDestination).getOrDefault(false)) {
            val restored = access.move(backupDestination, finalDestination)
            if (restored.isSuccess && restored.getOrDefault(false)) backupActive = false
        }
    }

    private fun deleteIfExists(destination: ContainedDestination) {
        if (!access.exists(destination).getOrThrow()) return
        requireSuccessful(access.deleteFile(destination), "无法清理下载暂存文件")
    }

    private fun requireSuccessful(result: Result<Boolean>, message: String) {
        if (result.isFailure || !result.getOrDefault(false)) {
            throw result.exceptionOrNull() ?: IllegalStateException(message)
        }
    }
}
