package app.filemanager.utils

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.toFileSimpleInfo
import io.github.aakira.napier.Napier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.File.separator
import java.nio.file.FileSystems
import java.nio.file.Files

actual object PathUtils {
    // 获取目录下所有文件和文件夹
    actual fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> {
        if (path.isEmpty()) return Result.failure(AuthorityException("目录错误"))
        val file = File(path)
        if (!file.exists()) return Result.failure(AuthorityException("该目录并不存在"))
        if (!file.canRead()) return Result.failure(AuthorityException("没有权限"))

        val listFiles = file.listFiles() ?: run {
            Napier.w { "getFileAndFolder listFiles=null: path=$path, isDirectory=${file.isDirectory}, exists=${file.exists()}, canRead=${file.canRead()}" }
            return Result.failure(EmptyDataException())
        }
        if (listFiles.isEmpty()) {
            Napier.w { "getFileAndFolder empty directory returns EmptyDataException: path=$path" }
            return Result.failure(EmptyDataException())
        }

        return Result.success(listFiles.mapNotNull { file ->
            try {
                file.toFileSimpleInfo().getOrNull()
            } catch (e: Exception) {
                null
            }
        })
    }

    // 获取用户目录
    actual fun getAppPath(): String = System.getProperty("user.dir")

    // 获取用户目录
    actual fun getHomePath(): String = System.getProperty("user.home")

    // 获取缓存目录
    actual fun getCachePath(): String = System.getProperty("java.io.tmpdir")

    // 获取路径分隔符
    actual fun getPathSeparator(): String = separator

    // 获取根目录
    actual fun getRootPaths(): Result<List<PathInfo>> {
        return try {
            val rootCandidates = linkedMapOf<String, FileStoreInfo>()

            File.listRoots()?.forEach { item ->  item.tryAddAsRoot(rootCandidates) }

            discoverMountedRoots().forEach { item ->  item.tryAddAsRoot(rootCandidates) }

            FileSystems.getDefault().rootDirectories.forEach { rootPath ->
                runCatching {
                    if (Files.isDirectory(rootPath) && Files.isReadable(rootPath)) {
                        val file = rootPath.toFile()
                        val store = runCatching { Files.getFileStore(rootPath) }.getOrNull()
                        file.tryAddAsRoot(rootCandidates, store)
                    }
                }
            }

            if (rootCandidates.isEmpty()) {
                val home = System.getProperty("user.home")
                val fallback = File(home)
                val total = fallback.totalSpace
                val free = fallback.freeSpace
                rootCandidates[home] = FileStoreInfo(home, total, free)
            }

            Result.success(rootCandidates.values.map { info ->
                PathInfo(info.path, info.totalSpace, info.freeSpace)
            })
        } catch (e: SecurityException) {
            Result.failure(AuthorityException("没有权限访问目录"))
        } catch (e: Exception) {
            Result.failure(Exception("无法获取根目录：${e.message ?: "未知错误"}"))
        }
    }

    // 遍历目录
    actual fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> = flow {
        if (path.isEmpty()) {
            emit(Result.failure(AuthorityException("路径错误")))
            return@flow
        }

        val directory = File(path)
        if (!directory.exists()) {
            emit(Result.failure(AuthorityException("该目录并不存在")))
            return@flow
        }

        if (!directory.canRead()) {
            emit(Result.failure(AuthorityException("没有权限读取该目录")))
            return@flow
        }

        try {
            if (directory.isDirectory) {
                val files = directory.listFiles() ?: run {
                    Napier.w { "traverse listFiles=null: path=$path, isDirectory=${directory.isDirectory}, exists=${directory.exists()}, canRead=${directory.canRead()}" }
                    throw EmptyDataException()
                }
                val fileList = mutableListOf<FileSimpleInfo>()

                for (file in files) {
                    try {
                        fileList.add(file.toFileSimpleInfo().getOrNull()!!)
                    } catch (e: Exception) {
                        Napier.e { "文件处理失败：${e.message}" }
                    }
                }

                emit(Result.success(fileList))

                for (file in files) {
                    if (file.isDirectory) {
                        traverse(file.path).collect { result ->
                            emit(result)
                        }
                    }
                }
            } else {
                emit(Result.success(listOf(directory.toFileSimpleInfo().getOrNull()!!)))
            }
        } catch (e: SecurityException) {
            emit(Result.failure(AuthorityException("没有权限访问目录")))
        } catch (e: Exception) {
            emit(Result.failure(Exception("未知错误：${e.message}")))
        }
    }.flowOn(Dispatchers.IO)

    actual fun exists(path: String): Boolean {
        return File(path).exists()
    }

    actual fun createDirectoryIfNotExists(path: String) {
        val dir = File(path)
        if (!dir.exists()) {
            if (!dir.mkdirs() && !dir.exists()) {
                throw Exception("创建目录失败")
            }
        }
    }

    actual fun deleteDirectory(path: String) {
        val dir = File(path)
        if (dir.exists()) {
            if (!dir.deleteRecursively() && dir.exists()) {
                throw Exception("删除目录失败")
            }
        }
    }
}
