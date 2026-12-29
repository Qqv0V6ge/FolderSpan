package com.folderspan.ui.state.file

import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.device.Device
import com.folderspan.service.http.clipboard.ClipboardByteRange
import com.folderspan.service.http.clipboard.ClipboardUrlDownloadEngine
import com.folderspan.service.http.clipboard.DownloadConnectionResult
import com.folderspan.service.http.clipboard.DownloadRequestOptions
import com.folderspan.service.http.clipboard.DEFAULT_DOWNLOAD_CONNECTIONS
import com.folderspan.service.http.clipboard.MAX_DOWNLOAD_CONNECTIONS
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskType
import com.folderspan.ui.state.main.TASK_PATH_VALUE_KEY
import com.folderspan.ui.state.main.TASK_PROGRESS_CUR_VALUE_KEY
import com.folderspan.ui.state.main.TASK_PROGRESS_MAX_VALUE_KEY
import com.folderspan.ui.state.main.TASK_PROTOCOL_LABEL_VALUE_KEY
import com.folderspan.ui.state.main.TASK_TARGET_PATH_VALUE_KEY
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import strings.AppStrings

data class UrlDownloadItem(
    val id: String,
    val fileName: String,
    val targetPath: String,
    val targetLabel: String,
    val protocol: FileProtocol,
    val phase: UrlDownloadPhase,
    val status: UrlDownloadStatus,
    val progress: UrlDownloadTransferProgress? = null,
    val nameConflict: Boolean = false,
    val sourceId: String = "",
    val mcpLease: McpDownloadLease? = null,
    val targetResolved: Boolean = true,
)

data class UrlDownloadHistoryFilter(
    val query: String = "",
    val statuses: Set<UrlDownloadStatus> = emptySet(),
    val protocols: Set<FileProtocol> = emptySet(),
)

data class UrlDownloadHistoryPage(val items: List<UrlDownloadItem>, val nextCursor: Long?)

data class UrlDownloadHistoryCounts(val completed: Long, val cancelled: Long)

data class UrlDownloadTransferProgress(
    val bytes: Long,
    val total: Long?,
    val sourceConnections: Int?,
    val bytesPerSecond: Double? = null,
    val remainingMillis: Long? = null,
) {
    val fraction: Float?
        get() = total?.takeIf { it > 0 }?.let { (bytes.toDouble() / it).toFloat().coerceIn(0f, 1f) }
}

internal const val DOWNLOAD_BYTES_RECEIVED_KEY = "downloadBytesReceived"
internal const val DOWNLOAD_BYTES_TOTAL_KEY = "downloadBytesTotal"
internal const val DOWNLOAD_SOURCE_CONNECTIONS_KEY = "downloadSourceConnections"
internal const val DOWNLOAD_SPEED_KEY = "downloadSpeed"
internal const val DOWNLOAD_ETA_KEY = "downloadEta"
internal const val MANAGED_DOWNLOAD_ID_KEY = "downloadRecordId"
internal const val MCP_DELEGATED_DOWNLOAD_KEY = "mcpDelegatedDownload"

val Task.managedDownloadId: String? get() = values[MANAGED_DOWNLOAD_ID_KEY]

internal fun UrlDownloadStatus.taskCenterStatus(): StatusEnum = when (this) {
    UrlDownloadStatus.Completed -> StatusEnum.SUCCESS
    UrlDownloadStatus.WaitingToStart, UrlDownloadStatus.Paused -> StatusEnum.PAUSE
    UrlDownloadStatus.Queued, UrlDownloadStatus.Running, UrlDownloadStatus.Publishing -> StatusEnum.LOADING
    else -> StatusEnum.FAILURE
}

fun UrlDownloadItem.taskCenterEntry(key: Long = Task(TaskType.Download, status = StatusEnum.LOADING).key): Task = Task(
    taskType = TaskType.Download,
    key = key,
    status = status.taskCenterStatus(),
    protocol = protocol,
    values = mapOf(
        MANAGED_DOWNLOAD_ID_KEY to id,
        TASK_PATH_VALUE_KEY to fileName,
        TASK_TARGET_PATH_VALUE_KEY to targetPath,
        TASK_PROTOCOL_LABEL_VALUE_KEY to targetLabel,
        TASK_PROGRESS_CUR_VALUE_KEY to (progress?.fraction?.times(100)?.toInt() ?: 0).toString(),
        TASK_PROGRESS_MAX_VALUE_KEY to "100",
    ) + if (mcpLease != null) mapOf(MCP_DELEGATED_DOWNLOAD_KEY to "true") else emptyMap(),
)

