package app.filemanager.ui.state.file

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.network.ChunkReadableNetworkAccess
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.network.buildProtocolId
import app.filemanager.data.main.share.SYSTEM_SHARE_DESK_ID
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.db.FileManagerDatabase
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.NetworkUnsupportedException
import app.filemanager.extensions.*
import app.filemanager.PlatformType
import app.filemanager.ignore.ResolvedIgnoreMatcher
import app.filemanager.ignore.filterIgnoredOperationEntries
import app.filemanager.ignore.loadOperationIgnoreMatcher
import app.filemanager.service.data.RenameInfo
import app.filemanager.service.file.*
import app.filemanager.service.http.archive.FileManagerArchiveEntryRequest
import app.filemanager.service.http.archive.selectSmallFileArchiveBatches
import app.filemanager.service.http.client.*
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import app.filemanager.service.operation.*
import app.filemanager.service.webrtc.client.WebRtcDeviceFileClient
import app.filemanager.service.webrtc.download.WebRtcBrowserDownloadRegistry
import app.filemanager.service.webrtc.download.WebRtcBrowserZipFileWriter
import app.filemanager.service.webrtc.download.webRtcBrowserZipExpectedEntryCount
import app.filemanager.ui.state.file.FileOperationType.*
import app.filemanager.ui.state.main.*
import app.filemanager.ui.theme.toColorScheme
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

// 每个磁盘的稳定键（不包含敏感信息），用于会话内路径记忆。
internal fun buildDiskPathKey(desk: DiskBase): String = when (desk) {
    is Local -> "local"
    is Device -> "device:${desk.id}"
    is Share -> "share:${desk.protocol}:${desk.id}"
    is Network -> desk.buildProtocolId()
    else -> "disk:${desk.name}"
}

// 优先使用显式覆盖路径，其次使用记忆路径。
internal fun resolveRememberedPath(pathOverride: String?, rememberedPath: String?): String? {
    val overridePath = pathOverride?.takeIf { item -> item.isNotBlank() }
    return overridePath ?: rememberedPath?.takeIf { item -> item.isNotBlank() }
}

internal fun resolveSameDeskPathOverride(currentPath: String, pathOverride: String?): String? {
    val overridePath = pathOverride?.takeIf { item -> item.isNotBlank() } ?: return null
    return overridePath.takeIf { item -> item != currentPath }
}

private fun launchFileTaskControlMonitor(block: suspend CoroutineScope.() -> Unit): Job {
    return CoroutineScope(SupervisorJob() + Dispatchers.Main).launch(block = block)
}

internal fun resolveFavoriteContext(desk: DiskBase): Pair<FileProtocol, String> {
    return when (desk) {
        is Local -> FileProtocol.Local to ""
        is Device -> FileProtocol.Device to desk.id
        is Share -> FileProtocol.Share to desk.id
        is NetworkAccess -> FileProtocol.Network to desk.protocolId
        else -> FileProtocol.Local to ""
    }
}

internal suspend fun recordTransferDestinationIfNeeded(
    taskType: TaskType,
    destination: FileSimpleInfo,
    result: Result<Boolean>,
    isTaskCancelled: Boolean,
    record: suspend (FileSimpleInfo) -> Unit,
) {
    if (taskType != TaskType.Copy) return
    if (isTaskCancelled) return
    if (result.isFailure || !result.getOrDefault(false)) return
    if (!supportsRecentTracking(destination)) return
    record(destination)
}

internal data class WebRtcBrowserMultiZipRoot(
    val source: FileSimpleInfo,
    val zipRootName: String,
)

internal data class WebRtcBrowserMultiZipPlan(
    val fileName: String,
    val roots: List<WebRtcBrowserMultiZipRoot>,
)

internal fun buildWebRtcBrowserMultiZipPlan(sources: List<FileSimpleInfo>): WebRtcBrowserMultiZipPlan {
    val usedNames = mutableSetOf<String>()
    val roots = sources.map { source ->
        WebRtcBrowserMultiZipRoot(
            source = source,
            zipRootName = uniqueZipRootName(source.name.ifBlank { "item" }, usedNames),
        )
    }
    return WebRtcBrowserMultiZipPlan(fileName = "downloads.zip", roots = roots)
}

private fun uniqueZipRootName(rawName: String, usedNames: MutableSet<String>): String {
    val normalized = rawName.replace('\\', '/').substringAfterLast('/').trim('/').ifBlank { "item" }
    if (normalized !in usedNames) {
        usedNames += normalized
        return normalized
    }
    val dotIndex = normalized.lastIndexOf('.')
    val (baseName, extension) = if (dotIndex > 0 && dotIndex < normalized.lastIndex) {
        normalized.substring(0, dotIndex) to normalized.substring(dotIndex)
    } else {
        normalized to ""
    }
    var index = 2
    while (true) {
        val candidate = "$baseName($index)$extension"
        if (candidate !in usedNames) {
            usedNames += candidate
            return candidate
        }
        index++
    }
}

private fun Device.usesWebRtcFileTransport(): Boolean {
    return host.isEmpty() && fileClient != null
}

private fun resolveDeviceRelayPipelineConfig(device: Device): DeviceTransportPipelineConfig {
    return if (device.usesWebRtcFileTransport()) {
        resolveWebRtcRpcCopyPipelineConfig()
    } else {
        val transferStatus = (device.fileClient ?: device.host.values.firstOrNull()?.fileRouteClient)
            ?.transferStatus()
            ?.clamped()
            ?.takeIf { status -> status.sampledAtMillis > 0L }
        val runtimePlan = HttpTransferRuntimeTuning.plan(
            maxChunkBytes = DEVICE_DIRECT_MAX_LENGTH,
            maxParallelRequests = HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS,
        )
        val chunkSize = minOf(
            transferStatus?.recommendedChunkBytes?.coerceIn(1, DEVICE_DIRECT_MAX_LENGTH)
                ?: DEVICE_DIRECT_MAX_LENGTH,
            runtimePlan.recommendedChunkBytes.coerceIn(1, DEVICE_DIRECT_MAX_LENGTH),
        )
        val memoryBound = (HttpRouteClientManager.DEVICE_DIRECT_MAX_IN_FLIGHT_BYTES / chunkSize.toLong())
            .coerceAtLeast(1L)
            .coerceAtMost(HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS.toLong())
            .toInt()
        val parallelism = minOf(
            transferStatus?.recommendedParallelRequests?.coerceAtLeast(1)
                ?: HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS,
            memoryBound,
            runtimePlan.recommendedParallelRequests,
        )
        DeviceTransportPipelineConfig(
            chunkSize = chunkSize,
            readParallelism = parallelism,
            writeParallelism = sameTargetFileWriteParallelism(parallelism),
            queueDepth = minOf(
                HttpRouteClientManager.DEVICE_DIRECT_PREFETCH_QUEUE_DEPTH,
                memoryBound,
                runtimePlan.recommendedParallelRequests,
            ).coerceAtLeast(1),
        )
    }
}

private data class PendingRuntimeQueue(
    val stage: TaskRuntimeStage,
    val category: TaskRuntimeQueueCategory,
)

data class FilePropertySummary(
    val totalSize: Long = 0L,
    val fileCount: Int = 0,
    val folderCount: Int = 0,
) {
    operator fun plus(other: FilePropertySummary): FilePropertySummary {
        return FilePropertySummary(
            totalSize = totalSize + other.totalSize,
            fileCount = fileCount + other.fileCount,
            folderCount = folderCount + other.folderCount,
        )
    }
}

private val recoverableTransferProtocols = setOf(FileProtocol.Local, FileProtocol.Device)

private const val TASK_RUNTIME_STATE_FLUSH_INTERVAL = 32
private const val TASK_RUNTIME_ADAPTIVE_COPY_QUEUE_BATCH_SIZE = 512
private const val TASK_RUNTIME_ADAPTIVE_DELETE_QUEUE_BATCH_SIZE = 512
private const val IGNORE_FILE_OPERATION_MAX_BYTES = 256 * 1024
private const val TASK_IGNORED_SKIP_COUNT_VALUE_KEY = "__ignored_skip_count"
private const val TASK_SMALL_FILE_METRIC_MAX_AVERAGE_BYTES = 256L * 1024L
private const val TASK_WEBRTC_BROWSER_ZIP_DEST_KEY = "__webrtc_browser_zip_dest"

internal data class RuntimeSmallFileArchiveBatch(
    val queuedEntries: List<TaskRuntimeQueuedEntry>,
    val requestEntries: List<FileManagerArchiveEntryRequest>,
)

internal data class RuntimeSmallFileArchiveSelection(
    val batches: List<RuntimeSmallFileArchiveBatch>,
    val remainingEntries: List<TaskRuntimeQueuedEntry>,
)

internal data class TaskRuntimeQueueEntriesByCategory(
    val directories: List<TaskRuntimeQueueEntry> = emptyList(),
    val emptyFiles: List<TaskRuntimeQueueEntry> = emptyList(),
    val files: List<TaskRuntimeQueueEntry> = emptyList(),
) {
    val byCategory: Map<TaskRuntimeQueueCategory, List<TaskRuntimeQueueEntry>> = linkedMapOf(
        TaskRuntimeQueueCategory.DIRECTORIES to directories,
        TaskRuntimeQueueCategory.EMPTY_FILES to emptyFiles,
        TaskRuntimeQueueCategory.FILES to files,
    )

    val totalSize: Int = directories.size + emptyFiles.size + files.size
    val totalFileBytes: Long = files
        .filter { entry -> entry.kind == TaskRuntimeEntryKind.FILE_COPY }
        .sumOf { entry -> entry.size.coerceAtLeast(0L) }
}

internal fun shouldUseCopyByteRuntimeMetrics(entries: TaskRuntimeQueueEntriesByCategory?): Boolean {
    entries ?: return false
    val fileCopyCount = entries.files.count { entry -> entry.kind == TaskRuntimeEntryKind.FILE_COPY }
    if (fileCopyCount <= 0) return false
    val totalFileBytes = entries.totalFileBytes
    if (totalFileBytes <= 0L) return false
    val averageFileBytes = totalFileBytes / fileCopyCount
    return entries.totalSize <= 1 || averageFileBytes > TASK_SMALL_FILE_METRIC_MAX_AVERAGE_BYTES
}

internal fun selectRuntimeSmallFileArchiveBatches(
    queuedEntries: List<TaskRuntimeQueuedEntry>,
    destinationRootPath: String,
    destinationSeparator: String,
): RuntimeSmallFileArchiveSelection {
    val archiveCandidates = queuedEntries.filter { queuedEntry ->
        queuedEntry.entry.kind == TaskRuntimeEntryKind.FILE_COPY && queuedEntry.entry.size > 0L
    }
    val nonArchiveEntries = queuedEntries.filterNot { queuedEntry ->
        queuedEntry.entry.kind == TaskRuntimeEntryKind.FILE_COPY && queuedEntry.entry.size > 0L
    }
    if (archiveCandidates.isEmpty()) {
        return RuntimeSmallFileArchiveSelection(batches = emptyList(), remainingEntries = queuedEntries)
    }
    val safeSeparator = destinationSeparator.ifBlank { "/" }
    val trimmedRoot = destinationRootPath.trim()
    val rootPrefix = when {
        trimmedRoot == "/" || trimmedRoot == "\\" -> safeSeparator
        else -> trimmedRoot.trimEnd('/', '\\')
    }
    if (rootPrefix.isBlank()) {
        return RuntimeSmallFileArchiveSelection(batches = emptyList(), remainingEntries = queuedEntries)
    }

    fun relativePathFor(entry: TaskRuntimeQueuedEntry): String {
        val destinationPath = entry.entry.dest.path
        if (destinationPath == rootPrefix) return ""
        val rootWithSeparator = if (rootPrefix.endsWith(safeSeparator)) rootPrefix else rootPrefix + safeSeparator
        if (!destinationPath.startsWith(rootWithSeparator)) return ""
        return destinationPath
            .removePrefix(rootWithSeparator)
            .replace('\\', '/')
    }

    val archiveSelection = selectSmallFileArchiveBatches(
        items = archiveCandidates,
        sourcePath = { queuedEntry -> queuedEntry.entry.src.path },
        relativePath = { queuedEntry -> relativePathFor(queuedEntry) },
        size = { queuedEntry -> queuedEntry.entry.size },
    )
    return RuntimeSmallFileArchiveSelection(
        batches = archiveSelection.batches.map { batch ->
            RuntimeSmallFileArchiveBatch(
                queuedEntries = batch.items,
                requestEntries = batch.requestEntries,
            )
        },
        remainingEntries = nonArchiveEntries + archiveSelection.remainingItems,
    )
}

private data class PendingFileOperation(
    val src: FileSimpleInfo,
    val dest: FileSimpleInfo,
    val replaceTarget: FileSimpleInfo? = null,
)

internal data class CopyQueueBuildResult(
    val entries: TaskRuntimeQueueEntriesByCategory,
    val protectedSourceDirectories: Set<String> = emptySet(),
    val skippedCount: Int = 0,
    val sourceSeparator: String = "/",
)

internal fun buildCopyQueueEntriesForOperation(
    src: FileSimpleInfo,
    dest: FileSimpleInfo,
    sourceSeparator: String,
    ignoreMatcher: ResolvedIgnoreMatcher?,
    children: List<FileSimpleInfo> = emptyList(),
): CopyQueueBuildResult {
    if (ignoreMatcher?.matchesOperationSkip(src.path, src.isDirectory) == true) {
        return CopyQueueBuildResult(
            entries = TaskRuntimeQueueEntriesByCategory(),
            skippedCount = 1,
            sourceSeparator = sourceSeparator,
        )
    }

    if (!src.isDirectory) {
        val entry = buildTaskRuntimeCopyQueueEntry(
            order = 0,
            src = src,
            dest = dest,
        )
        return CopyQueueBuildResult(
            entries = if (src.size == 0L) {
                TaskRuntimeQueueEntriesByCategory(emptyFiles = listOf(entry))
            } else {
                TaskRuntimeQueueEntriesByCategory(files = listOf(entry))
            },
            sourceSeparator = sourceSeparator,
        )
    }

    val filteredChildren = filterIgnoredOperationEntries(
        root = src,
        entries = children,
        matcher = ignoreMatcher,
        separator = sourceSeparator,
    )
    val directories = (listOf(src) + filteredChildren.entries.filter { entry -> entry.isDirectory })
        .sortedWith(
            compareBy<FileSimpleInfo> { entry -> entry.path.pathLevel() }
                .thenBy { entry -> entry.path }
        )
        .mapIndexed { index, entry ->
            buildTaskRuntimeCopyQueueEntry(index, entry, entry.toCopyDestination(src, dest))
        }
    val files = filteredChildren.entries
        .filter { entry -> !entry.isDirectory && entry.size != 0L }
        .sortedWith(
            compareBy<FileSimpleInfo> { entry -> entry.path.pathLevel() }
                .thenBy { entry -> entry.path }
        )
        .mapIndexed { index, entry ->
            buildTaskRuntimeCopyQueueEntry(index, entry, entry.toCopyDestination(src, dest))
        }
    val emptyFiles = filteredChildren.entries
        .filter { entry -> !entry.isDirectory && entry.size == 0L }
        .sortedWith(
            compareBy<FileSimpleInfo> { entry -> entry.path.pathLevel() }
                .thenBy { entry -> entry.path }
        )
        .mapIndexed { index, entry ->
            buildTaskRuntimeCopyQueueEntry(index, entry, entry.toCopyDestination(src, dest))
        }
    return CopyQueueBuildResult(
        entries = TaskRuntimeQueueEntriesByCategory(
            directories = directories,
            emptyFiles = emptyFiles,
            files = files,
        ),
        protectedSourceDirectories = filteredChildren.protectedSourceDirectories,
        skippedCount = filteredChildren.skippedCount,
        sourceSeparator = sourceSeparator,
    )
}

internal fun buildDeleteQueueEntriesFromCopyPlan(
    copyPlan: CopyQueueBuildResult,
    stage: TaskRuntimeStage,
): TaskRuntimeQueueEntriesByCategory {
    val sourceEntries = (copyPlan.entries.files + copyPlan.entries.emptyFiles + copyPlan.entries.directories)
        .map { entry -> entry.toOperationSourceFileSimpleInfo() }
    val files = sourceEntries
        .filterNot { entry -> entry.isDirectory }
        .sortedWith(
            compareByDescending<FileSimpleInfo> { entry -> entry.path.pathLevel() }
                .thenBy { entry -> entry.path }
        )
        .mapIndexed { index, entry ->
            buildTaskRuntimeDeleteQueueEntry(
                order = index,
                stage = stage,
                target = entry,
            )
        }
    val directories = sourceEntries
        .filter { entry -> entry.isDirectory }
        .filterNot { entry ->
            normalizeQueuePath(entry.path, copyPlan.sourceSeparator) in copyPlan.protectedSourceDirectories
        }
        .sortedWith(
            compareByDescending<FileSimpleInfo> { entry -> entry.path.pathLevel() }
                .thenBy { entry -> entry.path }
        )
        .mapIndexed { index, entry ->
            buildTaskRuntimeDeleteQueueEntry(
                order = index,
                stage = stage,
                target = entry,
            )
        }
    return TaskRuntimeQueueEntriesByCategory(directories = directories, files = files)
}

private fun buildTaskRuntimeCopyQueueEntry(
    order: Int,
    src: FileSimpleInfo,
    dest: FileSimpleInfo,
): TaskRuntimeQueueEntry {
    return TaskRuntimeQueueEntry(
        entryId = buildTaskRetryEntryKey(
            stage = TaskRetryStage.COPY,
            srcPath = src.path,
            srcProtocol = src.protocol,
            srcProtocolId = src.protocolId,
            destPath = dest.path,
            destProtocol = dest.protocol,
            destProtocolId = dest.protocolId,
        ),
        stage = TaskRuntimeStage.COPY,
        kind = if (src.isDirectory) {
            TaskRuntimeEntryKind.DIRECTORY_CREATE
        } else if (src.size == 0L) {
            TaskRuntimeEntryKind.EMPTY_FILE_CREATE
        } else {
            TaskRuntimeEntryKind.FILE_COPY
        },
        order = order,
        src = src.toEndpointRef(),
        dest = dest.toEndpointRef(),
        isDirectory = src.isDirectory,
        size = src.size,
    )
}

private fun buildTaskRuntimeDeleteQueueEntry(
    order: Int,
    stage: TaskRuntimeStage,
    target: FileSimpleInfo,
): TaskRuntimeQueueEntry {
    val retryStage = when (stage) {
        TaskRuntimeStage.COPY -> TaskRetryStage.COPY
        TaskRuntimeStage.DELETE_SOURCE -> TaskRetryStage.DELETE_SOURCE
        TaskRuntimeStage.DELETE -> TaskRetryStage.DELETE
    }
    return TaskRuntimeQueueEntry(
        entryId = buildTaskRetryEntryKey(
            stage = retryStage,
            srcPath = target.path,
            srcProtocol = target.protocol,
            srcProtocolId = target.protocolId,
            destPath = "",
            destProtocol = FileProtocol.Local,
            destProtocolId = "",
        ),
        stage = stage,
        kind = when (stage) {
            TaskRuntimeStage.DELETE_SOURCE -> TaskRuntimeEntryKind.SOURCE_DELETE
            TaskRuntimeStage.DELETE -> TaskRuntimeEntryKind.TARGET_DELETE
            TaskRuntimeStage.COPY -> TaskRuntimeEntryKind.FILE_COPY
        },
        order = order,
        src = target.toEndpointRef(),
        isDirectory = target.isDirectory,
        size = target.size,
    )
}

private fun TaskRuntimeQueueEntry.toOperationSourceFileSimpleInfo(): FileSimpleInfo {
    return buildRetryFileSimpleInfo(
        path = src.path,
        protocol = src.protocol,
        protocolId = src.protocolId,
        isDirectory = isDirectory,
        size = size,
    )
}

private fun normalizeQueuePath(path: String, separator: String): String {
    val normalizedSeparator = separator.ifBlank { "/" }
    var normalized = path.trim()
    if (normalizedSeparator == "/") {
        normalized = normalized.replace('\\', '/')
    } else {
        normalized = normalized.replace("/", normalizedSeparator)
    }
    while (normalized.length > normalizedSeparator.length && normalized.endsWith(normalizedSeparator)) {
        normalized = normalized.dropLast(normalizedSeparator.length)
    }
    return normalized.ifBlank { normalizedSeparator }
}

private fun TaskRuntimeStage.orderedQueueCategories(): List<TaskRuntimeQueueCategory> {
    return when (this) {
        TaskRuntimeStage.COPY -> listOf(
            TaskRuntimeQueueCategory.DIRECTORIES,
            TaskRuntimeQueueCategory.EMPTY_FILES,
            TaskRuntimeQueueCategory.FILES,
        )

        TaskRuntimeStage.DELETE_SOURCE,
        TaskRuntimeStage.DELETE -> listOf(
            TaskRuntimeQueueCategory.FILES,
            TaskRuntimeQueueCategory.DIRECTORIES,
        )
    }
}

class FileState : KoinComponent {
    val taskState: TaskState by inject()
    private val database: FileManagerDatabase by inject()
    val fileBookmarkState: FileBookmarkState by inject()
    val fileFavoriteState: FileFavoriteState by inject()
    private val fileRecentState: FileRecentState by inject()
    val deviceState: DeviceState by inject()
    private val networkState: NetworkState by inject()
    private val mainState: MainState by inject()
    val mainScope = MainScope()
    private var externalShareHandlingDepth = 0

    private val _isExternalShareHandling: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isExternalShareHandling: StateFlow<Boolean> = _isExternalShareHandling

    private val homePath = PathUtils.getHomePath().ifBlank { PathUtils.getAppPath() }

    // 每个磁盘在当前会话中的最后路径缓存。
    private val lastPathsByDisk = mutableMapOf<String, String>()

    val fileAndFolder = mutableStateListOf<FileSimpleInfo>()
    private val scrollPositions = mutableStateMapOf<String, FileScrollPosition>()

    private val _rootPath: MutableStateFlow<PathInfo> = MutableStateFlow(PathInfo("", 0, 0))
    val rootPath: StateFlow<PathInfo> = _rootPath
    private val _rootPaths: MutableStateFlow<List<PathInfo>> = MutableStateFlow(listOf(PathInfo("", 0, 0)))
    val rootPaths: StateFlow<List<PathInfo>> = _rootPaths

    init {
        PathUtils.getRootPaths().onSuccess {
            _rootPaths.value = it
            _rootPath.value = it.firstOrNull() ?: PathInfo("", 0, 0)
        }
    }

    // 更新根路径并刷新文件列表
    suspend fun updateRootPath(value: PathInfo) {
        _rootPath.value = value
        updateFileAndFolder()
    }

    private val _path: MutableStateFlow<String> = MutableStateFlow(homePath)
    val path: StateFlow<String> = _path

    // 更新当前路径并处理滚动位置缓存
    suspend fun updatePath(value: String) {
        cancelListRequestsForDesk(_deskType.value)
        val oldPath = _path.value
        if (oldPath != value) {
            val separator = _deskType.value.pathSeparator
            if (isParentPath(value, oldPath, separator)) {
                clearScrollPositionsUnder(value, separator)
            }
        }
        _path.value = value
        val pathInfo =
            _rootPaths.value
                .sortedByDescending { it.path.pathLevel() }
                .firstOrNull { value.indexOf(it.path) == 0 }
        if (pathInfo != null) {
            _rootPath.value = pathInfo
        }

        rememberPathForDesk(_deskType.value, value)
        updateFileAndFolder()
    }

    // 记录磁盘在当前会话中的最后访问路径。
    private fun rememberPathForDesk(desk: DiskBase, path: String) {
        if (path.isBlank()) return
        lastPathsByDisk[buildDiskPathKey(desk)] = path
    }

    // 获取磁盘在当前会话中的最后访问路径。
    private fun rememberedPathForDesk(desk: DiskBase): String? {
        return lastPathsByDisk[buildDiskPathKey(desk)]
    }

    // 仅用于页面列表请求的批次标识，切换时用来取消旧请求。
    private fun buildListRequestBatchId(desk: DiskBase): String {
        return "file-list:${buildDiskPathKey(desk)}"
    }

    private suspend fun cancelListRequestsForDesk(desk: DiskBase) {
        val batchId = buildListRequestBatchId(desk)
        when (desk) {
            is Device -> {
                desk.host.values.forEach { manager ->
                    runCatching { manager.cancelBatch(batchId, "取消列表请求") }
                }
            }

            is Share -> {
                runCatching { desk.clientManager.cancelBatch(batchId, "取消列表请求") }
            }

            is NetworkAccess -> {
                runCatching { desk.cancelBatch(batchId, "取消列表请求") }
            }
        }
    }

    // 记录目录滚动位置
    fun updateScrollPosition(path: String, index: Int, offset: Int) {
        scrollPositions[path] = FileScrollPosition(index, offset)
    }

    // 获取目录滚动位置
    fun getScrollPosition(path: String): FileScrollPosition? = scrollPositions[path]

    // 清理子路径的滚动位置缓存
    private fun clearScrollPositionsUnder(parentPath: String, separator: String) {
        if (scrollPositions.isEmpty()) return
        val normalizedParent = normalizePath(parentPath, separator)
        val prefix = if (normalizedParent == separator) normalizedParent else normalizedParent + separator
        val keysToRemove = scrollPositions.keys.filter { path ->
            val normalizedPath = normalizePath(path, separator)
            normalizedPath != normalizedParent && normalizedPath.startsWith(prefix)
        }
        keysToRemove.forEach(scrollPositions::remove)
    }

