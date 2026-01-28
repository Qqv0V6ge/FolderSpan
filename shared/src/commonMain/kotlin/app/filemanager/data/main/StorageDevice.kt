package app.filemanager.data.main

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.TimeoutException
import app.filemanager.getSocketDevice
import app.filemanager.service.data.ListRequest
import app.filemanager.service.data.RenameInfo
import app.filemanager.service.data.TraversePathRequest
import app.filemanager.service.http.client.HttpRouteClientManager
import app.filemanager.service.http.client.HttpShareRouteClientManager
import app.filemanager.service.http.client.ShareNetworkRouteClient
import app.filemanager.ui.state.file.DrawerBookmark
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskState
import app.filemanager.extensions.formatDuration
import app.filemanager.extensions.formatPercent
import app.filemanager.extensions.formatSpeed
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import io.ktor.client.plugins.*
import io.ktor.http.decodeURLPart
import io.ktor.util.date.getTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class DeviceType(type: String) {
    Android("Android"),
    IOS("IOS"),
    JVM("JVM"),
    JS("JS")
}

/**
 * 设备连接类型的枚举类，用于表示设备的连接状态。
 * @param type 设备连接类型的字符串标识。
 */
@Serializable
enum class DeviceConnectType(type: String) {
    /**
     * 表示设备连接的自动连接类型。
     *
     * AUTO_CONNECT 枚举值用于指示设备可以自动连接，无需进一步用户交互。
     */
    AUTO_CONNECT("AUTO_CONNECT"),

    /**
     * 表示设备连接状态为永久禁止连接。
     *
     * 用于指代设备被明确禁止连接到当前系统的状态。
     * 一旦设置为此状态,设备将不会再请求或尝试建立连接。
     */
    PERMANENTLY_BANNED("PERMANENTLY_BANNED"),

    /**
     * 表示设备连接已被批准的状态。
     */
    APPROVED("APPROVED"),

    /**
     * 表示设备连接已被拒绝的状态。
     *
     * REJECTED 枚举值用于指代设备的连接请求已经被明确拒绝。
     * 设备在此状态下不能建立连接，可能需要用户执行额外操作以更改状态。
     */
    REJECTED("REJECTED"),

    /**
     * 表示设备连接处于等待状态。
     *
     * WAITING 枚举值用于指代设备当前正在等待连接的状态。
     */
    WAITING("WAITING")
}

/**
 * 表示设备类别的枚举类。
 *
 * 该枚举类用于区分设备是客户端类型还是服务器类型。
 */
enum class DeviceCategory(type: String) {
    /**
     * 代表设备类别中的客户端类型。
     * CLIENT 表明该设备是客户端设备。
     * 枚举常量用来区分不同的设备类型。
     */
    CLIENT("CLIENT"),

    /**
     * 表示设备类别中的服务器类型。
     * SERVER 是设备类别的枚举常量之一，代表服务器设备。
     */
    SERVER("SERVER")
}

