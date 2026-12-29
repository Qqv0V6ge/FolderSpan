package com.folderspan.ui.state.main

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.operations.McpOperationDetails
import com.folderspan.service.mcp.operations.McpOperationStore
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.koin.mp.KoinPlatformTools

@Serializable
data class McpSyncDelegation(
    val lookupId: String,
    val generation: Long,
    val recurring: Boolean,
    val fingerprint: String,
    val created: Boolean = false,
    val temporary: Boolean = false,
    @Transient val operationId: String? = null,
) {
    internal fun matches(principal: McpTokenPrincipal): Boolean =
        lookupId == principal.lookupId && generation == principal.generation
}

internal fun SyncTask.mcpFingerprint(): String =
    syncPreviewFingerprint(copy(id = 0L, enabled = false))

internal fun SyncTask.sealMcpDefinition(): SyncTask {
    val grant = mcpDelegation ?: return this
    return if (grant.fingerprint.isEmpty()) copy(mcpDelegation = grant.copy(fingerprint = mcpFingerprint())) else this
}

suspend fun McpTokenPrincipal.syncDecision(action: String, task: SyncTask): McpAccessDecision {
    if (task.id <= 0) return decide(action, "create")
    val grant = task.mcpDelegation
    if (grant == null || grant.temporary || !grant.matches(this)) return decide(action, task.id.toString())
    val rules = policy.rules.map {
        if (it.action == action && (it.resource == "own" ||
                action == "sync.run" && grant.created && grant.recurring && it.resource == "create")
        ) it.copy(resource = task.id.toString()) else it
    }
    return copy(policy = policy.copy(rules = rules)).decide(action, task.id.toString())
}

private fun McpAccessDecision.enforce() {
    when (this) {
        McpAccessDecision.Deny -> throw McpAutomationException("permission_denied", "synchronization is not authorized")
        McpAccessDecision.Ask -> throw McpAutomationException("approval_required", "synchronization needs approval")
        McpAccessDecision.Allow -> Unit
    }
}

private suspend fun McpTokenPrincipal.requireEndpoints(task: SyncTask) {
    if (task.selectRecommended) {
        throw McpAutomationException("unsupported", "synchronization needs fixed destinations")
    }
    suspend fun requireAt(type: SyncEndpointType, ref: String, path: String, action: String) {
        decide(action, ref, type.name, path, descendants = true).enforce()
    }
    val bidirectional = task.mode == SyncMode.Bidirectional
    suspend fun source(type: SyncEndpointType, ref: String, path: String) {
        requireAt(type, ref, path, "files.list")
        requireAt(type, ref, path, "files.read")
        if (task.mode == SyncMode.BackupThenClean || bidirectional) requireAt(type, ref, path, "files.delete")
        if (bidirectional) {
            requireAt(type, ref, path, "files.create")
            requireAt(type, ref, path, "files.overwrite")
        }
    }
    suspend fun target(type: SyncEndpointType, ref: String, path: String) {
        requireAt(type, ref, path, "files.list")
        requireAt(type, ref, path, "files.create")
        if (task.conflictPolicy == SyncConflictPolicy.Replace || task.mode == SyncMode.Mirror || bidirectional) {
            requireAt(type, ref, path, "files.overwrite")
        }
        if (task.mode == SyncMode.Mirror || bidirectional) requireAt(type, ref, path, "files.delete")
        if (bidirectional) requireAt(type, ref, path, "files.read")
    }
    source(task.sourceType, task.sourceRef, task.sourcePath)
    task.selectedSources.forEach { source(SyncEndpointType.valueOf(it.protocol.name), it.protocolId, it.path) }
    if (task.destinations.isEmpty()) target(task.targetType, task.targetRef, task.targetPath)
    else task.destinations.forEach { target(it.type, it.ref, it.path) }
}

suspend fun SyncState.bindMcpTask(
    task: SyncTask, principal: McpTokenPrincipal, recurring: Boolean,
): SyncTask {
    val prior = getTask(task.id)
    if (task.id > 0 && (prior == null || !isTaskOwnedByCurrentDevice(prior))) McpAccessDecision.Deny.enforce()
    principal.syncDecision("sync.manage", prior ?: task).enforce()
    principal.requireEndpoints(task)
    val automatic = task.scheduleType != SyncScheduleType.Manual || task.triggerOnDeviceConnect || task.triggerOnNetworkAvailable
    if (recurring) principal.syncDecision("sync.run", prior ?: task).enforce()
    val grant = McpSyncDelegation(principal.lookupId, principal.generation, recurring, "",
        created = prior == null || prior.mcpDelegation?.let { it.created && it.matches(principal) } == true)
    return task.copy(enabled = task.enabled && (!automatic || recurring), mcpDelegation = grant)
}

internal suspend fun SyncState.checkMcpTask(
    task: SyncTask, automatic: Boolean = false, action: String = "sync.run", checkEndpoints: Boolean = true,
) {
    val grant = task.mcpDelegation ?: return
    if ((automatic && !grant.recurring) || task.mcpFingerprint() != grant.fingerprint) McpAccessDecision.Deny.enforce()
    val latest = getTask(task.id)
    if (latest == null || latest.mcpFingerprint() != grant.fingerprint ||
        (!grant.temporary && latest.mcpDelegation != grant.copy(operationId = null))
    ) McpAccessDecision.Deny.enforce()
    val repository = KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<McpTokenRepository>()
    val principal = repository?.current(grant.lookupId, grant.generation)
        ?: throw McpAutomationException("permission_denied", "synchronization authorization is no longer active")
    principal.syncDecision(action, task).enforce()
    if (checkEndpoints) principal.requireEndpoints(task)
}

