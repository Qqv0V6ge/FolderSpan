package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.data.main.share.Share
import com.folderspan.editor.FileEditorContentSource
import com.folderspan.service.data.RenameInfo
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random
import kotlin.time.Clock

private const val FILE_EDITOR_CACHE_DIRECTORY = "editor-content"
private const val FILE_EDITOR_MAX_READ_RANGE_BYTES = 4L * 1024 * 1024
private const val FILE_EDITOR_DEVICE_WRITE_CHUNK_BYTES = 4 * 1024 * 1024

internal suspend fun createFileEditorContentSource(
    file: FileSimpleInfo,
    requestedCanWrite: Boolean,
    device: Device? = null,
    share: Share? = null,
    networkAccess: NetworkAccess? = null,
): Result<FileEditorContentSource> {
    if (file.isDirectory) {
        return Result.failure(IllegalArgumentException("目录不能作为编辑器内容源"))
    }
    if (file.size < 0L) {
        return Result.failure(IllegalArgumentException("文件大小无效"))
    }

    return when (file.protocol) {
        FileProtocol.Local -> Result.success(
            localEditorContentSource(
                path = file.path,
                initialSize = file.size,
                canWrite = requestedCanWrite,
            )
        )

        FileProtocol.Device -> {
            val resolvedDevice = device
                ?: return Result.failure(IllegalStateException("设备已断开连接"))
            Result.success(
                deviceEditorContentSource(
                    file = file,
                    device = resolvedDevice,
                    canWrite = requestedCanWrite,
                )
            )
        }

        FileProtocol.Share -> {
            val resolvedShare = share
                ?: return Result.failure(IllegalStateException("共享会话已失效"))
            Result.success(
                LambdaFileEditorContentSource(
                    initialSize = file.size,
                    canWrite = false,
                    readBlock = { start, end ->
                        resolvedShare.clientManager.readBytes(file.path, start, end)
                    },
                    replaceBlock = { _, _, _ ->
                        Result.failure(IllegalStateException("共享文件为只读"))
                    },
                )
            )
        }

        FileProtocol.Network -> {
            val resolvedAccess = networkAccess
                ?: return Result.failure(IllegalStateException("网络存储连接已失效"))
            openCachedNetworkEditorContentSource(
                file = file,
                networkAccess = resolvedAccess,
                requestedCanWrite = requestedCanWrite,
            )
        }
    }
}

private fun localEditorContentSource(
    path: String,
    initialSize: Long,
    canWrite: Boolean,
): FileEditorContentSource = LambdaFileEditorContentSource(
    initialSize = initialSize,
    canWrite = canWrite,
    readBlock = { start, end -> readLocalRange(path, start, end) },
    replaceBlock = { newSize, content, onProgress ->
        replaceLocalFileAtomically(
            path = path,
            newSize = newSize,
            content = content,
            onProgress = onProgress,
        )
    },
)

private fun deviceEditorContentSource(
    file: FileSimpleInfo,
    device: Device,
    canWrite: Boolean,
): FileEditorContentSource = LambdaFileEditorContentSource(
    initialSize = file.size,
    canWrite = canWrite,
    readBlock = { start, end -> device.files.readBytes(file.path, start, end) },
    replaceBlock = { newSize, content, onProgress ->
        replaceDeviceFileAtomically(
            device = device,
            path = file.path,
            newSize = newSize,
            content = content,
            onProgress = onProgress,
        )
    },
)

