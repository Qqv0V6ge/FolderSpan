package app.filemanager.utils

import android.os.Environment
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.androidContext
import app.filemanager.exception.AuthorityException
import app.filemanager.privileged.PrivilegedFileAccess
import app.filemanager.privileged.PrivilegedFileBackends
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.File.separator

actual object PathUtils {

    actual fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> = withPrivilegedFallback(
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

        PrivilegedFileAccess.withFallback(
            primary = { Result.failure(AuthorityException("没有权限读取空间信息")) },
            operation = { client ->
                val currentRoot = pathInfoMap[SYSTEM_ROOT_PATH] ?: localRootPathInfo
                val total = client.totalSpace(SYSTEM_ROOT_PATH).getOrDefault(currentRoot.totalSpace)
                val free = client.freeSpace(SYSTEM_ROOT_PATH).getOrDefault(currentRoot.freeSpace)
                Result.success(PathInfo(SYSTEM_ROOT_PATH, total, free))
            }
        ).getOrNull()?.let { pathInfo ->
            val currentRoot = pathInfoMap[SYSTEM_ROOT_PATH] ?: localRootPathInfo
            pathInfoMap[SYSTEM_ROOT_PATH] = PathInfo(
                SYSTEM_ROOT_PATH,
                pathInfo.totalSpace.takeIf { item -> item > 0 } ?: currentRoot.totalSpace,
                pathInfo.freeSpace.takeIf { item -> item >= 0 } ?: currentRoot.freeSpace
            )
        }

        return Result.success(pathInfoMap.values.toList())
    }

    actual fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> = flow {
        PrivilegedFileBackends.beforeLocalIo()?.let { backend ->
            val client = backend.withClient { item -> Result.success(item) }.getOrNull()
            if (client == null) {
                emit(Result.failure(AuthorityException("Root 服务未就绪")))
                return@flow
            }
            traverseWithPrivilegedClient(path, client, this)
            return@flow
        }

        val localResult = runCatching {
            traverseLocally(path, this)
        }
        val error = localResult.exceptionOrNull()
        if (error != null) {
            if (!error.isPermissionError()) {
                emit(Result.failure(error))
                return@flow
            }
            val client = PrivilegedFileBackends.preferredAuthorized()
                ?.withClient { item -> Result.success(item) }
                ?.getOrNull()
            if (client == null) {
                emit(Result.failure(error))
                return@flow
            }
            traverseWithPrivilegedClient(path, client, this)
        }
    }.flowOn(Dispatchers.IO)

    actual fun exists(path: String): Boolean {
        return PrivilegedFileAccess.withFallback(
            primary = {
                runCatching { File(path).exists() }.fold(
                    onSuccess = { exists -> Result.success(exists) },
                    onFailure = { error -> Result.failure(error) }
                )
            },
            operation = { client -> client.exists(path) }
        ).getOrElse { false }
    }

    actual fun createDirectoryIfNotExists(path: String) {
        PrivilegedFileBackends.beforeLocalIo()?.let { backend ->
            val created = backend.withClient { client -> client.createDirectory(path) }
                .getOrElse { item -> throw item }
            if (!created) throw Exception("创建目录失败")
            return
        }

        val dir = File(path)
        if (dir.exists()) return
        try {
            if (dir.mkdirs() || dir.exists()) return
            val created = PrivilegedFileAccess.withFallback(
                primary = { Result.failure(AuthorityException("没有权限创建目录")) },
                operation = { client -> client.createDirectory(path) }
            )
                .getOrElse { item -> throw item }
            if (!created) throw Exception("创建目录失败")
        } catch (t: Throwable) {
            if (!t.isPermissionError()) throw t
            val created = PrivilegedFileAccess.withFallback(
                primary = { Result.failure(t) },
                operation = { client -> client.createDirectory(path) }
            )
                .getOrElse { item -> throw item }
            if (!created) throw Exception("创建目录失败")
        }
    }

    actual fun deleteDirectory(path: String) {
        PrivilegedFileBackends.beforeLocalIo()?.let { backend ->
            val deleted = backend.withClient { client -> client.deleteDirectory(path) }
                .getOrElse { item -> throw item }
            if (!deleted) throw Exception("删除目录失败")
            return
        }

        val dir = File(path)
        if (!dir.exists()) return
        try {
            if (dir.deleteRecursively() || !dir.exists()) return
            val deleted = PrivilegedFileAccess.withFallback(
                primary = { Result.failure(AuthorityException("没有权限删除目录")) },
                operation = { client -> client.deleteDirectory(path) }
            )
                .getOrElse { item -> throw item }
            if (!deleted) throw Exception("删除目录失败")
        } catch (t: Throwable) {
            if (!t.isPermissionError()) throw t
            val deleted = PrivilegedFileAccess.withFallback(
                primary = { Result.failure(t) },
                operation = { client -> client.deleteDirectory(path) }
            )
                .getOrElse { item -> throw item }
            if (!deleted) throw Exception("删除目录失败")
        }
    }
}