internal suspend fun SyncState.mcpRequest(task: SyncTask, principal: McpTokenPrincipal, action: String): SyncTask {
    if (!isTaskOwnedByCurrentDevice(task)) throw McpAutomationException("invalid_state", "run on the execution device")
    if (task.mcpDelegation?.matches(principal) == false) McpAccessDecision.Deny.enforce()
    principal.syncDecision(action, task).enforce()
    principal.requireEndpoints(task)
    return task.copy(mcpDelegation = task.mcpDelegation ?: McpSyncDelegation(
        principal.lookupId, principal.generation, false, task.mcpFingerprint(), temporary = true,
    ))
}

internal suspend fun SyncTask.reportMcpOperation(
    status: String, record: SyncRunRecord? = null, code: String? = null,
): Boolean {
    val grant = mcpDelegation ?: return true
    val operationId = grant.operationId ?: return true
    val store = KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<McpOperationStore>() ?: return false
    val owner = McpTokenPrincipal(grant.lookupId, "", emptySet(), generation = grant.generation)
    val prior = store.get(owner, operationId) ?: return false
    if (prior.action !in setOf("folderspan_sync_run", "folderspan_sync_retry") ||
        prior.status !in setOf("pending_business", "waiting_conditions", "queued", "running")) return false
    if (status == "pending_business") return prior.status == status
    if (status in setOf("waiting_conditions", "queued") && prior.status != "pending_business" && prior.status != "running") return false
    val details = McpOperationDetails(
        taskId = id, runId = record?.runId,
        progressCurrent = record?.let { (it.successCount + it.failureCount + it.skippedCount).toLong() },
        progressTotal = record?.totalCount?.toLong(), code = code,
    )
    return store.transition(owner, operationId, prior.status, status, details)
}

internal suspend fun SyncTask.reportMcpResult(record: SyncRunRecord, waiting: Boolean) {
    if (mcpDelegation?.operationId == null) return
    val status = if (waiting) "waiting_conditions" else when (record.status) {
        SyncRunStatus.Success -> "succeeded"
        SyncRunStatus.PartialSuccess -> "partial"
        SyncRunStatus.Failure -> "failed"
        SyncRunStatus.Canceled -> "canceled"
        SyncRunStatus.Interrupted -> "uncertain"
        SyncRunStatus.Running -> "running"
        SyncRunStatus.Queued -> "queued"
        SyncRunStatus.Idle -> "uncertain"
    }
    reportMcpOperation(status, record)
}

suspend fun SyncState.runFromMcp(
    taskId: Long, principal: McpTokenPrincipal, operationId: String? = null, expectedVersion: String? = null,
): SyncTask? = lifecycleMutex.withLock {
    val current = getTask(taskId) ?: return@withLock null
    val task = mcpRequest(current, principal, "sync.run")
    if (operationId != null && (syncPreviewFingerprint(current) != expectedVersion ||
            !requiresSyncPreview(current) || hasActiveSyncRun(taskId))) {
        throw McpAutomationException("conflict", "synchronization plan changed")
    }
    if (requiresSyncPreview(task)) {
        val binding = checkNotNull(task.mcpDelegation).copy(operationId = operationId)
        val previous = pendingMcpPreviews[taskId]
        if (previous != null && previous != binding && current.copy(mcpDelegation = previous).reportMcpOperation("pending_business")) {
            throw McpAutomationException("conflict", "a preview is already pending")
        }
        if (!task.copy(mcpDelegation = binding).reportMcpOperation("pending_business")) {
            throw McpAutomationException("conflict", "synchronization request expired")
        }
        pendingMcpPreviews[taskId] = binding
        requestSyncPreviewConfirmation(taskId)
        throw McpAutomationException("invalid_state", "sync task requires preview confirmation")
    }
    if (hasActiveSyncRun(taskId) || !enqueueRun(task) { runTaskInternal(task, "manual") }) return@withLock null
    getTask(taskId)
}

suspend fun SyncState.retryFromMcp(
    taskId: Long, runId: Long, principal: McpTokenPrincipal, operationId: String? = null,
): Boolean {
    val request = mcpRequest(getTask(taskId) ?: return false, principal, "sync.retry")
    val task = request.copy(mcpDelegation = checkNotNull(request.mcpDelegation).copy(operationId = operationId))
    principal.syncDecision("sync.run", task).enforce()
    if (hasActiveSyncRun(taskId) || requiresSyncPreview(task)) return false
    val record = getRunRecord(taskId, runId) ?: return false
    val snapshot = record.policySnapshot ?: return false
    if (snapshot.mcpFingerprint() != task.mcpFingerprint()) return false
    suspend fun admit(run: suspend () -> Unit): Boolean {
        val status = if (unmetRunConditions(task).isEmpty()) "queued" else "waiting_conditions"
        if (!task.reportMcpOperation(status)) return false
        if (enqueueRun(task, run = run)) return true
        task.reportMcpOperation("failed", code = "invalid_state")
        return false
    }
    if (record.targets.isNotEmpty()) {
        val selected = record.targets.filter { it.status == SyncRunStatus.Failure }.map { it.operationTaskKey }.toSet()
        if (selected.isEmpty()) return false
        return admit {
            runTaskInternal(task, "retry", storageRetry = record.copy(policySnapshot = task), selectedTargetKeys = selected)
        }
    }
    if (record.failureCount <= 0 || record.unsavedFailureCount > 0) return false
    val failed = failedItemsFor(taskId, runId)?.takeIf { it.isNotEmpty() } ?: return false
    return admit { runTaskInternal(task, "retry", retryFailures = failed, retryOfRunId = runId) }
}