interface UrlDownloadManager {
    val hosted: Boolean get() = false
    val supportsMcpDelegation: Boolean get() = false
    suspend fun refreshMcpLease(id: String, lease: McpDownloadLease): Boolean = false
    val tasks: Flow<List<UrlDownloadItem>>
    val supportsHistoryPaging: Boolean get() = false
    val historyRevision: Flow<Long> get() = flowOf(0L)
    suspend fun history(filter: UrlDownloadHistoryFilter, before: Long? = null, limit: Int = 50):
        UrlDownloadHistoryPage = UrlDownloadHistoryPage(emptyList(), null)
    suspend fun task(id: String): UrlDownloadItem? = null
    suspend fun taskByLease(leaseId: String): UrlDownloadItem? = null
    suspend fun historyCounts(): UrlDownloadHistoryCounts? = null
    val canSubmitSource: Boolean get() = true
    val hasWritableTargets: Boolean get() = true
    val supportsConfirmedRanges: Boolean get() = true
    val supportsRequestOptions: Boolean get() = true
    val supportsSourceProbe: Boolean get() = false
    val maximumConnections: Int get() = MAX_DOWNLOAD_CONNECTIONS

    fun progress(id: String): UrlDownloadTransferProgress? = null
    suspend fun confirmedRanges(id: String): List<ClipboardByteRange> = emptyList()
    suspend fun testConnection(url: String, options: DownloadRequestOptions): DownloadConnectionResult =
        error("Download connection testing is unavailable")

    suspend fun pauseAll() {}
    suspend fun onClientClosed() { pauseAll() }
    suspend fun restore() {}
    fun supportsTarget(desk: DiskBase): Boolean
    fun destinationLabel(target: CopyDestination): String = target.connectionName
    fun conflictModes(protocol: FileProtocol): List<DownloadConflictMode> = if (protocol == FileProtocol.Local) {
        listOf(DownloadConflictMode.KeepBoth, DownloadConflictMode.Ask, DownloadConflictMode.Overwrite)
    } else {
        listOf(DownloadConflictMode.KeepBoth, DownloadConflictMode.Ask)
    }

    suspend fun resolveNameConflict(id: String, mode: DownloadConflictMode): Boolean =
        mode == DownloadConflictMode.KeepBoth && startOrResume(id, UrlDownloadStatus.NeedsDestination, true)

    suspend fun enqueue(
        url: String, fileName: String, target: CopyDestination, startImmediately: Boolean,
        requestId: String, cookie: String = "", authorization: String = "",
        connections: Int = DEFAULT_DOWNLOAD_CONNECTIONS, headers: Map<String, String> = emptyMap(),
        conflictMode: DownloadConflictMode? = null,
        mcpLease: McpDownloadLease? = null,
    ): String

    suspend fun startOrResume(id: String, status: UrlDownloadStatus, keepBoth: Boolean): Boolean
    suspend fun pause(id: String): Boolean
    suspend fun cancel(id: String): Boolean
    suspend fun updateSource(
        id: String, url: String, cookie: String = "", authorization: String = "",
        connections: Int = DEFAULT_DOWNLOAD_CONNECTIONS, headers: Map<String, String> = emptyMap(),
    ): Boolean
    suspend fun restart(id: String): Boolean
    suspend fun openLocation(id: String)
}