private suspend fun openCachedNetworkEditorContentSource(
    file: FileSimpleInfo,
    networkAccess: NetworkAccess,
    requestedCanWrite: Boolean,
): Result<FileEditorContentSource> {
    val initialCachePath = buildEditorCachePath(file.name)
    val prepared = networkAccess.downloadFileToLocal(
        file = file,
        localPath = initialCachePath,
    )
    if (prepared.isFailure || !prepared.getOrDefault(false)) {
        deleteLocalFileBestEffort(initialCachePath)
        return Result.failure(prepared.exceptionOrNull() ?: Exception("下载编辑器缓存失败"))
    }

    val actualSize = withContext(Dispatchers.Default) {
        FileUtils.getFile(initialCachePath).map { cached -> cached.size }
    }.getOrElse { error ->
        deleteLocalFileBestEffort(initialCachePath)
        return Result.failure(error)
    }
    var activeCachePath = initialCachePath
    val endpointCanWrite = (networkAccess as? DiskBase)?.menuPermission?.write == true

    return Result.success(
        LambdaFileEditorContentSource(
            initialSize = actualSize,
            canWrite = requestedCanWrite && endpointCanWrite,
            readBlock = { start, end -> readLocalRange(activeCachePath, start, end) },
            replaceBlock = replace@{ newSize, content, onProgress ->
                val stagedPath = buildEditorCachePath(file.name, suffix = "save")
                val staged = writeFlowToLocalFile(
                    path = stagedPath,
                    newSize = newSize,
                    content = content,
                    onProgress = { _, _ -> },
                )
                if (staged.isFailure) {
                    deleteLocalFileBestEffort(stagedPath)
                    return@replace staged
                }

                val uploaded = uploadCachedEditorContent(
                    networkAccess = networkAccess,
                    localPath = stagedPath,
                    remotePath = file.path,
                    size = newSize,
                    onProgress = onProgress,
                )
                if (uploaded.isFailure || !uploaded.getOrDefault(false)) {
                    deleteLocalFileBestEffort(stagedPath)
                    return@replace Result.failure(
                        uploaded.exceptionOrNull() ?: Exception("上传编辑内容失败")
                    )
                }

                val previousPath = activeCachePath
                activeCachePath = stagedPath
                deleteLocalFileBestEffort(previousPath)
                onProgress(newSize, newSize)
                Result.success(Unit)
            },
            closeBlock = {
                deleteLocalFileBestEffort(activeCachePath)
            },
        )
    )
}

private suspend fun uploadCachedEditorContent(
    networkAccess: NetworkAccess,
    localPath: String,
    remotePath: String,
    size: Long,
    onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit,
): Result<Boolean> = coroutineScope {
    val progressUpdates = Channel<Pair<Long, Long>>(Channel.CONFLATED)
    val progressCollector = launch {
        for ((completed, total) in progressUpdates) {
            onProgress(
                completed.coerceIn(0L, size),
                total.coerceAtLeast(size),
            )
        }
    }
    val result = try {
        networkAccess.uploadFileFromLocal(
            localPath = localPath,
            remotePath = remotePath,
            size = size,
            onProgress = { completed, total ->
                progressUpdates.trySend(completed to total)
            },
        )
    } finally {
        progressUpdates.close()
    }
    progressCollector.join()
    result
}

private class LambdaFileEditorContentSource(
    initialSize: Long,
    override val canWrite: Boolean,
    private val readBlock: suspend (startOffset: Long, endOffsetExclusive: Long) -> Result<ByteArray>,
    private val replaceBlock: suspend (
        newSize: Long,
        content: Flow<ByteArray>,
        onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit,
    ) -> Result<Unit>,
    private val closeBlock: suspend () -> Unit = {},
) : FileEditorContentSource {
    override var size: Long = initialSize
        private set

    override suspend fun readRange(
        startOffset: Long,
        endOffsetExclusive: Long,
    ): Result<ByteArray> {
        if (startOffset < 0L || endOffsetExclusive < startOffset || endOffsetExclusive > size) {
            return Result.failure(IllegalArgumentException("读取范围无效"))
        }
        if (endOffsetExclusive - startOffset > FILE_EDITOR_MAX_READ_RANGE_BYTES) {
            return Result.failure(IllegalArgumentException("单次读取范围不能超过 4 MiB"))
        }
        return readBlock(startOffset, endOffsetExclusive).mapCatching { bytes ->
            val expectedSize = endOffsetExclusive - startOffset
            if (bytes.size.toLong() != expectedSize) {
                throw IllegalStateException("读取范围长度不匹配")
            }
            bytes
        }
    }

    override suspend fun replaceContent(
        newSize: Long,
        content: Flow<ByteArray>,
        onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit,
    ): Result<Unit> {
        if (!canWrite) {
            return Result.failure(IllegalStateException("文件为只读"))
        }
        if (newSize < 0L) {
            return Result.failure(IllegalArgumentException("文件大小无效"))
        }
        return replaceBlock(newSize, content, onProgress).onSuccess {
            size = newSize
        }
    }

    override suspend fun close() {
        closeBlock()
    }
}

