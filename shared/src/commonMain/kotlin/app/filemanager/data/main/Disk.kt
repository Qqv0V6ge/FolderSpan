package app.filemanager.data.main

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.network.NetworkClientFactory
import app.filemanager.data.main.network.NetworkDriveExtras
import app.filemanager.data.main.network.NetworkFileEntry
import app.filemanager.ui.state.main.Task
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

data class DiskMenuPermission(
    val paste: Boolean = false,
    val copy: Boolean = false,
    val move: Boolean = false,
    val delete: Boolean = false,
    val rename: Boolean = false,
    val setting: Boolean = false,
    val favorite: Boolean = false,
    val share: Boolean = false,
    val info: Boolean = false,
)

abstract class DiskBase {
    abstract val name: String
    abstract val pathSeparator: String
    open val menuPermission: DiskMenuPermission? = null
}

data class Local(
    override val name: String = "本地",
    override val pathSeparator: String = PathUtils.getPathSeparator(),
) : DiskBase() {
    override val menuPermission: DiskMenuPermission = DiskMenuPermission(
        paste = true,
        copy = true,
        move = true,
        delete = true,
        rename = true,
        setting = true,
        favorite = true,
        share = true,
        info = true,
    )

    // Equality is based solely on name
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Local) return false
        return name == other.name
    }

    override fun hashCode(): Int = name.hashCode()
}

enum class NetworkProtocol {
    FTP,
    SFTP,
    SMB,
    WebDav,
}

