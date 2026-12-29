package com.folderspan.ui.state.file

import com.folderspan.service.http.clipboard.ClipboardUrlDownloadProgress
import com.folderspan.service.http.clipboard.UrlDownloadRangeStore
import com.folderspan.ui.state.main.TASK_PATH_VALUE_KEY
import com.folderspan.ui.state.main.TASK_PROTOCOL_LABEL_VALUE_KEY
import com.folderspan.ui.state.main.TASK_TARGET_PATH_VALUE_KEY
import com.folderspan.ui.state.main.TASK_PROGRESS_CUR_VALUE_KEY
import com.folderspan.ui.state.main.TASK_PROGRESS_MAX_VALUE_KEY
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskProgressRateSampler
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import com.folderspan.utils.LogKit
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

internal class UrlDownloadExecution(
    val record: UrlDownloadRecord,
    val source: UrlDownloadSource?,
    val rangeStore: UrlDownloadRangeStore,
    val beginPublication: suspend (UrlDownloadPublicationReceipt) -> Boolean,
    val reportProgress: suspend (bytes: Long, total: Long?) -> Unit,
    val reportSourceProgress: suspend (ClipboardUrlDownloadProgress) -> Unit = {},
    val checkAccess: suspend (String) -> Unit = {},
    val rememberStaging: suspend (UrlDownloadPublicationReceipt) -> Boolean = { false },
)

internal interface UrlDownloadExecutionPolicy {
    suspend fun <T> run(action: suspend () -> T): T
}