    // 判断是否为父路径关系
    private fun isParentPath(parentPath: String, childPath: String, separator: String): Boolean {
        val normalizedParent = normalizePath(parentPath, separator)
        val normalizedChild = normalizePath(childPath, separator)
        if (normalizedParent == normalizedChild) return false
        val prefix = if (normalizedParent == separator) normalizedParent else normalizedParent + separator
        return normalizedChild.startsWith(prefix)
    }

    // 归一化路径用于比较
    private fun normalizePath(path: String, separator: String): String {
        var normalized = path.trim()
        if (normalized == separator) return separator
        while (normalized.endsWith(separator) && normalized.length > separator.length) {
            normalized = normalized.dropLast(separator.length)
        }
        return normalized
    }

    private val _deskType: MutableStateFlow<DiskBase> = MutableStateFlow(Local())
    val deskType: StateFlow<DiskBase> = _deskType

    fun beginExternalShareHandling() {
        externalShareHandlingDepth += 1
        _isExternalShareHandling.value = true
    }

    fun endExternalShareHandling() {
        externalShareHandlingDepth = (externalShareHandlingDepth - 1).coerceAtLeast(0)
        _isExternalShareHandling.value = externalShareHandlingDepth > 0
    }

    // 切换桌面类型并刷新路径与主题
    fun updateDesk(
        protocol: FileProtocol,
        type: DiskBase,
        isRefresh: Boolean = true,
        pathOverride: String? = null
    ) {
        val previousDesk = _deskType.value
        if (previousDesk == type) {
            val overridePath = resolveSameDeskPathOverride(_path.value, pathOverride) ?: return
            if (!isRefresh) {
                _path.value = overridePath
                rememberPathForDesk(type, overridePath)
                return
            }
            mainScope.launch {
                updatePath(overridePath)
            }
            return
        }
        rememberPathForDesk(previousDesk, _path.value)
        _deskType.value = type
        if (!isRefresh) return
        mainScope.launch {
            withContext(Dispatchers.Default) {
                cancelListRequestsForDesk(previousDesk)
                fileBookmarkState.load()
                val rememberedPath = resolveRememberedPath(
                    pathOverride,
                    rememberedPathForDesk(type)
                )
                val rootPaths = getRootPaths()
                if (rootPaths.isNotEmpty()) {
                    val rootPath = if (rememberedPath != null) {
                        rootPaths.firstOrNull { item -> rememberedPath.startsWith(item.path) } ?: rootPaths.first()
                    } else {
                        rootPaths.first()
                    }
                    _rootPath.value = rootPath
                }

                // 如果切换到远程设备,获取并应用远程设备的主题
                if (type is Device) {
                    try {
                        val isDark = mainState.currentDarkTheme.value
                        val themeResult = when {
                            type.host.isNotEmpty() -> {
                                type.host.values.firstOrNull()?.deviceRouteClient?.getDeviceTheme(isDark)
                            }

                            type.pathClient != null || type.bookmarkClient != null || type.fileClient != null -> {
                                deviceState.getWebRtcDeviceTheme(type.id, isDark)
                            }

                            else -> null
                        }

                        if (themeResult == null) {
                            LogKit.w("远程设备 ${type.id} 当前无可用主题通道")
                            mainState.setRemoteColorScheme(null)
                        } else {
                            themeResult.onSuccess { response ->
                                val colorScheme = response.colorScheme.toColorScheme()
                                LogKit.i("获取到远程设备ColorScheme (isDark=$isDark) 并应用")
                                mainState.setRemoteColorScheme(colorScheme)
                            }.onFailure { e ->
                                LogKit.w("获取远程设备主题失败: ${e.message}", e)
                                mainState.setRemoteColorScheme(null)
                            }
                        }
                    } catch (e: Exception) {
                        LogKit.e("获取远程设备主题异常: ${e.message}", e)
                        mainState.setRemoteColorScheme(null)
                    }

                    val homeBookmark =
                        fileBookmarkState.bookmarks.firstOrNull { item -> item.type == DrawerBookmarkType.Home }
                    if (homeBookmark != null) {
                        updatePath(homeBookmark.path)
                    } else {
                        if (rootPaths.isNotEmpty()) {
                            updatePath(rootPaths.first().path)
                        }
                    }
                } else {
                    // 切换回本地设备或Share，清除远程ColorScheme
                    mainState.setRemoteColorScheme(null)
                }

                if (rememberedPath != null) {
                    updatePath(rememberedPath)
                    return@withContext
                }

                if (type is Share) {
                    updatePath("/")
                    return@withContext
                }

                if (type is NetworkAccess) {
                    val fallbackRoot = if (type is Network) type.pathSeparator else "/"
                    val rootPath = rootPaths.firstOrNull()?.path ?: fallbackRoot
                    updatePath(rootPath)
                    return@withContext
                }

                updateFileAndFolder()
            }
        }
    }

    // 加载状态
    private val _isLoading: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    // 错误信息
    private val _exception: MutableStateFlow<Throwable?> = MutableStateFlow(null)
    val exception: StateFlow<Throwable?> = _exception

    // 获取指定路径下的文件与文件夹
    suspend fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> path.getFileAndFolder()
                is Device -> desk.paths.getList(path, batchId = buildListRequestBatchId(desk))
                is Share -> {
                    if (desk.protocol == ShareProtocol.System) {
                        when {
                            path == "/" -> "content://".getFileAndFolder()
                            path.startsWith("content://") -> path.getFileAndFolder()
                            else -> Result.failure(AuthorityException("系统分享不支持访问该路径"))
                        }
                    } else {
                        desk.getFileList(path, batchId = buildListRequestBatchId(desk))
                    }
                }