private suspend fun readLocalRange(
    path: String,
    startOffset: Long,
    endOffsetExclusive: Long,
): Result<ByteArray> {
    if (startOffset == endOffsetExclusive) return Result.success(byteArrayOf())
    val requestedSize = endOffsetExclusive - startOffset
    return FileUtils.readFileRangeChunks(
        path = path,
        start = startOffset,
        end = endOffsetExclusive,
        chunkSize = requestedSize,
    ).firstOrNull()
        ?.map { (_, bytes) -> bytes }
        ?: Result.failure(IllegalStateException("读取范围未返回数据"))
}

private suspend fun replaceLocalFileAtomically(
    path: String,
    newSize: Long,
    content: Flow<ByteArray>,
    onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit,
): Result<Unit> {
    val parts = splitEditorPath(path, PathUtils.getPathSeparator())
        ?: return Result.failure(IllegalArgumentException("文件路径无效"))
    val token = editorPathToken()
    val stagedName = buildTemporaryEditorName(parts.name, token, "stage")
    val backupName = buildTemporaryEditorName(parts.name, token, "backup")
    val stagedPath = joinEditorPath(parts.parent, stagedName, parts.separator)
    val backupPath = joinEditorPath(parts.parent, backupName, parts.separator)

    val staged = writeFlowToLocalFile(stagedPath, newSize, content, onProgress)
    if (staged.isFailure) {
        deleteLocalFileBestEffort(stagedPath)
        return staged
    }

    val backup = withContext(Dispatchers.Default) {
        FileUtils.rename(parts.parent, parts.name, backupName)
    }
    if (backup.isFailure || !backup.getOrDefault(false)) {
        deleteLocalFileBestEffort(stagedPath)
        return Result.failure(backup.exceptionOrNull() ?: Exception("创建文件备份失败"))
    }

    val activate = withContext(Dispatchers.Default) {
        FileUtils.rename(parts.parent, stagedName, parts.name)
    }
    if (activate.isFailure || !activate.getOrDefault(false)) {
        withContext(Dispatchers.Default) {
            FileUtils.rename(parts.parent, backupName, parts.name)
        }
        deleteLocalFileBestEffort(stagedPath)
        return Result.failure(activate.exceptionOrNull() ?: Exception("替换文件失败"))
    }

    deleteLocalFileBestEffort(backupPath)
    return Result.success(Unit)
}

