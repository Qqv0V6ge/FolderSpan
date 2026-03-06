package app.filemanager.utils

import android.os.Environment
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.androidContext
import app.filemanager.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.File.separator

actual object PathUtils {

    actual fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> = withShizukuFallback(
        primary = { localGetFileAndFolder(path) },
        fallback = { client -> client.list(path) }
    )

    actual fun getAppPath(): String = androidContext().filesDir.absolutePath

    actual fun getHomePath(): String = Environment.getExternalStorageDirectory().absolutePath

    actual fun getCachePath(): String = androidContext().cacheDir.absolutePath

    actual fun getPathSeparator(): String = separator

    actual fun getRootPaths(): Result<List<PathInfo>> {
        val localResult = localGetRootPaths()
        val pathInfoMap = linkedMapOf<String, PathInfo>()
        localResult.getOrDefault(emptyList()).forEach { item ->
            pathInfoMap[item.path] = item
        }

        val localRootPathInfo = resolveSystemRootPathInfo()
        pathInfoMap.putIfAbsent(SYSTEM_ROOT_PATH, localRootPathInfo)

        val shizukuClient = ShizukuManager.ensureClient()
        shizukuClient?.let { client ->
            val currentRoot = pathInfoMap[SYSTEM_ROOT_PATH] ?: localRootPathInfo
            val total = client.totalSpace(SYSTEM_ROOT_PATH).getOrDefault(currentRoot.totalSpace)
            val free = client.freeSpace(SYSTEM_ROOT_PATH).getOrDefault(currentRoot.freeSpace)
            pathInfoMap[SYSTEM_ROOT_PATH] = PathInfo(SYSTEM_ROOT_PATH, total, free)
        }

        return Result.success(pathInfoMap.values.toList())
    }

    actual fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> = flow {
        val localResult = runCatching {
            traverseLocally(path, this)
        }
        val error = localResult.exceptionOrNull()
        if (error != null) {
            if (!error.isPermissionError()) {
                emit(Result.failure(error))
                return@flow
            }
            val client = ShizukuManager.ensureClient()
            if (client == null) {
                emit(Result.failure(error))
                return@flow
            }
            traverseWithShizuku(path, client, this)
        }
    }.flowOn(Dispatchers.IO)

    actual fun exists(path: String): Boolean {
        return try {
            File(path).exists()
        } catch (t: Throwable) {
            if (!t.isPermissionError()) throw t
            ShizukuManager.withClient { client -> client.exists(path) }.getOrElse { false }
        }
    }

    actual fun createDirectoryIfNotExists(path: String) {
        val dir = File(path)
        if (dir.exists()) return
        try {
            if (dir.mkdirs() || dir.exists()) return
            val created = ShizukuManager.withClient { client -> client.createDirectory(path) }
                .getOrElse { item -> throw item }
            if (!created) throw Exception("创建目录失败")
        } catch (t: Throwable) {
            if (!t.isPermissionError()) throw t
            val created = ShizukuManager.withClient { client -> client.createDirectory(path) }
                .getOrElse { item -> throw item }
            if (!created) throw Exception("创建目录失败")
        }
    }

    actual fun deleteDirectory(path: String) {
        val dir = File(path)
        if (!dir.exists()) return
        try {
            if (dir.deleteRecursively() || !dir.exists()) return
            val deleted = ShizukuManager.withClient { client -> client.deleteDirectory(path) }
                .getOrElse { item -> throw item }
            if (!deleted) throw Exception("删除目录失败")
        } catch (t: Throwable) {
            if (!t.isPermissionError()) throw t
            val deleted = ShizukuManager.withClient { client -> client.deleteDirectory(path) }
                .getOrElse { item -> throw item }
            if (!deleted) throw Exception("删除目录失败")
        }
    }
}
