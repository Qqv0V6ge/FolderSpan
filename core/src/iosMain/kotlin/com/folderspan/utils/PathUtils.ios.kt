@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.folderspan.utils

import strings.AppStrings

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import platform.Foundation.*
import platform.posix.closedir
import platform.posix.opendir
import platform.posix.readdir

actual object PathUtils {
    private val fileManager = NSFileManager.defaultManager
    private const val OPEN_IN_PLACE_ROOT = "open://"

    actual fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> {
        val normalizedPath = path.trim()
        if (normalizedPath == OPEN_IN_PLACE_ROOT) {
            val registeredPaths = IosSecurityScopeStore.registeredPaths().asReversed()
            if (registeredPaths.size > IOS_DIRECTORY_ENTRY_LIMIT) {
                return Result.failure(AuthorityException("目录条目数量超过本机处理上限"))
            }
            val files = registeredPaths.mapNotNull { registeredPath ->
                FileUtils.getFile(registeredPath).getOrNull()
            }
            return if (files.isEmpty()) {
                Result.failure(EmptyDataException())
            } else {
                Result.success(files)
            }
        }
        if (normalizedPath.isEmpty()) return Result.failure(AuthorityException("目录错误"))

        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            runCatching {
                memScoped {
                    val isDir = alloc<BooleanVar>()
                    val exists = fileManager.fileExistsAtPath(normalizedPath, isDir.ptr)
                    if (!exists || !isDir.value) {
                        throw AuthorityException("该目录并不存在")
                    }
                    if (!fileManager.isReadableFileAtPath(normalizedPath)) throw AuthorityException("没有权限")
                    val directory = opendir(normalizedPath)
                        ?: throw AuthorityException(AppStrings.ui_failed_read_directory)
                    val files = mutableListOf<FileSimpleInfo>()
                    var admittedEntries = 0
                    try {
                        while (true) {
                            val entry = readdir(directory) ?: break
                            val fileName = entry.pointed.d_name.toKString().trim()
                            if (fileName.isEmpty() || fileName == "." || fileName == "..") continue
                            admittedEntries += 1
                            if (admittedEntries > IOS_DIRECTORY_ENTRY_LIMIT) {
                                throw AuthorityException("目录条目数量超过本机处理上限")
                            }
                            val fullPath = if (normalizedPath.endsWith("/")) {
                                "$normalizedPath$fileName"
                            } else {
                                "$normalizedPath/$fileName"
                            }
                            FileUtils.getFile(fullPath).getOrNull()?.let(files::add)
                        }
                    } finally {
                        closedir(directory)
                    }
                    files
                }
            }.fold(
                onSuccess = { Result.success(it) },
                onFailure = { Result.failure(mapPathError(it)) }
            )
        }
    }

    actual fun getAppPath(): String = NSHomeDirectory()

    actual fun getHomePath(): String = NSHomeDirectory()

    actual fun getCachePath(): String = NSTemporaryDirectory()

    actual fun getPathSeparator(): String = "/"

    actual fun getRootPaths(): Result<List<PathInfo>> {
        val home = getHomePath()
        val total = getFileSystemAttribute(home, NSFileSystemSize)
        val free = getFileSystemAttribute(home, NSFileSystemFreeSize)
        val roots = mutableListOf(PathInfo(home, total, free))
        if (IosSecurityScopeStore.hasRegisteredPaths()) {
            roots.add(PathInfo(OPEN_IN_PLACE_ROOT, 0, 0))
        }
        return Result.success(roots)
    }

    actual fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> = flow {
        suspend fun walk(current: String) {
            val result = getFileAndFolder(current)
            emit(result)
            val children = result.getOrNull().orEmpty().filter { item -> item.isDirectory }
            for ((_, _, _, _, path1) in children) {
                walk(path1)
            }
        }
        walk(path)
    }.flowOn(Dispatchers.Default)

    actual fun exists(path: String): Boolean {
        val normalizedPath = path.trim()
        return normalizedPath == OPEN_IN_PLACE_ROOT || fileManager.fileExistsAtPath(normalizedPath)
    }

    actual fun createDirectoryIfNotExists(path: String) {
        val normalizedPath = path.trim()
        if (normalizedPath == OPEN_IN_PLACE_ROOT) return
        if (normalizedPath.isEmpty()) throw AuthorityException("目录错误")
        IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (fileManager.fileExistsAtPath(normalizedPath)) return@withSecurityScopeIfNeeded
            memScoped {
                val error = alloc<ObjCObjectVar<NSError?>>()
                val created = fileManager.createDirectoryAtPath(
                    normalizedPath,
                    true,
                    attributes = null,
                    error = error.ptr
                )
                if (!created) throw mapFoundationError(error.value, AppStrings.ui_failed_create_directory)
            }
        }
    }

    actual fun deleteDirectory(path: String) {
        val normalizedPath = path.trim()
        if (normalizedPath == OPEN_IN_PLACE_ROOT) return
        if (normalizedPath.isEmpty()) throw AuthorityException("目录错误")
        IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            if (!fileManager.fileExistsAtPath(normalizedPath)) return@withSecurityScopeIfNeeded
            memScoped {
                val error = alloc<ObjCObjectVar<NSError?>>()
                val removed = fileManager.removeItemAtPath(normalizedPath, error.ptr)
                if (!removed) throw mapFoundationError(error.value, AppStrings.ui_failed_delete_directory)
            }
        }
    }

    private fun mapFoundationError(error: NSError?, fallbackMessage: String): Throwable {
        val message = error?.localizedDescription?.takeIf { it.isNotBlank() } ?: fallbackMessage
        return if (
            message.contains("permission denied", ignoreCase = true) ||
            message.contains("operation not permitted", ignoreCase = true) ||
            message.contains("access denied", ignoreCase = true)
        ) {
            AuthorityException("没有权限")
        } else {
            Exception(message)
        }
    }

    private fun mapPathError(throwable: Throwable): Throwable {
        if (throwable is AuthorityException || throwable is EmptyDataException) return throwable
        val message = throwable.message.orEmpty()
        return when {
            message.contains("permission denied", ignoreCase = true) ||
                message.contains("operation not permitted", ignoreCase = true) ||
                message.contains("access denied", ignoreCase = true) -> AuthorityException("没有权限")

            throwable is Exception -> throwable
            else -> Exception(message.ifEmpty { "路径操作失败" })
        }
    }

    private fun getFileSystemAttribute(path: String, key: String?): Long {
        val resolvedKey = key ?: return 0L
        val attributes = fileManager.attributesOfFileSystemForPath(path, error = null) ?: return 0L
        val value = attributes[resolvedKey] as? NSNumber
        return value?.longLongValue ?: 0L
    }
}

private const val IOS_DIRECTORY_ENTRY_LIMIT = 100_000
