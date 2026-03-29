package app.filemanager.data.main.device

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.DiskMenuPermission
import app.filemanager.service.data.ListRequest
import app.filemanager.service.data.RenameInfo
import app.filemanager.service.bookmark.DeviceBookmarkClient
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.path.DevicePathClient
import app.filemanager.ui.state.file.DrawerBookmark
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.Task
import app.filemanager.utils.LogKit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

@Serializable
enum class DeviceType(type: String) {
    Android("Android"),
    IOS("IOS"),
    JVM("JVM"),
    JS("JS")
}

/**
 * 设备连接类型的枚举类，用于表示设备的连接状态。
 * @param type 设备连接类型的字符串标识。
 */
@Serializable
enum class DeviceConnectType(type: String) {
    /**
     * 表示设备连接的自动连接类型。
     *
     * AUTO_CONNECT 枚举值用于指示设备可以自动连接，无需进一步用户交互。
     */
    AUTO_CONNECT("AUTO_CONNECT"),

    /**
     * 表示设备连接状态为永久禁止连接。
     *
     * 用于指代设备被明确禁止连接到当前系统的状态。
     * 一旦设置为此状态,设备将不会再请求或尝试建立连接。
     */
    PERMANENTLY_BANNED("PERMANENTLY_BANNED"),

    /**
     * 表示设备连接已被批准的状态。
     */
    APPROVED("APPROVED"),

    /**
     * 表示设备连接已被拒绝的状态。
     *
     * REJECTED 枚举值用于指代设备的连接请求已经被明确拒绝。
     * 设备在此状态下不能建立连接，可能需要用户执行额外操作以更改状态。
     */
    REJECTED("REJECTED"),

    /**
     * 表示设备连接处于等待状态。
     *
     * WAITING 枚举值用于指代设备当前正在等待连接的状态。
     */
    WAITING("WAITING")
}

/**
 * 表示设备类别的枚举类。
 *
 * 该枚举类用于区分设备是客户端类型还是服务器类型。
 */
enum class DeviceCategory(type: String) {
    /**
     * 代表设备类别中的客户端类型。
     * CLIENT 表明该设备是客户端设备。
     * 枚举常量用来区分不同的设备类型。
     */
    CLIENT("CLIENT"),

    /**
     * 表示设备类别中的服务器类型。
     * SERVER 是设备类别的枚举常量之一，代表服务器设备。
     */
    SERVER("SERVER")
}