internal class UrlDownloadQueue(
    private val store: UrlDownloadRecordStore,
    private val taskState: TaskState,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val discardStaging: suspend (UrlDownloadRecord) -> Boolean = { false },
    private val checkAccess: suspend (UrlDownloadRecord, String) -> Unit = { record, _ -> check(record.mcpLease == null) },
    private val execute: suspend (UrlDownloadExecution) -> UrlDownloadAction,
) {
    private data class Work(val origin: String?, val job: Job)

    private val workerJob = SupervisorJob()
    private val workers = CoroutineScope(workerJob + dispatcher)
    private val mutex = Mutex()
    private val stagingCleanup = Mutex()
    private val pendingStagingCleanup = mutableSetOf<Long>()
    private val records = linkedMapOf<Long, UrlDownloadRecord>()
    private val active = mutableMapOf<Long, Work>()
    private val mutableExecuting = MutableStateFlow(false)
    val executing = mutableExecuting.asStateFlow()
    var executionPolicy: UrlDownloadExecutionPolicy = object : UrlDownloadExecutionPolicy {
        override suspend fun <T> run(action: suspend () -> T): T = action()
    }
    private val mutableTasks = MutableStateFlow<List<UrlDownloadRecord>>(emptyList())
    val tasks = mutableTasks.asStateFlow()
    private val mutableHistoryRevision = MutableStateFlow(0L)
    val historyRevision = mutableHistoryRevision.asStateFlow()

    suspend fun history(filter: UrlDownloadHistoryFilter, before: Long?, limit: Int) =
        withContext(dispatcher) { store.history(filter, before, limit) }

    suspend fun find(id: Long) = withContext(dispatcher) { store.find(id) }
    suspend fun findLease(id: String) = withContext(dispatcher) { store.findLease(id) }

    suspend fun historyCounts() = withContext(dispatcher) { store.historyCounts() }
    private var restored = false
    private var closed = false

    suspend fun restore() = mutex.withLock {
        check(!closed)
        if (restored) {
            store.pendingCleanup().filterNot { it.id in active }.forEach(::cleanupTerminal)
            return@withLock
        }
        val recovered = store.restore()
        check(recovered.none { taskState.getTask(it.id) != null }) { "Download task ID already in use" }
        recovered.forEach(::project)
        store.pendingCleanup().forEach(::cleanupTerminal)
        restored = true
    }

    suspend fun enqueue(
        id: Long,
        destination: UrlDownloadDestination,
        source: UrlDownloadSource,
        startImmediately: Boolean,
        mcpLease: McpDownloadLease? = null,
    ): UrlDownloadRecord = if (startImmediately) executionPolicy.run {
        enqueueRecord(id, destination, source, true, mcpLease)
    } else enqueueRecord(id, destination, source, false, mcpLease)

    private suspend fun enqueueRecord(
        id: Long, destination: UrlDownloadDestination, source: UrlDownloadSource, startImmediately: Boolean,
        mcpLease: McpDownloadLease?,
    ): UrlDownloadRecord = mutex.withLock {
        check(restored && !closed)
        if (mcpLease != null) {
            store.findLease(mcpLease.leaseId)?.let { existing ->
                if (existing.mcpLease == mcpLease && existing.destination == destination) return@withLock existing
                throw com.folderspan.service.mcp.automation.McpAutomationException("conflict", "download request already exists")
            }
            require(Url(source.url).downloadOrigin() == mcpLease.boundOrigin)
            require(destination.conflictMode != DownloadConflictMode.Overwrite || mcpLease.allowOverwrite)
        }
        check(taskState.getTask(id) == null) { "Download task ID already in use" }
        val record = store.create(id, destination, startImmediately, source, mcpLease)
        project(record)
        schedule()
        record
    }

    suspend fun control(id: Long, action: UrlDownloadAction): Boolean = when (action) {
        UrlDownloadAction.Start, UrlDownloadAction.Resume, UrlDownloadAction.ConfirmRestart ->
            executionPolicy.run { controlRecord(id, action) }
        else -> controlRecord(id, action)
    }

    private suspend fun controlRecord(id: Long, action: UrlDownloadAction): Boolean = mutex.withLock {
        if (closed || action !in controlActions) return@withLock false
        if (action == UrlDownloadAction.ConfirmRestart && id in active) return@withLock false
        if (action != UrlDownloadAction.Pause && action != UrlDownloadAction.Cancel) {
            val candidate = records[id] ?: return@withLock false
            checkAccess(candidate, candidate.destination.fileName)
        }
        val record = store.transition(id, action) ?: return@withLock false
        project(record)
        if (action == UrlDownloadAction.Cancel && id !in active) {
            cleanupTerminal(record)
        }
        if (action == UrlDownloadAction.Pause || action == UrlDownloadAction.Cancel) active[id]?.job?.cancel()
        schedule()
        true
    }

    suspend fun resolveNameConflict(id: Long, mode: DownloadConflictMode): Boolean = executionPolicy.run {
        mutex.withLock {
            if (closed) return@withLock false
            val candidate = records[id] ?: return@withLock false
            if (mode == DownloadConflictMode.Overwrite && candidate.mcpLease?.allowOverwrite == false) return@withLock false
            checkAccess(candidate, candidate.destination.fileName)
            val record = store.resolveNameConflict(id, mode) ?: return@withLock false
            project(record)
            schedule()
            true
        }
    }

    suspend fun supplySource(id: Long, source: UrlDownloadSource): Boolean = mutex.withLock {
        if (closed) return@withLock false
        val candidate = records[id] ?: return@withLock false
        if (candidate.mcpLease != null && Url(source.url).downloadOrigin() != candidate.mcpLease.boundOrigin) return@withLock false
        checkAccess(candidate, candidate.destination.fileName)
        val record = store.supplySource(id, source) ?: return@withLock false
        project(record)
        true
    }

    suspend fun verify(id: Long, verify: suspend (UrlDownloadRecord) -> UrlDownloadAction): Boolean =
        executionPolicy.run { verifyPublication(id, verify) }

    private suspend fun verifyPublication(id: Long, verify: suspend (UrlDownloadRecord) -> UrlDownloadAction): Boolean {
        val record = mutex.withLock {
            if (closed || id in active) return false
            val candidate = records[id] ?: return false
            if (candidate.status != UrlDownloadStatus.NeedsVerification) return false
            val job = workers.launch(start = CoroutineStart.LAZY) {
                val action = try {
                    checkAccess(candidate, candidate.publication?.finalName ?: candidate.destination.fileName)
                    verify(candidate)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    UrlDownloadAction.PublicationUncertain
                }
                mutex.withLock {
                    if (!closed && action in publicationActions) {
                        store.transition(id, action)?.let(::project)
                    }
                }
            }
            track(id, null, job)
            candidate
        }
        return record.status == UrlDownloadStatus.NeedsVerification
    }

    suspend fun confirmedRanges(id: Long) = withContext(Dispatchers.Default) {
        store.rangeStore(id).confirmedRanges()
    }

    suspend fun pauseAll() {
        val jobs = mutex.withLock { pauseActiveTasks() }
        jobs.joinAll()
    }

    suspend fun stop() {
        val jobs = mutex.withLock {
            if (closed) return
            closed = true
            pauseActiveTasks()
        }
        jobs.joinAll()
        workerJob.cancel()
        workerJob.join()
    }

    private fun pauseActiveTasks(): List<Job> {
        for (record in records.values.toList()) {
            val action = when (record.status) {
                UrlDownloadStatus.Queued, UrlDownloadStatus.Running -> UrlDownloadAction.Pause
                UrlDownloadStatus.Publishing -> UrlDownloadAction.PublicationUncertain
                else -> continue
            }
            store.transition(record.id, action)?.let(::project)
        }
        return active.values.map(Work::job).also { jobs -> jobs.forEach { it.cancel() } }
    }

    private fun schedule() {
        if (closed) return
        for (candidate in records.values.toList()) {
            if (active.size >= MAX_ACTIVE_TASKS) return
            if (candidate.status != UrlDownloadStatus.Queued || candidate.id in active) continue
            val source = store.loadSource(candidate.id)
            val origin = source?.let { input ->
                Url(input.url).let { url -> "${url.protocol.name}://${url.host.lowercase()}:${url.port}" }
            }
            if (origin != null && active.values.count { it.origin == origin } >= MAX_TASKS_PER_ORIGIN) continue
            val task = store.transition(candidate.id, UrlDownloadAction.Dispatch) ?: continue
            project(task)
            if (task.status != UrlDownloadStatus.Running) continue
            val job = workers.launch(start = CoroutineStart.LAZY) { runStage(task, source) }
            track(task.id, origin, job)
        }
    }

    private fun track(id: Long, origin: String?, job: Job) {
        active[id] = Work(origin, job)
        mutableExecuting.value = true
        job.invokeOnCompletion {
            workers.launch {
                mutex.withLock {
                    active.remove(id)
                    store.find(id)?.let(::cleanupTerminal)
                    schedule()
                    mutableExecuting.value = active.isNotEmpty()
                }
            }
        }
        job.start()
    }

    private fun cleanupTerminal(record: UrlDownloadRecord) {
        if (record.status != UrlDownloadStatus.Completed && record.status != UrlDownloadStatus.Cancelled) return
        runCatching { store.cleanupTerminal(record.id) }
        scheduleStagingCleanup(record)
    }

    private fun scheduleStagingCleanup(record: UrlDownloadRecord) {
        if (record.status != UrlDownloadStatus.Completed && record.status != UrlDownloadStatus.Cancelled) return
        val publication = record.publication ?: return
        if (record.stagingDiscarded || publication.fileIdentity == null || !pendingStagingCleanup.add(record.id)) return
        workers.launch {
            try {
                checkAccess(record, publication.temporaryName)
                if (stagingCleanup.withLock { discardStaging(record) }) {
                    mutex.withLock { store.markStagingDiscarded(record.id, publication) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // An unavailable target leaves the receipt for the next restore.
            } finally {
                withContext(NonCancellable) {
                    mutex.withLock { pendingStagingCleanup.remove(record.id) }
                }
            }
        }
    }

    private suspend fun runStage(record: UrlDownloadRecord, source: UrlDownloadSource?) {
        var sampler: TaskProgressRateSampler? = null
        var previousBytes = 0L
        suspend fun report(bytes: Long, total: Long?, connections: Int? = null) {
            mutex.withLock {
                val state = records[record.id]?.status
                if (state != UrlDownloadStatus.Running && state != UrlDownloadStatus.Publishing) return@withLock
                val task = taskState.getTask(record.id) ?: return@withLock
                val now = Clock.System.now().toEpochMilliseconds()
                val rate = sampler?.takeUnless { bytes < previousBytes }
                    ?: TaskProgressRateSampler(bytes, now).also { sampler = it }
                previousBytes = bytes
                val sample = rate.update(bytes, total ?: 0L, now)
                val percentage = if (total != null && total > 0) {
                    (bytes.coerceIn(0, total).toDouble() * 100 / total).toInt()
                } else 0
                taskState.putValues(task, buildList {
                    add(TASK_PROGRESS_CUR_VALUE_KEY to percentage.toString())
                    add(DOWNLOAD_BYTES_RECEIVED_KEY to bytes.toString())
                    add(DOWNLOAD_SPEED_KEY to sample.speedPerSecond.toString())
                    add(DOWNLOAD_ETA_KEY to sample.etaMs.toString())
                    total?.let { add(DOWNLOAD_BYTES_TOTAL_KEY to it.toString()) }
                    connections?.let { add(DOWNLOAD_SOURCE_CONNECTIONS_KEY to it.toString()) }
                })
            }
        }

        val execution = UrlDownloadExecution(
            record,
            source,
            store.rangeStore(record.id),
            checkAccess = { name -> checkAccess(record, name) },
            beginPublication = { receipt ->
                checkAccess(record, receipt.finalName)
                mutex.withLock {
                    val next = store.transition(record.id, UrlDownloadAction.BeginPublication, receipt)
                        ?: return@withLock false
                    project(next)
                    true
                }
            },
            rememberStaging = { receipt ->
                checkAccess(record, receipt.temporaryName)
                mutex.withLock {
                    val task = store.rememberStaging(record.id, receipt) ?: return@withLock false
                    project(task)
                    true
                }
            },
            reportProgress = { bytes, total -> report(bytes, total) },
            reportSourceProgress = { progress ->
                report(progress.bytesReceived, progress.totalBytes, progress.activeSegments)
            },
        )
        val action = try {
            checkAccess(record, record.destination.fileName)
            execute(execution)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                mutex.withLock {
                    val next = when (records[record.id]?.status) {
                        UrlDownloadStatus.Running -> UrlDownloadAction.Fail
                        UrlDownloadStatus.Publishing -> UrlDownloadAction.PublicationUncertain
                        else -> null
                    }
                    if (next != null) store.transition(record.id, next)?.let(::project)
                }
            }
            throw cancelled
        } catch (_: Exception) {
            UrlDownloadAction.Fail
        }
        mutex.withLock {
            val current = records[record.id] ?: return@withLock
            when (current.status) {
                UrlDownloadStatus.Running -> {
                    val next = if (action in stageActions) store.transition(record.id, action) else null
                    (next ?: store.transition(record.id, UrlDownloadAction.Fail))?.let(::project)
                }
                UrlDownloadStatus.Publishing -> {
                    val next = publicationActions.takeIf { action in it }?.let { store.transition(record.id, action) }
                        ?: store.transition(record.id, UrlDownloadAction.PublicationUncertain)
                    next?.let(::project)
                }
                else -> Unit
            }
        }
    }

    private fun project(record: UrlDownloadRecord) {
        if (record.status == UrlDownloadStatus.Completed || record.status == UrlDownloadStatus.Cancelled) {
            records.remove(record.id)
            taskState.unregisterSessionTask(record.id)
            mutableTasks.value = records.values.toList()
            mutableHistoryRevision.value++
            return
        }
        val previous = records.put(record.id, record)
        mutableTasks.value = records.values.toList()
        val status = record.status.taskCenterStatus()
        val current = taskState.getTask(record.id)
        val samePhase = previous?.phase == record.phase
        val preserveProgress = samePhase && record.status != UrlDownloadStatus.Queued
        val values = current?.values.orEmpty().takeIf { preserveProgress }.orEmpty()
        val progress = values[TASK_PROGRESS_CUR_VALUE_KEY] ?: "0"
        val task = (current ?: Task(TaskType.Download, key = record.id, status = status)).copy(
            status = status,
            protocol = record.destination.directory.protocol,
            protocolId = record.destination.directory.protocolId,
            values = values + mapOf(
                MANAGED_DOWNLOAD_ID_KEY to record.id.toString(),
                TASK_PATH_VALUE_KEY to (record.publication?.finalName ?: record.destination.fileName),
                TASK_PROTOCOL_LABEL_VALUE_KEY to record.destination.destinationLabel,
                TASK_TARGET_PATH_VALUE_KEY to record.destination.directory.path,
                TASK_PROGRESS_CUR_VALUE_KEY to progress,
                TASK_PROGRESS_MAX_VALUE_KEY to "100",
            ) + if (record.mcpLease != null) mapOf(MCP_DELEGATED_DOWNLOAD_KEY to "true") else emptyMap(),
        )
        if (previous == null) {
            taskState.registerSessionTask(
                task,
                onCancel = { requestControl(record.id, UrlDownloadAction.Cancel) },
                onRetry = { requestControl(record.id, UrlDownloadAction.Resume) },
                onPauseChanged = { pause ->
                    val action = when {
                        pause -> UrlDownloadAction.Pause
                        tasks.value.firstOrNull { it.id == record.id }?.status == UrlDownloadStatus.WaitingToStart ->
                            UrlDownloadAction.Start
                        else -> UrlDownloadAction.Resume
                    }
                    requestControl(record.id, action)
                },
            )
        } else {
            taskState.update(task)
        }
    }

    private fun requestControl(id: Long, action: UrlDownloadAction) {
        workers.launch {
            try {
                control(id, action)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                LogKit.w("Download control could not be completed")
            }
        }
    }

    private companion object {
        const val MAX_ACTIVE_TASKS = 3
        const val MAX_TASKS_PER_ORIGIN = 2
        val controlActions = setOf(
            UrlDownloadAction.Start, UrlDownloadAction.Pause, UrlDownloadAction.Resume,
            UrlDownloadAction.Cancel, UrlDownloadAction.ConfirmRestart,
        )
        val stageActions = setOf(
            UrlDownloadAction.SourceVerified, UrlDownloadAction.WaitForSource, UrlDownloadAction.WaitForNetwork,
            UrlDownloadAction.RequireRestart,
            UrlDownloadAction.WaitForDestination, UrlDownloadAction.WaitForNameConflict, UrlDownloadAction.Fail,
        )
        val publicationActions = setOf(
            UrlDownloadAction.PublicationConfirmed, UrlDownloadAction.PublicationUncertain,
            UrlDownloadAction.PublicationAbsent, UrlDownloadAction.PublicationConflict,
        )
    }
}
