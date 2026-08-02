package com.folderspan.utils

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import com.folderspan.androidContext
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.data.main.share.SYSTEM_SHARE_DESK_ID
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import com.folderspan.extensions.toFileSimpleInfo
import com.folderspan.privileged.PrivilegedFileClient
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import io.github.aakira.napier.Napier
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.FlowCollector
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.*
import kotlin.time.Clock

const val SYSTEM_ROOT_PATH = "/"

private fun Uri.isShareTopLevelEntry(): Boolean {
    if (scheme != "content") return true
    if (host != "bundle") return true
    val segments = pathSegments.filter { item -> item.isNotBlank() }
    return segments.size <= 1
}

fun String?.normalizeRootPath(): String {
    if (this.isNullOrBlank()) return ""
    val trimmed = trimEnd('/')
    return trimmed.ifEmpty { SYSTEM_ROOT_PATH }
}

fun File.extractVolumeRoot(): String {
    val abs = absolutePath
    val idx = abs.indexOf("/Android/")
    return if (idx > 0) abs.take(idx) else abs.normalizeRootPath()
}

fun StorageVolume.isMounted(): Boolean {
    val currentState = state
    return currentState == Environment.MEDIA_MOUNTED || currentState == Environment.MEDIA_MOUNTED_READ_ONLY
}

@SuppressLint("DiscouragedPrivateApi", "SoonBlockedPrivateApi")
fun StorageVolume.resolveDirectoryPath(): String? {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> directory?.absolutePath
        else -> runCatching {
            javaClass.getMethod("getPath").invoke(this) as? String
        }.getOrNull() ?: runCatching {
            javaClass.getDeclaredField("mPath").apply { isAccessible = true }.get(this) as? String
        }.getOrNull()
    }?.normalizeRootPath()
}

fun resolveSystemRootPathInfo(
    defaultTotalSpace: Long = 0L,
    defaultFreeSpace: Long = 0L
): PathInfo {
    val root = File(SYSTEM_ROOT_PATH)
    val totalSpace = runCatching { root.totalSpace }
        .getOrDefault(defaultTotalSpace)
        .coerceAtLeast(0L)
    val freeSpace = runCatching { root.freeSpace }
        .getOrDefault(defaultFreeSpace)
        .coerceAtLeast(0L)
    return PathInfo(
        path = SYSTEM_ROOT_PATH,
        totalSpace = totalSpace,
        freeSpace = freeSpace
    )
}

fun localGetFileAndFolder(path: String): Result<List<FileSimpleInfo>> {
    if (path == "content://") {
        return Result.success(
            SharedUriFileRegistry.entries()
            .filter { (uri, _) -> uri.isShareTopLevelEntry() }
            .map { (uri, files) ->
                FileSimpleInfo(
                    name = uri.path?.split(PathUtils.getPathSeparator())?.last().orEmpty(),
                    description = uri.host.orEmpty(),
                    isDirectory = files.isNotEmpty(),
                    isHidden = false,
                    path = uri.toString(),
                    mineType = "file",
                    size = files.size.toLong(),
                    createdDate = Clock.System.now().toEpochMilliseconds(),
                    updatedDate = Clock.System.now().toEpochMilliseconds(),
                    protocol = FileProtocol.Share,
                    protocolId = SYSTEM_SHARE_DESK_ID,
                )
            })
    }
    SharedUriFileRegistry.findByPath(path)?.let { item -> return Result.success(item) }
    if (path.isEmpty()) return Result.failure(AuthorityException("目录错误"))

    val file = File(path)
    if (!file.exists()) return Result.failure(AuthorityException("该目录并不存在"))
    if (!file.canRead()) return Result.failure(AuthorityException("没有权限"))

    val listFiles = file.listFiles() ?: run {
        Napier.w { "localGetFileAndFolder listFiles=null: path=$path, isDirectory=${file.isDirectory}, exists=${file.exists()}, canRead=${file.canRead()}" }
        return Result.failure(EmptyDataException())
    }

    return Result.success(listFiles.mapNotNull { child ->
        runCatching { child.toFileSimpleInfo().getOrNull() }.getOrNull()
    })
}

fun localGetRootPaths(): Result<List<PathInfo>> = try {
    val ctx = androidContext()
    val discovered = linkedMapOf<String, PathInfo>()

    fun tryAddRoot(path: String?, statSource: String? = path) {
        val normalized = path.normalizeRootPath()
        if (normalized.isEmpty() || discovered.containsKey(normalized)) return
        val statTarget = statSource
            ?.takeIf { item -> item.isNotBlank() }
            ?: path?.takeIf { item -> item.isNotBlank() }
            ?: return
        runCatching {
            val stat = StatFs(statTarget)
            discovered[normalized] = PathInfo(
                path = normalized,
                totalSpace = stat.totalBytes,
                freeSpace = stat.availableBytes
            )
        }
    }

    val storageManager = ctx.getSystemService(StorageManager::class.java)
    storageManager?.storageVolumes
        ?.filter { item -> item.isMounted() }
        ?.forEach { volume ->
            val rootPath = volume.resolveDirectoryPath()
            if (!rootPath.isNullOrEmpty()) {
                @Suppress("DEPRECATION")
                val statSource = if (volume.isPrimary) {
                    Environment.getExternalStorageDirectory().absolutePath
                } else {
                    rootPath
                }
                tryAddRoot(rootPath, statSource)
            }
        }

    ctx.getExternalFilesDirs(null)?.forEach { dir ->
        dir?.let { item ->
            val rootPath = item.extractVolumeRoot()
            tryAddRoot(rootPath, item.absolutePath)
        }
    }

    if (discovered.isEmpty()) {
        @Suppress("DEPRECATION")
        val primary = Environment.getExternalStorageDirectory()
        tryAddRoot(primary.absolutePath, primary.absolutePath)
        if (discovered.isEmpty()) {
            val filesDir = ctx.filesDir
            tryAddRoot(filesDir.absolutePath, filesDir.absolutePath)
        }
    }

    Result.success(discovered.values.toList())
} catch (_: SecurityException) {
    Result.failure(AuthorityException("没有权限访问目录"))
} catch (e: Exception) {
    Result.failure(Exception(e.message))
}

