package app.filemanager.utils

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import kotlinx.coroutines.flow.Flow

/**
 * 路径工具类，用于处理路径和目录操作的多平台实现。
 */
expect object PathUtils {
    /**
     * 获取指定路径下的所有文件和文件夹。
     *
     * @param path 目录路径。
     * @return 包含文件列表的 Result，如果失败返回错误信息。
     */
    fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>>

    /**
     * 获取应用程序当前工作目录。
     *
     * @return 应用程序目录路径。
     */
    fun getAppPath(): String

    /**
     * 获取用户主目录。
     *
     * @return 用户主目录路径。
     */
    fun getHomePath(): String

    /**
     * 获取系统缓存目录。
     *
     * @return 缓存目录路径。
     */
    fun getCachePath(): String

    /**
     * 获取当前系统的路径分隔符。
     *
     * @return 路径分隔符（例如：Unix 系统为 "/"，Windows 系统为 "\"）。
     */
    fun getPathSeparator(): String

    /**
     * 获取系统的所有根路径。
     *
     * @return 包含根路径列表的 Result，每个根路径包含路径、总空间和可用空间信息。
     */
    fun getRootPaths(): Result<List<PathInfo>>

    /**
     * 递归遍历指定路径下的所有文件和文件夹。
     *
     * @param path 要遍历的目录路径。
     * @return Flow，发射每个子目录的文件列表。
     */
    fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>>

    /**
     * 检查文件或目录是否存在。
     *
     * @param path 文件或目录路径。
     * @return 如果存在返回 true，否则返回 false。
     */
    fun exists(path: String): Boolean

    /**
     * 如果目录不存在则创建目录。
     *
     * @param path 目录路径。
     */
    fun createDirectoryIfNotExists(path: String)

    /**
     * 删除目录及其所有内容。
     *
     * @param path 目录路径。
     */
    fun deleteDirectory(path: String)
}