internal class NativeUrlDownloadManager(
    private val fileState: FileState,
    private val queue: UrlDownloadQueue,
    private val delivery: UrlDownloadDelivery,
) : UrlDownloadManager {
    override val supportsMcpDelegation: Boolean get() = true
    override val supportsSourceProbe: Boolean get() = true

    override suspend fun testConnection(url: String, options: DownloadRequestOptions): DownloadConnectionResult =
        ClipboardUrlDownloadEngine().testConnection(
            UrlDownloadSource(
                url, options.cookie, options.authorization, connections = options.connections, headers = options.headers,
            ).toTaskConfig(),
        )

    override val tasks: Flow<List<UrlDownloadItem>> = queue.tasks.map { records ->
        records.asReversed().map { it.toItem() }
    }
    override val supportsHistoryPaging: Boolean get() = true
    override val historyRevision: Flow<Long> get() = queue.historyRevision

    override suspend fun history(filter: UrlDownloadHistoryFilter, before: Long?, limit: Int): UrlDownloadHistoryPage {
        val page = queue.history(filter, before, limit)
        return UrlDownloadHistoryPage(page.records.map { it.toItem() }, page.nextCursor)
    }

    override suspend fun task(id: String): UrlDownloadItem? = id.toLongOrNull()?.let { queue.find(it)?.toItem() }

    override suspend fun taskByLease(leaseId: String): UrlDownloadItem? = queue.findLease(leaseId)?.toItem()

    override suspend fun historyCounts(): UrlDownloadHistoryCounts = queue.historyCounts()

    private fun UrlDownloadRecord.toItem() = UrlDownloadItem(
        id.toString(), publication?.finalName ?: destination.fileName, destination.directory.path,
        destination.destinationLabel, destination.directory.protocol, phase, status, nameConflict = nameConflict,
        sourceId = destination.directory.protocolId, mcpLease = mcpLease,
    )

    override fun progress(id: String): UrlDownloadTransferProgress? {
        val values = fileState.taskState.getTask(id.toLong())?.values ?: return null
        val bytes = values[DOWNLOAD_BYTES_RECEIVED_KEY]?.toLongOrNull() ?: return null
        return UrlDownloadTransferProgress(
            bytes,
            values[DOWNLOAD_BYTES_TOTAL_KEY]?.toLongOrNull(),
            values[DOWNLOAD_SOURCE_CONNECTIONS_KEY]?.toIntOrNull(),
            values[DOWNLOAD_SPEED_KEY]?.toDoubleOrNull()?.takeIf { it > 0.0 },
            values[DOWNLOAD_ETA_KEY]?.toLongOrNull()?.takeIf { it > 0L },
        )
    }

    override suspend fun confirmedRanges(id: String) = queue.confirmedRanges(id.toLong())

    override suspend fun pauseAll() = withContext(Dispatchers.Default) { queue.pauseAll() }

    override suspend fun restore() = withContext(Dispatchers.Default) { queue.restore() }

    override fun supportsTarget(desk: DiskBase): Boolean = delivery.supports(desk)

    override suspend fun enqueue(
        url: String,
        fileName: String,
        target: CopyDestination,
        startImmediately: Boolean,
        requestId: String,
        cookie: String,
        authorization: String,
        connections: Int,
        headers: Map<String, String>,
        conflictMode: DownloadConflictMode?,
        mcpLease: McpDownloadLease?,
    ): String {
        val source = UrlDownloadSource(url, cookie, authorization, connections = connections, headers = headers)
        val mode = conflictMode ?: DownloadConflictMode.KeepBoth
        require(mode in conflictModes(target.directory.location.protocol))
        val destination = UrlDownloadDestination.capture(NATIVE_DOWNLOAD_RUNTIME, target, fileName, mode)
        withVerifiedDownloadTarget(fileState, destination) { desk, _ ->
            check(delivery.supports(desk) &&
                (desk !is Device || desk.files.downloadTransferClient().supportsDownloadPublication())) {
                AppStrings.ui_target_unavailable
            }
        }
        return withContext(Dispatchers.Default) {
            queue.restore()
            val id = Task(TaskType.Download, status = StatusEnum.LOADING).key
            queue.enqueue(id, destination, source, startImmediately, mcpLease).id.toString()
        }
    }

    override suspend fun resolveNameConflict(id: String, mode: DownloadConflictMode): Boolean =
        queue.resolveNameConflict(id.toLong(), mode)

    override suspend fun startOrResume(id: String, status: UrlDownloadStatus, keepBoth: Boolean): Boolean = when {
        keepBoth -> resolveNameConflict(id, DownloadConflictMode.KeepBoth)
        status == UrlDownloadStatus.WaitingToStart -> queue.control(id.toLong(), UrlDownloadAction.Start)
        status == UrlDownloadStatus.NeedsVerification -> queue.verify(id.toLong(), delivery::verify)
        else -> queue.control(id.toLong(), UrlDownloadAction.Resume)
    }

    override suspend fun pause(id: String): Boolean = queue.control(id.toLong(), UrlDownloadAction.Pause)
    override suspend fun cancel(id: String): Boolean = queue.control(id.toLong(), UrlDownloadAction.Cancel)

    override suspend fun updateSource(
        id: String, url: String, cookie: String, authorization: String, connections: Int, headers: Map<String, String>,
    ): Boolean = queue.supplySource(
        id.toLong(), UrlDownloadSource(url, cookie, authorization, connections = connections, headers = headers),
    )

    override suspend fun restart(id: String): Boolean = queue.control(id.toLong(), UrlDownloadAction.ConfirmRestart)

    override suspend fun openLocation(id: String) {
        val key = id.toLong()
        val record = queue.find(key)?.takeIf { it.status == UrlDownloadStatus.Completed }
            ?: return
        withVerifiedDownloadTarget(fileState, record.destination) { desk, verified ->
            withContext(Dispatchers.Main) {
                fileState.updateDesk(record.destination.directory.protocol, desk, pathOverride = verified.directory.location.path)
            }
        }
    }
}

internal expect fun createPlatformUrlDownloadManager(fileState: FileState): UrlDownloadManager?

internal const val NATIVE_DOWNLOAD_RUNTIME = "native"

internal suspend fun <T> withVerifiedDownloadTarget(
    fileState: FileState,
    target: UrlDownloadDestination,
    action: suspend (DiskBase, CopyDestination) -> T,
): T {
    val discovery = withContext(Dispatchers.Main) {
        CopyDestinationDiscovery(NATIVE_DOWNLOAD_RUNTIME, fileState.mainScope).also {
            it.refresh(it.captureSources(fileState.deviceState, fileState.networkState), probeRoots = false)
        }
    }
    try {
        val verified = discovery.resolveDownloadDestination(NATIVE_DOWNLOAD_RUNTIME, target)
        val desk = discovery.destinationDesk(verified.directory.endpoint)
            ?: error(AppStrings.ui_target_endpoint_unavailable)
        return action(desk, verified)
    } finally {
        discovery.close()
    }
}