data class Device(
    val id: String,
    override val name: String,
    override val pathSeparator: String,
    val host: MutableMap<String, HttpRouteClientManager>,
    val type: DeviceType,
    val token: String,
) : DiskBase(), KoinComponent {

    private val fileState: FileState by inject()
    private val deviceState: DeviceState by inject()

    private fun getConnect(): HttpRouteClientManager {
        return host.values.first()
    }

    val paths: PathOperations = PathOperations()
    val bookmarks: BookmarkOperations = BookmarkOperations()
    val files: FileOperations = FileOperations()

    inner class PathOperations {
        suspend fun getRootPaths(): Result<List<PathInfo>> {
            return try {
                getConnect().pathRouteClient.getRootPaths()
            } catch (e: Exception) {
                LogKit.e("设备获取根目录失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun getList(
            path: String,
            requestId: String? = null,
            batchId: String? = null,
        ): Result<List<FileSimpleInfo>> {
            return try {
                getConnect().pathRouteClient.listPath(
                    request = ListRequest(path),
                    requestId = requestId,
                    batchId = batchId,
                )
            } catch (e: Exception) {
                LogKit.e("设备获取文件列表失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        fun traverse(path: String): Flow<Result<List<FileSimpleInfo>>> {
            return try {
                getConnect().pathRouteClient.traversePath(TraversePathRequest(path))
            } catch (e: Exception) {
                LogKit.e("设备遍历路径失败: ${e.message}", e)
                flowOf(Result.failure(e))
            }
        }

        suspend fun exists(path: String): Result<Boolean> {
            return try {
                getConnect().pathRouteClient.exists(path)
            } catch (e: Exception) {
                LogKit.e("设备检查路径存在失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun createDirectory(path: String): Result<Boolean> {
            return try {
                getConnect().pathRouteClient.createDirectory(path)
            } catch (e: Exception) {
                LogKit.e("设备创建目录失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun deleteDirectory(path: String): Result<Boolean> {
            return try {
                getConnect().pathRouteClient.deleteDirectory(path)
            } catch (e: Exception) {
                LogKit.e("设备删除目录失败: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    inner class BookmarkOperations {
        suspend fun get(): Result<List<DrawerBookmark>> {
            return try {
                getConnect().bookmarkRouteClient.getBookmarks()
            } catch (e: Exception) {
                LogKit.e("设备获取书签失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun create(
            name: String,
            path: String,
            iconType: DrawerBookmarkType,
            iconPath: String = ""
        ): Result<Boolean> {
            try {
                return getConnect().bookmarkRouteClient.createBookmark(name, path, iconType, iconPath)
            } catch (e: Exception) {
                LogKit.e("设备创建书签失败: ${e.message}", e)
                return Result.failure(e)
            }
        }

        suspend fun update(
            id: Long,
            name: String,
            path: String,
            iconType: DrawerBookmarkType,
            iconPath: String = "",
        ): Result<Boolean> {
            try {
                return getConnect().bookmarkRouteClient.updateBookmark(id, name, path, iconType, iconPath)
            } catch (e: Exception) {
                LogKit.e("设备更新书签失败: ${e.message}", e)
                return Result.failure(e)
            }
        }

        suspend fun delete(id: Long): Result<Boolean> {
            try {
                return getConnect().bookmarkRouteClient.deleteBookmark(id)
            } catch (e: Exception) {
                LogKit.e("设备删除书签失败: ${e.message}", e)
                return Result.failure(e)
            }
        }
    }

    inner class FileOperations {
        suspend fun rename(renameInfos: List<RenameInfo>): Result<List<Result<Boolean>>> {
            return try {
                getConnect().fileRouteClient.renames(renameInfos)
            } catch (e: Exception) {
                LogKit.e("设备重命名失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun createFolders(paths: List<String>): Result<List<Result<Boolean>>> {
            return try {
                getConnect().fileRouteClient.createFolders(paths)
            } catch (e: Exception) {
                LogKit.e("设备创建文件夹失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun createFiles(paths: List<String>): Result<List<Result<Boolean>>> {
            return try {
                getConnect().fileRouteClient.createFiles(paths)
            } catch (e: Exception) {
                LogKit.e("设备创建文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun delete(paths: List<String>): Result<List<Result<Boolean>>> {
            return try {
                getConnect().fileRouteClient.deletes(paths)
            } catch (e: Exception) {
                LogKit.e("设备删除文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun copy(
            task: Task,
            srcFileSimpleInfo: FileSimpleInfo,
            destFileSimpleInfo: FileSimpleInfo
        ): Result<Boolean> {
            return try {
                getConnect().pathRouteClient.copyFile(task, srcFileSimpleInfo, destFileSimpleInfo)
            } catch (e: Exception) {
                LogKit.e("设备复制文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun get(path: String): Result<FileSimpleInfo> {
            return try {
                getConnect().fileRouteClient.getFileByPath(path)
            } catch (e: Exception) {
                LogKit.e("设备查询文件失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun getInfo(path: String): Result<FileInfo> {
            return try {
                getConnect().fileRouteClient.getFileInfoByPath(path)
            } catch (e: Exception) {
                LogKit.e("设备查询文件信息失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun readLines(path: String): Result<List<String>> {
            return try {
                getConnect().fileRouteClient.readFileLines(path)
            } catch (e: Exception) {
                LogKit.e("设备读取文件行失败: ${e.message}", e)
                Result.failure(e)
            }
        }

        suspend fun appendContent(path: String, content: String): Result<Boolean> {
            return try {
                getConnect().fileRouteClient.appendToFile(path, content)
            } catch (e: Exception) {
                LogKit.e("设备追加文件内容失败: ${e.message}", e)
                Result.failure(e)
            }
        }
    }
}

data class Share(
    val id: String,
    override val name: String,
    override val pathSeparator: String,
    val clientManager: HttpShareRouteClientManager,
    val type: DeviceType,
    val token: String = "",
) : DiskBase(), KoinComponent {
    private val fileState: FileState by inject()
    private val deviceState: DeviceState by inject()

    private fun handleError() {
        deviceState.shares.remove(this)
        fileState.updateDesk(FileProtocol.Local, Local())
        LogKit.e("共享会话异常，已回退至本地磁盘")
    }

    private fun shouldDisconnect(error: Throwable?): Boolean {
        return when (error) {
            is AuthorityException -> true
            is TimeoutException -> true
            is HttpRequestTimeoutException -> true
            is IOException -> true
            else -> false
        }
    }

    suspend fun getFileList(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<FileSimpleInfo>> {
        return try {
            val deferred = CompletableDeferred<Result<List<FileSimpleInfo>>>()
            clientManager.getList(path, requestId, batchId) { result ->
                if (!deferred.isCompleted) {
                    deferred.complete(result)
                }
            }
            val result = deferred.await()
            if (result.isFailure) {
                val error = result.exceptionOrNull()
                if (shouldDisconnect(error)) {
                    LogKit.e("共享列表返回失败: ${error?.message}", error)
                    handleError()
                } else {
                    LogKit.w("共享列表返回失败: ${error?.message}", error)
                }
            }
            result
        } catch (e: Exception) {
            LogKit.e("共享列表请求异常", e)
            if (shouldDisconnect(e)) {
                handleError()
            }
            Result.failure(e)
        }
    }

    suspend fun copy(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> {
        return try {
            val result = clientManager.copyFile(task, srcFileSimpleInfo, destFileSimpleInfo)
            if (result.isFailure) {
                val error = result.exceptionOrNull()
                if (shouldDisconnect(error)) {
                    LogKit.e("共享复制失败: ${error?.message}", error)
                    handleError()
                } else {
                    LogKit.w("共享复制失败: ${error?.message}", error)
                }
            }
            result
        } catch (e: Exception) {
            LogKit.e("共享复制请求异常", e)
            if (shouldDisconnect(e)) {
                handleError()
            }
            Result.failure(e)
        }
    }
}

class ShareNetwork(
    name: String,
    baseUrl: String,
    password: String = "",
    userAgent: String = buildShareNetworkUserAgent(),
    pathSeparator: String = "/",
    username: String = "",
) : Network(
    name = name,
    pathSeparator = pathSeparator.ifBlank { "/" },
    protocol = PROTOCOL,
    host = baseUrl.trimEnd('/'),
    username = username,
    password = password,
), KoinComponent {
    private val taskState: TaskState by inject()
    private val client = ShareNetworkRouteClient(
        baseUrl = host,
        password = password,
        userAgent = userAgent
    )

    val protocolId: String = buildProtocolId()
    val baseUrl: String
        get() = host

    fun disconnect(): Boolean {
        return client.disconnect()
    }

    fun getRootPaths(): List<PathInfo> = listOf(PathInfo("/", 0L, 0L))

    suspend fun getList(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<FileSimpleInfo>> {
        return client.getList(path, requestId, batchId)
            .map { entries -> tagEntries(entries) }
    }

    fun getFile(path: String): Result<FileSimpleInfo> {
        return Result.success(FileSimpleInfo.pathFileSimpleInfo(path))
    }

    suspend fun copyFile(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> {
        val cancellation = CancellationException("任务已取消")
        suspend fun ensureRunning() {
            if (!taskState.awaitIfPaused(task.key)) {
                if (taskState.isTaskCancelled(task.key)) {
                    throw cancellation
                }
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw cancellation
            }
        }

        taskState.putValue(task, "path", destFileSimpleInfo.path)

        if (srcFileSimpleInfo.isDirectory) {
            return try {
                coroutineScope {
                    val batchId = "share-copy:${task.key}"
                    val rootPath = normalizeSharePath(srcFileSimpleInfo.path)
                    val pendingDirs = ArrayDeque<String>()
                    val visitedDirs = mutableSetOf<String>()
                    val progressMutex = Mutex()
                    val fileChannel = Channel<ShareNetworkEntry>(capacity = 64)
                    val parallelism = 4
                    val progressStep = 20
                    val progressIntervalMs = 500L

                    var discovered = 0
                    var processed = 0
                    var successCount = 0
                    var failureCount = 0
                    var emittedMax = 0
                    var lastMaxUpdateMs = 0L

                    suspend fun updateProgressMax(force: Boolean = false) {
                        progressMutex.withLock {
                            val now = getTimeMillis()
                            if (!force && discovered % progressStep != 0 && now - lastMaxUpdateMs < progressIntervalMs) {
                                return
                            }
                            lastMaxUpdateMs = now
                            emittedMax = discovered
                            taskState.putValue(task, "progressMax", discovered.toString())
                        }
                    }

                    suspend fun updateProgress(success: Boolean, destPath: String, message: String = "") {
                        progressMutex.withLock {
                            processed++
                            taskState.putValue(task, "path", destPath)
                            if (success) {
                                successCount++
                                if (message.isNotEmpty()) {
                                    taskState.putResult(task, destPath, message)
                                } else {
                                    taskState.removeResult(task, destPath)
                                }
                            } else {
                                failureCount++
                                val errorText = message.ifEmpty { "复制失败" }
                                taskState.putResult(task, destPath, errorText)
                            }
                            val now = getTimeMillis()
                            if (processed > emittedMax) {
                                emittedMax = discovered
                                lastMaxUpdateMs = now
                                taskState.putValue(task, "progressMax", emittedMax.toString())
                            }
                            taskState.putValue(task, "progressCur", processed.toString())
                        }
                    }

                    fun buildEntry(entry: FileSimpleInfo): ShareNetworkEntry? {
                        val relativeEncoded = buildRelativePath(rootPath, entry.path)
                        if (relativeEncoded.isBlank() || relativeEncoded == "/") return null
                        val relativeDecoded =
                            runCatching { relativeEncoded.decodeURLPart() }.getOrDefault(relativeEncoded)
                        return ShareNetworkEntry(entry, relativeDecoded)
                    }

                    pendingDirs.add(rootPath)
                    visitedDirs.add(rootPath)

                    taskState.putValue(task, "progressCur", "0")
                    taskState.putValue(task, "progressMax", "0")
                    taskState.putValue(task, "path", destFileSimpleInfo.path)

                    ensureRunning()
                    val rootResult = FileUtils.createFolder(destFileSimpleInfo.path)
                    if (rootResult.isFailure) {
                        val message = rootResult.exceptionOrNull()?.message.orEmpty()
                        taskState.putResult(task, destFileSimpleInfo.path, message.ifEmpty { "文件夹创建失败" })
                        return@coroutineScope Result.failure(rootResult.exceptionOrNull() ?: Exception("文件夹创建失败"))
                    }

                    val workers = List(parallelism) {
                        launch(Dispatchers.Default) {
                            for (entry in fileChannel) {
                                ensureRunning()
                                val destPath = buildDestPath(destFileSimpleInfo.path, entry.relativePath)
                                taskState.putValue(task, "path", destPath)
                                val totalBytes = entry.info.size
                                val totalBlocks = maxOf(1, entry.info.getChunkCount(HttpRouteClientManager.MAX_LENGTH)).toLong()
                                val startMs = getTimeMillis()
                                var lastLogMs = startMs
                                var doneBlocks = 0L
                                var doneBytes = 0L
                                if (totalBytes > 0L) {
                                    taskState.putResult(task, destPath, "开始下载")
                                }
                                val result = if (entry.info.size == 0L) {
                                    FileUtils.createFile(destPath)
                                } else {
                                    client.writeBytes(
                                        path = entry.info.path,
                                        batchId = batchId,
                                        onChunk = { chunk, offset, _ ->
                                            ensureRunning()
                                            val writeResult =
                                                FileUtils.writeBytes(destPath, entry.info.size, chunk, offset)
                                            if (writeResult.isFailure || writeResult.getOrDefault(false) != true) {
                                                return@writeBytes Result.failure(
                                                    writeResult.exceptionOrNull() ?: Exception("写入失败")
                                                )
                                            }
                                            doneBlocks++
                                            doneBytes += chunk.size
                                            val now = getTimeMillis()
                                            if (now - lastLogMs >= 1000 || doneBlocks == totalBlocks) {
                                                val elapsed = max(1L, now - startMs)
                                                val speedBps = (doneBytes * 1000.0) / elapsed
                                                val remainingBytes = (totalBytes - doneBytes).coerceAtLeast(0L)
                                                val etaMs =
                                                    if (speedBps > 0) ((remainingBytes / speedBps) * 1000).toLong()
                                                    else -1L
                                                val resultText =
                                                    "下载进度 ${doneBytes.formatPercent(totalBytes)} (${doneBlocks}/${totalBlocks}), 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
                                                taskState.putResult(task, destPath, resultText)
                                                lastLogMs = now
                                            }
                                            Result.success(Unit)
                                        }
                                    )
                                }
                                val success = result.isSuccess && result.getOrDefault(false)
                                val message = result.exceptionOrNull()?.message.orEmpty()
                                updateProgress(success, destPath, message)
                            }
                        }
                    }

                    taskState.putResult(task, "", "正在获取需要复制的数据")
                    while (pendingDirs.isNotEmpty()) {
                        ensureRunning()
                        val currentPath = pendingDirs.removeFirst()
                        val listResult = client.getList(currentPath, batchId = batchId)
                        if (listResult.isFailure) {
                            LogKit.w("链接分享遍历失败: ${listResult.exceptionOrNull()?.message}")
                            continue
                        }

                        val list = listResult.getOrDefault(emptyList())
                        if (list.isEmpty()) continue

                        val dirEntries = mutableListOf<ShareNetworkEntry>()
                        for (entry in list) {
                            val normalizedPath = normalizeSharePath(entry.path)
                            entry.path = normalizedPath
                            val model = buildEntry(entry) ?: continue
                            if (entry.isDirectory) {
                                if (visitedDirs.add(normalizedPath)) {
                                    discovered++
                                    updateProgressMax()
                                    dirEntries.add(model)
                                }
                            } else {
                                discovered++
                                updateProgressMax()
                                fileChannel.send(model)
                            }
                        }

                        if (dirEntries.isNotEmpty()) {
                            taskState.putResult(task, "", "正在创建文件夹中...")
                            for (chunk in dirEntries.chunked(30)) {
                                for (entry in chunk) {
                                    ensureRunning()
                                    val destPath = buildDestPath(destFileSimpleInfo.path, entry.relativePath)
                                    val result = FileUtils.createFolder(destPath)
                                    result.fold(
                                        onSuccess = { created ->
                                            updateProgress(created, destPath, if (created) "" else "创建失败")
                                        },
                                        onFailure = { failure ->
                                            updateProgress(false, destPath, failure.message.orEmpty())
                                        }
                                    )
                                    pendingDirs.add(entry.info.path)
                                }
                            }
                            taskState.removeResult(task, "")
                        }
                    }
                    taskState.removeResult(task, "")

                    fileChannel.close()
                    workers.joinAll()

                    if (discovered == 0) {
                        taskState.putValue(task, "progressMax", "1")
                        taskState.putValue(task, "progressCur", "1")
                        return@coroutineScope Result.success(true)
                    }

                    updateProgressMax(force = true)
                    taskState.putValue(task, "progressCur", processed.toString())
                    Result.success(successCount + failureCount == discovered)
                }
            } catch (e: CancellationException) {
                Result.failure(e)
            }
        }

        if (srcFileSimpleInfo.size == 0L) {
            taskState.putValue(task, "progressMax", "1")
            taskState.putValue(task, "progressCur", "1")
            return FileUtils.createFile(destFileSimpleInfo.path)
        }

        val maxChunkSize = HttpRouteClientManager.MAX_LENGTH
        val totalChunks = maxOf(1, srcFileSimpleInfo.getChunkCount(maxChunkSize))
        taskState.putValue(task, "progressMax", totalChunks.toString())
        taskState.putValue(task, "progressCur", "0")
        val totalBytes = srcFileSimpleInfo.size
        val startMs = getTimeMillis()
        var lastLogMs = startMs
        var doneBlocks = 0L
        var doneBytes = 0L
        var lastChunk = 0

        return try {
            if (totalBytes > 0L) {
                taskState.putResult(task, destFileSimpleInfo.path, "开始下载")
            }
            val result = client.writeBytes(
                path = srcFileSimpleInfo.path,
                requestId = task.key.toString(),
                onChunk = { chunk, offset, _ ->
                    ensureRunning()
                    val writeResult =
                        FileUtils.writeBytes(destFileSimpleInfo.path, srcFileSimpleInfo.size, chunk, offset)
                    if (writeResult.isFailure || writeResult.getOrDefault(false) != true) {
                        return@writeBytes Result.failure(writeResult.exceptionOrNull() ?: Exception("写入失败"))
                    }
                    doneBlocks++
                    doneBytes += chunk.size
                    val now = getTimeMillis()
                    if (now - lastLogMs >= 1000 || doneBlocks == totalChunks.toLong()) {
                        val elapsed = max(1L, now - startMs)
                        val speedBps = (doneBytes * 1000.0) / elapsed
                        val remainingBytes = (totalBytes - doneBytes).coerceAtLeast(0L)
                        val etaMs =
                            if (speedBps > 0) ((remainingBytes / speedBps) * 1000).toLong() else -1L
                        val resultText =
                            "下载进度 ${doneBytes.formatPercent(totalBytes)} (${doneBlocks}/${totalChunks}), 速度 ${speedBps.formatSpeed()}, 剩余 ${etaMs.formatDuration()}"
                        taskState.putResult(task, destFileSimpleInfo.path, resultText)
                        lastLogMs = now
                    }
                    val currentChunk = min(
                        totalChunks,
                        ((offset + chunk.size + maxChunkSize - 1) / maxChunkSize).toInt()
                    )
                    if (currentChunk != lastChunk) {
                        lastChunk = currentChunk
                        taskState.putValue(task, "progressCur", currentChunk.toString())
                    }
                    Result.success(Unit)
                }
            )
            if (result.isSuccess && result.getOrDefault(false)) {
                taskState.removeResult(task, destFileSimpleInfo.path)
            }
            result
        } catch (e: CancellationException) {
            Result.failure(e)
        }
    }

    suspend fun cancelBatch(batchId: String, reason: String = "取消列表请求"): Int {
        return client.cancelBatch(batchId, reason)
    }

    internal fun tagEntries(entries: List<FileSimpleInfo>): List<FileSimpleInfo> {
        return entries.map { item ->
            item.withCopy(
                protocol = FileProtocol.Network,
                protocolId = protocolId
            )
        }
    }

    private data class ShareNetworkEntry(
        val info: FileSimpleInfo,
        val relativePath: String,
    )

    private fun normalizeSharePath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        val normalized = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        return if (normalized.length > 1) normalized.trimEnd('/') else normalized
    }

    private fun buildRelativePath(rootPath: String, fullPath: String): String {
        val normalizedRoot = normalizeSharePath(rootPath)
        val normalizedFull = normalizeSharePath(fullPath)
        val relative = if (normalizedRoot == "/") {
            normalizedFull
        } else if (normalizedFull.startsWith(normalizedRoot)) {
            normalizedFull.removePrefix(normalizedRoot)
        } else {
            normalizedFull
        }
        if (relative.isEmpty()) return ""
        return if (relative.startsWith("/")) relative else "/$relative"
    }

    private fun buildDestPath(basePath: String, relativePath: String): String {
        val separator = PathUtils.getPathSeparator()
        val baseTrimmed = basePath.trimEnd('/', '\\')
        val normalizedBase = if (baseTrimmed.isEmpty()) separator else baseTrimmed
        val normalizedRelative = relativePath
            .trimStart('/', '\\')
            .replace("/", separator)
            .replace("\\", separator)
        if (normalizedRelative.isEmpty()) return normalizedBase
        val joiner = if (normalizedBase.endsWith(separator)) "" else separator
        return normalizedBase + joiner + normalizedRelative
    }

    companion object {
        const val PROTOCOL = "LinkShare"
    }
}

private fun buildShareNetworkUserAgent(): String {
    val device = getSocketDevice()
    val platformHint = when (device.type) {
        DeviceType.Android -> "Android"
        DeviceType.IOS -> "iPhone"
        DeviceType.JVM -> "ktor"
        DeviceType.JS -> "JavaScript"
    }
    return "FileManager/$platformHint (${device.name}; ${device.id})"
}
