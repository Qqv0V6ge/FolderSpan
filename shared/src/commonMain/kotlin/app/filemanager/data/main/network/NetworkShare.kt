package app.filemanager.data.main.network

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.DiskMenuPermission
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.Network
import app.filemanager.data.main.buildProtocolId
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
) : Network(
    name = name,
    pathSeparator = pathSeparator.ifBlank { "/" },
    protocol = PROTOCOL,
    host = baseUrl.trimEnd('/'),
    username = username,
    password = password,
), KoinComponent {
    override val menuPermission: DiskMenuPermission = DiskMenuPermission(
        copy = true,
        favorite = true,
        info = true,
    )

    private val client = ShareNetworkRouteClient(
        baseUrl = host,
        password = password,
        userAgent = userAgent
    )

    val protocolId: String = buildProtocolId()
    val baseUrl: String
        get() = host

    fun disconnect(): Boolean {
        return client.disconnect()
    }

    fun getRootPaths(): List<PathInfo> = listOf(PathInfo("/", 0L, 0L))

    suspend fun getList(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<FileSimpleInfo>> {
        return client.getList(path, requestId, batchId)
            .map { entries -> tagEntries(entries) }
    }

    fun traverse(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Flow<Result<List<FileSimpleInfo>>> {
        return client.traversePath(path, requestId, batchId)
            .map { result -> result.map { entries -> tagEntries(entries) } }
    }

    fun getFile(path: String): Result<FileSimpleInfo> {
        return Result.success(FileSimpleInfo.pathFileSimpleInfo(path))
    }

    suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> {
        return client.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
    }

    suspend fun cancelBatch(batchId: String, reason: String = "取消列表请求"): Int {
        return client.cancelBatch(batchId, reason)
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
