@file:OptIn(ExperimentalTime::class)

package app.filemanager.utils

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import app.filemanager.androidContext
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.share.SYSTEM_SHARE_DESK_ID
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.toFileSimpleInfo
import app.filemanager.shizuku.ShizukuFileServiceClient
import io.github.aakira.napier.Napier
import kotlinx.coroutines.flow.FlowCollector
import java.io.File
import java.util.*
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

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
    if (listFiles.isEmpty()) {
        Napier.w { "localGetFileAndFolder empty directory returns EmptyDataException: path=$path" }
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

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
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
} catch (e: SecurityException) {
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

    val directory = File(path)
    if (!directory.exists()) {
        collector.emit(Result.failure(AuthorityException("该目录并不存在")))
        return
    }
    if (!directory.canRead()) {
        collector.emit(Result.failure(AuthorityException("没有权限读取该目录")))
        return
    }

    if (directory.isDirectory) {
        val files = directory.listFiles() ?: throw AuthorityException("没有权限访问目录")
        if (files.isEmpty()) {
            collector.emit(Result.success(emptyList()))
            return
        }

        val fileList = mutableListOf<FileSimpleInfo>()
        for (file in files) {
            runCatching { file.toFileSimpleInfo().getOrNull() }
                .onFailure { error -> Napier.e(error) { "文件处理失败：${error.message}" } }
                .getOrNull()?.let { item -> fileList.add(item) }
        }

        collector.emit(Result.success(fileList))

        for (file in files) {
            if (file.isDirectory) {
                traverseLocally(file.path, collector)
            }
        }
    } else {
        val info = directory.toFileSimpleInfo().getOrElse { item -> throw item }
        collector.emit(Result.success(listOf(info)))
    }
}

suspend fun traverseWithShizuku(
    rootPath: String,
    client: ShizukuFileServiceClient,
    collector: FlowCollector<Result<List<FileSimpleInfo>>>
) {
    val queue = ArrayDeque<String>()
    val visited = mutableSetOf<String>()
    queue.add(rootPath)

    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        if (!visited.add(current)) continue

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
        if (entries.isEmpty()) {
            collector.emit(Result.success(emptyList()))
            continue
        }
        collector.emit(Result.success(entries))
        entries.filter { item -> item.isDirectory }.forEach { item -> queue.add(item.path) }
    }
}
