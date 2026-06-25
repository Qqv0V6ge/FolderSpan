package app.filemanager.data.main.network

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.DiskMenuPermission
import app.filemanager.data.main.device.DeviceType
import app.filemanager.exception.NetworkUnsupportedException
import app.filemanager.getSocketDevice
import app.filemanager.service.http.client.ShareNetworkRouteClient
import app.filemanager.ui.state.main.Task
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
    return "FileManager/$platformHint (${device.name}; ${device.id})"
}
