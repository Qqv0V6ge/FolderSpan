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
        val combined = localResult.getOrDefault(emptyList()).toMutableList()
        val seen = combined.mapTo(mutableSetOf()) { item ->  item.path }

        val shizukuClient = ShizukuManager.ensureClient()
        shizukuClient?.let { client ->
            val rootPath = "/"
            if (seen.add(rootPath)) {
                val total = client.totalSpace(rootPath).getOrDefault(0L)
                val free = client.freeSpace(rootPath).getOrDefault(0L)
                combined.add(PathInfo(rootPath, total, free))
            }
        }

        return if (combined.isNotEmpty()) {
            Result.success(combined)
        } else {
            if (shizukuClient != null) {
                val rootPath = "/"
                val total = shizukuClient.totalSpace(rootPath).getOrDefault(0L)
                val free = shizukuClient.freeSpace(rootPath).getOrDefault(0L)
                Result.success(listOf(PathInfo(rootPath, total, free)))
            } else {
                localResult
            }
        }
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
            dir.mkdirs()
        } catch (t: Throwable) {
            if (!t.isPermissionError()) throw t
            ShizukuManager.withClient { client -> client.createDirectory(path) }
                .getOrElse { item ->  throw item }
        }
    }

    actual fun deleteDirectory(path: String) {
        val dir = File(path)
        if (!dir.exists()) return
        try {
            dir.deleteRecursively()
        } catch (t: Throwable) {
            if (!t.isPermissionError()) throw t
            ShizukuManager.withClient { client -> client.deleteDirectory(path) }
                .getOrElse { item ->  throw item }
        }
    }
}