open class Network(
    override val name: String,
    override val pathSeparator: String,
    open val protocol: String,
    open val host: String,
    open val username: String,
    open val password: String,
    open val pinned: Boolean = false,
    open val extras: NetworkDriveExtras = NetworkDriveExtras(),
) : DiskBase(), NetworkAccess {
    override val menuPermission: DiskMenuPermission = DiskMenuPermission(
        paste = false,
        copy = false,
        move = false,
        delete = false,
        rename = false,
        setting = false,
        favorite = false,
        share = false,
        info = false,
    )

    private val client by lazy { NetworkClientFactory.create(this) }
    override val protocolId: String
        get() = buildProtocolId()

    private fun buildFileEntry(entry: NetworkFileEntry): FileSimpleInfo {
        val mineType = if (entry.isDirectory) "" else extensionFromName(entry.name)
        return FileSimpleInfo(
            name = entry.name,
            description = "",
            isDirectory = entry.isDirectory,
            isHidden = entry.isHidden,
            path = entry.path,
            mineType = mineType,
            size = entry.size,
            createdDate = entry.createdDate,
            updatedDate = entry.updatedDate,
            protocol = FileProtocol.Network,
            protocolId = protocolId,
        )
    }

    private fun extensionFromName(name: String): String {
        val dotIndex = name.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == name.length - 1) return ""
        return name.substring(dotIndex).lowercase()
    }

    private fun joinPath(parent: String, name: String): String {
        val normalizedParent = if (parent.isBlank()) pathSeparator else parent
        return if (normalizedParent.endsWith(pathSeparator)) {
            normalizedParent + name
        } else {
            normalizedParent + pathSeparator + name
        }
    }

    override suspend fun getList(
        path: String,
        requestId: String?,
        batchId: String?,
    ): Result<List<FileSimpleInfo>> {
        return client.list(path, requestId, batchId)
            .map { list -> list.map(::buildFileEntry) }
    }

    override fun traverse(
        path: String,
        requestId: String?,
        batchId: String?,
    ): Flow<Result<List<FileSimpleInfo>>> = flow {
        emit(getList(path, requestId, batchId))
    }

    override fun getRootPaths(): List<PathInfo> {
        return listOf(PathInfo(pathSeparator, 0L, 0L))
    }

    override fun getFile(path: String): Result<FileSimpleInfo> {
        val info = FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
            protocol = FileProtocol.Network,
            protocolId = protocolId,
        )
        return Result.success(info)
    }

    override suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> {
        return when {
            srcFileSimpleInfo.protocol == FileProtocol.Local &&
                    destFileSimpleInfo.protocol == FileProtocol.Network -> {
                if (!srcFileSimpleInfo.isDirectory) {
                    client.upload(
                        localPath = srcFileSimpleInfo.path,
                        remotePath = destFileSimpleInfo.path,
                        size = srcFileSimpleInfo.size,
                    )
                } else {
                    val localSeparator = PathUtils.getPathSeparator()
                    val srcRoot = if (srcFileSimpleInfo.path.endsWith(localSeparator)) {
                        srcFileSimpleInfo.path
                    } else {
                        srcFileSimpleInfo.path + localSeparator
                    }
                    client.createFolder(destFileSimpleInfo.path)
                    val entries = mutableListOf<FileSimpleInfo>()
                    PathUtils.traverse(srcFileSimpleInfo.path).collect { result ->
                        if (result.isSuccess) {
                            entries.addAll(result.getOrDefault(emptyList()))
                        }
                    }
                    val sorted = entries.sortedBy { item -> item.path.length }
                    for (entry in sorted) {
                        val relative = entry.path.removePrefix(srcRoot)
                        if (relative.isBlank()) continue
                        val remotePath = joinPath(
                            destFileSimpleInfo.path,
                            relative.replace(localSeparator, pathSeparator)
                        )
                        if (entry.isDirectory) {
                            client.createFolder(remotePath)
                        } else {
                            client.upload(entry.path, remotePath, entry.size)
                        }
                    }
                    Result.success(true)
                }
            }

            srcFileSimpleInfo.protocol == FileProtocol.Network &&
                    destFileSimpleInfo.protocol == FileProtocol.Local -> {
                if (!srcFileSimpleInfo.isDirectory) {
                    client.download(
                        remotePath = srcFileSimpleInfo.path,
                        localPath = destFileSimpleInfo.path,
                        size = srcFileSimpleInfo.size,
                    )
                } else {
                    val localSeparator = PathUtils.getPathSeparator()
                    val srcRoot = if (srcFileSimpleInfo.path.endsWith(pathSeparator)) {
                        srcFileSimpleInfo.path
                    } else {
                        srcFileSimpleInfo.path + pathSeparator
                    }
                    val destRoot = destFileSimpleInfo.path
                    FileUtils.createFolder(destRoot)
                    val collected = mutableListOf<NetworkFileEntry>()
                    suspend fun collectRecursive(path: String) {
                        val listResult = client.list(path)
                        val items = listResult.getOrDefault(emptyList())
                        for (entry in items) {
                            collected.add(entry)
                            if (entry.isDirectory) {
                                collectRecursive(entry.path)
                            }
                        }
                    }
                    collectRecursive(srcFileSimpleInfo.path)
                    val sorted = collected.sortedBy { item -> item.path.length }
                    for (entry in sorted) {
                        val relative = entry.path.removePrefix(srcRoot)
                        if (relative.isBlank()) continue
                        val localPath = if (destRoot.endsWith(localSeparator)) {
                            destRoot + relative.replace(pathSeparator, localSeparator)
                        } else {
                            destRoot + localSeparator + relative.replace(pathSeparator, localSeparator)
                        }
                        if (entry.isDirectory) {
                            FileUtils.createFolder(localPath)
                        } else {
                            client.download(entry.path, localPath, entry.size)
                        }
                    }
                    Result.success(true)
                }
            }

            else -> Result.failure(Exception("复制失败"))
        }
    }

    override suspend fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        val oldPath = joinPath(path, oldName)
        val newPath = joinPath(path, newName)
        return client.rename(oldPath, newPath)
    }

    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> {
        return client.delete(path, isDirectory)
    }

    override suspend fun createFolder(path: String, name: String): Result<Boolean> {
        return client.createFolder(joinPath(path, name))
    }

    override suspend fun createFile(path: String, name: String): Result<Boolean> {
        return client.createFile(joinPath(path, name))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Network) return false
        return name == other.name &&
                pathSeparator == other.pathSeparator &&
            protocol == other.protocol &&
            host == other.host &&
            username == other.username &&
            password == other.password &&
            pinned == other.pinned &&
            extras == other.extras
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + pathSeparator.hashCode()
        result = 31 * result + protocol.hashCode()
        result = 31 * result + host.hashCode()
        result = 31 * result + username.hashCode()
        result = 31 * result + password.hashCode()
        result = 31 * result + pinned.hashCode()
        result = 31 * result + extras.hashCode()
        return result
    }

    override fun toString(): String {
        return "Network(name=$name, pathSeparator=$pathSeparator, protocol=$protocol, host=$host, username=$username, password=$password, pinned=$pinned, extras=$extras)"
    }
}

fun Network.buildProtocolId(): String {
    val shareSegment = if (protocol == NetworkProtocol.SMB.name && extras.smb.share.isNotBlank()) {
        ":${extras.smb.share}"
    } else {
        ""
    }
    return "network:$protocol:$host:$username$shareSegment"
}