suspend fun traverseLocally(
    path: String,
    collector: FlowCollector<Result<List<FileSimpleInfo>>>
) {
    if (path.isEmpty()) {
        collector.emit(Result.failure(AuthorityException("路径错误")))
        return
    }

    val root = File(path).toPath().toAbsolutePath().normalize()
    if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
        collector.emit(Result.failure(AuthorityException("该目录并不存在")))
        return
    }
    if (!Files.isReadable(root)) {
        collector.emit(Result.failure(AuthorityException("没有权限读取该目录")))
        return
    }

    val rootAttributes = Files.readAttributes(
        root,
        BasicFileAttributes::class.java,
        LinkOption.NOFOLLOW_LINKS,
    )
    if (rootAttributes.isSymbolicLink) {
        throw SecurityBoundaryException("LOCAL_TRAVERSAL_SYMLINK", "遍历根目录不能是符号链接")
    }
    if (!rootAttributes.isDirectory) {
        val info = root.toFile().toFileSimpleInfo().getOrElse { item -> throw item }
        collector.emit(Result.success(listOf(info)))
        return
    }

    val budget = NetworkSecurityDefaults.traversal
    val startedAtNanos = System.nanoTime()
    val queue = ArrayDeque<Pair<Path, Int>>()
    val visited = mutableSetOf<String>()
    var totalEntries = 0
    var totalPathBytes = 0L
    queue.add(root to 0)

    while (queue.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        if ((System.nanoTime() - startedAtNanos) / 1_000_000L > budget.maxDurationMs) {
            throw SecurityBoundaryException("LOCAL_TRAVERSAL_DURATION", "本机目录遍历超过时限")
        }
        val (directory, depth) = queue.removeFirst()
        if (depth > budget.maxDepth) {
            throw SecurityBoundaryException("LOCAL_TRAVERSAL_DEPTH", "本机目录遍历深度超过上限")
        }
        val attributes = Files.readAttributes(
            directory,
            BasicFileAttributes::class.java,
            LinkOption.NOFOLLOW_LINKS,
        )
        if (attributes.isSymbolicLink || !attributes.isDirectory) continue
        val identity = attributes.fileKey()?.toString() ?: directory.toString()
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
                    queue.add(normalized to (depth + 1))
                }
            }
        }
        collector.emit(Result.success(entries))
    }
}

suspend fun traverseWithPrivilegedClient(
    rootPath: String,
    client: PrivilegedFileClient,
    collector: FlowCollector<Result<List<FileSimpleInfo>>>
) {
    val budget = NetworkSecurityDefaults.traversal
    val startedAtNanos = System.nanoTime()
    val queue = ArrayDeque<Pair<String, Int>>()
    val visited = mutableSetOf<String>()
    var totalEntries = 0
    var totalPathBytes = 0L
    queue.add(rootPath to 0)

    while (queue.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        if ((System.nanoTime() - startedAtNanos) / 1_000_000L > budget.maxDurationMs) {
            throw SecurityBoundaryException("LOCAL_TRAVERSAL_DURATION", "特权目录遍历超过时限")
        }
        val (current, depth) = queue.removeFirst()
        if (depth > budget.maxDepth) {
            throw SecurityBoundaryException("LOCAL_TRAVERSAL_DEPTH", "特权目录遍历深度超过上限")
        }
        if (!visited.add(current)) continue
        if (visited.size > budget.maxVisitedIdentities) {
            throw SecurityBoundaryException("LOCAL_TRAVERSAL_VISITED", "特权目录遍历状态超过上限")
        }

        val entriesResult = client.list(current)
        if (entriesResult.isFailure) {
            val singleResult = client.getFile(current)
            if (singleResult.isSuccess) {
                collector.emit(Result.success(listOf(singleResult.getOrNull()!!)))
            } else {
                collector.emit(entriesResult)
            }
            continue
        }
        val entries = entriesResult.getOrNull().orEmpty()
        totalEntries += entries.size
        entries.forEach { entry -> totalPathBytes += entry.path.encodeToByteArray().size }
        if (totalEntries > budget.maxEntries) {
            throw SecurityBoundaryException("LOCAL_TRAVERSAL_ENTRIES", "特权目录条目超过上限")
        }
        if (totalPathBytes > budget.maxAggregatePathBytes) {
            throw SecurityBoundaryException("LOCAL_TRAVERSAL_PATH_BYTES", "特权目录路径数据超过上限")
        }
        if (entries.isEmpty()) {
            collector.emit(Result.success(emptyList()))
            continue
        }
        collector.emit(Result.success(entries))
        entries.filter { item -> item.isDirectory }.forEach { item ->
            if (depth >= budget.maxDepth) {
                throw SecurityBoundaryException("LOCAL_TRAVERSAL_DEPTH", "特权目录遍历深度超过上限")
            }
            queue.add(item.path to (depth + 1))
        }
    }
}
