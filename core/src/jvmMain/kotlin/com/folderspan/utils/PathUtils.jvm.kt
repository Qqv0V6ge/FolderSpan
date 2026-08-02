package com.folderspan.utils

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.extensions.toFileSimpleInfo
import io.github.aakira.napier.Napier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.File.separator
import java.nio.file.FileSystems
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.util.ArrayDeque

private val applicationPrivateCachePath: String by lazy {
    resolveApplicationPrivateCachePath().toString()
}

actual object PathUtils {
    // 获取目录下所有文件和文件夹
    actual fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> {
        if (path.isEmpty()) return Result.failure(AuthorityException("目录错误"))
        val file = File(path)
        if (!file.exists()) return Result.failure(AuthorityException("该目录并不存在"))
        if (!file.canRead()) return Result.failure(AuthorityException("没有权限"))

        return runCatching {
            val entries = ArrayList<FileSimpleInfo>()
            Files.newDirectoryStream(file.toPath()).use { directoryStream ->
                for (entry in directoryStream) {
                    if (entries.size >= LOCAL_DIRECTORY_ENTRY_LIMIT) {
                        throw SecurityBoundaryException(
                            code = "LOCAL_DIRECTORY_ENTRY_LIMIT",
                            message = "目录条目数量超过本机处理上限",
                        )
                    }
                    runCatching { entry.toFile().toFileSimpleInfo().getOrNull() }
                        .getOrNull()
                        ?.let(entries::add)
                }
            }
            entries
        }.recoverCatching { error ->
            if (error is SecurityBoundaryException) throw error
            Napier.w { "getFileAndFolder failed: path=$path, msg=${error.message}" }
            throw if (file.isDirectory) error else EmptyDataException()
        }
    }

    // 获取用户目录
    actual fun getAppPath(): String = System.getProperty("user.dir")

    // 获取用户目录
    actual fun getHomePath(): String = System.getProperty("user.home")

    // 获取应用私有缓存目录
    actual fun getCachePath(): String = applicationPrivateCachePath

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

        val root = File(path).toPath().toAbsolutePath().normalize()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            emit(Result.failure(AuthorityException("该目录并不存在")))
            return@flow
        }

        if (!Files.isReadable(root)) {
            emit(Result.failure(AuthorityException("没有权限读取该目录")))
            return@flow
        }

        try {
            val rootAttributes = Files.readAttributes(
                root,
                BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS,
            )
            if (rootAttributes.isSymbolicLink) {
                throw SecurityBoundaryException("LOCAL_TRAVERSAL_SYMLINK", "遍历根目录不能是符号链接")
            }
            if (!rootAttributes.isDirectory) {
                emit(Result.success(listOf(root.toFile().toFileSimpleInfo().getOrThrow())))
                return@flow
            }

            val budget = NetworkSecurityDefaults.traversal
            val startedAtNanos = System.nanoTime()
            val pending = ArrayDeque<Pair<Path, Int>>()
            val visited = mutableSetOf<String>()
            var totalEntries = 0
            var totalPathBytes = 0L
            pending.add(root to 0)

            while (pending.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                if ((System.nanoTime() - startedAtNanos) / 1_000_000L > budget.maxDurationMs) {
                    throw SecurityBoundaryException("LOCAL_TRAVERSAL_DURATION", "本机目录遍历超过时限")
                }
                val (directory, depth) = pending.removeFirst()
                if (depth > budget.maxDepth) {
                    throw SecurityBoundaryException("LOCAL_TRAVERSAL_DEPTH", "本机目录遍历深度超过上限")
                }
                val directoryAttributes = Files.readAttributes(
                    directory,
                    BasicFileAttributes::class.java,
                    LinkOption.NOFOLLOW_LINKS,
                )
                if (directoryAttributes.isSymbolicLink || !directoryAttributes.isDirectory) continue
                val identity = directoryAttributes.fileKey()?.toString() ?: directory.toString()
                if (!visited.add(identity)) continue
                if (visited.size > budget.maxVisitedIdentities) {
                    throw SecurityBoundaryException("LOCAL_TRAVERSAL_VISITED", "本机目录遍历状态超过上限")
                }

                val entries = ArrayList<FileSimpleInfo>()
                Files.newDirectoryStream(directory).use { stream ->
                    for (entry in stream) {
                        currentCoroutineContext().ensureActive()
                        val normalized = entry.toAbsolutePath().normalize()
                        val entryAttributes = Files.readAttributes(
                            normalized,
                            BasicFileAttributes::class.java,
                            LinkOption.NOFOLLOW_LINKS,
                        )
                        totalEntries += 1
                        totalPathBytes += normalized.toString().encodeToByteArray().size
                        if (totalEntries > budget.maxEntries) {
                            throw SecurityBoundaryException("LOCAL_TRAVERSAL_ENTRIES", "本机目录条目超过上限")
                        }
                        if (totalPathBytes > budget.maxAggregatePathBytes) {
                            throw SecurityBoundaryException("LOCAL_TRAVERSAL_PATH_BYTES", "本机目录路径数据超过上限")
                        }
                        runCatching { normalized.toFile().toFileSimpleInfo().getOrThrow() }
                            .onFailure { error -> Napier.e(error) { "文件处理失败：${error.message}" } }
                            .getOrNull()
                            ?.let(entries::add)
                        if (entryAttributes.isDirectory && !entryAttributes.isSymbolicLink) {
                            if (depth >= budget.maxDepth) {
                                throw SecurityBoundaryException("LOCAL_TRAVERSAL_DEPTH", "本机目录遍历深度超过上限")
                            }
                            pending.add(normalized to (depth + 1))
                        }
                    }
                }
                emit(Result.success(entries))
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
        val root = File(path).toPath()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }
}

private const val LOCAL_DIRECTORY_ENTRY_LIMIT = 100_000

private fun resolveApplicationPrivateCachePath(): Path {
    val home = File(System.getProperty("user.home")).toPath()
    val osName = System.getProperty("os.name").orEmpty().lowercase()
    val directory = when {
        osName.contains("mac") -> home.resolve("Library/Caches/FolderSpan")
        osName.contains("win") -> {
            val localAppData = System.getenv("LOCALAPPDATA")
                ?.takeIf { value -> File(value).isAbsolute }
                ?.let { value -> File(value).toPath() }
                ?: home.resolve("AppData/Local")
            localAppData.resolve("FolderSpan/Cache")
        }

        else -> {
            val xdgCacheHome = System.getenv("XDG_CACHE_HOME")
                ?.takeIf { value -> File(value).isAbsolute }
                ?.let { value -> File(value).toPath() }
                ?: home.resolve(".cache")
            xdgCacheHome.resolve("folderspan")
        }
    }.toAbsolutePath().normalize()

    if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(directory)) {
        throw SecurityException("Application cache path must not be a symbolic link")
    }
    Files.createDirectories(directory)
    if (Files.isSymbolicLink(directory)) {
        throw SecurityException("Application cache path must not be a symbolic link")
    }
    if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
        Files.setPosixFilePermissions(
            directory,
            setOf(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE,
            ),
        )
    }
    return directory
}
