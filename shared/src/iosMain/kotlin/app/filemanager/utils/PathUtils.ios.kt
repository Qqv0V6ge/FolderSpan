@file:OptIn(ExperimentalForeignApi::class)

package app.filemanager.utils

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.value
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSFileSystemSize
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

actual object PathUtils {
    private val fileManager = NSFileManager.defaultManager
    private const val OPEN_IN_PLACE_ROOT = "open://"

    actual fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> {
        val normalizedPath = path.trim()
        if (normalizedPath == OPEN_IN_PLACE_ROOT) {
            val registeredPaths = IosSecurityScopeStore.registeredPaths().asReversed()
            val files = registeredPaths.mapNotNull { registeredPath ->
                FileUtils.getFile(registeredPath).getOrNull()
            }
            return Result.success(files)
        }

        return IosSecurityScopeStore.withSecurityScopeIfNeeded(normalizedPath) {
            runCatching {
                memScoped {
                    val isDir = alloc<BooleanVar>()
                    val exists = fileManager.fileExistsAtPath(normalizedPath, isDir.ptr)
                    if (!exists || !isDir.value) {
                        throw Exception("Directory not found")
                    }
                    val contents = fileManager.contentsOfDirectoryAtPath(normalizedPath, error = null) ?: emptyList<Any?>()
                    contents.mapNotNull { name ->
                        val fileName = name?.toString()?.trim().orEmpty()
                        if (fileName.isEmpty()) return@mapNotNull null
                        val fullPath = if (normalizedPath.endsWith("/")) "$normalizedPath$fileName" else "$normalizedPath/$fileName"
                        FileUtils.getFile(fullPath).getOrNull()
                    }
                }
            }
        }
    }

    actual fun getAppPath(): String = NSHomeDirectory()

    actual fun getHomePath(): String = directoryPath(NSDocumentDirectory) ?: NSHomeDirectory()

    actual fun getCachePath(): String = directoryPath(NSCachesDirectory) ?: NSHomeDirectory()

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
            val children = result.getOrNull().orEmpty().filter { item ->  item.isDirectory }
            for (child in children) {
                walk(child.path)
            }
        }
        walk(path)
    }.flowOn(Dispatchers.Default)

    actual fun exists(path: String): Boolean {
        val normalizedPath = path.trim()
        if (normalizedPath == OPEN_IN_PLACE_ROOT) return true
        return fileManager.fileExistsAtPath(path)
    }

    actual fun createDirectoryIfNotExists(path: String) {
        if (path.trim() == OPEN_IN_PLACE_ROOT) return
        if (fileManager.fileExistsAtPath(path)) return
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            fileManager.createDirectoryAtPath(path, true, attributes = null, error = error.ptr)
        }
    }

    actual fun deleteDirectory(path: String) {
        if (path.trim() == OPEN_IN_PLACE_ROOT) return
        if (!fileManager.fileExistsAtPath(path)) return
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            fileManager.removeItemAtPath(path, error.ptr)
        }
    }

    private fun directoryPath(directory: platform.Foundation.NSSearchPathDirectory): String? {
        val paths = NSSearchPathForDirectoriesInDomains(directory, NSUserDomainMask, true)
        return paths.firstOrNull()?.toString()
    }

    private fun getFileSystemAttribute(path: String, key: String?): Long {
        val resolvedKey = key ?: return 0L
        val attributes = fileManager.attributesOfFileSystemForPath(path, error = null) ?: return 0L
        val value = attributes[resolvedKey] as? platform.Foundation.NSNumber
        return value?.longLongValue ?: 0L
    }
}