                is NetworkAccess -> desk.getList(path, batchId = buildListRequestBatchId(desk))
                else -> Result.failure(EmptyDataException())
            }
        }
    }

    // 刷新当前路径的文件列表
    suspend fun updateFileAndFolder() {
        cancelListRequestsForDesk(_deskType.value)
        _isLoading.value = true
        _exception.value = null
        fileAndFolder.clear()

        try {
            val fileAndFolderResult = getFileAndFolder(_path.value)
            if (fileAndFolderResult.isSuccess) {
                val files = fileAndFolderResult.getOrNull() ?: emptyList()
                fileAndFolder.addAll(files)

                mainScope.launch {
                    val (protocol, protocolId) = resolveFavoriteContext(_deskType.value)
                    runCatching {
                        fileFavoriteState.loadFavoritesForCurrentFiles(
                            protocol,
                            protocolId,
                            files.map { item -> item.path }
                        )
                    }
                }

                if (files.isEmpty()) {
                    _exception.value = EmptyDataException()
                }
            }

            if (fileAndFolderResult.isFailure) {
                val error = fileAndFolderResult.exceptionOrNull()
                if (error !is CancellationException) {
                    _exception.value = error
                }
            }
        } catch (e: Throwable) {
            if (e !is CancellationException) {
                _exception.value = e
            }
        } finally {
            _isLoading.value = false
        }
    }

    // 获取当前桌面的根路径列表
    suspend fun getRootPaths(): List<PathInfo> {
        val roots = withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> PathUtils.getRootPaths().getOrDefault(listOf())
                is Device -> desk.paths.getRootPaths().getOrDefault(listOf())
                is Share -> listOf(PathInfo("/", 0L, 0L))
                is NetworkAccess -> desk.getRootPaths()
                else -> listOf()
            }
        }
        _rootPaths.value = roots
        return roots
    }

    // 获取文件详细信息
    suspend fun getFileInfo(path: String): Result<FileInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.getFileInfo(path)
                is Device -> desk.files.getInfo(path)
                is Share -> if (desk.protocol == ShareProtocol.System) {
                    when {
                        path == "/" -> Result.success(
                            FileInfo.pathFileInfo("/").copy(
                                protocol = FileProtocol.Share,
                                protocolId = SYSTEM_SHARE_DESK_ID
                            )
                        )

                        path.startsWith("content://") -> FileUtils.getFileInfo(path)
                        else -> Result.failure(AuthorityException("系统分享不支持访问该路径"))
                    }
                } else Result.failure(Exception("获取失败"))

                else -> Result.failure(Exception("获取失败"))
            }
        }
    }

    // 重命名文件或文件夹
    suspend fun rename(path: String, oldName: String, newName: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            val result = when (val desk = _deskType.value) {
                is Local -> FileUtils.rename(path, oldName, newName)
                is Device -> {
                    val renameResults = desk.files.rename(listOf(RenameInfo(path, oldName, newName)))
                    renameResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("重命名失败"))
                        },
                        onFailure = { throwable -> Result.failure(throwable) }
                    )
                }

                is NetworkAccess -> desk.rename(path, oldName, newName)

                else -> Result.failure(Exception("修改失败"))
            }
            if (result.getOrNull() == true) {
                updateFileAndFolder()
            }
            result
        }
    }

    // 创建文件夹
    suspend fun createFolder(path: String, name: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.createFolder("$path${PathUtils.getPathSeparator()}$name")
                is Device -> {
                    val createResults = desk.files.createFolders(listOf("$path${desk.pathSeparator}$name"))
                    createResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("创建文件夹失败"))
                        },
                        onFailure = { throwable -> Result.failure(throwable) }
                    )
                }

                is NetworkAccess -> desk.createFolder(path, name)

                else -> Result.failure(Exception("创建文件夹失败"))
            }
        }
    }

    // 创建文件
    suspend fun createFile(path: String, name: String): Result<Boolean> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.createFile("$path${PathUtils.getPathSeparator()}$name")
                is Device -> {
                    val createResults = desk.files.createFiles(listOf("$path${desk.pathSeparator}$name"))
                    createResults.fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("创建文件失败"))
                        },
                        onFailure = { throwable -> Result.failure(throwable) }
                    )
                }

                is NetworkAccess -> desk.createFile(path, name)

                else -> Result.failure(Exception("创建文件失败"))
            }
        }
    }

    // 提交并执行删除任务
    fun deleteFile(task: Task, deleteFileSimpleInfo: FileSimpleInfo) {
        LogKit.i("开始删除文件: ${deleteFileSimpleInfo.path}")
        taskState.addOrUpdate(task)
        taskState.registerTaskHandler(task) {
            try {
                val result = executeDeleteTask(task, deleteFileSimpleInfo)
                if (result.isSuccess && result.getOrDefault(false)) {
                    finishSuccessfulTask(task)
                } else {
                    val message = taskState.resolveTaskFailureMessage(
                        task = task,
                        preferredPath = deleteFileSimpleInfo.path,
                        error = result.exceptionOrNull(),
                        fallback = "删除失败",
                    )
                    taskState.putResult(task, deleteFileSimpleInfo.path, message)
                    taskState.updateStatus(task, StatusEnum.FAILURE)
                }
                updateFileAndFolder()
            } finally {
                taskState.clearSignals(task.key)
            }
        }
    }

    // 提交并执行复制任务
    fun enqueueCopyFile(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ) {
        LogKit.i("开始复制文件: ${srcFileSimpleInfo.path} -> ${destFileSimpleInfo.path}")
        taskState.addOrUpdate(task)
        taskState.registerTaskHandler(task) {
            try {
                val result = executeCopyTask(task, srcFileSimpleInfo, destFileSimpleInfo)
                if (result.isSuccess && result.getOrDefault(false)) {
                    finishSuccessfulTask(task)
                    updateFileAndFolder()
                } else {
                    val message = taskState.resolveTaskFailureMessage(
                        task = task,
                        preferredPath = destFileSimpleInfo.path,
                        error = result.exceptionOrNull(),
                        fallback = "文件复制失败",
                    )
                    taskState.updateStatus(task, StatusEnum.FAILURE)
                    taskState.putResult(task, destFileSimpleInfo.path, message)
                }
            } finally {
                taskState.clearSignals(task.key)
            }
        }
    }

    init {
        mainScope.launch {
            withContext(Dispatchers.Default) {
                // 预热根路径，避免依赖 AppBar 首项进入可见区后才初始化 rootPath。
                getRootPaths()
                updateFileAndFolder()
            }
        }
    }


    // 执行复制任务（本地/远程/共享）
    suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo
    ): Result<Boolean> {
        val cancellation = CancellationException("任务已取消")

        // 校验任务暂停/取消状态
        suspend fun ensureRunningOrThrow() {
            if (!taskState.awaitIfPaused(task.key)) {
                throw cancellation
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw cancellation
            }
        }

        return try {
            ensureRunningOrThrow()
            val result = withContext(Dispatchers.Default) {
                // Share/Network -> Local 必须先于通用 DirectToLocal 命中，
                // 否则会错误走本地文件复制实现，远程保存大文件时会失败。
                val copyRoute = resolveCopyRoute(
                    srcProtocol = srcFileSimpleInfo.protocol,
                    destProtocol = destFileSimpleInfo.protocol,
                    srcProtocolId = srcFileSimpleInfo.protocolId
                )
                LogKit.d(
                    "复制开始: task=${task.key}, route=$copyRoute, " +
                            "src=${srcFileSimpleInfo.protocol}:${srcFileSimpleInfo.protocolId}:${srcFileSimpleInfo.path}, " +
                            "dest=${destFileSimpleInfo.protocol}:${destFileSimpleInfo.protocolId}:${destFileSimpleInfo.path}"
                )
                when (copyRoute) {
                    CopyRoute.LocalToLocal,
                    CopyRoute.DirectToLocal,
                    CopyRoute.SystemShareToLocal -> {
                        srcFileSimpleInfo.copyTo(task, destFileSimpleInfo.path, taskState)
                    }

                    CopyRoute.DeviceRoute -> {
                        ensureRunningOrThrow()
                        val device = when {
                            srcFileSimpleInfo.protocol == FileProtocol.Device ->
                                resolveDevice(_deskType.value, srcFileSimpleInfo.protocolId)

                            destFileSimpleInfo.protocol == FileProtocol.Device ->
                                resolveDevice(_deskType.value, destFileSimpleInfo.protocolId)

                            else -> null
                        }
                        if (device == null) {
                            val currentDeskDeviceId = (_deskType.value as? Device)?.id.orEmpty()
                            val knownDevices =
                                deviceState.devices.joinToString(prefix = "[", postfix = "]") { item -> item.id }
                            val knownSocketDevices =
                                deviceState.socketDevices.joinToString(prefix = "[", postfix = "]") { item ->
                                    "${item.id}:${item.transportType}:${item.connectType}"
                                }
                            LogKit.w(
                                "设备复制未找到设备: task=${task.key}, " +
                                        "src=${srcFileSimpleInfo.protocol}:${srcFileSimpleInfo.protocolId}:${srcFileSimpleInfo.path}, " +
                                        "dest=${destFileSimpleInfo.protocol}:${destFileSimpleInfo.protocolId}:${destFileSimpleInfo.path}, " +
                                        "currentDeskDeviceId=$currentDeskDeviceId, " +
                                        "knownDevices=$knownDevices, " +
                                        "knownSocketDevices=$knownSocketDevices"
                            )
                        }
                        val copyResult = device?.files?.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
                            ?: Result.failure(EmptyDataException())
                        if (copyResult.isFailure) {
                            LogKit.e(
                                "设备复制失败: task=${task.key}, deviceId=${device?.id ?: ""}, " +
                                        "src=${srcFileSimpleInfo.path}, dest=${destFileSimpleInfo.path}",
                                copyResult.exceptionOrNull()
                            )
                        }
                        copyResult
                    }

                    CopyRoute.ShareToLocal -> {
                        ensureRunningOrThrow()
                        val share: Share =
                            deviceState.shares.firstOrNull { item -> item.id == srcFileSimpleInfo.protocolId }
                                ?: return@withContext Result.failure(
                                    EmptyDataException()
                                )
                        share.copyTo(
                            task = task,
                            srcFileSimpleInfo = srcFileSimpleInfo,
                            destFileSimpleInfo = destFileSimpleInfo
                        )
                    }

                    CopyRoute.NetworkToLocal -> {
                        ensureRunningOrThrow()
                        val networkAccess = when (val desk = _deskType.value) {
                            is NetworkAccess -> if (
                                srcFileSimpleInfo.protocolId.isBlank() ||
                                desk.protocolId == srcFileSimpleInfo.protocolId
                            ) desk else null

                            else -> null
                        } ?: networkState.networks
                            .firstOrNull { item -> item.protocolId == srcFileSimpleInfo.protocolId }
                        networkAccess?.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
                            ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.LocalToNetwork -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = destFileSimpleInfo.protocolId,
                        )
                        networkAccess?.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
                            ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.NetworkToDevice -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = srcFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        val device = resolveDevice(
                            preferredDesk = _deskType.value,
                            deviceId = destFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        copyNetworkToDevice(
                            task = task,
                            source = srcFileSimpleInfo,
                            destination = destFileSimpleInfo,
                            networkAccess = networkAccess,
                            device = device,
                            ensureRunning = ::ensureRunningOrThrow,
                        )
                    }

                    CopyRoute.DeviceToNetwork -> {
                        ensureRunningOrThrow()
                        val device = resolveDevice(
                            preferredDesk = _deskType.value,
                            deviceId = srcFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        val networkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = destFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        copyDeviceToNetwork(
                            task = task,
                            source = srcFileSimpleInfo,
                            destination = destFileSimpleInfo,
                            device = device,
                            networkAccess = networkAccess,
                            ensureRunning = ::ensureRunningOrThrow,
                        )
                    }

                    CopyRoute.NetworkToNetwork -> {
                        ensureRunningOrThrow()
                        val sourceNetworkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = srcFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        val targetNetworkAccess = resolveNetworkAccess(
                            preferredDesk = _deskType.value,
                            protocolId = destFileSimpleInfo.protocolId,
                        ) ?: return@withContext Result.failure(EmptyDataException())
                        copyNetworkToNetwork(
                            task = task,
                            source = srcFileSimpleInfo,
                            destination = destFileSimpleInfo,
                            sourceNetworkAccess = sourceNetworkAccess,
                            targetNetworkAccess = targetNetworkAccess,
                        )
                    }

                    CopyRoute.Unsupported -> Result.failure(Exception("不支持复制"))
                }
            }
            if (result.isFailure && result.exceptionOrNull() is CancellationException) throw cancellation
            if (taskState.isTaskCancelled(task.key)) throw cancellation
            recordTransferDestinationIfNeeded(
                taskType = task.taskType,
                destination = destFileSimpleInfo,
                result = result,
                isTaskCancelled = false,
                record = fileRecentState::record,
            )
            result
        } catch (cancel: CancellationException) {
            val message = taskState.resolveTaskFailureMessage(
                task = task,
                preferredPath = destFileSimpleInfo.path,
                error = cancel,
                fallback = "任务已取消",
            )
            taskState.putResult(task, destFileSimpleInfo.path, message)
            taskState.updateStatus(task, StatusEnum.FAILURE)
            taskState.clearSignals(task.key)
            Result.failure(cancel)
        } catch (error: Exception) {
            LogKit.e(
                "复制执行异常: task=${task.key}, " +
                    "src=${srcFileSimpleInfo.protocol}:${srcFileSimpleInfo.protocolId}:${srcFileSimpleInfo.path}, " +
                    "dest=${destFileSimpleInfo.protocol}:${destFileSimpleInfo.protocolId}:${destFileSimpleInfo.path}",
                error,
            )
            Result.failure(error)
        }
    }

    /**
     * 在不切换当前 UI 磁盘上下文的情况下，执行跨端复制。
     * 用于同步任务场景：来源/目标端点由调用方显式提供。
     */
    suspend fun runCopyAcrossEndpoints(
        task: Task,
        src: FileSimpleInfo,
        dest: FileSimpleInfo,
        sourceDesk: DiskBase,
        targetDesk: DiskBase,
    ): Result<Boolean> {
        val cancellation = CancellationException("任务已取消")

        suspend fun ensureRunningOrThrow() {
            if (!taskState.awaitIfPaused(task.key)) {
                throw cancellation
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw cancellation
            }
        }

        return try {
            ensureRunningOrThrow()
            val result = withContext(Dispatchers.Default) {
                // 跨端同步与普通复制复用同一套路由规则，避免两处逻辑再次分叉。
                when (
                    resolveCopyRoute(
                        srcProtocol = src.protocol,
                        destProtocol = dest.protocol,
                        srcProtocolId = src.protocolId
                    )
                ) {
                    CopyRoute.LocalToLocal,
                    CopyRoute.DirectToLocal,
                    CopyRoute.SystemShareToLocal -> {
                        src.copyTo(task, dest.path, taskState)
                    }

                    CopyRoute.DeviceRoute -> {
                        ensureRunningOrThrow()
                        val device: Device? = when {
                            src.protocol == FileProtocol.Device -> {
                                resolveDevice(sourceDesk, src.protocolId)
                            }

                            dest.protocol == FileProtocol.Device -> {
                                resolveDevice(targetDesk, dest.protocolId)
                            }

                            else -> null
                        }
                        device?.files?.copyTo(task, src, dest) ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.ShareToLocal -> {
                        ensureRunningOrThrow()
                        val share: Share =
                            deviceState.shares.firstOrNull { item -> item.id == src.protocolId }
                                ?: return@withContext Result.failure(EmptyDataException())
                        share.copyTo(task = task, srcFileSimpleInfo = src, destFileSimpleInfo = dest)
                    }

                    CopyRoute.NetworkToLocal -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(sourceDesk, src.protocolId)
                        networkAccess?.copyTo(task, src, dest) ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.LocalToNetwork -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(targetDesk, dest.protocolId)
                        networkAccess?.copyTo(task, src, dest) ?: Result.failure(EmptyDataException())
                    }

                    CopyRoute.NetworkToDevice -> {
                        ensureRunningOrThrow()
                        val networkAccess = resolveNetworkAccess(sourceDesk, src.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        val device = resolveDevice(targetDesk, dest.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        copyNetworkToDevice(
                            task = task,
                            source = src,
                            destination = dest,
                            networkAccess = networkAccess,
                            device = device,
                            ensureRunning = ::ensureRunningOrThrow,
                        )
                    }

                    CopyRoute.DeviceToNetwork -> {
                        ensureRunningOrThrow()
                        val device = resolveDevice(sourceDesk, src.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        val networkAccess = resolveNetworkAccess(targetDesk, dest.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        copyDeviceToNetwork(
                            task = task,
                            source = src,
                            destination = dest,
                            device = device,
                            networkAccess = networkAccess,
                            ensureRunning = ::ensureRunningOrThrow,
                        )
                    }

                    CopyRoute.NetworkToNetwork -> {
                        ensureRunningOrThrow()
                        val sourceNetworkAccess = resolveNetworkAccess(sourceDesk, src.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        val targetNetworkAccess = resolveNetworkAccess(targetDesk, dest.protocolId)
                            ?: return@withContext Result.failure(EmptyDataException())
                        copyNetworkToNetwork(
                            task = task,
                            source = src,
                            destination = dest,
                            sourceNetworkAccess = sourceNetworkAccess,
                            targetNetworkAccess = targetNetworkAccess,
                        )
                    }

                    CopyRoute.Unsupported -> Result.failure(Exception("不支持复制"))
                }
            }
            if (result.isFailure && result.exceptionOrNull() is CancellationException) throw cancellation
            if (taskState.isTaskCancelled(task.key)) throw cancellation
            recordTransferDestinationIfNeeded(
                taskType = task.taskType,
                destination = dest,
                result = result,
                isTaskCancelled = false,
                record = fileRecentState::record,
            )
            result
        } catch (cancel: CancellationException) {
            val message = taskState.resolveTaskFailureMessage(
                task = task,
                preferredPath = dest.path,
                error = cancel,
                fallback = "任务已取消",
            )
            taskState.putResult(task, dest.path, message)
            taskState.updateStatus(task, StatusEnum.FAILURE)
            taskState.clearSignals(task.key)
            Result.failure(cancel)
        } catch (error: Exception) {
            LogKit.e(
                "跨端复制执行异常: task=${task.key}, " +
                    "src=${src.protocol}:${src.protocolId}:${src.path}, " +
                    "dest=${dest.protocol}:${dest.protocolId}:${dest.path}",
                error,
            )
            Result.failure(error)
        }
    }

    fun continueTask(task: Task) {
        val latestTask = taskState.getTask(task.key) ?: task
        if (!taskState.hasPendingRuntimeEntries(latestTask.key)) return
        val meta = taskState.loadRuntimeMeta(latestTask.key)
            ?: buildFallbackRuntimeMeta(latestTask, taskState.countPendingRuntimeEntries(latestTask.key))
        val resumedTask = latestTask.withStatus(StatusEnum.LOADING)
        taskState.addOrUpdate(resumedTask)
        val currentTask = taskState.getTask(latestTask.key) ?: resumedTask
        taskState.registerTaskHandler(currentTask) {
            try {
                val result = executePendingTask(currentTask, meta, resumedFromRecovery = true)
                if (result.isSuccess && result.getOrDefault(false)) {
                    taskState.delete(currentTask)
                    updateFileAndFolder()
                } else if (result.isFailure && result.exceptionOrNull() is CancellationException) {
                    taskState.updateStatus(currentTask, StatusEnum.FAILURE)
                } else {
                    val runState = taskState.loadRuntimeRunState(currentTask.key)
                    val latestMeta = taskState.loadRuntimeMeta(currentTask.key) ?: meta
                    val preferredPath = runState?.currentEntryPath
                        ?.takeIf { item -> item.isNotBlank() }
                        ?: latestMeta.target?.path?.takeIf { item -> item.isNotBlank() }
                        ?: latestMeta.source.path
                    val fallback = when (latestMeta.taskType) {
                        TaskType.Copy -> "复制失败"
                        TaskType.Move -> "移动失败"
                        TaskType.Delete -> "删除失败"
                    }
                    val message = taskState.resolveTaskFailureMessage(
                        task = currentTask,
                        preferredPath = preferredPath,
                        error = result.exceptionOrNull(),
                        fallback = fallback,
                    )
                    taskState.putResult(currentTask, preferredPath.orEmpty(), message)
                    taskState.updateStatus(currentTask, StatusEnum.FAILURE)
                }
            } finally {
                taskState.clearSignals(currentTask.key)
            }
        }
    }

    internal suspend fun executeCopyTask(
        task: Task,
        src: FileSimpleInfo,
        dest: FileSimpleInfo,
    ): Result<Boolean> {
        val meta = prepareCopyRuntime(task, src, dest)
        return executePendingTask(task, meta)
    }

    internal suspend fun executeMoveTask(
        task: Task,
        src: FileSimpleInfo,
        dest: FileSimpleInfo,
    ): Result<Boolean> {
        val meta = prepareMoveRuntime(task, src, dest)
        return executePendingTask(task, meta)
    }

    internal suspend fun executeDeleteTask(
        task: Task,
        target: FileSimpleInfo,
    ): Result<Boolean> {
        val meta = prepareDeleteRuntime(task, target)
        return executePendingTask(task, meta)
    }

    private fun finishSuccessfulTask(task: Task) {
        if (taskState.hasFailedRetryEntries(task)) {
            taskState.updateStatus(task, StatusEnum.SUCCESS)
        } else {
            taskState.delete(task)
        }
    }

    private suspend fun executePendingTask(
        task: Task,
        meta: TaskRuntimeMeta,
        resumedFromRecovery: Boolean = false,
    ): Result<Boolean> {
        var runtimeMeta = taskState.loadRuntimeMeta(task.key) ?: meta
        var runState = taskState.loadRuntimeRunState(task.key) ?: buildInitialRunState(task, runtimeMeta)
        if (resumedFromRecovery || runtimeMeta.resumedFromRecovery) {
            val pendingEntries = taskState.countPendingRuntimeEntries(task.key)
            if (pendingEntries != runtimeMeta.remainingEntries) {
                runtimeMeta = runtimeMeta.copy(
                    resumedFromRecovery = true,
                    totalEntries = runtimeMeta.totalEntries.coerceAtLeast(pendingEntries),
                    remainingEntries = pendingEntries,
                    updatedAt = Clock.System.now().toEpochMilliseconds(),
                )
            }
        }
        val totalEntries = runtimeMeta.totalEntries.coerceAtLeast(1)
        var processedEntries = (runtimeMeta.totalEntries - runtimeMeta.remainingEntries)
            .coerceAtLeast(0)
            .coerceAtMost(totalEntries)
        var activeQueue: PendingRuntimeQueue? = null
        var ackedSinceLastStateFlush = TASK_RUNTIME_STATE_FLUSH_INTERVAL
        var lastFlushedStage: TaskRuntimeStage? = null
        var lastFlushedCategory: TaskRuntimeQueueCategory? = null
        var lastFlushedQueueFile = ""
        var copyFileByteMetricsRestored = false
        val copyFileEntries = taskState.loadPendingRuntimeQueueEntries(
            taskKey = task.key,
            stage = TaskRuntimeStage.COPY,
            category = TaskRuntimeQueueCategory.FILES,
        ).map { queuedEntry -> queuedEntry.entry }
            .let { fileEntries ->
                TaskRuntimeQueueEntriesByCategory(files = fileEntries)
            }
        val copyByteTotal = copyFileEntries.totalFileBytes
        val shouldRestoreCopyByteMetrics = shouldUseCopyByteRuntimeMetrics(copyFileEntries)
        var lastReportedParallelCount = -1
        var lastParallelCountUpdatedAt = 0L

        fun reportRuntimeParallelCount(activeCount: Int, force: Boolean = false) {
            val normalizedCount = activeCount.coerceAtLeast(0)
            val now = Clock.System.now().toEpochMilliseconds()
            if (!force && normalizedCount == lastReportedParallelCount) return
            val shouldReport = force ||
                normalizedCount == 0 ||
                normalizedCount > lastReportedParallelCount ||
                now - lastParallelCountUpdatedAt >= 250L
            if (!shouldReport) return
            lastReportedParallelCount = normalizedCount
            lastParallelCountUpdatedAt = now
            taskState.putRuntimeParallelCount(task, normalizedCount)
        }

        fun flushRuntimeState(force: Boolean = false) {
            val queueChanged = runState.currentStage != lastFlushedStage ||
                runState.currentQueueCategory != lastFlushedCategory ||
                runState.currentQueueFile != lastFlushedQueueFile
            if (!force && !queueChanged && ackedSinceLastStateFlush < TASK_RUNTIME_STATE_FLUSH_INTERVAL) {
                return
            }
            taskState.saveRuntimeMeta(runtimeMeta)
            taskState.saveRuntimeRunState(runState)
            taskState.putOverallProgress(task, processedEntries.coerceAtMost(totalEntries), totalEntries)
            taskState.putRuntimeStatus(
                task = task,
                phase = TaskRuntimePhase.EXECUTING,
                stage = runState.currentStage,
                category = runState.currentQueueCategory,
                queueFile = runState.currentQueueFile.takeIf { item -> item.isNotBlank() },
                remainingEntries = runtimeMeta.remainingEntries,
                resumedFromRecovery = runtimeMeta.resumedFromRecovery,
            )
            runState.currentEntryPath
                .takeIf { item -> item.isNotBlank() }
                ?.let { path -> taskState.putValue(task, "path", path) }
            if (taskState.usesRuntimeItemMetrics(task) ||
                runState.currentStage == TaskRuntimeStage.DELETE_SOURCE ||
                runState.currentStage == TaskRuntimeStage.DELETE
            ) {
                taskState.putRuntimeItemProgress(task, processedEntries.coerceAtMost(totalEntries), totalEntries)
            }
            lastFlushedStage = runState.currentStage
            lastFlushedCategory = runState.currentQueueCategory
            lastFlushedQueueFile = runState.currentQueueFile
            ackedSinceLastStateFlush = 0
        }

        fun ackQueuedEntry(
            currentStage: TaskRuntimeStage,
            currentCategory: TaskRuntimeQueueCategory,
            queuedEntry: TaskRuntimeQueuedEntry,
            entryPath: String,
            lastError: String = "",
            entryId: String? = null,
        ) {
            taskState.ackRuntimeQueueEntry(
                taskKey = task.key,
                stage = currentStage,
                category = currentCategory,
                fileName = queuedEntry.fileName,
                entryId = entryId,
            )
            taskState.deleteRuntimeTransferCheckpoint(task.key, queuedEntry.entry.entryId)
            val remainingEntries = (runtimeMeta.remainingEntries - 1).coerceAtLeast(0)
            val ackAt = Clock.System.now().toEpochMilliseconds()
            processedEntries++
            runtimeMeta = runtimeMeta.copy(
                currentPhase = TaskRuntimePhase.EXECUTING,
                resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                remainingEntries = remainingEntries,
                lastError = lastError,
                updatedAt = ackAt,
            )
            runState = runState.copy(
                currentPhase = TaskRuntimePhase.EXECUTING,
                currentStage = currentStage,
                currentQueueCategory = currentCategory,
                currentQueueFile = queuedEntry.fileName,
                currentEntryPath = entryPath,
                lastAckedAt = ackAt,
            )
            ackedSinceLastStateFlush++
            flushRuntimeState()
        }

        suspend fun executeCopyDirectoryQueueAdaptive(currentQueue: PendingRuntimeQueue): Result<Boolean> {
            val stateMutex = Mutex()
            stateMutex.withLock {
                taskState.beginRuntimeDirectoryItemMetrics(
                    task,
                    completed = processedEntries.coerceAtMost(totalEntries),
                    total = totalEntries,
                    startedAt = runtimeMeta.createdAt,
                )
            }
            while (true) {
                ensureQueuedTaskRunning(task)
                val queuedEntries = taskState.loadPendingRuntimeQueueEntries(
                    taskKey = task.key,
                    stage = currentQueue.stage,
                    category = currentQueue.category,
                    limit = TASK_RUNTIME_ADAPTIVE_COPY_QUEUE_BATCH_SIZE,
                )
                if (queuedEntries.isEmpty()) {
                    return Result.success(true)
                }
                val queueEntries = queuedEntries.map { item -> item.entry }
                val endpointKind = resolveCopyQueueOperationEndpointKind(queueEntries)
                val operationConfig = resolveOperationParallelism(
                    endpointKind = endpointKind,
                    remoteRecommendedParallelism = resolveCopyQueueRemoteRecommendedParallelism(queueEntries),
                    remoteBusy = resolveCopyQueueRemoteBusy(queueEntries),
                )
                val result = executeDirectoryCreateQueueAdaptiveBatch(
                    queuedEntries = queuedEntries,
                    operationConfig = operationConfig,
                    ensureRunning = { ensureQueuedTaskRunning(task) },
                    dynamicMaxParallelismProvider = {
                        resolveOperationRuntimeMaxParallelism(
                            endpointKind = endpointKind,
                            remoteRecommendedParallelism = resolveCopyQueueRemoteRecommendedParallelism(queueEntries),
                            remoteBusy = resolveCopyQueueRemoteBusy(queueEntries),
                        )
                    },
                    createDirectory = { entry ->
                        val result = executeCopyQueueEntry(task, entry)
                        if (taskState.isTaskCancelled(task.key)) {
                            throw CancellationException("任务已取消")
                        }
                        result
                    },
                    onStarted = { queuedEntry, entryPath ->
                        stateMutex.withLock {
                            val startAt = Clock.System.now().toEpochMilliseconds()
                            runState = runState.copy(
                                currentPhase = TaskRuntimePhase.EXECUTING,
                                currentStage = currentQueue.stage,
                                currentQueueCategory = currentQueue.category,
                                currentQueueFile = queuedEntry.fileName,
                                currentEntryPath = entryPath,
                                lastStartedAt = startAt,
                            )
                            runtimeMeta = runtimeMeta.copy(
                                currentPhase = TaskRuntimePhase.EXECUTING,
                                resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                                lastError = "",
                                updatedAt = startAt,
                            )
                            flushRuntimeState()
                        }
                    },
                    onActiveParallelismChanged = { activeCount ->
                        stateMutex.withLock {
                            reportRuntimeParallelCount(activeCount)
                        }
                    },
                    onSuccess = { queuedEntry, entryPath ->
                        stateMutex.withLock {
                            ackQueuedEntry(
                                currentStage = currentQueue.stage,
                                currentCategory = currentQueue.category,
                                queuedEntry = queuedEntry,
                                entryPath = entryPath,
                                entryId = queuedEntry.entry.entryId,
                            )
                        }
                    },
                    onRetryableFailure = { queuedEntry, entryPath, message ->
                        LogKit.w("队列条目失败，已记录并继续: path=$entryPath, error=$message")
                        stateMutex.withLock {
                            ackQueuedEntry(
                                currentStage = currentQueue.stage,
                                currentCategory = currentQueue.category,
                                queuedEntry = queuedEntry,
                                entryPath = entryPath,
                                lastError = message,
                                entryId = queuedEntry.entry.entryId,
                            )
                        }
                    },
                )
                if (result.isFailure) {
                    stateMutex.withLock {
                        runtimeMeta = runtimeMeta.copy(
                            currentPhase = TaskRuntimePhase.EXECUTING,
                            resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                            lastError = result.exceptionOrNull()?.message.orEmpty(),
                            updatedAt = Clock.System.now().toEpochMilliseconds(),
                        )
                        flushRuntimeState(force = true)
                    }
                    return result
                }
            }
        }

        suspend fun executeCopyEmptyFileQueueAdaptive(currentQueue: PendingRuntimeQueue): Result<Boolean> {
            val stateMutex = Mutex()
            stateMutex.withLock {
                taskState.beginRuntimeItemMetrics(
                    task,
                    completed = processedEntries.coerceAtMost(totalEntries),
                    total = totalEntries,
                    startedAt = runtimeMeta.createdAt,
                )
            }
            while (true) {
                ensureQueuedTaskRunning(task)
                val queuedEntries = taskState.loadPendingRuntimeQueueEntries(
                    taskKey = task.key,
                    stage = currentQueue.stage,
                    category = currentQueue.category,
                    limit = TASK_RUNTIME_ADAPTIVE_COPY_QUEUE_BATCH_SIZE,
                )
                if (queuedEntries.isEmpty()) {
                    return Result.success(true)
                }
                val queueEntries = queuedEntries.map { item -> item.entry }
                val endpointKind = resolveCopyQueueOperationEndpointKind(queueEntries)
                val operationConfig = resolveOperationParallelism(
                    endpointKind = endpointKind,
                    remoteRecommendedParallelism = resolveCopyQueueRemoteRecommendedParallelism(queueEntries),
                    remoteBusy = resolveCopyQueueRemoteBusy(queueEntries),
                )
                val result = executeDirectoryCreateQueueAdaptiveBatch(
                    queuedEntries = queuedEntries,
                    operationConfig = operationConfig,
                    ensureRunning = { ensureQueuedTaskRunning(task) },
                    dynamicMaxParallelismProvider = {
                        resolveOperationRuntimeMaxParallelism(
                            endpointKind = endpointKind,
                            remoteRecommendedParallelism = resolveCopyQueueRemoteRecommendedParallelism(queueEntries),
                            remoteBusy = resolveCopyQueueRemoteBusy(queueEntries),
                        )
                    },
                    createDirectory = { entry ->
                        val result = executeCopyQueueEntry(task, entry)
                        if (taskState.isTaskCancelled(task.key)) {
                            throw CancellationException("任务已取消")
                        }
                        result
                    },
                    retryableFailureFallback = "创建空文件失败",
                    onStarted = { queuedEntry, entryPath ->
                        stateMutex.withLock {
                            val startAt = Clock.System.now().toEpochMilliseconds()
                            runState = runState.copy(
                                currentPhase = TaskRuntimePhase.EXECUTING,
                                currentStage = currentQueue.stage,
                                currentQueueCategory = currentQueue.category,
                                currentQueueFile = queuedEntry.fileName,
                                currentEntryPath = entryPath,
                                lastStartedAt = startAt,
                            )
                            runtimeMeta = runtimeMeta.copy(
                                currentPhase = TaskRuntimePhase.EXECUTING,
                                resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                                lastError = "",
                                updatedAt = startAt,
                            )
                            flushRuntimeState()
                        }
                    },
                    onActiveParallelismChanged = { activeCount ->
                        stateMutex.withLock {
                            reportRuntimeParallelCount(activeCount)
                        }
                    },
                    onSuccess = { queuedEntry, entryPath ->
                        stateMutex.withLock {
                            ackQueuedEntry(
                                currentStage = currentQueue.stage,
                                currentCategory = currentQueue.category,
                                queuedEntry = queuedEntry,
                                entryPath = entryPath,
                                entryId = queuedEntry.entry.entryId,
                            )
                        }
                    },
                    onRetryableFailure = { queuedEntry, entryPath, message ->
                        LogKit.w("队列条目失败，已记录并继续: path=$entryPath, error=$message")
                        stateMutex.withLock {
                            ackQueuedEntry(
                                currentStage = currentQueue.stage,
                                currentCategory = currentQueue.category,
                                queuedEntry = queuedEntry,
                                entryPath = entryPath,
                                lastError = message,
                                entryId = queuedEntry.entry.entryId,
                            )
                        }
                    },
                )
                if (result.isFailure) {
                    stateMutex.withLock {
                        runtimeMeta = runtimeMeta.copy(
                            currentPhase = TaskRuntimePhase.EXECUTING,
                            resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                            lastError = result.exceptionOrNull()?.message.orEmpty(),
                            updatedAt = Clock.System.now().toEpochMilliseconds(),
                        )
                        flushRuntimeState(force = true)
                    }
                    return result
                }
            }
        }

        suspend fun executeCopyFileQueueAdaptive(currentQueue: PendingRuntimeQueue): Result<Boolean> {
            val stateMutex = Mutex()
            stateMutex.withLock {
                if (shouldRestoreCopyByteMetrics && !copyFileByteMetricsRestored) {
                    taskState.restoreRuntimeByteMetrics(task, copyByteTotal, startedAt = runtimeMeta.createdAt)
                    copyFileByteMetricsRestored = true
                }
            }
            while (true) {
                ensureQueuedTaskRunning(task)
                val queuedEntries = taskState.loadPendingRuntimeQueueEntries(
                    taskKey = task.key,
                    stage = currentQueue.stage,
                    category = currentQueue.category,
                    limit = TASK_RUNTIME_ADAPTIVE_COPY_QUEUE_BATCH_SIZE,
                )
                if (queuedEntries.isEmpty()) {
                    return Result.success(true)
                }
                val queueEntries = queuedEntries.map { item -> item.entry }
                val endpointKind = resolveCopyQueueOperationEndpointKind(queueEntries)
                val operationConfig = resolveOperationParallelism(
                    endpointKind = endpointKind,
                    remoteRecommendedParallelism = resolveCopyQueueRemoteRecommendedParallelism(queueEntries),
                    remoteBusy = resolveCopyQueueRemoteBusy(queueEntries),
                )
                try {
                    suspend fun processCopyFileQueueEntries(entriesToProcess: List<TaskRuntimeQueuedEntry>) {
                        processItemsAdaptive(
                            items = entriesToProcess,
                            config = operationConfig,
                            ensureRunning = { ensureQueuedTaskRunning(task) },
                            dynamicMaxParallelismProvider = {
                                resolveOperationRuntimeMaxParallelism(
                                    endpointKind = endpointKind,
                                    remoteRecommendedParallelism = resolveCopyQueueRemoteRecommendedParallelism(queueEntries),
                                    remoteBusy = resolveCopyQueueRemoteBusy(queueEntries),
                                )
                            },
                            onActiveParallelismChanged = { activeCount ->
                                stateMutex.withLock {
                                    reportRuntimeParallelCount(activeCount)
                                }
                            },
                        ) { queuedEntry ->
                            val entry = queuedEntry.entry
                            val entryPath = entry.displayPath()
                            stateMutex.withLock {
                                val startAt = Clock.System.now().toEpochMilliseconds()
                                runState = runState.copy(
                                    currentPhase = TaskRuntimePhase.EXECUTING,
                                    currentStage = currentQueue.stage,
                                    currentQueueCategory = currentQueue.category,
                                    currentQueueFile = queuedEntry.fileName,
                                    currentEntryPath = entryPath,
                                    lastStartedAt = startAt,
                                )
                                runtimeMeta = runtimeMeta.copy(
                                    currentPhase = TaskRuntimePhase.EXECUTING,
                                    resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                                    lastError = "",
                                    updatedAt = startAt,
                                )
                                flushRuntimeState()
                            }

                            val result = executeCopyQueueEntry(task, entry)
                            val failure = result.exceptionOrNull()
                            if (failure is CancellationException) {
                                throw failure
                            }
                            if (taskState.isTaskCancelled(task.key)) {
                                throw CancellationException("任务已取消")
                            }
                            if (result.getOrNull() != true) {
                                val message = failure?.message ?: "任务执行失败"
                                if (!failure.isTaskLevelTransferFailure()) {
                                    LogKit.w("队列条目失败，已记录并继续: path=$entryPath, error=$message")
                                    stateMutex.withLock {
                                        ackQueuedEntry(
                                            currentStage = currentQueue.stage,
                                            currentCategory = currentQueue.category,
                                            queuedEntry = queuedEntry,
                                            entryPath = entryPath,
                                            lastError = message,
                                            entryId = entry.entryId,
                                        )
                                    }
                                    return@processItemsAdaptive
                                }
                                stateMutex.withLock {
                                    runtimeMeta = runtimeMeta.copy(
                                        currentPhase = TaskRuntimePhase.EXECUTING,
                                        resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                                        lastError = message,
                                        updatedAt = Clock.System.now().toEpochMilliseconds(),
                                    )
                                    flushRuntimeState(force = true)
                                }
                                throw failure ?: Exception(message)
                            }

                            stateMutex.withLock {
                                ackQueuedEntry(
                                    currentStage = currentQueue.stage,
                                    currentCategory = currentQueue.category,
                                    queuedEntry = queuedEntry,
                                    entryPath = entryPath,
                                    entryId = entry.entryId,
                                )
                            }
                        }
                    }

                    val archiveSelection = planRuntimeCopyArchiveSelection(
                        task = task,
                        queuedEntries = queuedEntries,
                        queueEntries = queueEntries,
                    )
                    val archiveCompletedEntryIds = if (archiveSelection != null && archiveSelection.batches.isNotEmpty()) {
                        processRuntimeCopyArchiveBatches(
                            task = task,
                            currentQueue = currentQueue,
                            selection = archiveSelection,
                            operationConfig = operationConfig,
                            stateMutex = stateMutex,
                            updateActiveParallelism = { activeCount -> reportRuntimeParallelCount(activeCount) },
                            ackQueuedEntry = ::ackQueuedEntry,
                            ensureRunning = { ensureQueuedTaskRunning(task) },
                            currentRuntimeMaxParallelism = {
                                resolveOperationRuntimeMaxParallelism(
                                    endpointKind = endpointKind,
                                    remoteRecommendedParallelism = resolveCopyQueueRemoteRecommendedParallelism(queueEntries),
                                    remoteBusy = resolveCopyQueueRemoteBusy(queueEntries),
                                )
                            },
                        )
                    } else {
                        emptySet()
                    }
                    val fallbackEntries = queuedEntries.filterNot { queuedEntry ->
                        queuedEntry.entry.entryId in archiveCompletedEntryIds
                    }
                    if (fallbackEntries.isNotEmpty()) {
                        processCopyFileQueueEntries(fallbackEntries)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    val exception = error as? Exception ?: Exception(error)
                    return Result.failure(exception)
                }
            }
        }

        suspend fun executeDeleteFileQueueAdaptive(currentQueue: PendingRuntimeQueue): Result<Boolean> {
            val stateMutex = Mutex()
            stateMutex.withLock {
                taskState.beginRuntimeItemMetrics(
                    task,
                    completed = processedEntries.coerceAtMost(totalEntries),
                    total = totalEntries,
                    startedAt = runtimeMeta.createdAt,
                )
            }
            while (true) {
                ensureQueuedTaskRunning(task)
                val queuedEntries = taskState.loadPendingRuntimeQueueEntries(
                    taskKey = task.key,
                    stage = currentQueue.stage,
                    category = currentQueue.category,
                    limit = TASK_RUNTIME_ADAPTIVE_DELETE_QUEUE_BATCH_SIZE,
                )
                if (queuedEntries.isEmpty()) {
                    return Result.success(true)
                }
                val queueEntries = queuedEntries.map { item -> item.entry }
                val endpointKind = resolveDeleteQueueOperationEndpointKind(queueEntries)
                val operationConfig = resolveOperationParallelism(
                    endpointKind = endpointKind,
                    remoteRecommendedParallelism = resolveDeleteQueueRemoteRecommendedParallelism(queueEntries),
                    remoteBusy = resolveDeleteQueueRemoteBusy(queueEntries),
                )
                try {
                    processItemsAdaptive(
                        items = queuedEntries,
                        config = operationConfig,
                        ensureRunning = { ensureQueuedTaskRunning(task) },
                        dynamicMaxParallelismProvider = {
                            resolveOperationRuntimeMaxParallelism(
                                endpointKind = endpointKind,
                                remoteRecommendedParallelism = resolveDeleteQueueRemoteRecommendedParallelism(queueEntries),
                                remoteBusy = resolveDeleteQueueRemoteBusy(queueEntries),
                            )
                        },
                        onActiveParallelismChanged = { activeCount ->
                            stateMutex.withLock {
                                reportRuntimeParallelCount(activeCount)
                            }
                        },
                    ) { queuedEntry ->
                        val entry = queuedEntry.entry
                        val entryPath = entry.displayPath()
                        stateMutex.withLock {
                            val startAt = Clock.System.now().toEpochMilliseconds()
                            runState = runState.copy(
                                currentPhase = TaskRuntimePhase.EXECUTING,
                                currentStage = currentQueue.stage,
                                currentQueueCategory = currentQueue.category,
                                currentQueueFile = queuedEntry.fileName,
                                currentEntryPath = entryPath,
                                lastStartedAt = startAt,
                            )
                            runtimeMeta = runtimeMeta.copy(
                                currentPhase = TaskRuntimePhase.EXECUTING,
                                resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                                lastError = "",
                                updatedAt = startAt,
                            )
                            flushRuntimeState()
                        }

                        val result = executeDeleteQueueEntry(task, entry)
                        val failure = result.exceptionOrNull()
                        if (failure is CancellationException) {
                            throw failure
                        }
                        if (taskState.isTaskCancelled(task.key)) {
                            throw CancellationException("任务已取消")
                        }
                        if (result.getOrNull() != true) {
                            val message = failure?.message ?: "任务执行失败"
                            if (!failure.isTaskLevelTransferFailure()) {
                                LogKit.w("队列条目失败，已记录并继续: path=$entryPath, error=$message")
                                stateMutex.withLock {
                                    ackQueuedEntry(
                                        currentStage = currentQueue.stage,
                                        currentCategory = currentQueue.category,
                                        queuedEntry = queuedEntry,
                                        entryPath = entryPath,
                                        lastError = message,
                                        entryId = entry.entryId,
                                    )
                                }
                                return@processItemsAdaptive
                            }
                            stateMutex.withLock {
                                runtimeMeta = runtimeMeta.copy(
                                    currentPhase = TaskRuntimePhase.EXECUTING,
                                    resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                                    lastError = message,
                                    updatedAt = Clock.System.now().toEpochMilliseconds(),
                                )
                                flushRuntimeState(force = true)
                            }
                            throw failure ?: Exception(message)
                        }

                        stateMutex.withLock {
                            ackQueuedEntry(
                                currentStage = currentQueue.stage,
                                currentCategory = currentQueue.category,
                                queuedEntry = queuedEntry,
                                entryPath = entryPath,
                                entryId = entry.entryId,
                            )
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    val exception = error as? Exception ?: Exception(error)
                    return Result.failure(exception)
                }
            }
        }

        try {
            taskState.putOverallProgress(task, processedEntries, totalEntries)
            val currentQueue = resolveNextPendingRuntimeQueue(
                taskKey = task.key,
                preferredStage = runState.currentStage,
                preferredCategory = runState.currentQueueCategory,
            )
            taskState.putRuntimeStatus(
                task = task,
                phase = TaskRuntimePhase.EXECUTING,
                stage = currentQueue?.stage,
                category = currentQueue?.category,
                queueFile = runState.currentQueueFile
                    .takeIf { item ->
                        item.isNotBlank() &&
                            runState.currentStage == currentQueue?.stage &&
                            runState.currentQueueCategory == currentQueue?.category
                    },
                remainingEntries = runtimeMeta.remainingEntries,
                resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
            )
            runState.currentEntryPath
                .takeIf { item -> item.isNotBlank() }
                ?.let { path -> taskState.putValue(task, "path", path) }
            while (true) {
                ensureQueuedTaskRunning(task)
                val currentQueue = activeQueue ?: resolveNextPendingRuntimeQueue(
                    taskKey = task.key,
                    preferredStage = runState.currentStage,
                    preferredCategory = runState.currentQueueCategory,
                )?.also { queue -> activeQueue = queue } ?: break
                val currentStage = currentQueue.stage
                val currentCategory = currentQueue.category
                if (currentStage == TaskRuntimeStage.COPY &&
                    currentCategory == TaskRuntimeQueueCategory.DIRECTORIES
                ) {
                    val parallelResult = executeCopyDirectoryQueueAdaptive(currentQueue)
                    if (parallelResult.isFailure) {
                        return parallelResult
                    }
                    activeQueue = null
                    continue
                }
                if (currentStage == TaskRuntimeStage.COPY &&
                    currentCategory == TaskRuntimeQueueCategory.EMPTY_FILES
                ) {
                    val parallelResult = executeCopyEmptyFileQueueAdaptive(currentQueue)
                    if (parallelResult.isFailure) {
                        return parallelResult
                    }
                    activeQueue = null
                    continue
                }
                if (currentStage == TaskRuntimeStage.COPY &&
                    currentCategory == TaskRuntimeQueueCategory.FILES
                ) {
                    val parallelResult = executeCopyFileQueueAdaptive(currentQueue)
                    if (parallelResult.isFailure) {
                        return parallelResult
                    }
                    activeQueue = null
                    continue
                }
                if ((currentStage == TaskRuntimeStage.DELETE_SOURCE || currentStage == TaskRuntimeStage.DELETE) &&
                    currentCategory == TaskRuntimeQueueCategory.FILES
                ) {
                    val parallelResult = executeDeleteFileQueueAdaptive(currentQueue)
                    if (parallelResult.isFailure) {
                        return parallelResult
                    }
                    activeQueue = null
                    continue
                }
                val queuedEntry = taskState.peekNextRuntimeQueueEntry(
                    taskKey = task.key,
                    stage = currentStage,
                    category = currentCategory,
                    preferredFile = runState.currentQueueFile
                        .takeIf { item ->
                            item.isNotBlank() &&
                                runState.currentStage == currentStage &&
                                runState.currentQueueCategory == currentCategory
                        },
                )
                if (queuedEntry == null) {
                    runState = runState.copy(
                        currentPhase = TaskRuntimePhase.EXECUTING,
                        currentStage = currentStage,
                        currentQueueCategory = currentCategory,
                        currentQueueFile = "",
                        currentEntryPath = "",
                    )
                    runtimeMeta = runtimeMeta.copy(
                        currentPhase = TaskRuntimePhase.EXECUTING,
                        resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                        updatedAt = Clock.System.now().toEpochMilliseconds(),
                    )
                    activeQueue = null
                    flushRuntimeState(force = true)
                    continue
                }
                val entry = queuedEntry.entry
                val entryPath = entry.displayPath()
                val startAt = Clock.System.now().toEpochMilliseconds()
                runState = runState.copy(
                    currentPhase = TaskRuntimePhase.EXECUTING,
                    currentStage = currentStage,
                    currentQueueCategory = currentCategory,
                    currentQueueFile = queuedEntry.fileName,
                    currentEntryPath = entryPath,
                    lastStartedAt = startAt,
                )
                runtimeMeta = runtimeMeta.copy(
                    currentPhase = TaskRuntimePhase.EXECUTING,
                    resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                    lastError = "",
                    updatedAt = startAt,
                )
                flushRuntimeState()

                val result = when (currentStage) {
                    TaskRuntimeStage.COPY -> executeCopyQueueEntry(task, entry)
                    TaskRuntimeStage.DELETE_SOURCE,
                    TaskRuntimeStage.DELETE -> executeDeleteQueueEntry(task, entry)
                }
                val failure = result.exceptionOrNull()
                if (failure is CancellationException) {
                    throw failure
                }
                if (taskState.isTaskCancelled(task.key)) {
                    throw CancellationException("任务已取消")
                }
                if (result.getOrNull() != true) {
                    val message = failure?.message ?: "任务执行失败"
                    if (!failure.isTaskLevelTransferFailure()) {
                        LogKit.w("队列条目失败，已记录并继续: path=$entryPath, error=$message")
                        ackQueuedEntry(
                            currentStage = currentStage,
                            currentCategory = currentCategory,
                            queuedEntry = queuedEntry,
                            entryPath = entryPath,
                            lastError = message,
                        )
                        continue
                    }
                    runtimeMeta = runtimeMeta.copy(
                        currentPhase = TaskRuntimePhase.EXECUTING,
                        resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                        lastError = message,
                        updatedAt = Clock.System.now().toEpochMilliseconds(),
                    )
                    flushRuntimeState(force = true)
                    return Result.failure(failure ?: Exception(message))
                }

                ackQueuedEntry(
                    currentStage = currentStage,
                    currentCategory = currentCategory,
                    queuedEntry = queuedEntry,
                    entryPath = entryPath,
                )
            }
            taskState.putOverallProgress(task, totalEntries, totalEntries)
            return Result.success(true)
        } catch (cancel: CancellationException) {
            return Result.failure(cancel)
        } catch (error: Exception) {
            runtimeMeta = runtimeMeta.copy(
                currentPhase = TaskRuntimePhase.EXECUTING,
                resumedFromRecovery = resumedFromRecovery || runtimeMeta.resumedFromRecovery,
                lastError = error.message.orEmpty(),
                updatedAt = Clock.System.now().toEpochMilliseconds(),
            )
            flushRuntimeState(force = true)
            return Result.failure(error)
        }
    }

    private suspend fun prepareCopyRuntime(
        task: Task,
        src: FileSimpleInfo,
        dest: FileSimpleInfo,
    ): TaskRuntimeMeta {
        taskState.loadRuntimeMeta(task.key)
            ?.takeIf { taskState.hasPendingRuntimeEntries(task.key) }
            ?.let { meta -> return meta }
        taskState.putCopyScanProgress(task)
        taskState.putRuntimeStatus(
            task = task,
            phase = TaskRuntimePhase.SCANNING,
            remainingEntries = 0,
            resumedFromRecovery = false,
        )
        val copyPlan = buildCopyQueueEntries(
            src = src,
            dest = dest,
            ensureRunning = { ensureQueuedTaskRunning(task) },
            requestBatchId = buildTaskScanRequestBatchId(task),
            onScanProgress = taskState.buildCopyScanProgressPublisher(task),
        )
        publishCompletedCopyScanProgress(task, copyPlan)
        recordIgnoredSkipCount(task, copyPlan)
        return persistQueuedRuntime(
            task = task,
            source = src.toEndpointRef(),
            target = dest.toEndpointRef(),
            entriesByStage = mapOf(TaskRuntimeStage.COPY to copyPlan.entries),
        )
    }

    suspend fun summarizeFileProperties(
        file: FileSimpleInfo,
        onProgress: suspend (FilePropertySummary) -> Unit = {},
    ): Result<FilePropertySummary> {
        return try {
            if (!file.isDirectory) {
                val summary = file.toSelectedFilePropertySummary()
                onProgress(summary)
                return Result.success(summary)
            }

            var summary = FilePropertySummary()
            collectDirectoryEntries(
                root = file,
                ensureRunning = { currentCoroutineContext().ensureActive() },
                onEntriesDiscovered = { entries ->
                    val delta = entries.toFilePropertySummary()
                    if (delta.hasContent()) {
                        summary += delta
                        onProgress(summary)
                    }
                },
            )
            Result.success(summary)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    suspend fun summarizeFileProperties(
        files: List<FileSimpleInfo>,
        onProgress: suspend (FilePropertySummary) -> Unit = {},
    ): Result<FilePropertySummary> {
        return try {
            if (files.isEmpty()) {
                val summary = FilePropertySummary()
                onProgress(summary)
                return Result.success(summary)
            }

            var summary = files.toSelectedFilePropertySummary()
            var firstError: Throwable? = null
            val summaryMutex = Mutex()
            onProgress(summary)

            val directories = files.filter { item -> item.isDirectory }
            if (directories.isNotEmpty()) {
                val directoriesByEndpoint = directories.groupBy { directory ->
                    directory.protocol to directory.protocolId
                }
                for ((endpoint, endpointDirectories) in directoriesByEndpoint) {
                    val (protocol, protocolId) = endpoint
                    val endpointKind = protocol.toTraversalEndpointKind()
                    processItemsAdaptive(
                        items = endpointDirectories,
                        config = resolveOperationParallelismForEndpoint(endpointKind, protocolId),
                        ensureRunning = { currentCoroutineContext().ensureActive() },
                        dynamicMaxParallelismProvider = {
                            resolveOperationRuntimeMaxForEndpoint(endpointKind, protocolId)
                        },
                    ) { directory ->
                        try {
                            collectDirectoryEntries(
                                root = directory,
                                ensureRunning = { currentCoroutineContext().ensureActive() },
                                onEntriesDiscovered = { entries ->
                                    val delta = entries.toFilePropertySummary()
                                    if (!delta.hasContent()) return@collectDirectoryEntries
                                    summaryMutex.withLock {
                                        summary += delta
                                        onProgress(summary)
                                    }
                                },
                            )
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Throwable) {
                            summaryMutex.withLock {
                                if (firstError == null) firstError = error
                            }
                        }
                    }
                }
            }

            firstError?.let { error -> Result.failure<FilePropertySummary>(error) }
                ?: Result.success(summary)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    private fun FileProtocol.toTraversalEndpointKind(): TraversalEndpointKind = when (this) {
        FileProtocol.Local -> TraversalEndpointKind.Local
        FileProtocol.Device -> TraversalEndpointKind.Device
        FileProtocol.Share -> TraversalEndpointKind.Share
        FileProtocol.Network -> TraversalEndpointKind.Network
    }

    private fun currentDeviceTransferStatus(protocolId: String) = resolveDevice(_deskType.value, protocolId)
        ?.paths
        ?.transferStatus()
        ?.clamped()
        ?.takeIf { status -> status.sampledAtMillis > 0L }

    private fun currentDeviceFileTransferStatus(protocolId: String) = resolveDevice(_deskType.value, protocolId)
        ?.let { device -> device.fileClient ?: device.host.values.firstOrNull()?.fileRouteClient }
        ?.transferStatus()
        ?.clamped()
        ?.takeIf { status -> status.sampledAtMillis > 0L }

    private fun currentDeviceTransferStatusBusy(protocolId: String): Boolean {
        val status = currentDeviceTransferStatus(protocolId) ?: return false
        return status.busy ||
            (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
    }

    private fun currentDeviceFileTransferStatusBusy(protocolId: String): Boolean {
        val status = currentDeviceFileTransferStatus(protocolId) ?: return false
        return status.busy ||
            (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
    }

    private fun resolveOperationParallelismForEndpoint(
        endpointKind: TraversalEndpointKind,
        protocolId: String,
    ): OperationParallelismConfig {
        val transferStatus = if (endpointKind == TraversalEndpointKind.Device) {
            currentDeviceTransferStatus(protocolId)
        } else {
            null
        }
        return resolveOperationParallelism(
            endpointKind = endpointKind,
            remoteRecommendedParallelism = transferStatus?.recommendedParallelRequests,
            remoteBusy = endpointKind == TraversalEndpointKind.Device && currentDeviceTransferStatusBusy(protocolId),
        )
    }

    private fun resolveOperationRuntimeMaxForEndpoint(
        endpointKind: TraversalEndpointKind,
        protocolId: String,
    ): Int {
        val transferStatus = if (endpointKind == TraversalEndpointKind.Device) {
            currentDeviceTransferStatus(protocolId)
        } else {
            null
        }
        return resolveOperationRuntimeMaxParallelism(
            endpointKind = endpointKind,
            remoteRecommendedParallelism = transferStatus?.recommendedParallelRequests,
            remoteBusy = endpointKind == TraversalEndpointKind.Device && currentDeviceTransferStatusBusy(protocolId),
        )
    }

    private fun resolveCopyQueueOperationEndpointKind(entries: List<TaskRuntimeQueueEntry>): TraversalEndpointKind {
        val protocols = entries.flatMap { entry -> entry.copyEndpointRefs() }.map { ref -> ref.protocol }.toSet()
        return when {
            FileProtocol.Device in protocols -> TraversalEndpointKind.Device
            FileProtocol.Network in protocols -> TraversalEndpointKind.Network
            FileProtocol.Share in protocols -> TraversalEndpointKind.Share
            else -> TraversalEndpointKind.Local
        }
    }

    private fun resolveCopyQueueRemoteRecommendedParallelism(entries: List<TaskRuntimeQueueEntry>): Int? {
        return entries
            .asSequence()
            .flatMap { entry -> entry.copyEndpointRefs().asSequence() }
            .filter { ref -> ref.protocol == FileProtocol.Device }
            .map { ref -> ref.protocolId }
            .filter { protocolId -> protocolId.isNotBlank() }
            .distinct()
            .mapNotNull { protocolId -> currentDeviceFileTransferStatus(protocolId) }
            .map { status -> status.recommendedParallelRequests }
            .minOrNull()
    }

    private fun resolveCopyQueueRemoteBusy(entries: List<TaskRuntimeQueueEntry>): Boolean {
        return entries
            .asSequence()
            .flatMap { entry -> entry.copyEndpointRefs().asSequence() }
            .filter { ref -> ref.protocol == FileProtocol.Device }
            .map { ref -> ref.protocolId }
            .filter { protocolId -> protocolId.isNotBlank() }
            .distinct()
            .mapNotNull { protocolId -> currentDeviceFileTransferStatus(protocolId) }
            .any { status ->
                status.busy ||
                    (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
            }
    }

    private fun TaskRuntimeQueueEntry.copyEndpointRefs(): List<TaskRuntimeEndpointRef> {
        return listOf(src, dest).filter { ref -> ref.path.isNotBlank() || ref.protocolId.isNotBlank() }
    }

    private fun resolveDeleteQueueOperationEndpointKind(entries: List<TaskRuntimeQueueEntry>): TraversalEndpointKind {
        val protocols = entries.flatMap { entry -> entry.deleteEndpointRefs() }.map { ref -> ref.protocol }.toSet()
        return when {
            FileProtocol.Device in protocols -> TraversalEndpointKind.Device
            FileProtocol.Network in protocols -> TraversalEndpointKind.Network
            FileProtocol.Share in protocols -> TraversalEndpointKind.Share
            else -> TraversalEndpointKind.Local
        }
    }

    private fun planRuntimeCopyArchiveSelection(
        task: Task,
        queuedEntries: List<TaskRuntimeQueuedEntry>,
        queueEntries: List<TaskRuntimeQueueEntry>,
    ): RuntimeSmallFileArchiveSelection? {
        if (queuedEntries.size < 2) return null
        val sourceProtocol = queueEntries.map { entry -> entry.srcProtocol }.distinct().singleOrNull() ?: return null
        val destinationProtocol = queueEntries.map { entry -> entry.destProtocol }.distinct().singleOrNull() ?: return null
        if (!shouldUseDevicePathArchiveTransfer(
                sourceProtocol = sourceProtocol,
                destinationProtocol = destinationProtocol,
                encryptedHttpTransport = isRuntimeDeviceArchiveTransportEncrypted(sourceProtocol, destinationProtocol, queueEntries),
            )
        ) {
            return null
        }
        val destinationRootPath = taskState.loadRuntimeMeta(task.key)
            ?.target
            ?.path
            ?.takeIf { path -> path.isNotBlank() }
            ?: return null
        val destinationProtocolId = when (destinationProtocol) {
            FileProtocol.Device -> queueEntries.map { entry -> entry.destProtocolId }.distinct().singleOrNull().orEmpty()
            else -> ""
        }
        return selectRuntimeSmallFileArchiveBatches(
            queuedEntries = queuedEntries,
            destinationRootPath = destinationRootPath,
            destinationSeparator = resolveProtocolPathSeparator(destinationProtocol, destinationProtocolId),
        )
    }

    private fun isRuntimeDeviceArchiveTransportEncrypted(
        sourceProtocol: FileProtocol,
        destinationProtocol: FileProtocol,
        entries: List<TaskRuntimeQueueEntry>,
    ): Boolean {
        val deviceId = when {
            sourceProtocol == FileProtocol.Device -> entries.map { entry -> entry.srcProtocolId }.distinct().singleOrNull()
            destinationProtocol == FileProtocol.Device -> entries.map { entry -> entry.destProtocolId }.distinct().singleOrNull()
            else -> null
        } ?: return true
        return resolveDevice(_deskType.value, deviceId)
            ?.host
            ?.values
            ?.firstOrNull()
            ?.encryptedHttpTransport
            ?: true
    }

    private fun resolveRuntimeArchiveFileClient(
        sourceProtocol: FileProtocol,
        destinationProtocol: FileProtocol,
        entries: List<TaskRuntimeQueueEntry>,
    ): FileRouteClient? {
        val deviceId = when {
            sourceProtocol == FileProtocol.Device -> entries.map { entry -> entry.srcProtocolId }.distinct().singleOrNull()
            destinationProtocol == FileProtocol.Device -> entries.map { entry -> entry.destProtocolId }.distinct().singleOrNull()
            else -> null
        } ?: return null
        return resolveDevice(_deskType.value, deviceId)
            ?.host
            ?.values
            ?.firstOrNull()
            ?.fileRouteClient
    }

    private suspend fun processRuntimeCopyArchiveBatches(
        task: Task,
        currentQueue: PendingRuntimeQueue,
        selection: RuntimeSmallFileArchiveSelection,
        operationConfig: OperationParallelismConfig,
        stateMutex: Mutex,
        updateActiveParallelism: suspend (Int) -> Unit,
        ackQueuedEntry: (
            currentStage: TaskRuntimeStage,
            currentCategory: TaskRuntimeQueueCategory,
            queuedEntry: TaskRuntimeQueuedEntry,
            entryPath: String,
            lastError: String,
            entryId: String?,
        ) -> Unit,
        ensureRunning: suspend () -> Unit,
        currentRuntimeMaxParallelism: () -> Int,
    ): Set<String> {
        val queueEntries = selection.batches.flatMap { batch -> batch.queuedEntries.map { item -> item.entry } }
        val sourceProtocol = queueEntries.map { entry -> entry.srcProtocol }.distinct().singleOrNull() ?: return emptySet()
        val destinationProtocol = queueEntries.map { entry -> entry.destProtocol }.distinct().singleOrNull() ?: return emptySet()
        val fileClient = resolveRuntimeArchiveFileClient(sourceProtocol, destinationProtocol, queueEntries) ?: return emptySet()
        val destinationRootPath = taskState.loadRuntimeMeta(task.key)
            ?.target
            ?.path
            ?.takeIf { path -> path.isNotBlank() }
            ?: return emptySet()
        val batchCount = selection.batches.size
        val batchConfig = archiveTransferBatchOperationConfig(operationConfig, batchCount)
        val completedEntryIds = mutableSetOf<String>()
        val completedMutex = Mutex()
        processItemsAdaptive(
            items = selection.batches,
            config = batchConfig,
            ensureRunning = ensureRunning,
            dynamicMaxParallelismProvider = {
                archiveTransferBatchRuntimeMax(
                    runtimeMaxParallelism = currentRuntimeMaxParallelism(),
                    batchCount = batchCount,
                )
            },
            onActiveParallelismChanged = { activeCount ->
                stateMutex.withLock {
                    updateActiveParallelism(activeCount)
                }
            },
        ) { batch ->
            ensureRunning()
            val result = when {
                sourceProtocol == FileProtocol.Device && destinationProtocol == FileProtocol.Local ->
                    fileClient.downloadArchiveToLocal(
                        requestEntries = batch.requestEntries,
                        destinationRootPath = destinationRootPath,
                        batchId = "runtime-copy-archive-download:${task.key}",
                    )

                sourceProtocol == FileProtocol.Local && destinationProtocol == FileProtocol.Device ->
                    fileClient.uploadArchiveFromLocal(
                        destinationRootPath = destinationRootPath,
                        requestEntries = batch.requestEntries,
                        batchId = "runtime-copy-archive-upload:${task.key}",
                    )

                else -> Result.success(emptySet())
            }
            if (result.isFailure) {
                LogKit.w("运行时队列小文件归档失败，回退未完成条目逐文件复制: ${result.exceptionOrNull()?.message.orEmpty()}")
            }
            val completed = result.getOrDefault(emptySet()) +
                result.exceptionOrNull()?.completedArchiveRelativePaths().orEmpty()
            batch.queuedEntries.forEachIndexed { index, queuedEntry ->
                ensureRunning()
                val requestEntry = batch.requestEntries.getOrNull(index) ?: return@forEachIndexed
                if (requestEntry.relativePath !in completed) return@forEachIndexed
                val entry = queuedEntry.entry
                val entryPath = entry.displayPath()
                taskState.startRuntimeByteItem(task, entry.destPath, entry.size)
                taskState.finishRuntimeByteItem(task, entry.destPath, entry.size)
                resolveSuccessfulMainQueueEntry(task, entry.toCopyRetryEntry(task.taskType))
                stateMutex.withLock {
                    ackQueuedEntry(
                        currentQueue.stage,
                        currentQueue.category,
                        queuedEntry,
                        entryPath,
                        "",
                        entry.entryId,
                    )
                }
                completedMutex.withLock {
                    completedEntryIds += entry.entryId
                }
            }
        }
        return completedMutex.withLock { completedEntryIds.toSet() }
    }

    private fun resolveDeleteQueueRemoteRecommendedParallelism(entries: List<TaskRuntimeQueueEntry>): Int? {
        return entries
            .asSequence()
            .flatMap { entry -> entry.deleteEndpointRefs().asSequence() }
            .filter { ref -> ref.protocol == FileProtocol.Device }
            .map { ref -> ref.protocolId }
            .filter { protocolId -> protocolId.isNotBlank() }
            .distinct()
            .mapNotNull { protocolId -> currentDeviceFileTransferStatus(protocolId) }
            .map { status -> status.recommendedParallelRequests }
            .minOrNull()
    }

    private fun resolveDeleteQueueRemoteBusy(entries: List<TaskRuntimeQueueEntry>): Boolean {
        return entries
            .asSequence()
            .flatMap { entry -> entry.deleteEndpointRefs().asSequence() }
            .filter { ref -> ref.protocol == FileProtocol.Device }
            .map { ref -> ref.protocolId }
            .filter { protocolId -> protocolId.isNotBlank() }
            .distinct()
            .any { protocolId -> currentDeviceFileTransferStatusBusy(protocolId) }
    }

    private fun TaskRuntimeQueueEntry.deleteEndpointRefs(): List<TaskRuntimeEndpointRef> {
        return listOf(src).filter { ref -> ref.path.isNotBlank() || ref.protocolId.isNotBlank() }
    }

    private fun FilePropertySummary.hasContent(): Boolean {
        return totalSize > 0L || fileCount > 0 || folderCount > 0
    }

    private fun FileSimpleInfo.toSelectedFilePropertySummary(): FilePropertySummary {
        return if (isDirectory) {
            FilePropertySummary(folderCount = 1)
        } else {
            FilePropertySummary(
                totalSize = size.coerceAtLeast(0L),
                fileCount = 1,
            )
        }
    }

    private fun Iterable<FileSimpleInfo>.toSelectedFilePropertySummary(): FilePropertySummary {
        var totalSize = 0L
        var fileCount = 0
        var folderCount = 0
        forEach { file ->
            if (file.isDirectory) {
                folderCount++
            } else {
                fileCount++
                totalSize += file.size.coerceAtLeast(0L)
            }
        }
        return FilePropertySummary(
            totalSize = totalSize,
            fileCount = fileCount,
            folderCount = folderCount,
        )
    }

    private fun Iterable<FileSimpleInfo>.toFilePropertySummary(): FilePropertySummary {
        var totalSize = 0L
        var fileCount = 0
        var folderCount = 0
        forEach { file ->
            if (file.isDirectory) {
                folderCount++
            } else {
                fileCount++
                totalSize += file.size.coerceAtLeast(0L)
            }
        }
        return FilePropertySummary(
            totalSize = totalSize,
            fileCount = fileCount,
            folderCount = folderCount,
        )
    }

    private suspend fun prepareMoveRuntime(
        task: Task,
        src: FileSimpleInfo,
        dest: FileSimpleInfo,
    ): TaskRuntimeMeta {
        taskState.loadRuntimeMeta(task.key)
            ?.takeIf { taskState.hasPendingRuntimeEntries(task.key) }
            ?.let { meta -> return meta }
        taskState.putCopyScanProgress(task)
        taskState.putRuntimeStatus(
            task = task,
            phase = TaskRuntimePhase.SCANNING,
            remainingEntries = 0,
            resumedFromRecovery = false,
        )
        val copyPlan = buildCopyQueueEntries(
            src = src,
            dest = dest,
            ensureRunning = { ensureQueuedTaskRunning(task) },
            requestBatchId = buildTaskScanRequestBatchId(task),
            onScanProgress = taskState.buildCopyScanProgressPublisher(task),
        )
        publishCompletedCopyScanProgress(task, copyPlan)
        recordIgnoredSkipCount(task, copyPlan)
        val deleteEntries = buildDeleteQueueEntriesFromCopyPlan(copyPlan, TaskRuntimeStage.DELETE_SOURCE)
        return persistQueuedRuntime(
            task = task,
            source = src.toEndpointRef(),
            target = dest.toEndpointRef(),
            entriesByStage = linkedMapOf(
                TaskRuntimeStage.COPY to copyPlan.entries,
                TaskRuntimeStage.DELETE_SOURCE to deleteEntries,
            ),
        )
    }

    private fun recordIgnoredSkipCount(
        task: Task,
        copyPlan: CopyQueueBuildResult,
    ) {
        if (copyPlan.skippedCount > 0) {
            taskState.putValue(task, TASK_IGNORED_SKIP_COUNT_VALUE_KEY, copyPlan.skippedCount.toString())
        } else {
            taskState.removeValue(task, TASK_IGNORED_SKIP_COUNT_VALUE_KEY)
        }
    }

    private fun publishCompletedCopyScanProgress(
        task: Task,
        copyPlan: CopyQueueBuildResult,
    ) {
        val discoveredEntries = copyPlan.entries.totalSize + copyPlan.skippedCount
        if (discoveredEntries > 0) {
            taskState.putCopyScanProgress(task, discoveredEntries)
        }
    }

    private suspend fun prepareDeleteRuntime(
        task: Task,
        target: FileSimpleInfo,
    ): TaskRuntimeMeta {
        taskState.loadRuntimeMeta(task.key)
            ?.takeIf { taskState.hasPendingRuntimeEntries(task.key) }
            ?.let { meta -> return meta }
        taskState.putDeleteScanProgress(task)
        taskState.putRuntimeStatus(
            task = task,
            phase = TaskRuntimePhase.SCANNING,
            remainingEntries = 0,
            resumedFromRecovery = false,
        )
        val entries = buildDeleteQueueEntries(
            target = target,
            stage = TaskRuntimeStage.DELETE,
            ensureRunning = { ensureQueuedTaskRunning(task) },
            requestBatchId = buildTaskScanRequestBatchId(task),
            onScanProgress = taskState.buildDeleteScanProgressPublisher(task),
        )
        publishCompletedDeleteScanProgress(task, entries)
        return persistQueuedRuntime(
            task = task,
            source = target.toEndpointRef(),
            target = null,
            entriesByStage = mapOf(TaskRuntimeStage.DELETE to entries),
        )
    }

    private fun persistQueuedRuntime(
        task: Task,
        source: TaskRuntimeEndpointRef,
        target: TaskRuntimeEndpointRef?,
        entriesByStage: Map<TaskRuntimeStage, TaskRuntimeQueueEntriesByCategory>,
    ): TaskRuntimeMeta {
        taskState.clearRuntime(task.key)
        val now = Clock.System.now().toEpochMilliseconds()
        val totalEntries = entriesByStage.values.sumOf { entries -> entries.totalSize }
        val copyEntries = entriesByStage[TaskRuntimeStage.COPY]
        val copyByteTotal = copyEntries?.totalFileBytes ?: 0L
        entriesByStage.forEach { (stage, entries) ->
            entries.byCategory.forEach { (category, categoryEntries) ->
                taskState.appendRuntimeQueueEntries(
                    taskKey = task.key,
                    stage = stage,
                    category = category,
                    entries = categoryEntries.sortedBy { entry -> entry.order },
                )
            }
        }
        val meta = TaskRuntimeMeta(
            taskKey = task.key,
            taskType = task.taskType,
            source = source,
            target = target,
            currentPhase = TaskRuntimePhase.EXECUTING,
            scanCompleted = true,
            resumedFromRecovery = false,
            totalEntries = totalEntries,
            remainingEntries = totalEntries,
            createdAt = now,
            updatedAt = now,
        )
        taskState.saveRuntimeMeta(meta)
        val runState = buildInitialRunState(task, meta)
        taskState.saveRuntimeRunState(runState)
        taskState.putOverallProgress(task, 0, totalEntries.coerceAtLeast(1))
        taskState.putRuntimeStatus(
            task = task,
            phase = TaskRuntimePhase.EXECUTING,
            stage = runState.currentStage,
            category = runState.currentQueueCategory,
            queueFile = runState.currentQueueFile.takeIf { item -> item.isNotBlank() },
            remainingEntries = totalEntries,
            resumedFromRecovery = false,
        )
        val initialPath = runState.currentEntryPath
            .takeIf { item -> item.isNotBlank() }
            ?: target?.path?.takeIf { item -> item.isNotBlank() }
            ?: source.path
        if (initialPath.isNotBlank()) {
            taskState.putValue(task, "path", initialPath)
        }
        if (shouldUseCopyByteRuntimeMetrics(copyEntries)) {
            taskState.beginRuntimeByteMetrics(task, copyByteTotal, startedAt = meta.createdAt)
        } else {
            taskState.beginRuntimeItemMetrics(
                task,
                completed = 0,
                total = totalEntries.coerceAtLeast(1),
                startedAt = meta.createdAt,
            )
        }
        return meta
    }

    private fun buildInitialRunState(
        task: Task,
        meta: TaskRuntimeMeta,
    ): TaskRuntimeRunState {
        val queue = resolveNextPendingRuntimeQueue(task.key)
        val queueFile = queue?.let { currentQueue ->
            taskState.listRuntimeQueueFiles(task.key, currentQueue.stage, currentQueue.category).firstOrNull()
        }
        return TaskRuntimeRunState(
            taskKey = task.key,
            runId = buildTaskRuntimeRunId(task.key),
            currentPhase = TaskRuntimePhase.EXECUTING,
            currentStage = queue?.stage,
            currentQueueCategory = queue?.category,
            currentQueueFile = queueFile.orEmpty(),
            currentEntryPath = meta.target?.path?.takeIf { item -> item.isNotBlank() }
                ?: meta.source.path,
        )
    }

    private fun buildFallbackRuntimeMeta(
        task: Task,
        remainingEntries: Int,
    ): TaskRuntimeMeta {
        val now = Clock.System.now().toEpochMilliseconds()
        return TaskRuntimeMeta(
            taskKey = task.key,
            taskType = task.taskType,
            source = TaskRuntimeEndpointRef(
                protocol = task.protocol,
                protocolId = task.protocolId,
                path = task.values["path"].orEmpty(),
            ),
            target = null,
            currentPhase = TaskRuntimePhase.EXECUTING,
            scanCompleted = true,
            resumedFromRecovery = true,
            totalEntries = remainingEntries,
            remainingEntries = remainingEntries,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun resolveNextPendingRuntimeQueue(
        taskKey: Long,
        preferredStage: TaskRuntimeStage? = null,
        preferredCategory: TaskRuntimeQueueCategory? = null,
    ): PendingRuntimeQueue? {
        val orderedStages = listOf(
            TaskRuntimeStage.COPY,
            TaskRuntimeStage.DELETE_SOURCE,
            TaskRuntimeStage.DELETE,
        )
        preferredStage?.let { stage ->
            resolveNextPendingRuntimeCategory(taskKey, stage, preferredCategory)
                ?.let { category -> return PendingRuntimeQueue(stage, category) }
        }
        return orderedStages.firstNotNullOfOrNull { stage ->
            resolveNextPendingRuntimeCategory(taskKey, stage)
                ?.let { category -> PendingRuntimeQueue(stage, category) }
        }
    }

    private fun publishCompletedDeleteScanProgress(
        task: Task,
        entries: TaskRuntimeQueueEntriesByCategory,
    ) {
        val discoveredEntries = entries.totalSize
        if (discoveredEntries > 0) {
            taskState.putDeleteScanProgress(task, discoveredEntries)
        }
    }

    private fun buildTaskScanRequestBatchId(task: Task): String {
        return "task-scan:${task.key}"
    }

    private fun resolveNextPendingRuntimeCategory(
        taskKey: Long,
        stage: TaskRuntimeStage,
        preferredCategory: TaskRuntimeQueueCategory? = null,
    ): TaskRuntimeQueueCategory? {
        val categories = stage.orderedQueueCategories()
        preferredCategory
            ?.takeIf { category -> category in categories }
            ?.takeIf { category -> taskState.listRuntimeQueueFiles(taskKey, stage, category).isNotEmpty() }
            ?.let { category -> return category }
        return categories.firstOrNull { category ->
            taskState.listRuntimeQueueFiles(taskKey, stage, category).isNotEmpty()
        }
    }

    private suspend fun buildCopyQueueEntries(
        src: FileSimpleInfo,
        dest: FileSimpleInfo,
        ensureRunning: suspend () -> Unit = {},
        requestBatchId: String? = null,
        onScanProgress: suspend (TraversalScanProgress) -> Unit = {},
        onEntriesDiscovered: suspend (List<FileSimpleInfo>) -> Unit = {},
    ): CopyQueueBuildResult {
        ensureRunning()
        val sourceSeparator = resolveProtocolPathSeparator(src.protocol, src.protocolId)
        val ignoreMatcher = resolveOperationIgnoreMatcherForSource(src, sourceSeparator)
        ensureRunning()
        val children = if (src.isDirectory) {
            collectDirectoryEntries(
                root = src,
                ensureRunning = ensureRunning,
                requestBatchId = requestBatchId,
                onScanProgress = onScanProgress,
                onEntriesDiscovered = onEntriesDiscovered,
            )
        } else {
            emptyList()
        }
        ensureRunning()
        return buildCopyQueueEntriesForOperation(
            src = src,
            dest = dest,
            sourceSeparator = sourceSeparator,
            ignoreMatcher = ignoreMatcher,
            children = children,
        )
    }

    private suspend fun buildDeleteQueueEntries(
        target: FileSimpleInfo,
        stage: TaskRuntimeStage,
        ensureRunning: suspend () -> Unit = {},
        requestBatchId: String? = null,
        onScanProgress: suspend (TraversalScanProgress) -> Unit = {},
        onEntriesDiscovered: suspend (List<FileSimpleInfo>) -> Unit = {},
    ): TaskRuntimeQueueEntriesByCategory {
        ensureRunning()
        val entries = if (target.isDirectory) {
            collectDirectoryEntries(
                root = target,
                ensureRunning = ensureRunning,
                requestBatchId = requestBatchId,
                onScanProgress = onScanProgress,
                onEntriesDiscovered = onEntriesDiscovered,
            ) + target
        } else {
            listOf(target)
        }
        ensureRunning()
        val files = entries
            .filterNot { entry -> entry.isDirectory }
            .sortedWith(
                compareByDescending<FileSimpleInfo> { entry -> entry.path.pathLevel() }
                    .thenBy { entry -> entry.path }
            )
            .mapIndexed { index, entry ->
                buildDeleteQueueEntry(
                    order = index,
                    stage = stage,
                    target = entry,
                )
            }
        val directories = entries
            .filter { entry -> entry.isDirectory }
            .sortedWith(
                compareByDescending<FileSimpleInfo> { entry -> entry.path.pathLevel() }
                    .thenBy { entry -> entry.path }
            )
            .mapIndexed { index, entry ->
                buildDeleteQueueEntry(
                    order = index,
                    stage = stage,
                    target = entry,
                )
            }
        return TaskRuntimeQueueEntriesByCategory(directories = directories, files = files)
    }

    private suspend fun collectDirectoryEntries(
        root: FileSimpleInfo,
        ensureRunning: suspend () -> Unit = {},
        requestBatchId: String? = null,
        onScanProgress: suspend (TraversalScanProgress) -> Unit = {},
        onEntriesDiscovered: suspend (List<FileSimpleInfo>) -> Unit = {},
    ): List<FileSimpleInfo> {
        if (!root.isDirectory) return emptyList()
        return when (root.protocol) {
            FileProtocol.Local -> collectDirectoryEntriesAdaptive(
                root = root,
                config = resolveTraversalParallelism(TraversalEndpointKind.Local),
                pathSeparator = PathUtils.getPathSeparator(),
                ensureRunning = ensureRunning,
                onCancel = { cancelTaskScanRequests(root, requestBatchId) },
                onScanProgress = onScanProgress,
                onEntriesDiscovered = onEntriesDiscovered,
                dynamicMaxParallelismProvider = {
                    resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Local)
                },
            ) { directory ->
                PathUtils.getFileAndFolder(directory.path).map { entries ->
                    entries.map { entry -> entry.withCopy(protocol = FileProtocol.Local, protocolId = "") }
                }
            }

            FileProtocol.Device -> {
                ensureRunning()
                val device = resolveDevice(_deskType.value, root.protocolId)
                    ?: throw DeviceEndpointUnavailableException("源设备已断开连接")
                fun currentTransferStatus() = device.paths
                    .transferStatus()
                    .clamped()
                    .takeIf { status -> status.sampledAtMillis > 0L }
                fun currentTransferStatusBusy(): Boolean {
                    val status = currentTransferStatus() ?: return false
                    return status.busy ||
                        (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
                }
                val transferStatus = currentTransferStatus()
                collectDirectoryEntriesAdaptive(
                    root = root,
                    config = resolveTraversalParallelism(
                        endpointKind = TraversalEndpointKind.Device,
                        remoteRecommendedParallelism = transferStatus?.recommendedParallelRequests,
                        remoteBusy = currentTransferStatusBusy(),
                    ),
                    pathSeparator = device.pathSeparator.ifBlank { PathUtils.getPathSeparator() },
                    ensureRunning = ensureRunning,
                    onCancel = { cancelTaskScanRequests(root, requestBatchId) },
                    onScanProgress = onScanProgress,
                    onEntriesDiscovered = onEntriesDiscovered,
                    dynamicMaxParallelismProvider = {
                        val latestStatus = currentTransferStatus()
                        resolveTraversalRuntimeMaxParallelism(
                            endpointKind = TraversalEndpointKind.Device,
                            remoteRecommendedParallelism = latestStatus?.recommendedParallelRequests,
                            remoteBusy = currentTransferStatusBusy(),
                        )
                    },
                ) { directory ->
                    device.paths.getList(directory.path, batchId = requestBatchId).map { entries ->
                        entries.map { entry -> entry.withCopy(protocol = FileProtocol.Device, protocolId = root.protocolId) }
                    }
                }
            }

            FileProtocol.Share -> {
                ensureRunning()
                val share = deviceState.shares.firstOrNull { item -> item.id == root.protocolId }
                    ?: throw ShareSessionUnavailableException()
                collectDirectoryEntriesAdaptive(
                    root = root,
                    config = resolveTraversalParallelism(TraversalEndpointKind.Share),
                    pathSeparator = share.pathSeparator.ifBlank { "/" },
                    ensureRunning = ensureRunning,
                    onCancel = { cancelTaskScanRequests(root, requestBatchId) },
                    onScanProgress = onScanProgress,
                    onEntriesDiscovered = onEntriesDiscovered,
                    dynamicMaxParallelismProvider = {
                        resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Share)
                    },
                ) { directory ->
                    share.getFileList(directory.path, batchId = requestBatchId).map { entries ->
                        entries.map { entry -> entry.withCopy(protocol = FileProtocol.Share, protocolId = root.protocolId) }
                    }
                }
            }

            FileProtocol.Network -> {
                ensureRunning()
                val networkAccess = resolveNetworkAccess(_deskType.value, root.protocolId)
                    ?: throw TaskEndpointUnavailableException("来源网络已断开连接")
                collectDirectoryEntriesAdaptive(
                    root = root,
                    config = resolveTraversalParallelism(TraversalEndpointKind.Network),
                    pathSeparator = (networkAccess as? Network)?.pathSeparator ?: "/",
                    ensureRunning = ensureRunning,
                    onCancel = { cancelTaskScanRequests(root, requestBatchId) },
                    onScanProgress = onScanProgress,
                    onEntriesDiscovered = onEntriesDiscovered,
                    dynamicMaxParallelismProvider = {
                        resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Network)
                    },
                ) { directory ->
                    networkAccess.getList(directory.path, batchId = requestBatchId).map { entries ->
                        entries.map { entry -> entry.withCopy(protocol = FileProtocol.Network, protocolId = root.protocolId) }
                    }
                }
            }
        }
    }

    private suspend fun cancelTaskScanRequests(root: FileSimpleInfo, requestBatchId: String?) {
        val batchId = requestBatchId?.takeIf { item -> item.isNotBlank() } ?: return
        when (root.protocol) {
            FileProtocol.Device -> {
                val device = resolveDevice(_deskType.value, root.protocolId) ?: return
                device.host.values.forEach { manager ->
                    runCatching { manager.cancelBatch(batchId, "取消任务遍历列表请求") }
                }
            }

            FileProtocol.Share -> {
                val share = deviceState.shares.firstOrNull { item -> item.id == root.protocolId } ?: return
                runCatching { share.clientManager.cancelBatch(batchId, "取消任务遍历列表请求") }
            }

            FileProtocol.Network -> {
                val networkAccess = resolveNetworkAccess(_deskType.value, root.protocolId) ?: return
                runCatching { networkAccess.cancelBatch(batchId, "取消任务遍历列表请求") }
            }

            FileProtocol.Local -> Unit
        }
    }

    private suspend fun resolveOperationIgnoreMatcherForSource(
        source: FileSimpleInfo,
        separator: String,
    ): ResolvedIgnoreMatcher? {
        return loadOperationIgnoreMatcher(
            database = database,
            protocol = source.protocol,
            protocolId = source.protocolId,
            path = source.path,
            separator = separator,
        ) { filePath ->
            readOperationIgnoreFileLines(
                protocol = source.protocol,
                protocolId = source.protocolId,
                filePath = filePath,
                separator = separator,
            )
        }
    }

    private suspend fun readOperationIgnoreFileLines(
        protocol: FileProtocol,
        protocolId: String,
        filePath: String,
        separator: String,
    ): Result<List<String>> {
        return when (protocol) {
            FileProtocol.Local -> withContext(Dispatchers.Default) {
                runCatching { FileUtils.readFileLines(filePath) }
            }

            FileProtocol.Device -> {
                val device = resolveDevice(_deskType.value, protocolId)
                    ?: return Result.failure(DeviceEndpointUnavailableException("源设备已断开连接"))
                device.files.readLines(filePath)
            }

            FileProtocol.Share -> readShareOperationIgnoreFileLines(protocolId, filePath, separator)
            FileProtocol.Network -> readNetworkOperationIgnoreFileLines(protocolId, filePath, separator)
        }
    }

    private suspend fun readShareOperationIgnoreFileLines(
        protocolId: String,
        filePath: String,
        separator: String,
    ): Result<List<String>> {
        val share = deviceState.shares.firstOrNull { item -> item.id == protocolId }
            ?: return Result.failure(ShareSessionUnavailableException("源共享会话已失效"))
        val file = resolveOperationIgnoreFileInfo(filePath, separator) { parent ->
            share.getFileList(parent)
        } ?: return Result.failure(IllegalStateException("ignore 文件不存在"))
        if (file.isDirectory || file.size < 0 || file.size > IGNORE_FILE_OPERATION_MAX_BYTES) {
            return Result.failure(IllegalArgumentException("ignore 文件不可读取"))
        }
        return share.readBytes(file.path, 0, file.size)
            .map { bytes -> bytes.decodeToString().lines() }
    }

    private suspend fun readNetworkOperationIgnoreFileLines(
        protocolId: String,
        filePath: String,
        separator: String,
    ): Result<List<String>> {
        val networkAccess = resolveNetworkAccess(_deskType.value, protocolId)
            ?: return Result.failure(TaskEndpointUnavailableException("来源网络已断开连接"))
        val reader = networkAccess as? ChunkReadableNetworkAccess
            ?: return Result.failure(IllegalStateException("当前网络磁盘不支持读取 ignore 文件"))
        val file = resolveOperationIgnoreFileInfo(filePath, separator) { parent ->
            networkAccess.getList(parent)
        } ?: return Result.failure(IllegalStateException("ignore 文件不存在"))
        if (file.isDirectory || file.size < 0 || file.size > IGNORE_FILE_OPERATION_MAX_BYTES) {
            return Result.failure(IllegalArgumentException("ignore 文件不可读取"))
        }

        val chunks = mutableListOf<ByteArray>()
        var totalBytes = 0
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            protocol = file.protocol,
            protocolId = file.protocolId,
        )
        val result = reader.downloadFileByChunks(task, file) { chunk, _ ->
            totalBytes += chunk.size
            if (totalBytes > IGNORE_FILE_OPERATION_MAX_BYTES) {
                Result.failure(IllegalArgumentException("ignore 文件不可读取"))
            } else {
                chunks.add(chunk)
                Result.success(Unit)
            }
        }
        return result.map {
            val bytes = ByteArray(totalBytes)
            var offset = 0
            for (chunk in chunks) {
                chunk.copyInto(bytes, destinationOffset = offset)
                offset += chunk.size
            }
            bytes.decodeToString().lines()
        }
    }

    private suspend fun resolveOperationIgnoreFileInfo(
        filePath: String,
        separator: String,
        listParent: suspend (String) -> Result<List<FileSimpleInfo>>,
    ): FileSimpleInfo? {
        val parent = filePath.parentPath(separator)
        val name = filePath.substringAfterLast(separator)
        return listParent(parent).getOrNull()
            ?.firstOrNull { item -> item.name == name || item.path == filePath }
    }

    private suspend fun ensureQueuedTaskRunning(task: Task) {
        if (!taskState.awaitIfPaused(task.key)) {
            throw CancellationException("任务已取消")
        }
        if (taskState.isTaskCancelled(task.key)) {
            throw CancellationException("任务已取消")
        }
    }

    private fun findWebRtcDeviceForDownload(file: FileSimpleInfo): Device? {
        if (file.protocol != FileProtocol.Device || file.protocolId.isBlank()) return null
        return resolveDevice(_deskType.value, file.protocolId)
            ?.takeIf { device -> device.fileClient is WebRtcDeviceFileClient }
    }

    private fun shouldUseBrowserZipDownload(file: FileSimpleInfo): Boolean =
        PlatformType == DeviceType.JS && file.isDirectory && findWebRtcDeviceForDownload(file) != null

    private fun shouldUseBrowserZipDownloadForPaste(destFileInfo: FileSimpleInfo, srcFiles: List<FileSimpleInfo>): Boolean {
        if (PlatformType != DeviceType.JS || destFileInfo.protocol != FileProtocol.Local || srcFiles.isEmpty()) return false
        if (srcFiles.size == 1 && !srcFiles.single().isDirectory) return false
        val protocolId = srcFiles.first().protocolId
        return srcFiles.all { file ->
            file.protocol == FileProtocol.Device &&
                file.protocolId == protocolId &&
                findWebRtcDeviceForDownload(file) != null
        }
    }

    private fun zipDownloadFileName(file: FileSimpleInfo): String {
        val base = file.name.ifBlank {
            file.path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifBlank { "download" }
        }
        return if (base.endsWith(".zip", ignoreCase = true)) base else "$base.zip"
    }

    private fun webRtcZipRelativePath(root: FileSimpleInfo, entry: FileSimpleInfo, separator: String): String {
        val safeSeparator = separator.ifBlank { "/" }
        val normalizedRoot = root.path.trimEnd('/', '\\')
        val normalizedEntry = entry.path.trimEnd('/', '\\')
        val rootWithSeparator = if (normalizedRoot.endsWith(safeSeparator)) {
            normalizedRoot
        } else {
            normalizedRoot + safeSeparator
        }
        val relative = when {
            normalizedEntry == normalizedRoot -> ""
            normalizedEntry.startsWith(rootWithSeparator) -> normalizedEntry.removePrefix(rootWithSeparator)
            else -> entry.name
        }
        return relative
            .replace('\\', '/')
            .trim('/')
    }

    private fun startWebRtcBrowserFolderZipDownload(file: FileSimpleInfo, destDirectory: String) {
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            values = mapOf(
                "path" to file.path,
                TASK_WEBRTC_BROWSER_ZIP_DEST_KEY to zipDownloadFileName(file),
            ),
            protocol = file.protocol,
            protocolId = file.protocolId,
        )
        taskState.addOrUpdate(task)
        taskState.registerTaskHandler(task) {
            try {
                val result = downloadWebRtcFolderAsBrowserZip(task, file)
                if (result.isSuccess && result.getOrDefault(false)) {
                    finishSuccessfulTask(task)
                } else {
                    val message = taskState.resolveTaskFailureMessage(
                        task = task,
                        preferredPath = destDirectory,
                        error = result.exceptionOrNull(),
                        fallback = "文件夹下载失败",
                    )
                    taskState.updateStatus(task, StatusEnum.FAILURE)
                    taskState.putResult(task, destDirectory, message)
                }
            } finally {
                taskState.clearSignals(task.key)
            }
        }
    }

    private fun startWebRtcBrowserMultiZipDownload(files: List<FileSimpleInfo>, destDirectory: String) {
        if (files.isEmpty()) return
        val plan = buildWebRtcBrowserMultiZipPlan(files)
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            values = mapOf(
                "path" to files.joinToString(", ") { file -> file.path },
                TASK_WEBRTC_BROWSER_ZIP_DEST_KEY to plan.fileName,
            ),
            protocol = files.first().protocol,
            protocolId = files.first().protocolId,
        )
        taskState.addOrUpdate(task)
        taskState.registerTaskHandler(task) {
            try {
                val result = downloadWebRtcSelectionAsBrowserZip(task, plan)
                if (result.isSuccess && result.getOrDefault(false)) {
                    finishSuccessfulTask(task)
                } else {
                    val message = taskState.resolveTaskFailureMessage(
                        task = task,
                        preferredPath = destDirectory,
                        error = result.exceptionOrNull(),
                        fallback = "文件下载失败",
                    )
                    taskState.updateStatus(task, StatusEnum.FAILURE)
                    taskState.putResult(task, destDirectory, message)
                }
            } finally {
                taskState.clearSignals(task.key)
            }
        }
    }

    private suspend fun downloadWebRtcFolderAsBrowserZip(
        task: Task,
        root: FileSimpleInfo,
    ): Result<Boolean> {
        val device = findWebRtcDeviceForDownload(root)
            ?: return Result.failure(DeviceEndpointUnavailableException("源设备已断开连接"))
        val webRtcClient = device.fileClient as? WebRtcDeviceFileClient
            ?: return Result.failure(DeviceEndpointUnavailableException("源设备未启用 WebRTC 文件传输"))
        return try {
            taskState.putResult(task, root.path, "正在扫描文件夹")
            val entries = collectDirectoryEntries(
                root = root,
                ensureRunning = { ensureQueuedTaskRunning(task) },
                requestBatchId = buildTaskScanRequestBatchId(task),
                onScanProgress = { progress ->
                    taskState.putCopyScanProgress(task, progress.discoveredEntries)
                },
            )
            ensureQueuedTaskRunning(task)
            val separator = device.pathSeparator.ifBlank { "/" }
            val directories = entries
                .filter { entry -> entry.isDirectory }
                .sortedWith(compareBy<FileSimpleInfo> { entry -> entry.path.pathLevel() }.thenBy { entry -> entry.path })
            val files = entries
                .filterNot { entry -> entry.isDirectory }
                .sortedWith(compareBy<FileSimpleInfo> { entry -> entry.path.pathLevel() }.thenBy { entry -> entry.path })
            val zipName = zipDownloadFileName(root)
            val zipSession = WebRtcBrowserDownloadRegistry.createZipSession(
                fileName = zipName,
                rootName = root.name.ifBlank { zipName.removeSuffix(".zip") },
                fileCount = webRtcBrowserZipExpectedEntryCount(
                    directoryCount = directories.size,
                    fileCount = files.size,
                ),
            ) ?: return Result.failure(IllegalStateException("当前浏览器不支持 ZIP 下载"))
            var transferredFiles = 0
            taskState.putValue(task, "progressCur", "0")
            taskState.putValue(task, "progressMax", files.size.coerceAtLeast(1).toString())
            try {
                val rootRegisterResult = zipSession.registerDirectory("")
                if (rootRegisterResult.isFailure || !rootRegisterResult.getOrDefault(false)) {
                    return rootRegisterResult
                }
                directories.forEach { directory ->
                    ensureQueuedTaskRunning(task)
                    val relativePath = webRtcZipRelativePath(root, directory, separator)
                    if (relativePath.isNotBlank()) {
                        val registerResult = zipSession.registerDirectory(relativePath)
                        if (registerResult.isFailure || !registerResult.getOrDefault(false)) {
                            return registerResult
                        }
                    }
                }
                files.forEach { source ->
                    ensureQueuedTaskRunning(task)
                    val relativePath = webRtcZipRelativePath(root, source, separator).ifBlank { source.name }
                    taskState.putResult(task, source.path, "正在打包 $relativePath")
                    val streamRequestId = "webrtc-zip:${task.key}:${source.path.hashCode()}"
                    val writer = WebRtcBrowserZipFileWriter(zipSession, relativePath)
                    val result = webRtcClient.downloadRemoteFile(
                        source = source,
                        destPath = relativePath,
                        onProgress = { transferredBytes, totalBytes ->
                            taskState.putResult(
                                task,
                                source.path,
                                "正在打包 $relativePath ${transferredBytes.formatPercent(totalBytes)}"
                            )
                        },
                        requestId = streamRequestId,
                        writer = writer,
                    )
                    if (result.isFailure || !result.getOrDefault(false)) {
                        return result
                    }
                    transferredFiles += 1
                    taskState.putValue(task, "progressCur", transferredFiles.toString())
                    taskState.removeResult(task, source.path)
                }
                val finalizeResult = zipSession.finalize()
                if (finalizeResult.isFailure || !finalizeResult.getOrDefault(false)) {
                    return finalizeResult
                }
                taskState.removeResult(task, root.path)
                Result.success(true)
            } catch (error: Throwable) {
                zipSession.abort(error.message ?: "任务已取消")
                Result.failure(error)
            }
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    private suspend fun downloadWebRtcSelectionAsBrowserZip(
        task: Task,
        plan: WebRtcBrowserMultiZipPlan,
    ): Result<Boolean> {
        if (plan.roots.isEmpty()) return Result.success(true)
        val device = findWebRtcDeviceForDownload(plan.roots.first().source)
            ?: return Result.failure(DeviceEndpointUnavailableException("源设备已断开连接"))
        val webRtcClient = device.fileClient as? WebRtcDeviceFileClient
            ?: return Result.failure(DeviceEndpointUnavailableException("源设备未启用 WebRTC 文件传输"))
        return try {
            taskState.putResult(task, plan.fileName, "正在扫描文件")
            val separator = device.pathSeparator.ifBlank { "/" }
            val directoryEntriesByRoot = mutableMapOf<String, List<FileSimpleInfo>>()
            var scannedEntries = 0
            plan.roots.forEach { root ->
                ensureQueuedTaskRunning(task)
                if (root.source.isDirectory) {
                    val entries = collectDirectoryEntries(
                        root = root.source,
                        ensureRunning = { ensureQueuedTaskRunning(task) },
                        requestBatchId = buildTaskScanRequestBatchId(task),
                        onScanProgress = { progress ->
                            taskState.putCopyScanProgress(task, scannedEntries + progress.discoveredEntries)
                        },
                    )
                    directoryEntriesByRoot[root.source.path] = entries
                    scannedEntries += entries.size + 1
                } else {
                    scannedEntries += 1
                    taskState.putCopyScanProgress(task, scannedEntries)
                }
            }
            ensureQueuedTaskRunning(task)
            val directoryEntries = mutableListOf<String>()
            val fileEntries = mutableListOf<Pair<FileSimpleInfo, String>>()
            plan.roots.forEach { root ->
                val rootName = root.zipRootName
                if (root.source.isDirectory) {
                    directoryEntries += rootName
                    val entries = directoryEntriesByRoot[root.source.path].orEmpty()
                    entries
                        .filter { entry -> entry.isDirectory }
                        .sortedWith(compareBy<FileSimpleInfo> { entry -> entry.path.pathLevel() }.thenBy { entry -> entry.path })
                        .forEach { directory ->
                            val relativePath = webRtcZipRelativePath(root.source, directory, separator)
                            if (relativePath.isNotBlank()) {
                                directoryEntries += "$rootName/$relativePath"
                            }
                        }
                    entries
                        .filterNot { entry -> entry.isDirectory }
                        .sortedWith(compareBy<FileSimpleInfo> { entry -> entry.path.pathLevel() }.thenBy { entry -> entry.path })
                        .forEach { file ->
                            val relativePath = webRtcZipRelativePath(root.source, file, separator).ifBlank { file.name }
                            fileEntries += file to "$rootName/$relativePath"
                        }
                } else {
                    fileEntries += root.source to rootName
                }
            }
            val zipSession = WebRtcBrowserDownloadRegistry.createZipSession(
                fileName = plan.fileName,
                rootName = "",
                fileCount = webRtcBrowserZipExpectedEntryCount(
                    directoryCount = directoryEntries.size,
                    fileCount = fileEntries.size,
                ),
            ) ?: return Result.failure(IllegalStateException("当前浏览器不支持 ZIP 下载"))
            var transferredFiles = 0
            taskState.putValue(task, "progressCur", "0")
            taskState.putValue(task, "progressMax", fileEntries.size.coerceAtLeast(1).toString())
            try {
                directoryEntries.distinct().forEach { directoryPath ->
                    ensureQueuedTaskRunning(task)
                    val registerResult = zipSession.registerDirectory(directoryPath)
                    if (registerResult.isFailure || !registerResult.getOrDefault(false)) {
                        return registerResult
                    }
                }
                fileEntries.forEach { (source, relativePath) ->
                    ensureQueuedTaskRunning(task)
                    taskState.putResult(task, source.path, "正在打包 $relativePath")
                    val streamRequestId = "webrtc-zip:${task.key}:${source.path.hashCode()}:${relativePath.hashCode()}"
                    val writer = WebRtcBrowserZipFileWriter(zipSession, relativePath)
                    val result = webRtcClient.downloadRemoteFile(
                        source = source,
                        destPath = relativePath,
                        onProgress = { transferredBytes, totalBytes ->
                            taskState.putResult(
                                task,
                                source.path,
                                "正在打包 $relativePath ${transferredBytes.formatPercent(totalBytes)}",
                            )
                        },
                        requestId = streamRequestId,
                        writer = writer,
                    )
                    if (result.isFailure || !result.getOrDefault(false)) {
                        return result
                    }
                    transferredFiles += 1
                    taskState.putValue(task, "progressCur", transferredFiles.toString())
                    taskState.removeResult(task, source.path)
                }
                val finalizeResult = zipSession.finalize()
                if (finalizeResult.isFailure || !finalizeResult.getOrDefault(false)) {
                    return finalizeResult
                }
                taskState.removeResult(task, plan.fileName)
                Result.success(true)
            } catch (error: Throwable) {
                zipSession.abort(error.message ?: "任务已取消")
                Result.failure(error)
            }
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    private suspend fun executeCopyQueueEntry(
        task: Task,
        entry: TaskRuntimeQueueEntry,
    ): Result<Boolean> {
        val trackedEntry = entry.toCopyRetryEntry(task.taskType)
        if (entry.kind == TaskRuntimeEntryKind.DIRECTORY_CREATE) {
            taskState.putCreatingFolderProgress(task, entry.destPath)
            val result = createDirectoryForQueueEntry(entry)
            if (result.isSuccess && result.getOrDefault(false)) {
                resolveSuccessfulMainQueueEntry(task, trackedEntry)
            }
            val failure = result.exceptionOrNull()
            if ((result.isFailure || !result.getOrDefault(false)) && !failure.isTaskLevelTransferFailure()) {
                if (taskState.getFailedRetryEntries(task).none { item -> item.entryKey == trackedEntry.entryKey }) {
                    taskState.recordRetryFailure(
                        task = task,
                        entry = trackedEntry,
                        message = failure?.message.orEmpty(),
                        fallback = "文件夹创建失败",
                    )
                }
            }
            return result
        }
        if (entry.kind == TaskRuntimeEntryKind.EMPTY_FILE_CREATE) {
            taskState.putCreatingEmptyFileProgress(task, entry.destPath)
            val result = createEmptyFileForQueueEntry(entry)
            if (result.isSuccess && result.getOrDefault(false)) {
                resolveSuccessfulMainQueueEntry(task, trackedEntry)
            }
            val failure = result.exceptionOrNull()
            if ((result.isFailure || !result.getOrDefault(false)) && !failure.isTaskLevelTransferFailure()) {
                if (taskState.getFailedRetryEntries(task).none { item -> item.entryKey == trackedEntry.entryKey }) {
                    taskState.recordRetryFailure(
                        task = task,
                        entry = trackedEntry,
                        message = failure?.message.orEmpty(),
                        fallback = "创建空文件失败",
                    )
                }
            }
            return result
        }
        val src = entry.toSourceFileSimpleInfo()
        val dest = entry.toTargetFileSimpleInfo()
        val sourceDesk = resolveDeskForProtocol(entry.srcProtocol, entry.srcProtocolId)
        if (sourceDesk == null) {
            val failure = resolveMissingEndpointError(entry.srcProtocol, true)
            if (!failure.isTaskLevelTransferFailure() &&
                taskState.getFailedRetryEntries(task).none { item -> item.entryKey == trackedEntry.entryKey }
            ) {
                taskState.recordRetryFailure(
                    task = task,
                    entry = trackedEntry,
                    message = failure.message.orEmpty(),
                    fallback = "复制失败",
                )
            }
            return Result.failure(failure)
        }
        val targetDesk = resolveDeskForProtocol(entry.destProtocol, entry.destProtocolId)
        if (targetDesk == null) {
            val failure = resolveMissingEndpointError(entry.destProtocol, false)
            if (!failure.isTaskLevelTransferFailure() &&
                taskState.getFailedRetryEntries(task).none { item -> item.entryKey == trackedEntry.entryKey }
            ) {
                taskState.recordRetryFailure(
                    task = task,
                    entry = trackedEntry,
                    message = failure.message.orEmpty(),
                    fallback = "复制失败",
                )
            }
            return Result.failure(failure)
        }
        taskState.clearRetryFailureForRetry(task, trackedEntry)
        taskState.startRuntimeByteItem(task, entry.destPath, entry.size)
        val recoverableResult = copyRecoverableLargeFileQueueEntry(
            task = task,
            entry = entry,
            sourceDesk = sourceDesk,
            targetDesk = targetDesk,
        )
        val result = recoverableResult ?: runCopyAcrossEndpoints(task, src, dest, sourceDesk, targetDesk)
        if (result.isSuccess && result.getOrDefault(false)) {
            taskState.finishRuntimeByteItem(task, entry.destPath, entry.size)
            resolveSuccessfulMainQueueEntry(task, trackedEntry)
        } else if (!result.exceptionOrNull().isTaskLevelTransferFailure() &&
            taskState.getFailedRetryEntries(task).none { item -> item.entryKey == trackedEntry.entryKey }
        ) {
            taskState.clearRuntimeByteItem(task, entry.destPath)
            taskState.recordRetryFailure(
                task = task,
                entry = trackedEntry,
                message = result.exceptionOrNull()?.message.orEmpty(),
                fallback = "复制失败",
            )
        } else {
            taskState.clearRuntimeByteItem(task, entry.destPath)
        }
        return result
    }

    private suspend fun copyRecoverableLargeFileQueueEntry(
        task: Task,
        entry: TaskRuntimeQueueEntry,
        sourceDesk: DiskBase,
        targetDesk: DiskBase,
    ): Result<Boolean>? {
        if (!entry.shouldUseTransferRecovery()) {
            taskState.deleteRuntimeTransferCheckpoint(task.key, entry.entryId)
            return null
        }

        val sourceClient = when (entry.srcProtocol) {
            FileProtocol.Local -> null
            FileProtocol.Device -> resolveDeviceFileClient(sourceDesk, entry.srcProtocolId)
                ?: return Result.failure(DeviceEndpointUnavailableException("源设备已断开连接"))

            FileProtocol.Share,
            FileProtocol.Network -> return null
        }
        val targetClient = when (entry.destProtocol) {
            FileProtocol.Local -> null
            FileProtocol.Device -> resolveDeviceFileClient(targetDesk, entry.destProtocolId)
                ?: return Result.failure(DeviceEndpointUnavailableException("目标设备已断开连接"))

            FileProtocol.Share,
            FileProtocol.Network -> return null
        }

        val chunkSize = resolveTransferRecoveryChunkSize(sourceDesk, targetDesk)
        val totalChunks = calculateDeviceTransportChunkCount(entry.size, chunkSize)
        val endpointKind = resolveCopyQueueOperationEndpointKind(listOf(entry))
        val operationConfig = resolveOperationParallelism(
            endpointKind = endpointKind,
            remoteRecommendedParallelism = resolveCopyQueueRemoteRecommendedParallelism(listOf(entry)),
            remoteBusy = resolveCopyQueueRemoteBusy(listOf(entry)),
        ).let { config ->
            config.copy(
                initialParallelism = minOf(config.initialParallelism, totalChunks).coerceAtLeast(1),
                maxParallelism = minOf(config.maxParallelism, totalChunks).coerceAtLeast(1),
                queueCapacity = minOf(config.queueCapacity, maxOf(4, totalChunks * 4)),
                hardMaxParallelism = minOf(config.hardMaxParallelism, totalChunks).coerceAtLeast(1),
            )
        }
        val useChunkOverallProgress = shouldUseChunkOverallProgress(task, entry)
        var lastProgressAt = 0L
        taskState.putValue(task, "path", entry.destPath)
        if (useChunkOverallProgress) {
            taskState.putOverallProgress(task, 0, totalChunks)
        } else {
            taskState.putValue(task, "progressMax", totalChunks.toString())
        }

        suspend fun readChunk(startOffset: Long, endOffset: Long): Result<ByteArray> {
            return when (entry.srcProtocol) {
                FileProtocol.Local -> FileUtils.readFileRange(entry.srcPath, startOffset, endOffset)
                FileProtocol.Device -> sourceClient?.readBytes(entry.srcPath, startOffset, endOffset)
                    ?: Result.failure(DeviceEndpointUnavailableException("源设备已断开连接"))

                FileProtocol.Share,
                FileProtocol.Network -> Result.failure(Exception("不支持文件恢复"))
            }
        }

        suspend fun writeChunk(
            chunkIndex: Int,
            startOffset: Long,
            bytes: ByteArray,
        ): Result<Boolean> {
            return when (entry.destProtocol) {
                FileProtocol.Local -> FileUtils.writeBytes(
                    path = entry.destPath,
                    fileSize = entry.size,
                    data = bytes,
                    offset = startOffset,
                )

                FileProtocol.Device -> targetClient?.writeBytes(
                    fileSize = entry.size,
                    blockIndex = chunkIndex.toLong(),
                    blockLength = bytes.size.toLong(),
                    path = entry.destPath,
                    byteArray = bytes,
                    startOffset = startOffset,
                ) ?: Result.failure(DeviceEndpointUnavailableException("目标设备已断开连接"))

                FileProtocol.Share,
                FileProtocol.Network -> Result.failure(Exception("不支持文件恢复"))
            }
        }

        val copyChunkDirectly: (suspend (chunkIndex: Int, startOffset: Long, endOffset: Long) -> Result<Boolean>)? =
            if (entry.srcProtocol == FileProtocol.Device && entry.destProtocol == FileProtocol.Local && sourceClient != null) {
                { _, startOffset, endOffset ->
                    sourceClient.downloadRangeToFile(
                        remotePath = entry.srcPath,
                        startOffset = startOffset,
                        endOffset = endOffset,
                        localPath = entry.destPath,
                        fileSize = entry.size,
                        localOffset = startOffset,
                    ) { _, _ -> }
                }
            } else {
                null
            }

        return copyFileWithTransferCheckpoint(
            taskKey = task.key,
            entryId = entry.entryId,
            destPath = entry.destPath,
            fileSize = entry.size,
            chunkSize = chunkSize,
            loadCheckpoint = { taskState.loadRuntimeTransferCheckpoint(task.key, entry.entryId) },
            saveCheckpoint = { checkpoint -> taskState.saveRuntimeTransferCheckpoint(checkpoint) },
            deleteCheckpoint = { taskState.deleteRuntimeTransferCheckpoint(task.key, entry.entryId) },
            targetSize = {
                loadTransferTargetSize(
                    protocol = entry.destProtocol,
                    path = entry.destPath,
                    targetClient = targetClient,
                )
            },
            readChunk = ::readChunk,
            writeChunk = ::writeChunk,
            ensureRunning = { ensureQueuedTaskRunning(task) },
            operationConfig = operationConfig,
            dynamicMaxParallelismProvider = {
                resolveOperationRuntimeMaxParallelism(
                    endpointKind = endpointKind,
                    remoteRecommendedParallelism = resolveCopyQueueRemoteRecommendedParallelism(listOf(entry)),
                    remoteBusy = resolveCopyQueueRemoteBusy(listOf(entry)),
                ).coerceAtMost(totalChunks.coerceAtLeast(1))
            },
            copyChunkDirectly = copyChunkDirectly,
            onProgress = { progress ->
                val now = Clock.System.now().toEpochMilliseconds()
                if (useChunkOverallProgress) {
                    taskState.putOverallProgress(task, progress.completedChunks, progress.totalChunks)
                } else {
                    taskState.putValue(task, "progressCur", progress.completedChunks.toString())
                }
                taskState.putRuntimeByteProgress(task, entry.destPath, progress.transferredBytes)
                if (now - lastProgressAt >= 1000L || progress.completedChunks == progress.totalChunks) {
                    taskState.putResult(
                        task,
                        entry.destPath,
                        "传输进度 ${progress.transferredBytes.formatPercent(entry.size)} " +
                            "(${progress.completedChunks}/${progress.totalChunks})"
                    )
                    lastProgressAt = now
                }
            },
        )
    }

    private suspend fun executeDeleteQueueEntry(
        task: Task,
        entry: TaskRuntimeQueueEntry,
    ): Result<Boolean> {
        val retryEntry = entry.toDeleteRetryEntry(task.taskType)
        val result = retryDeleteEntry(task, retryEntry)
        if (result.isSuccess && result.getOrDefault(false)) {
            resolveSuccessfulMainQueueEntry(task, retryEntry, clearResultWhenNoFailure = false)
            return result
        }
        if (!result.exceptionOrNull().isTaskLevelTransferFailure() &&
            taskState.getFailedRetryEntries(task).none { item -> item.entryKey == retryEntry.entryKey }
        ) {
            taskState.recordRetryFailure(
                task = task,
                entry = retryEntry,
                message = result.exceptionOrNull()?.message.orEmpty(),
                fallback = "删除失败",
            )
        }
        return result
    }

    private fun resolveSuccessfulMainQueueEntry(
        task: Task,
        entry: TaskRetryEntry,
        clearResultWhenNoFailure: Boolean = false,
    ) {
        if (!taskState.hasInMemoryFailureMarkers(task)) {
            if (clearResultWhenNoFailure) {
                taskState.removeResult(task, entry.resultPath)
            }
            return
        }
        val latestTask = taskState.getTask(task.key) ?: task
        val failedEntries = taskState.getFailedRetryEntries(latestTask)
        val remainingFailures = failedEntries
            .filterNot { item -> item.entryKey == entry.entryKey }
        if (remainingFailures.size != failedEntries.size) {
            taskState.recordRetrySuccess(latestTask, entry, remainingFailures)
        } else {
            taskState.removeResult(latestTask, entry.resultPath)
        }
    }

    private suspend fun createDirectoryForQueueEntry(entry: TaskRuntimeQueueEntry): Result<Boolean> {
        return when (entry.destProtocol) {
            FileProtocol.Local -> FileUtils.createFolder(entry.destPath)

            FileProtocol.Device -> {
                val device = resolveDevice(_deskType.value, entry.destProtocolId)
                    ?: return Result.failure(DeviceEndpointUnavailableException("目标设备已断开连接"))
                device.files.createFolders(listOf(entry.destPath)).fold(
                    onSuccess = { results -> results.firstOrNull() ?: Result.failure(Exception("文件夹创建失败")) },
                    onFailure = { failure -> Result.failure(failure) }
                )
            }

            FileProtocol.Network -> {
                val networkAccess = resolveNetworkAccess(_deskType.value, entry.destProtocolId)
                    ?: return Result.failure(TaskEndpointUnavailableException("目标网络已断开连接"))
                val separator = resolveProtocolPathSeparator(entry.destProtocol, entry.destProtocolId)
                val (parentPath, name) = splitParentAndName(entry.destPath, separator)
                networkAccess.createFolder(parentPath, name)
            }

            FileProtocol.Share -> Result.failure(Exception("共享目标不支持创建文件夹"))
        }
    }

    private suspend fun createEmptyFileForQueueEntry(entry: TaskRuntimeQueueEntry): Result<Boolean> {
        return when (entry.destProtocol) {
            FileProtocol.Local -> FileUtils.createFile(entry.destPath)

            FileProtocol.Device -> {
                val device = resolveDevice(_deskType.value, entry.destProtocolId)
                    ?: return Result.failure(DeviceEndpointUnavailableException("目标设备已断开连接"))
                device.files.createFiles(listOf(entry.destPath)).fold(
                    onSuccess = { results -> results.firstOrNull() ?: Result.failure(Exception("创建空文件失败")) },
                    onFailure = { failure -> Result.failure(failure) }
                )
            }

            FileProtocol.Network -> {
                val networkAccess = resolveNetworkAccess(_deskType.value, entry.destProtocolId)
                    ?: return Result.failure(TaskEndpointUnavailableException("目标网络已断开连接"))
                val separator = resolveProtocolPathSeparator(entry.destProtocol, entry.destProtocolId)
                val (parentPath, name) = splitParentAndName(entry.destPath, separator)
                networkAccess.createFile(parentPath, name)
            }

            FileProtocol.Share -> Result.failure(Exception("共享目标不支持创建空文件"))
        }
    }

    private fun buildDeleteQueueEntry(
        order: Int,
        stage: TaskRuntimeStage,
        target: FileSimpleInfo,
    ): TaskRuntimeQueueEntry {
        val retryStage = when (stage) {
            TaskRuntimeStage.COPY -> TaskRetryStage.COPY
            TaskRuntimeStage.DELETE_SOURCE -> TaskRetryStage.DELETE_SOURCE
            TaskRuntimeStage.DELETE -> TaskRetryStage.DELETE
        }
        return TaskRuntimeQueueEntry(
            entryId = buildTaskRetryEntryKey(
                stage = retryStage,
                srcPath = target.path,
                srcProtocol = target.protocol,
                srcProtocolId = target.protocolId,
                destPath = "",
                destProtocol = FileProtocol.Local,
                destProtocolId = "",
            ),
            stage = stage,
            kind = when (stage) {
                TaskRuntimeStage.DELETE_SOURCE -> TaskRuntimeEntryKind.SOURCE_DELETE
                TaskRuntimeStage.DELETE -> TaskRuntimeEntryKind.TARGET_DELETE
                TaskRuntimeStage.COPY -> TaskRuntimeEntryKind.FILE_COPY
            },
            order = order,
            src = target.toEndpointRef(),
            isDirectory = target.isDirectory,
            size = target.size,
        )
    }

    private fun resolveProtocolPathSeparator(
        protocol: FileProtocol,
        protocolId: String,
    ): String {
        return when (protocol) {
            FileProtocol.Local -> PathUtils.getPathSeparator()
            FileProtocol.Device -> resolveDevice(_deskType.value, protocolId)?.pathSeparator
                ?: PathUtils.getPathSeparator()

            FileProtocol.Share -> "/"
            FileProtocol.Network -> (resolveNetworkAccess(_deskType.value, protocolId) as? Network)?.pathSeparator ?: "/"
        }
    }

    private fun splitParentAndName(path: String, separator: String): Pair<String, String> {
        val trimmed = path.trimEnd(separator.firstOrNull() ?: '/')
        val lastIndex = trimmed.lastIndexOf(separator)
        if (lastIndex <= 0) {
            return separator to trimmed.removePrefix(separator)
        }
        val parent = trimmed.substring(0, lastIndex).ifBlank { separator }
        val name = trimmed.substring(lastIndex + separator.length)
        return parent to name
    }

    private val TaskRuntimeQueueEntry.srcPath: String
        get() = src.path

    private val TaskRuntimeQueueEntry.srcProtocol: FileProtocol
        get() = src.protocol

    private val TaskRuntimeQueueEntry.srcProtocolId: String
        get() = src.protocolId

    private val TaskRuntimeQueueEntry.destPath: String
        get() = dest.path

    private val TaskRuntimeQueueEntry.destProtocol: FileProtocol
        get() = dest.protocol

    private val TaskRuntimeQueueEntry.destProtocolId: String
        get() = dest.protocolId

    private fun TaskRuntimeQueueEntry.displayPath(): String {
        return when (kind) {
            TaskRuntimeEntryKind.DIRECTORY_CREATE,
            TaskRuntimeEntryKind.EMPTY_FILE_CREATE,
            TaskRuntimeEntryKind.FILE_COPY -> destPath.ifBlank { srcPath }

            TaskRuntimeEntryKind.SOURCE_DELETE,
            TaskRuntimeEntryKind.TARGET_DELETE -> srcPath.ifBlank { destPath }
        }
    }

    private fun TaskRuntimeQueueEntry.toSourceFileSimpleInfo(): FileSimpleInfo {
        return buildRetryFileSimpleInfo(
            path = srcPath,
            protocol = srcProtocol,
            protocolId = srcProtocolId,
            isDirectory = isDirectory,
            size = size,
        )
    }

    private fun TaskRuntimeQueueEntry.toTargetFileSimpleInfo(): FileSimpleInfo {
        return buildRetryFileSimpleInfo(
            path = destPath,
            protocol = destProtocol,
            protocolId = destProtocolId,
            isDirectory = isDirectory,
            size = size,
        )
    }

    private fun TaskRuntimeQueueEntry.toCopyRetryEntry(taskType: TaskType): TaskRetryEntry {
        return buildCopyRetryEntry(
            taskType = taskType,
            src = toSourceFileSimpleInfo(),
            dest = toTargetFileSimpleInfo(),
        )
    }

    private fun TaskRuntimeQueueEntry.toDeleteRetryEntry(taskType: TaskType): TaskRetryEntry {
        val retryStage = when (stage) {
            TaskRuntimeStage.COPY -> TaskRetryStage.COPY
            TaskRuntimeStage.DELETE_SOURCE -> TaskRetryStage.DELETE_SOURCE
            TaskRuntimeStage.DELETE -> TaskRetryStage.DELETE
        }
        return buildDeleteRetryEntry(
            taskType = taskType,
            target = toSourceFileSimpleInfo(),
            stage = retryStage,
        )
    }

    private suspend fun retryDeleteEntry(
        task: Task,
        entry: TaskRetryEntry,
    ): Result<Boolean> {
        suspend fun ensureRunning() {
            if (!taskState.awaitIfPaused(task.key)) {
                throw CancellationException("任务已取消")
            }
            if (taskState.isTaskCancelled(task.key)) {
                throw CancellationException("任务已取消")
            }
        }

        ensureRunning()
        return when (entry.srcProtocol) {
            FileProtocol.Local -> runCatching {
                if (entry.isDirectory) {
                    PathUtils.deleteDirectory(entry.srcPath)
                    true
                } else {
                    FileUtils.deleteFile(entry.srcPath).getOrElse { failure -> throw failure }
                }
            }.fold(
                onSuccess = { Result.success(it) },
                onFailure = { failure -> Result.failure(failure) }
            )

            FileProtocol.Device -> {
                val device = resolveDevice(_deskType.value, entry.srcProtocolId)
                    ?: return Result.failure(DeviceEndpointUnavailableException("来源设备已断开连接"))
                if (entry.isDirectory) {
                    device.paths.deleteDirectory(entry.srcPath)
                } else {
                    device.files.delete(listOf(entry.srcPath)).fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("删除失败"))
                        },
                        onFailure = { failure -> Result.failure(failure) }
                    )
                }
            }

            FileProtocol.Network -> {
                val networkAccess = resolveNetworkAccess(_deskType.value, entry.srcProtocolId)
                    ?: return Result.failure(TaskEndpointUnavailableException("来源网络已断开连接"))
                networkAccess.delete(entry.srcPath, entry.isDirectory)
            }

            else -> Result.failure(Exception("删除失败"))
        }
    }

    private fun resolveDeskForProtocol(
        protocol: FileProtocol,
        protocolId: String,
    ): DiskBase? {
        return when (protocol) {
            FileProtocol.Local -> Local()
            FileProtocol.Device -> resolveDevice(_deskType.value, protocolId)
            FileProtocol.Share -> {
                if (protocolId == SYSTEM_SHARE_DESK_ID) Local()
                else deviceState.shares.firstOrNull { item -> item.id == protocolId }
            }

            FileProtocol.Network -> resolveNetworkAccess(_deskType.value, protocolId) as? DiskBase
        }
    }

    private fun resolveMissingEndpointError(
        protocol: FileProtocol,
        isSource: Boolean,
    ): Throwable {
        val label = if (isSource) "来源" else "目标"
        return when (protocol) {
            FileProtocol.Device -> DeviceEndpointUnavailableException("${label}设备已断开连接")
            FileProtocol.Share -> ShareSessionUnavailableException("${label}共享会话已失效")
            FileProtocol.Network -> TaskEndpointUnavailableException("${label}网络已断开连接")
            FileProtocol.Local -> Exception("${label}路径不可用")
        }
    }

    private fun shouldUseChunkOverallProgress(
        task: Task,
        entry: TaskRuntimeQueueEntry,
    ): Boolean {
        val meta = taskState.loadRuntimeMeta(task.key) ?: return false
        return shouldUseChunkOverallProgressForSingleFileTask(
            taskType = task.taskType,
            totalEntries = meta.totalEntries,
            stage = entry.stage,
        )
    }

    private fun TaskRuntimeQueueEntry.shouldUseTransferRecovery(): Boolean {
        if (kind != TaskRuntimeEntryKind.FILE_COPY || isDirectory) return false
        if (!shouldUseTaskFileRecovery(size)) return false
        if (destPath.isBlank() || srcPath.isBlank()) return false
        return srcProtocol in recoverableTransferProtocols &&
            destProtocol in recoverableTransferProtocols
    }

    private fun resolveTransferRecoveryChunkSize(
        sourceDesk: DiskBase,
        targetDesk: DiskBase,
    ): Int {
        val usesWebRtc = listOf(sourceDesk, targetDesk)
            .filterIsInstance<Device>()
            .any { device -> device.usesWebRtcFileTransport() }
        return if (usesWebRtc) {
            resolveWebRtcRpcCopyChunkSize()
        } else {
            val runtimePlan = HttpTransferRuntimeTuning.plan(
                maxChunkBytes = DEVICE_DIRECT_MAX_LENGTH,
                maxParallelRequests = HttpRouteClientManager.DEVICE_DIRECT_MAX_PARALLEL_REQUESTS,
            )
            val statusChunkSize = listOf(sourceDesk, targetDesk)
                .filterIsInstance<Device>()
                .mapNotNull { device ->
                    (device.fileClient ?: device.host.values.firstOrNull()?.fileRouteClient)
                        ?.transferStatus()
                        ?.clamped()
                        ?.takeIf { status -> status.sampledAtMillis > 0L }
                        ?.recommendedChunkBytes
                }
                .minOrNull()
            minOf(
                statusChunkSize ?: DEVICE_DIRECT_MAX_LENGTH,
                runtimePlan.recommendedChunkBytes,
            ).coerceIn(1, DEVICE_DIRECT_MAX_LENGTH)
        }
    }

    private fun resolveDeviceFileClient(
        preferredDesk: DiskBase,
        deviceId: String,
    ): DeviceFileClient? {
        val device = resolveDevice(preferredDesk, deviceId) ?: return null
        return device.fileClient ?: device.host.values.firstOrNull()?.fileRouteClient
    }

    private suspend fun loadTransferTargetSize(
        protocol: FileProtocol,
        path: String,
        targetClient: DeviceFileClient?,
    ): Long? {
        if (path.isBlank()) return null
        return when (protocol) {
            FileProtocol.Local -> FileUtils.getFile(path)
                .getOrNull()
                ?.takeIf { file -> !file.isDirectory }
                ?.size

            FileProtocol.Device -> targetClient
                ?.getFileByPath(path)
                ?.getOrNull()
                ?.takeIf { file -> !file.isDirectory }
                ?.size

            FileProtocol.Share,
            FileProtocol.Network -> null
        }
    }

    private fun resolveNetworkAccess(
        preferredDesk: DiskBase?,
        protocolId: String,
    ): NetworkAccess? {
        if (preferredDesk is NetworkAccess && (protocolId.isBlank() || preferredDesk.protocolId == protocolId)) {
            return preferredDesk
        }
        return networkState.networks.firstOrNull { item -> item.protocolId == protocolId }
    }

    private fun resolveDevice(
        preferredDesk: DiskBase?,
        deviceId: String,
    ): Device? {
        return deviceState.resolveConnectedDevice(
            deviceId = deviceId,
            preferredDevice = preferredDesk as? Device,
        )
    }

    private fun ensureConnectedDevice(deviceId: String, label: String) {
        if (deviceId.isBlank()) return
        val isConnected = deviceState.socketDevices.any { device ->
            device.id == deviceId && device.hasActiveConnection()
        }
        if (!isConnected) {
            throw DeviceEndpointUnavailableException("${label}已断开连接")
        }
    }

    private suspend fun <T> runWithDeviceDisconnectWatcher(
        task: Task,
        deviceId: String,
        label: String,
        preferredPath: String,
        block: suspend () -> Result<T>,
    ): Result<T> = coroutineScope {
        ensureConnectedDevice(deviceId, label)
        val disconnectMessage = "${label}已断开连接"
        val watcher = launch(Dispatchers.Default) {
            while (isActive && !taskState.isTaskCancelled(task.key)) {
                val isConnected = deviceState.socketDevices.any { device ->
                    device.id == deviceId && device.hasActiveConnection()
                }
                if (!isConnected) {
                    taskState.putResult(task, preferredPath, disconnectMessage)
                    taskState.updateStatus(task, StatusEnum.FAILURE)
                    taskState.requestCancel(task, disconnectMessage)
                    break
                }
                delay(300.milliseconds)
            }
        }
        try {
            block()
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun copyNetworkToDevice(
        task: Task,
        source: FileSimpleInfo,
        destination: FileSimpleInfo,
        networkAccess: NetworkAccess,
        device: Device,
        ensureRunning: suspend () -> Unit,
    ): Result<Boolean> {
        return runWithDeviceDisconnectWatcher(
            task = task,
            deviceId = device.id,
            label = "目标设备",
            preferredPath = destination.path,
        ) {
            val directResult = copyNetworkFileToDeviceDirect(
                task = task,
                source = source,
                destination = destination,
                networkAccess = networkAccess,
                device = device,
                ensureRunning = ensureRunning,
            )
            if (directResult != null) {
                return@runWithDeviceDisconnectWatcher directResult
            }
            copyViaLocalTemp(
                source = source,
                copyToTemp = { tempInfo -> networkAccess.copyTo(task, source, tempInfo) },
                copyFromTemp = { tempInfo -> device.files.copyTo(task, tempInfo, destination) }
            )
        }
    }

    private suspend fun copyNetworkToNetwork(
        task: Task,
        source: FileSimpleInfo,
        destination: FileSimpleInfo,
        sourceNetworkAccess: NetworkAccess,
        targetNetworkAccess: NetworkAccess,
    ): Result<Boolean> {
        val separator = (sourceNetworkAccess as? Network)?.pathSeparator ?: "/"
        if (
            source.isDirectory &&
            sourceNetworkAccess.protocolId == targetNetworkAccess.protocolId &&
            isParentPath(source.path, destination.path, separator)
        ) {
            return Result.failure(IllegalArgumentException("目标路径不能位于来源目录内"))
        }

        return copyViaLocalTemp(
            source = source,
            copyToTemp = { tempInfo -> sourceNetworkAccess.copyTo(task, source, tempInfo) },
            copyFromTemp = { tempInfo -> targetNetworkAccess.copyTo(task, tempInfo, destination) }
        )
    }

    private suspend fun copyDeviceToNetwork(
        task: Task,
        source: FileSimpleInfo,
        destination: FileSimpleInfo,
        device: Device,
        networkAccess: NetworkAccess,
        ensureRunning: suspend () -> Unit,
    ): Result<Boolean> {
        return runWithDeviceDisconnectWatcher(
            task = task,
            deviceId = device.id,
            label = "源设备",
            preferredPath = source.path,
        ) {
            if (source.isDirectory) {
                return@runWithDeviceDisconnectWatcher copyViaLocalTemp(
                    source = source,
                    copyToTemp = { tempInfo -> device.files.copyTo(task, source, tempInfo) },
                    copyFromTemp = { tempInfo -> networkAccess.copyTo(task, tempInfo, destination) }
                )
            }

            val tempPath = buildSyncTempPath(source.name)
            val tempInfo = buildSyncTempInfo(source, tempPath)
            try {
                val stageResult = stageDeviceFileToLocalForNetworkUpload(
                    task = task,
                    source = source,
                    displayPath = destination.path,
                    tempInfo = tempInfo,
                    device = device,
                    ensureRunning = ensureRunning,
                )
                if (stageResult.isFailure || !stageResult.getOrDefault(false)) {
                    return@runWithDeviceDisconnectWatcher stageResult
                }
                networkAccess.copyTo(task, tempInfo, destination)
            } finally {
                runCatching { FileUtils.deleteFile(tempPath) }
            }
        }
    }

    private suspend fun copyNetworkFileToDeviceDirect(
        task: Task,
        source: FileSimpleInfo,
        destination: FileSimpleInfo,
        networkAccess: NetworkAccess,
        device: Device,
        ensureRunning: suspend () -> Unit,
    ): Result<Boolean>? {
        if (source.isDirectory) {
            return null
        }
        if (device.fileClient is WebRtcDeviceFileClient) {
            return null
        }
        val chunkReadable = networkAccess as? ChunkReadableNetworkAccess ?: return null
        val fileClient = device.fileClient ?: device.host.values.firstOrNull()?.fileRouteClient
        ?: return Result.failure(EmptyDataException())
        val declaredSize = source.size.coerceAtLeast(0L)
        val pipelineConfig = resolveDeviceRelayPipelineConfig(device)
        taskState.putValue(task, "path", destination.path)

        fun ensureTargetDeviceConnected() {
            ensureConnectedDevice(device.id, "目标设备")
        }

        if (declaredSize == 0L) {
            ensureTargetDeviceConnected()
            val createResult = fileClient.createFiles(listOf(destination.path))
            return createResult.fold(
                onSuccess = { results ->
                    results.firstOrNull() ?: Result.success(false)
                },
                onFailure = { error -> Result.failure(error) }
            )
        }

        var resolvedSize = declaredSize
        var stagedBytes = 0
        var blockIndex = 0L
        var blockStartOffset = 0L
        var writtenBytes = 0L
        val startMs = Clock.System.now().toEpochMilliseconds()
        var lastLogMs = startMs
        val rateSampler = TaskProgressRateSampler(initialAt = startMs)
        val relayBuffer = ByteArray(pipelineConfig.chunkSize)
        val writeSemaphore = kotlinx.coroutines.sync.Semaphore(pipelineConfig.writeParallelism)
        val writeProgressMutex = kotlinx.coroutines.sync.Mutex()
        val pendingWrites = mutableListOf<Job>()
        taskState.putValue(task, "progressCur", "0")
        taskState.putValue(task, "progressMax", totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize).toString())
        taskState.putResult(task, destination.path, "开始传输")

        fun updateRelayProgress(force: Boolean = false) {
            val now = Clock.System.now().toEpochMilliseconds()
            if (!force && now - lastLogMs < 1000L && writtenBytes < resolvedSize) {
                return
            }
            val rateSample = rateSampler.update(
                completed = writtenBytes,
                total = resolvedSize,
                now = now,
                force = force || writtenBytes >= resolvedSize,
            )
            val totalBlocks = totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize)
            val doneBlocks = ((writtenBytes + pipelineConfig.chunkSize - 1L) / pipelineConfig.chunkSize)
                .coerceIn(0L, totalBlocks.toLong())
            val resultText =
                "传输进度 ${writtenBytes.formatPercent(resolvedSize)} (${doneBlocks}/${totalBlocks}), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
            taskState.putResult(task, destination.path, resultText)
            lastLogMs = now
        }

        suspend fun flushRelayBuffer(scope: CoroutineScope): Result<Unit> {
            if (stagedBytes <= 0) return Result.success(Unit)
            ensureRunning()
            ensureTargetDeviceConnected()
            val blockBytes = stagedBytes
            val writeBlockIndex = blockIndex
            val writeStartOffset = blockStartOffset
            val writeBytes = relayBuffer.copyOf(blockBytes)
            stagedBytes = 0
            blockIndex++
            blockStartOffset += blockBytes.toLong()
            writeSemaphore.acquire()
            val writeJob = scope.launch(Dispatchers.Default) {
                try {
                    ensureRunning()
                    ensureTargetDeviceConnected()
                    delayForHttpTransferBackoff(fileClient.transferStatus())
                    val writeResult = fileClient.writeBytes(
                        fileSize = resolvedSize,
                        blockIndex = writeBlockIndex,
                        blockLength = blockBytes.toLong(),
                        path = destination.path,
                        byteArray = writeBytes,
                        startOffset = writeStartOffset,
                    )
                    if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                        throw (writeResult.exceptionOrNull() ?: Exception("写入失败"))
                    }
                    writeProgressMutex.withLock {
                        writtenBytes += blockBytes
                        val completedBlocks =
                            ((writtenBytes + pipelineConfig.chunkSize - 1L) / pipelineConfig.chunkSize)
                                .coerceAtMost(totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize).toLong())
                        taskState.putValue(
                            task,
                            "progressCur",
                            completedBlocks.toString()
                        )
                        updateRelayProgress()
                    }
                } finally {
                    writeSemaphore.release()
                }
            }
            pendingWrites += writeJob
            pendingWrites.removeAll { it.isCompleted }
            return Result.success(Unit)
        }

        val directResult = try {
            coroutineScope {
                chunkReadable.downloadFileByChunks(task, source) { chunk, totalBytes ->
                    ensureRunning()
                    ensureTargetDeviceConnected()
                    if (totalBytes > 0L) {
                        resolvedSize = totalBytes
                        taskState.putValue(
                            task,
                            "progressMax",
                            totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize).toString()
                        )
                    }
                    var chunkOffset = 0
                    while (chunkOffset < chunk.size) {
                        val copySize = minOf(pipelineConfig.chunkSize - stagedBytes, chunk.size - chunkOffset)
                        chunk.copyInto(
                            relayBuffer,
                            destinationOffset = stagedBytes,
                            startIndex = chunkOffset,
                            endIndex = chunkOffset + copySize,
                        )
                        stagedBytes += copySize
                        chunkOffset += copySize
                        if (stagedBytes == pipelineConfig.chunkSize) {
                            val flushResult = flushRelayBuffer(this)
                            if (flushResult.isFailure) {
                                return@downloadFileByChunks Result.failure(
                                    flushResult.exceptionOrNull() ?: Exception("写入失败")
                                )
                            }
                        }
                    }
                    Result.success(Unit)
                }
            }
        } catch (error: Exception) {
            Result.failure(error)
        }

        if (directResult.isFailure) {
            val error = directResult.exceptionOrNull()
            if (error is NetworkUnsupportedException) {
                return null
            }
            return Result.failure(error ?: Exception("流式中继失败"))
        }

        val finalFlush = coroutineScope { flushRelayBuffer(this) }
        if (finalFlush.isFailure) {
            return Result.failure(finalFlush.exceptionOrNull() ?: Exception("写入失败"))
        }
        pendingWrites.joinAll()
        updateRelayProgress(force = true)
        taskState.putValue(task, "progressCur", totalRelayBlocks(resolvedSize, pipelineConfig.chunkSize).toString())
        taskState.removeResult(task, destination.path)
        return Result.success(true)
    }

    private suspend fun stageDeviceFileToLocalForNetworkUpload(
        task: Task,
        source: FileSimpleInfo,
        displayPath: String,
        tempInfo: FileSimpleInfo,
        device: Device,
        ensureRunning: suspend () -> Unit,
    ): Result<Boolean> {
        val fileClient = device.fileClient ?: device.host.values.firstOrNull()?.fileRouteClient
        ?: return Result.failure(EmptyDataException())
        val declaredSize = source.size.coerceAtLeast(0L)
        val pipelineConfig = resolveDeviceRelayPipelineConfig(device)
        taskState.putValue(task, "path", displayPath)

        fun ensureSourceDeviceConnected() {
            ensureConnectedDevice(device.id, "源设备")
        }

        if (declaredSize == 0L) {
            ensureSourceDeviceConnected()
            val createResult = FileUtils.createFile(tempInfo.path)
            if (createResult.isFailure || !createResult.getOrDefault(false)) {
                return Result.failure(createResult.exceptionOrNull() ?: Exception("创建临时文件失败"))
            }
            return Result.success(true)
        }

        val webRtcClient = fileClient as? WebRtcDeviceFileClient
        if (webRtcClient != null) {
            ensureRunning()
            val startMs = Clock.System.now().toEpochMilliseconds()
            val rateSampler = TaskProgressRateSampler(initialAt = startMs)
            val streamRequestId = "webrtc-stream:${task.key}:${source.path.hashCode()}:${tempInfo.path.hashCode()}"
            val controlMonitor = launchFileTaskControlMonitor {
                var lastPaused: Boolean? = null
                while (isActive) {
                    if (taskState.isTaskCancelled(task.key)) {
                        runCatching {
                            webRtcClient.cancelTransfer(streamRequestId, "任务已取消")
                        }
                        break
                    }
                    val paused = taskState.isTaskPaused(task.key)
                    if (lastPaused != paused) {
                        if (paused) {
                            taskState.putResult(task, displayPath, TASK_REMOTE_PAUSE_REQUEST_MESSAGE)
                            val result = runCatching {
                                webRtcClient.pauseTransfer(streamRequestId)
                            }.getOrNull()
                            if (result?.isSuccess == true && result.getOrDefault(false)) {
                                taskState.putResult(task, displayPath, TASK_REMOTE_PAUSE_WAITING_MESSAGE)
                            } else {
                                taskState.putResult(
                                    task,
                                    displayPath,
                                    result?.exceptionOrNull()?.message ?: TASK_REMOTE_PAUSE_FAILURE_MESSAGE
                                )
                            }
                        } else if (lastPaused != null) {
                            taskState.putResult(task, displayPath, TASK_REMOTE_RESUME_REQUEST_MESSAGE)
                            val result = runCatching {
                                webRtcClient.resumeTransfer(streamRequestId)
                            }.getOrNull()
                            if (result?.isSuccess == true && result.getOrDefault(false)) {
                                taskState.putResult(task, displayPath, TASK_REMOTE_RESUME_WAITING_MESSAGE)
                            } else {
                                taskState.putResult(
                                    task,
                                    displayPath,
                                    result?.exceptionOrNull()?.message ?: TASK_REMOTE_RESUME_FAILURE_MESSAGE
                                )
                            }
                        }
                        lastPaused = paused
                    }
                    delay(100.milliseconds)
                }
            }
            val result = try {
                webRtcClient.downloadRemoteFile(
                    source,
                    tempInfo.path,
                    onProgress = { transferredBytes, totalBytes ->
                        val now = Clock.System.now().toEpochMilliseconds()
                        val rateSample = rateSampler.update(
                            completed = transferredBytes,
                            total = totalBytes,
                            now = now,
                            force = totalBytes > 0L && transferredBytes >= totalBytes,
                        )
                        val totalBlocks = totalRelayBlocks(totalBytes, resolveWebRtcRpcCopyPipelineConfig().chunkSize)
                        val doneBlocks = if (transferredBytes <= 0L) 0 else
                            (((transferredBytes + resolveWebRtcRpcCopyPipelineConfig().chunkSize - 1L) /
                                    resolveWebRtcRpcCopyPipelineConfig().chunkSize).coerceAtMost(totalBlocks.toLong())).toInt()
                        taskState.putValue(task, "progressCur", doneBlocks.toString())
                        taskState.putValue(task, "progressMax", totalBlocks.toString())
                        taskState.putResult(
                            task,
                            displayPath,
                            "传输进度 ${transferredBytes.formatPercent(totalBytes)} (${doneBlocks}/${totalBlocks}), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
                        )
                    },
                    requestId = streamRequestId,
                )
            } finally {
                controlMonitor.cancel()
            }
            if (result.isSuccess && result.getOrDefault(false)) {
                taskState.putValue(
                    task,
                    "progressCur",
                    totalRelayBlocks(declaredSize, resolveWebRtcRpcCopyPipelineConfig().chunkSize).toString()
                )
            }
            return result
        }

        val totalBlocks = totalRelayBlocks(declaredSize, pipelineConfig.chunkSize)
        val startMs = Clock.System.now().toEpochMilliseconds()
        var lastLogMs = startMs
        val rateSampler = TaskProgressRateSampler(initialAt = startMs)
        taskState.putValue(task, "progressCur", "0")
        taskState.putValue(task, "progressMax", totalBlocks.toString())
        taskState.putResult(task, displayPath, "开始传输")

        fun updateStageProgress(transferredBytes: Long, completedChunks: Int, force: Boolean = false) {
            val now = Clock.System.now().toEpochMilliseconds()
            if (!force && now - lastLogMs < 1000L && transferredBytes < declaredSize) {
                return
            }
            val rateSample = rateSampler.update(
                completed = transferredBytes,
                total = declaredSize,
                now = now,
                force = force || transferredBytes >= declaredSize,
            )
            val doneBlocks = completedChunks.toLong().coerceIn(0L, totalBlocks.toLong())
                .coerceIn(0L, totalBlocks.toLong())
            val resultText =
                "传输进度 ${transferredBytes.formatPercent(declaredSize)} (${doneBlocks}/${totalBlocks}), 速度 ${rateSample.speedPerSecond.formatSpeed()}, 剩余 ${rateSample.etaMs.formatDuration()}"
            taskState.putResult(task, displayPath, resultText)
            lastLogMs = now
        }

        return runDeviceTransportPipeline(
            totalBytes = declaredSize,
            config = pipelineConfig,
            readChunk = { _, startOffset, endOffset ->
                ensureRunning()
                ensureSourceDeviceConnected()
                delayForHttpTransferBackoff(fileClient.transferStatus())
                fileClient.readBytes(source.path, startOffset, endOffset).mapCatching { bytes ->
                    val expectedBytes = (endOffset - startOffset).coerceAtLeast(0L)
                    if (bytes.size.toLong() != expectedBytes) {
                        throw IllegalStateException("读取的数据长度与请求范围不匹配")
                    }
                    bytes
                }
            },
            writeChunk = { chunk: DeviceTransportChunk ->
                ensureRunning()
                FileUtils.writeBytes(
                    path = tempInfo.path,
                    fileSize = declaredSize,
                    data = chunk.bytes,
                    offset = chunk.startOffset
                )
            },
            onChunkCommitted = { progress ->
                taskState.putValue(task, "progressCur", progress.completedChunks.toString())
                updateStageProgress(progress.transferredBytes, progress.completedChunks)
            }
        ).map {
            updateStageProgress(declaredSize, totalBlocks, force = true)
            true
        }
    }

    private fun totalRelayBlocks(totalBytes: Long, chunkSize: Int = DEVICE_DIRECT_MAX_LENGTH): Int {
        return calculateDeviceTransportChunkCount(totalBytes, chunkSize)
    }

    private suspend fun copyViaLocalTemp(
        source: FileSimpleInfo,
        copyToTemp: suspend (FileSimpleInfo) -> Result<Boolean>,
        copyFromTemp: suspend (FileSimpleInfo) -> Result<Boolean>,
    ): Result<Boolean> {
        val tempPath = buildSyncTempPath(source.name)
        val tempInfo = buildSyncTempInfo(source, tempPath)
        return try {
            val stageResult = copyToTemp(tempInfo)
            if (stageResult.isFailure || !stageResult.getOrDefault(false)) {
                return stageResult
            }
            copyFromTemp(tempInfo)
        } finally {
            runCatching { FileUtils.deleteFile(tempPath) }
        }
    }

    private fun buildSyncTempInfo(source: FileSimpleInfo, tempPath: String): FileSimpleInfo {
        return FileSimpleInfo.nullFileSimpleInfo().copy(
            name = source.name,
            description = source.description,
            isDirectory = source.isDirectory,
            isHidden = source.isHidden,
            path = tempPath,
            mineType = source.mineType,
            size = source.size,
            createdDate = source.createdDate,
            updatedDate = source.updatedDate,
            protocol = FileProtocol.Local,
            protocolId = "",
        )
    }

    private fun buildSyncTempPath(name: String): String {
        val separator = PathUtils.getPathSeparator()
        val directory = PathUtils.getCachePath().trimEnd('/', '\\') + separator + "sync-stage"
        PathUtils.createDirectoryIfNotExists(directory)
        val safeName = name.ifBlank { "sync-item" }
        return directory + separator + "${Clock.System.now().toEpochMilliseconds()}-$safeName"
    }

    // 执行复制粘贴并处理冲突
    suspend fun pasteCopyFile(
        destFileInfo: FileSimpleInfo,
        srcFiles: List<FileSimpleInfo>,
        fileOperationState: FileOperationState
    ) {
        if (shouldUseBrowserZipDownloadForPaste(destFileInfo, srcFiles)) {
            val destDirectory = if (destFileInfo.isDirectory) destFileInfo.path else destFileInfo.path.parentPath(PathUtils.getPathSeparator())
            if (srcFiles.size == 1 && srcFiles.single().isDirectory) {
                startWebRtcBrowserFolderZipDownload(srcFiles.single(), destDirectory)
            } else {
                startWebRtcBrowserMultiZipDownload(srcFiles, destDirectory)
            }
            return
        }
        val fileAndFolders = getFileAndFolder(destFileInfo.path).getOrDefault(listOf())

        fileOperationState.updateWarningOperationDialog(
            checkIfNameExists(
                srcFiles,
                destFileInfo,
                fileAndFolders,
                fileOperationState
            )
        )
        // 等待对话框关闭，使用 first 替代 while 循环
        fileOperationState.isWarningOperationDialog.first { item -> !item }
        if (fileOperationState.files.isEmpty()) return

        val fileOperations = mutableListOf<PendingFileOperation>()

        for (file in fileOperationState.files) {
            if (file.isConflict) {
                when (file.type) {
                    // 覆盖
                    Replace -> fileOperations.add(
                        PendingFileOperation(
                            src = file.src,
                            dest = file.src.toPasteDestination(
                                target = file.dest,
                                targetPath = file.dest.path,
                                targetName = file.src.name,
                            ),
                            replaceTarget = file.dest.takeIf { target ->
                                target.isDirectory != file.src.isDirectory
                            },
                        )
                    )
                    // 跳过
                    Jump -> {}
                    // 保留
                    Reserve -> {
                        val reservedName = buildReservedName(file.src, fileAndFolders)
                        val reservedPath = joinDestinationPath(
                            parentPath = destFileInfo.path,
                            childName = reservedName,
                            protocol = destFileInfo.protocol,
                            protocolId = destFileInfo.protocolId,
                        )

                        fileOperations.add(
                            PendingFileOperation(
                                src = file.src,
                                dest = file.src.toPasteDestination(
                                    target = destFileInfo,
                                    targetPath = reservedPath,
                                    targetName = reservedName,
                                )
                            )
                        )
                        continue
                    }
                }
                continue
            }

            fileOperations.add(
                PendingFileOperation(
                    src = file.src,
                    dest = file.src.toPasteDestination(
                        target = file.dest,
                        targetPath = buildDefaultPasteTargetPath(file.src, file.dest),
                        targetName = file.src.name,
                    )
                )
            )
        }

        val tasks = fileOperations.map { operation ->
            Task(
                taskType = TaskType.Copy,
                status = StatusEnum.LOADING,
                values = mapOf("path" to operation.src.path),
                protocol = operation.src.protocol,
                protocolId = operation.src.protocolId,
            ) to operation
        }

        tasks.forEach { (task, operation) ->
            taskState.addOrUpdate(task)
            taskState.registerTaskHandler(task) {
                try {
                    val replaceResult = deleteReplaceTargetIfNeeded(task, operation.replaceTarget)
                    if (replaceResult.isFailure || !replaceResult.getOrDefault(true)) {
                        val message = taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = operation.replaceTarget?.path ?: operation.dest.path,
                            error = replaceResult.exceptionOrNull(),
                            fallback = "文件替换失败",
                        )
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                        taskState.putResult(task, operation.dest.path, message)
                        return@registerTaskHandler
                    }

                    val result = executeCopyTask(task, operation.src, operation.dest)
                    if (result.isSuccess && result.getOrDefault(false)) {
                        finishSuccessfulTask(task)
                        updateFileAndFolder()
                    } else {
                        val message = taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = operation.dest.path,
                            error = result.exceptionOrNull(),
                            fallback = "文件复制失败",
                        )
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                        taskState.putResult(task, operation.dest.path, message)
                    }
                } finally {
                    taskState.clearSignals(task.key)
                }
            }
        }
    }

    // 执行移动粘贴并处理冲突
    suspend fun pasteMoveFile(
        destPath: String,
        srcFiles: List<FileSimpleInfo>,
        fileOperationState: FileOperationState
    ) {
        val destFileInfo = getFile(destPath).getOrNull() ?: return
        val fileAndFolders = getFileAndFolder(destFileInfo.path).getOrDefault(listOf())

        fileOperationState.updateWarningOperationDialog(
            checkIfNameExists(
                srcFiles,
                destFileInfo,
                fileAndFolders,
                fileOperationState
            )
        )
        // 等待对话框关闭，使用 first 替代 while 循环
        fileOperationState.isWarningOperationDialog.first { item -> !item }
        if (fileOperationState.files.isEmpty()) return

        val fileOperations = mutableListOf<PendingFileOperation>()

        for (file in fileOperationState.files) {
            if (file.isConflict) {
                when (file.type) {
                    // 覆盖
                    Replace -> fileOperations.add(
                        PendingFileOperation(
                            src = file.src,
                            dest = file.src.toPasteDestination(
                                target = file.dest,
                                targetPath = file.dest.path,
                                targetName = file.src.name,
                            ),
                            replaceTarget = file.dest.takeIf { target ->
                                target.isDirectory != file.src.isDirectory
                            },
                        )
                    )
                    // 跳过
                    Jump -> {}
                    // 保留
                    Reserve -> {
                        val reservedName = buildReservedName(file.src, fileAndFolders)
                        val reservedPath = joinDestinationPath(
                            parentPath = destFileInfo.path,
                            childName = reservedName,
                            protocol = destFileInfo.protocol,
                            protocolId = destFileInfo.protocolId,
                        )

                        fileOperations.add(
                            PendingFileOperation(
                                src = file.src,
                                dest = file.src.toPasteDestination(
                                    target = destFileInfo,
                                    targetPath = reservedPath,
                                    targetName = reservedName,
                                )
                            )
                        )
                        continue
                    }
                }
                continue
            }

            fileOperations.add(
                PendingFileOperation(
                    src = file.src,
                    dest = file.src.toPasteDestination(
                        target = file.dest,
                        targetPath = buildDefaultPasteTargetPath(file.src, file.dest),
                        targetName = file.src.name,
                    )
                )
            )
        }

        val tasks = fileOperations.map { operation ->
            Task(
                taskType = TaskType.Move,
                status = StatusEnum.LOADING,
                values = mapOf("path" to operation.src.path),
                protocol = operation.src.protocol,
                protocolId = operation.src.protocolId,
            ) to operation
        }

        tasks.forEach { (task, operation) ->
            taskState.addOrUpdate(task)
            taskState.registerTaskHandler(task) {
                try {
                    val replaceResult = deleteReplaceTargetIfNeeded(task, operation.replaceTarget)
                    if (replaceResult.isFailure || !replaceResult.getOrDefault(true)) {
                        val message = taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = operation.replaceTarget?.path ?: operation.dest.path,
                            error = replaceResult.exceptionOrNull(),
                            fallback = "文件替换失败",
                        )
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                        taskState.putResult(task, operation.dest.path, message)
                        return@registerTaskHandler
                    }

                    val result = executeMoveTask(task, operation.src, operation.dest)
                    if (result.isSuccess && result.getOrDefault(false)) {
                        finishSuccessfulTask(task)
                        updateFileAndFolder()
                        return@registerTaskHandler
                    } else {
                        val message = taskState.resolveTaskFailureMessage(
                            task = task,
                            preferredPath = operation.dest.path,
                            error = result.exceptionOrNull(),
                            fallback = "文件移动失败",
                        )
                        taskState.updateStatus(task, StatusEnum.FAILURE)
                        taskState.putResult(task, operation.dest.path, message)
                    }
                } finally {
                    taskState.clearSignals(task.key)
                }
            }
        }
    }

    private fun FileSimpleInfo.toPasteDestination(
        target: FileSimpleInfo,
        targetPath: String,
        targetName: String,
    ): FileSimpleInfo {
        return copy(
            name = targetName,
            path = targetPath,
            protocol = target.protocol,
            protocolId = target.protocolId,
        )
    }

    private fun buildDefaultPasteTargetPath(
        srcFileInfo: FileSimpleInfo,
        destFileInfo: FileSimpleInfo,
    ): String {
        return if (!destFileInfo.isDirectory) {
            destFileInfo.path.replaceLast(destFileInfo.name, srcFileInfo.name)
        } else {
            joinDestinationPath(
                parentPath = destFileInfo.path,
                childName = srcFileInfo.name,
                protocol = destFileInfo.protocol,
                protocolId = destFileInfo.protocolId,
            )
        }
    }

    private fun joinDestinationPath(
        parentPath: String,
        childName: String,
        protocol: FileProtocol,
        protocolId: String,
    ): String {
        val separator = resolveProtocolPathSeparator(protocol, protocolId)
        val normalizedParent = parentPath.trimEnd(separator.firstOrNull() ?: '/')
        return if (normalizedParent.isBlank()) {
            separator + childName
        } else {
            normalizedParent + separator + childName
        }
    }

    private fun buildReservedName(
        srcFileInfo: FileSimpleInfo,
        existingFiles: List<FileSimpleInfo>,
    ): String {
        val (baseName, extension) = splitNameAndExtension(srcFileInfo.name, srcFileInfo.isDirectory)
        val nameRegex = "^${Regex.escape(baseName)}(?:\\((\\d+)\\))?${Regex.escape(extension)}$".toRegex()
        val maxIndex = existingFiles
            .asSequence()
            .mapNotNull { item -> nameRegex.matchEntire(item.name) }
            .map { match -> match.groups[1]?.value?.toIntOrNull() ?: 1 }
            .maxOrNull() ?: 1
        return "$baseName(${maxIndex + 1})$extension"
    }

    private fun splitNameAndExtension(name: String, isDirectory: Boolean): Pair<String, String> {
        if (isDirectory) return name to ""
        val dotIndex = name.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == name.lastIndex) return name to ""
        return name.substring(0, dotIndex) to name.substring(dotIndex)
    }

    private suspend fun deleteReplaceTargetIfNeeded(
        task: Task,
        target: FileSimpleInfo?,
    ): Result<Boolean> {
        if (target == null) return Result.success(true)
        if (!taskState.awaitIfPaused(task.key) || taskState.isTaskCancelled(task.key)) {
            return Result.failure(CancellationException("任务已取消"))
        }

        taskState.putResult(task, target.path, "正在替换已有项目")
        return deleteReplaceTarget(target).onSuccess {
            taskState.removeResult(task, target.path)
        }.onFailure { failure ->
            taskState.putResult(task, target.path, failure.message.orEmpty().ifBlank { "删除旧目标失败" })
        }
    }

    private suspend fun deleteReplaceTarget(target: FileSimpleInfo): Result<Boolean> {
        return when (target.protocol) {
            FileProtocol.Local -> withContext(Dispatchers.Default) {
                runCatching {
                    if (target.isDirectory) {
                        PathUtils.deleteDirectory(target.path)
                        true
                    } else {
                        FileUtils.deleteFile(target.path).getOrElse { failure -> throw failure }
                    }
                }.fold(
                    onSuccess = { Result.success(it) },
                    onFailure = { failure -> Result.failure(failure) },
                )
            }

            FileProtocol.Device -> {
                val device = resolveDevice(_deskType.value, target.protocolId)
                    ?: return Result.failure(DeviceEndpointUnavailableException("目标设备已断开连接"))
                if (target.isDirectory) {
                    device.paths.deleteDirectory(target.path)
                } else {
                    device.files.delete(listOf(target.path)).fold(
                        onSuccess = { results ->
                            results.firstOrNull() ?: Result.failure(Exception("删除旧目标失败"))
                        },
                        onFailure = { failure -> Result.failure(failure) },
                    )
                }
            }

            FileProtocol.Network -> {
                val networkAccess = resolveNetworkAccess(_deskType.value, target.protocolId)
                    ?: return Result.failure(TaskEndpointUnavailableException("目标网络已断开连接"))
                networkAccess.delete(target.path, target.isDirectory)
            }

            FileProtocol.Share -> Result.failure(Exception("共享目标不支持替换"))
        }
    }

    // 下载远程文件到目标目录并在完成后打开
    fun downloadRemoteFile(file: FileSimpleInfo, destDirectory: String) {
        if (shouldUseBrowserZipDownload(file)) {
            startWebRtcBrowserFolderZipDownload(file, destDirectory)
            return
        }
        val separator = PathUtils.getPathSeparator()
        val targetDirectory = if (destDirectory.endsWith(separator)) destDirectory else destDirectory + separator
        val targetPath = targetDirectory + file.name
        PathUtils.createDirectoryIfNotExists(destDirectory)

        val destFileInfo = FileSimpleInfo.nullFileSimpleInfo().copy(
            name = file.name,
            description = file.description,
            isDirectory = file.isDirectory,
            isHidden = file.isHidden,
            path = targetPath,
            mineType = file.mineType,
            size = file.size,
            createdDate = file.createdDate,
            updatedDate = file.updatedDate,
            protocol = FileProtocol.Local,
            protocolId = "",
        )
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            values = mapOf("path" to file.path),
            protocol = file.protocol,
            protocolId = file.protocolId,
        )
        taskState.addOrUpdate(task)
        taskState.registerTaskHandler(task) {
            try {
                val result = executeCopyTask(task, file, destFileInfo)
                if (result.isSuccess && result.getOrDefault(false)) {
                    val hasFailedEntries = taskState.hasFailedRetryEntries(task)
                    finishSuccessfulTask(task)
                    if (!hasFailedEntries) {
                        FileUtils.openFile(targetPath)
                    }
                } else {
                    val message = taskState.resolveTaskFailureMessage(
                        task = task,
                        preferredPath = destFileInfo.path,
                        error = result.exceptionOrNull(),
                        fallback = "文件下载失败",
                    )
                    taskState.updateStatus(task, StatusEnum.FAILURE)
                    taskState.putResult(task, destFileInfo.path, message)
                }
            } finally {
                taskState.clearSignals(task.key)
            }
        }
    }

    // 构建冲突列表并返回是否存在冲突
    private fun checkIfNameExists(
        srcFileInfos: List<FileSimpleInfo>,
        destFileInfo: FileSimpleInfo,
        fileAndFolders: List<FileSimpleInfo>,
        fileOperationState: FileOperationState,
    ): Boolean {
        val fileOperations = mutableListOf<FileOperation>()

        for (srcFileInfo in srcFileInfos) {
            // 文件夹 to 文件夹
            val isConflictFolder = srcFileInfo.isDirectory && destFileInfo.isDirectory && (
                    srcFileInfo.name == destFileInfo.name ||
                            fileAndFolders.any { item -> item.name == srcFileInfo.name }
                    )
            // 文件 to 文件夹
            val isConflictFileFolder = !srcFileInfo.isDirectory && destFileInfo.isDirectory && (
                    srcFileInfo.name == destFileInfo.name ||
                            fileAndFolders.any { item -> item.name == srcFileInfo.name }
                    )
            // 文件 to 文件
            val isConflictFile =
                !srcFileInfo.isDirectory && !destFileInfo.isDirectory && srcFileInfo.name == destFileInfo.name
            // 文件夹 to 文件
            val isConflictDirectoryFile =
                srcFileInfo.isDirectory && !destFileInfo.isDirectory && srcFileInfo.name == destFileInfo.name

            // 是否冲突
            val isConflict = isConflictFolder || isConflictFileFolder || isConflictFile || isConflictDirectoryFile

            fileOperations.add(
                FileOperation(
                    isConflict = isConflict,
                    src = srcFileInfo,
                    dest = if (isConflict) {
                        fileAndFolders.firstOrNull { item -> item.name == srcFileInfo.name } ?: destFileInfo
                    } else {
                        destFileInfo
                    },
                )
            )
        }

        fileOperationState.files.apply {
            clear()
            addAll(fileOperations)
        }
        return fileOperations.any { item -> item.isConflict }
    }

    // 遍历路径并返回文件流
    fun traversePath(path: String): Flow<Result<List<FileSimpleInfo>>> {
        return flow {
            val root = when (val desk = _deskType.value) {
                is Local -> FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    protocol = FileProtocol.Local,
                    protocolId = "",
                )

                is Device -> FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    protocol = FileProtocol.Device,
                    protocolId = desk.id,
                )

                is Share -> FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    protocol = FileProtocol.Share,
                    protocolId = desk.id,
                )

                is NetworkAccess -> FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    protocol = FileProtocol.Network,
                    protocolId = desk.protocolId,
                )

                else -> {
                    emit(Result.failure(Exception("获取失败")))
                    return@flow
                }
            }

            var emitted = false
            collectDirectoryEntries(
                root = root,
                ensureRunning = { currentCoroutineContext().ensureActive() },
                onEntriesDiscovered = { entries ->
                    emitted = true
                    emit(Result.success(entries))
                },
            )
            if (!emitted) {
                emit(Result.success(emptyList()))
            }
        }.catch { error ->
            if (error is CancellationException) throw error
            emit(Result.failure(error))
        }.flowOn(Dispatchers.Default)
    }

    // 获取指定路径的文件信息
    suspend fun getFile(path: String): Result<FileSimpleInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = _deskType.value) {
                is Local -> FileUtils.getFile(path)
                is Device -> desk.files.get(path)
                is Share -> if (desk.protocol == ShareProtocol.System) {
                    when {
                        path == "/" -> Result.success(
                            FileSimpleInfo.pathFileSimpleInfo("/").withCopy(
                                protocol = FileProtocol.Share,
                                protocolId = SYSTEM_SHARE_DESK_ID
                            )
                        )

                        path.startsWith("content://") -> FileUtils.getFile(path)
                        else -> Result.failure(AuthorityException("系统分享不支持访问该路径"))
                    }
                } else Result.failure(Exception("获取失败"))

                is NetworkAccess -> desk.getFile(path)
                else -> Result.failure(Exception("获取失败"))
            }
        }
    }
}

data class FileScrollPosition(
    val index: Int,
    val offset: Int
)