data class Device(
    val id: String,
    override val name: String,
    override val pathSeparator: String,
    val host: MutableMap<String, HttpRouteClientManager>,
    val type: DeviceType,
    val token: String,
    val pathClient: DevicePathClient? = null,
    val bookmarkClient: DeviceBookmarkClient? = null,
) : DiskBase(), KoinComponent {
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

    private val fileState: FileState by inject()
    private val deviceState: DeviceState by inject()

    private fun getConnect(): HttpRouteClientManager {
        return host.values.firstOrNull() ?: throw IllegalStateException("当前设备未建立 HTTP 连接")
    }

    val paths: PathOperations = PathOperations()
    val bookmarks: BookmarkOperations = BookmarkOperations()
    val files: FileOperations = FileOperations()

    inner class PathOperations {
        private fun getPathClient(): DevicePathClient {
            return pathClient ?: getConnect().pathRouteClient
        }

        suspend fun getRootPaths(): Result<List<PathInfo>> {
            return try {
                getPathClient().getRootPaths()
            } catch (e: Exception) {
                LogKit.e("设备获取根目录失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun getList(
            path: String,
            requestId: String? = null,
            batchId: String? = null,
        ): Result<List<FileSimpleInfo>> {
            return try {
                getPathClient().listPath(
                    request = ListRequest(path),
                    requestId = requestId,
                    batchId = batchId,
                )
            } catch (e: Exception) {
                LogKit.e("设备获取文件列表失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> {
            return try {
                getPathClient().traversePath(path)
            } catch (e: Exception) {
                LogKit.e("设备遍历路径失败: ${e.message}", e)
                flowOf(Result.failure(e))
            }
        }

        suspend fun exists(path: String): Result<Boolean> {
            return try {
                getPathClient().exists(path)
            } catch (e: Exception) {
                LogKit.e("设备检查路径存在失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun createDirectory(path: String): Result<Boolean> {
            return try {
                getPathClient().createDirectory(path)
            } catch (e: Exception) {
                LogKit.e("设备创建目录失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun deleteDirectory(path: String): Result<Boolean> {
            return try {
                getPathClient().deleteDirectory(path)
            } catch (e: Exception) {
                LogKit.e("设备删除目录失败: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    inner class BookmarkOperations {
        private fun getBookmarkClient(): DeviceBookmarkClient {
            return bookmarkClient ?: getConnect().bookmarkRouteClient
        }

        suspend fun get(): Result<List<DrawerBookmark>> {
            return try {
                getBookmarkClient().getBookmarks()
            } catch (e: Exception) {
                LogKit.e("设备获取书签失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun create(
            name: String,
            path: String,
            iconType: DrawerBookmarkType,
            iconPath: String = ""
        ): Result<Boolean> {
            try {
                return getBookmarkClient().createBookmark(name, path, iconType, iconPath)
            } catch (e: Exception) {
                LogKit.e("设备创建书签失败: ${e.message}", e)
                return Result.failure(e)
            }
        }

        suspend fun update(
            id: Long,
            name: String,
            path: String,
            iconType: DrawerBookmarkType,
            iconPath: String = "",
        ): Result<Boolean> {
            try {
                return getBookmarkClient().updateBookmark(id, name, path, iconType, iconPath)
            } catch (e: Exception) {
                LogKit.e("设备更新书签失败: ${e.message}", e)
                return Result.failure(e)
            }
        }

        suspend fun delete(id: Long): Result<Boolean> {
            try {
                return getBookmarkClient().deleteBookmark(id)
            } catch (e: Exception) {
                LogKit.e("设备删除书签失败: ${e.message}", e)
                return Result.failure(e)
            }
        }
    }

    inner class FileOperations {
        suspend fun rename(renameInfos: List<RenameInfo>): Result<List<Result<Boolean>>> {
            return try {
                getConnect().fileRouteClient.renames(renameInfos)
            } catch (e: Exception) {
                LogKit.e("设备重命名失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun createFolders(paths: List<String>): Result<List<Result<Boolean>>> {
            return try {
                getConnect().fileRouteClient.createFolders(paths)
            } catch (e: Exception) {
                LogKit.e("设备创建文件夹失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun createFiles(paths: List<String>): Result<List<Result<Boolean>>> {
            return try {
                getConnect().fileRouteClient.createFiles(paths)
            } catch (e: Exception) {
                LogKit.e("设备创建文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun delete(paths: List<String>): Result<List<Result<Boolean>>> {
            return try {
                getConnect().fileRouteClient.deletes(paths)
            } catch (e: Exception) {
                LogKit.e("设备删除文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun copyTo(
            task: Task,
            srcFileSimpleInfo: FileSimpleInfo,
            destFileSimpleInfo: FileSimpleInfo
        ): Result<Boolean> {
            return try {
                getConnect().pathRouteClient.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
            } catch (e: Exception) {
                LogKit.e("设备复制文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun get(path: String): Result<FileSimpleInfo> {
            return try {
                getConnect().fileRouteClient.getFileByPath(path)
            } catch (e: Exception) {
                LogKit.e("设备查询文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun getInfo(path: String): Result<FileInfo> {
            return try {
                getConnect().fileRouteClient.getFileInfoByPath(path)
            } catch (e: Exception) {
                LogKit.e("设备查询文件信息失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun readLines(path: String): Result<List<String>> {
            return try {
                getConnect().fileRouteClient.readFileLines(path)
            } catch (e: Exception) {
                LogKit.e("设备读取文件行失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun appendContent(path: String, content: String): Result<Boolean> {
            return try {
                getConnect().fileRouteClient.appendToFile(path, content)
            } catch (e: Exception) {
                LogKit.e("设备追加文件内容失败: ${e.message}", e)
                Result.failure(e)
            }
        }
    }
}
