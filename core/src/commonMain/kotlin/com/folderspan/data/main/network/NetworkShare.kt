package com.folderspan.data.main.network

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.data.main.DiskMenuPermission
import com.folderspan.data.main.device.DeviceType
import com.folderspan.exception.NetworkUnsupportedException
import com.folderspan.security.LocalFileStagingTransaction
import com.folderspan.getSocketDevice
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.service.http.client.ShareNetworkRouteClient
import com.folderspan.ui.state.main.Task
import com.folderspan.utils.FileUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koin.core.component.KoinComponent

class NetworkShare(
    name: String,
    baseUrl: String,
    password: String = "",
    userAgent: String = buildNetworkShareUserAgent(),
    pathSeparator: String = "/",
    username: String = "",
    pinned: Boolean = false,
) : Network(
    name = name,
    pathSeparator = pathSeparator.ifBlank { "/" },
    protocol = PROTOCOL,
    host = baseUrl.trimEnd('/'),
    username = username,
    password = password,
    pinned = pinned,
), KoinComponent {
    override val menuPermission: DiskMenuPermission = DiskMenuPermission(
        read = true,
        copy = true,
        favorite = true,
        info = true,
    )

    private val routeClient = ShareNetworkRouteClient(
        baseUrl = host,
        password = password,
        userAgent = userAgent
    )

    override val protocolId: String = buildProtocolId()
    val baseUrl: String
        get() = host

    override fun disconnect(): Boolean {
        return routeClient.disconnect()
    }

    override fun getRootPaths(): List<PathInfo> = listOf(PathInfo("/", 0L, 0L))

    override suspend fun getList(
        path: String,
        requestId: String?,
        batchId: String?,
    ): Result<List<FileSimpleInfo>> {
        return routeClient.getList(path, requestId, batchId)
            .map { entries -> tagEntries(entries) }
    }

    override fun traverse(
        path: String,
        requestId: String?,
        batchId: String?,
    ): Flow<Result<List<FileSimpleInfo>>> {
        return routeClient.traversePath(path, requestId, batchId)
            .map { result -> result.map { entries -> tagEntries(entries) } }
    }

    override fun getFile(path: String): Result<FileSimpleInfo> {
        return Result.success(FileSimpleInfo.pathFileSimpleInfo(path))
    }

    override suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> {
        return routeClient.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
    }

    override suspend fun downloadFileToLocal(
        file: FileSimpleInfo,
        localPath: String,
        onProgress: (completedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<Boolean> {
        if (file.isDirectory) {
            return Result.failure(NetworkUnsupportedException("目录不支持作为编辑器内容源"))
        }
        if (file.size !in 0L..NETWORK_SHARE_EDITOR_MAX_BYTES) {
            return Result.failure(
                SecurityBoundaryException(
                    code = "EDITOR_REMOTE_FILE_BYTES",
                    message = "远程编辑器文件超过允许的缓存上限",
                ),
            )
        }
        val transaction = runCatching {
            LocalFileStagingTransaction(finalPath = localPath, expectedBytes = file.size)
        }.getOrElse { error -> return Result.failure(error) }
        transaction.prepare().getOrElse { error -> return Result.failure(error) }
        var completedBytes = 0L
        val result = routeClient.writeBytes(
            path = file.path,
            requestId = "network-share-editor:${file.protocolId}:${file.path.hashCode()}",
            expectedBytes = file.size,
            maxBytes = NETWORK_SHARE_EDITOR_MAX_BYTES,
        ) { chunk, offset, contentLength ->
            val totalBytes = contentLength
                ?.takeIf { value -> value >= 0L }
                ?: maxOf(file.size, offset + chunk.size)
            val write = FileUtils.writeBytes(
                path = transaction.stagingPath,
                fileSize = totalBytes,
                data = chunk,
                offset = offset,
            )
            if (write.isSuccess && write.getOrDefault(false)) {
                completedBytes = maxOf(completedBytes, offset + chunk.size)
                onProgress(completedBytes, totalBytes)
                Result.success(Unit)
            } else {
                Result.failure(write.exceptionOrNull() ?: Exception("写入编辑器缓存失败"))
            }
        }
        if (result.isFailure || !result.getOrDefault(false)) {
            transaction.rollback()
            return Result.failure(result.exceptionOrNull() ?: IllegalStateException("编辑器缓存下载失败"))
        }
        return transaction.commit()
    }

    override suspend fun uploadFileFromLocal(
        localPath: String,
        remotePath: String,
        size: Long,
        onProgress: (completedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<Boolean> = Result.failure(NetworkUnsupportedException("LinkShare 不支持写入文件"))

    override suspend fun downloadFileByChunks(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        onChunk: suspend (chunk: ByteArray, totalBytes: Long) -> Result<Unit>,
    ): Result<Boolean> {
        if (srcFileSimpleInfo.isDirectory) {
            return Result.failure(NetworkUnsupportedException("目录暂不支持流式中继"))
        }
        return routeClient.writeBytes(
            path = srcFileSimpleInfo.path,
            requestId = "network-share-relay:${task.key}",
            expectedBytes = srcFileSimpleInfo.size,
        ) { chunk, _, contentLength ->
            onChunk(chunk, contentLength ?: srcFileSimpleInfo.size)
        }
    }

    override suspend fun cancelBatch(batchId: String, reason: String): Int {
        return routeClient.cancelBatch(batchId, reason)
    }

    override suspend fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        return Result.failure(NetworkUnsupportedException("LinkShare 不支持重命名"))
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        return Result.failure(NetworkUnsupportedException("LinkShare 不支持删除"))
    }

    override suspend fun createFolder(path: String, name: String): Result<Boolean> {
        return Result.failure(NetworkUnsupportedException("LinkShare 不支持创建文件夹"))
    }

    override suspend fun createFile(path: String, name: String): Result<Boolean> {
        return Result.failure(NetworkUnsupportedException("LinkShare 不支持创建文件"))
    }

    internal fun tagEntries(entries: List<FileSimpleInfo>): List<FileSimpleInfo> {
        return entries.map { item ->
            item.withCopy(
                protocol = FileProtocol.Network,
                protocolId = protocolId
            )
        }
    }

    companion object {
        const val PROTOCOL = "LinkShare"
        private const val NETWORK_SHARE_EDITOR_MAX_BYTES = 1024L * 1024L * 1024L
    }
}

private fun buildNetworkShareUserAgent(): String {
    val device = getSocketDevice()
    val platformHint = when (device.type) {
        DeviceType.Android -> "Android"
        DeviceType.IOS -> "iPhone"
        DeviceType.JVM -> "ktor"
        DeviceType.JS -> "JavaScript"
    }
    return "FolderSpan/$platformHint (${device.name}; ${device.id})"
}