private suspend fun replaceDeviceFileAtomically(
    device: Device,
    path: String,
    newSize: Long,
    content: Flow<ByteArray>,
    onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit,
): Result<Unit> {
    val parts = splitEditorPath(path, device.pathSeparator.ifBlank { "/" })
        ?: return Result.failure(IllegalArgumentException("文件路径无效"))
    val token = editorPathToken()
    val stagedName = buildTemporaryEditorName(parts.name, token, "stage")
    val backupName = buildTemporaryEditorName(parts.name, token, "backup")
    val stagedPath = joinEditorPath(parts.parent, stagedName, parts.separator)
    val backupPath = joinEditorPath(parts.parent, backupName, parts.separator)

    val staged = writeFlowToDeviceFile(
        device = device,
        path = stagedPath,
        newSize = newSize,
        content = content,
        onProgress = onProgress,
    )
    if (staged.isFailure) {
        deleteDeviceFileBestEffort(device, stagedPath)
        return staged
    }

    val backup = firstDeviceOperation(
        device.files.rename(listOf(RenameInfo(parts.parent, parts.name, backupName))),
        "创建远端文件备份失败",
    )
    if (backup.isFailure) {
        deleteDeviceFileBestEffort(device, stagedPath)
        return backup
    }

    val activate = firstDeviceOperation(
        device.files.rename(listOf(RenameInfo(parts.parent, stagedName, parts.name))),
        "替换远端文件失败",
    )
    if (activate.isFailure) {
        firstDeviceOperation(
            device.files.rename(listOf(RenameInfo(parts.parent, backupName, parts.name))),
            "恢复远端文件失败",
        )
        deleteDeviceFileBestEffort(device, stagedPath)
        return activate
    }

    deleteDeviceFileBestEffort(device, backupPath)
    return Result.success(Unit)
}

private suspend fun writeFlowToLocalFile(
    path: String,
    newSize: Long,
    content: Flow<ByteArray>,
    onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit,
): Result<Unit> {
    if (newSize == 0L) {
        val validation = validateEmptyContent(content)
        if (validation.isFailure) return validation
        val created = withContext(Dispatchers.Default) {
            if (PathUtils.exists(path)) {
                val deleted = FileUtils.deleteFile(path)
                if (deleted.isFailure || !deleted.getOrDefault(false)) {
                    return@withContext Result.failure(
                        deleted.exceptionOrNull() ?: Exception("清空文件失败")
                    )
                }
            }
            FileUtils.createFile(path).flatMapBoolean("创建空文件失败")
        }
        if (created.isSuccess) {
            onProgress(0L, 0L)
        }
        return created
    }

    var sourceBytes = 0L
    val ranges = flow {
        content.collect { bytes ->
            if (bytes.isEmpty()) return@collect
            val nextOffset = sourceBytes + bytes.size
            if (nextOffset > newSize) {
                throw IllegalArgumentException("编辑内容超过声明大小")
            }
            emit(sourceBytes to bytes)
            sourceBytes = nextOffset
        }
        if (sourceBytes != newSize) {
            throw IllegalStateException("编辑内容长度与声明大小不匹配")
        }
    }
    return FileUtils.writeByteRanges(
        path = path,
        fileSize = newSize,
        ranges = ranges,
        onRangeWritten = { offset, bytesWritten ->
            onProgress(offset + bytesWritten, newSize)
        },
    ).flatMapBoolean("写入文件失败")
}

private suspend fun writeFlowToDeviceFile(
    device: Device,
    path: String,
    newSize: Long,
    content: Flow<ByteArray>,
    onProgress: suspend (writtenBytes: Long, totalBytes: Long) -> Unit,
): Result<Unit> {
    if (newSize == 0L) {
        val validation = validateEmptyContent(content)
        if (validation.isFailure) return validation
        val created = firstDeviceOperation(device.files.createFiles(listOf(path)), "创建远端空文件失败")
        if (created.isSuccess) {
            onProgress(0L, 0L)
        }
        return created
    }

    return try {
        var offset = 0L
        var blockIndex = 0L
        content.collect { bytes ->
            if (bytes.isEmpty()) return@collect
            if (offset + bytes.size > newSize) {
                throw IllegalArgumentException("编辑内容超过声明大小")
            }
            var chunkStart = 0
            while (chunkStart < bytes.size) {
                val chunkEnd = minOf(chunkStart + FILE_EDITOR_DEVICE_WRITE_CHUNK_BYTES, bytes.size)
                val chunk = if (chunkStart == 0 && chunkEnd == bytes.size) {
                    bytes
                } else {
                    bytes.copyOfRange(chunkStart, chunkEnd)
                }
                val written = device.files.writeBytes(
                    path = path,
                    fileSize = newSize,
                    data = chunk,
                    offset = offset,
                    blockIndex = blockIndex,
                )
                if (written.isFailure || !written.getOrDefault(false)) {
                    throw (written.exceptionOrNull() ?: Exception("写入远端文件失败"))
                }
                offset += chunk.size
                blockIndex += 1L
                chunkStart = chunkEnd
                onProgress(offset, newSize)
            }
        }
        if (offset != newSize) {
            throw IllegalStateException("编辑内容长度与声明大小不匹配")
        }
        Result.success(Unit)
    } catch (error: Throwable) {
        Result.failure(error)
    }
}

private suspend fun validateEmptyContent(content: Flow<ByteArray>): Result<Unit> = try {
    content.collect { bytes ->
        if (bytes.isNotEmpty()) {
            throw IllegalArgumentException("空文件不能包含数据")
        }
    }
    Result.success(Unit)
} catch (error: Throwable) {
    Result.failure(error)
}

private fun Result<Boolean>.flatMapBoolean(failureMessage: String): Result<Unit> = fold(
    onSuccess = { success ->
        if (success) Result.success(Unit) else Result.failure(Exception(failureMessage))
    },
    onFailure = { error -> Result.failure(error) },
)

private fun firstDeviceOperation(
    operation: Result<List<Result<Boolean>>>,
    failureMessage: String,
): Result<Unit> {
    val results = operation.getOrElse { error -> return Result.failure(error) }
    val first = results.firstOrNull() ?: return Result.failure(Exception(failureMessage))
    return first.flatMapBoolean(failureMessage)
}

private suspend fun deleteDeviceFileBestEffort(device: Device, path: String) {
    runCatching { device.files.delete(listOf(path)) }
}

private suspend fun deleteLocalFileBestEffort(path: String) {
    withContext(Dispatchers.Default) {
        runCatching {
            if (PathUtils.exists(path)) FileUtils.deleteFile(path)
        }
    }
}

private fun buildEditorCachePath(name: String, suffix: String = "source"): String {
    val separator = PathUtils.getPathSeparator()
    val cacheRoot = PathUtils.getCachePath().trimEnd('/', '\\')
    val directory = joinEditorPath(cacheRoot, FILE_EDITOR_CACHE_DIRECTORY, separator)
    PathUtils.createDirectoryIfNotExists(directory)
    val safeName = sanitizeEditorFileName(name.ifBlank { "file" })
    return joinEditorPath(
        directory,
        "$safeName.${editorPathToken()}.$suffix",
        separator,
    )
}

private data class EditorPathParts(
    val parent: String,
    val name: String,
    val separator: String,
)

private fun splitEditorPath(path: String, separator: String): EditorPathParts? {
    if (path.isBlank() || separator.isBlank()) return null
    val index = path.lastIndexOf(separator)
    val name = if (index >= 0) path.substring(index + separator.length) else path
    if (name.isBlank()) return null
    val parent = when {
        index < 0 -> ""
        index == 0 -> separator
        else -> path.substring(0, index)
    }
    return EditorPathParts(parent, name, separator)
}

private fun joinEditorPath(parent: String, name: String, separator: String): String = when {
    parent.isBlank() -> name
    parent.endsWith(separator) -> parent + name
    else -> parent + separator + name
}

private fun buildTemporaryEditorName(originalName: String, token: String, role: String): String {
    val base = sanitizeEditorFileName(originalName).take(80).ifBlank { "file" }
    return ".$base.folderspan-$token-$role"
}

private fun sanitizeEditorFileName(name: String): String = buildString(name.length.coerceAtMost(96)) {
    name.take(96).forEach { character ->
        append(
            when {
                character.isLetterOrDigit() -> character
                character == '.' || character == '-' || character == '_' -> character
                else -> '_'
            }
        )
    }
}

private fun editorPathToken(): String =
    "${Clock.System.now().toEpochMilliseconds()}-${Random.nextInt().toUInt().toString(16)}"
