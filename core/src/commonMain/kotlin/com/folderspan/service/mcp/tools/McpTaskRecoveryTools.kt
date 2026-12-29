package com.folderspan.service.mcp.tools

import com.folderspan.data.StatusEnum
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpAutomationFacade
import com.folderspan.service.mcp.automation.McpPage
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileTransferItemStatus
import com.folderspan.service.mcp.file.FileTransferReport
import com.folderspan.service.mcp.file.McpTransferGrant
import com.folderspan.service.mcp.operations.McpOperationDetails
import com.folderspan.service.mcp.operations.McpOperationItem
import com.folderspan.ui.state.main.TASK_RUNTIME_METRIC_UPDATED_AT_VALUE_KEY
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import korlibs.crypto.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal fun Task.ownedBy(caller: McpTokenPrincipal): Boolean =
    values["mcpCaller"] == caller.lookupId && values["mcpGeneration"] == caller.generation.toString()

internal suspend fun McpTokenPrincipal.taskDecision(action: String, id: Long, state: TaskState): McpAccessDecision {
    if (policy.legacy || state.getTask(id)?.ownedBy(this) != true) return decide(action, id.toString())
    // Merge the effective rules first so an explicit denial or approval cannot be bypassed by "own".
    val scoped = policy.rules.map {
        if (it.action == action && it.resource == "own") it.copy(resource = id.toString()) else it
    }
    return copy(policy = policy.copy(rules = scoped)).decide(action, id.toString())
}

@Serializable
internal data class McpTaskFailure(
    val taskId: Long,
    val itemId: String,
    val status: String,
    val stage: String,
    val code: String,
    val failedAt: Long?,
    val retryable: Boolean,
)

@Serializable
internal data class McpTaskRetryResult(val taskId: Long, val status: String, val code: String? = null)

private fun Task.failureTime() = (values["mcpFailedAt"] ?: values[TASK_RUNTIME_METRIC_UPDATED_AT_VALUE_KEY])?.toLongOrNull()

private fun Task.itemId(index: Int): String =
    "$key:${values["mcpFailureRevision"]}:${failureTime()}:$index".encodeToByteArray().sha256().hexLower

private fun Task.report(): FileTransferReport? =
    values["mcpTransferReport"]?.let { Json.decodeFromString<FileTransferReport>(it) }

internal fun McpTokenPrincipal.transferProgress(
    details: McpOperationDetails, tasks: TaskState,
): Pair<String, McpOperationDetails> {
    fun owned(id: Long) = tasks.getTask(id)?.takeIf { it.ownedBy(this) && it.taskType != TaskType.Download }
    fun status(task: Task?): String = when (task?.status) {
        StatusEnum.SUCCESS -> "succeeded"
        StatusEnum.FAILURE -> "failed"
        StatusEnum.LOADING -> "running"
        StatusEnum.PAUSE -> "waiting_conditions"
        null -> "uncertain"
    }
    val id = details.taskId
    if (id != null) {
        val task = owned(id) ?: return "uncertain" to details.copy(code = "uncertain")
        val rows = if (task.status == StatusEnum.FAILURE || task.status == StatusEnum.SUCCESS) {
            task.report()?.items.orEmpty().mapIndexed { index, item ->
                when (item.status) {
                    FileTransferItemStatus.Copied -> McpOperationItem(index, "succeeded")
                    FileTransferItemStatus.Skipped -> McpOperationItem(index, "skipped")
                    else -> McpOperationItem(index, "failed", item.errorCode)
                }
            }
        } else emptyList()
        val result = if (rows.isEmpty()) status(task) else McpOperationDetails(items = rows).resultStatus()
        val dto = com.folderspan.service.mcp.automation.McpTaskFacade(tasks).get(id)
        return result to details.copy(items = rows, progressCurrent = dto.progressCurrent, progressTotal = dto.progressTotal)
    }
    if (details.items.isEmpty()) return "uncertain" to details
    val rows = details.items.map { item ->
        if (item.taskId == null || item.status !in setOf("queued", "running", "waiting_conditions", "uncertain")) item
        else item.copy(status = status(owned(item.taskId)))
    }
    val completed = rows.count { it.status in setOf("succeeded", "failed", "canceled", "skipped") }
    val updated = details.copy(items = rows, progressCurrent = completed.toLong(), progressTotal = rows.size.toLong())
    return updated.resultStatus() to updated
}

internal suspend fun McpTokenPrincipal.failurePage(tasks: TaskState, args: JsonObject): McpPage<McpTaskFailure> {
    val window = McpPageWindow(this, "tasks.failures", args)
    val from = args.long("from")
    val until = args.long("until")
    if (from != null && until != null && from >= until) throw McpAutomationException("invalid_argument", "invalid time range")
    val selected = args.string("status")
    val results = mutableListOf<McpTaskFailure>()
    var seen = 0
    for (task in tasks.snapshotTasks().sortedByDescending { it.failureTime() }) {
        if (task.taskType == TaskType.Download || task.status != StatusEnum.FAILURE) continue
        if (taskDecision("tasks.failures", task.key, tasks) != McpAccessDecision.Allow) continue
        val time = task.failureTime()
        if (from != null && (time == null || time < from) || until != null && (time == null || time >= until)) continue
        val entries = task.report()?.items
        val mayRetry = task.ownedBy(this) && McpTokenScope.TasksControl in scopes &&
            taskDecision("tasks.retry", task.key, tasks) == McpAccessDecision.Allow
        for (index in 0 until (entries?.size ?: 1)) {
            val item = entries?.get(index)
            val status = when (item?.status) {
                FileTransferItemStatus.SourceDeleteFailed -> "source_delete_failed"
                FileTransferItemStatus.Failed, null -> "failed"
                else -> continue
            }
            if (selected != null && status != selected) continue
            if (seen++ < window.offset) continue
            if (results.size == window.limit) return window.result(results, true)
            val stage = when {
                status == "source_delete_failed" -> "delete_source"
                task.taskType == TaskType.Delete -> "delete"
                else -> "copy"
            }
            results += McpTaskFailure(
                task.key, task.itemId(index), status, stage, item?.errorCode ?: "io_error", time,
                mayRetry && item != null && item.sourceSize != null && (item.sourceUpdatedAt ?: 0) > 0L,
            )
        }
    }
    return window.result(results, false)
}

internal suspend fun McpTokenPrincipal.retrySelected(
    tasks: TaskState,
    submitter: FileGatewayTaskSubmitter,
    items: JsonArray,
    current: suspend () -> McpTokenPrincipal?,
): List<McpTaskRetryResult> {
    val selected = items.map { selection ->
        val id = selection.jsonObject.long("taskId") ?: throw McpAutomationException("invalid_argument", "taskId is required")
        val ids = (selection.jsonObject["itemIds"] as JsonArray).map { it.jsonPrimitive.content }
        if (ids.distinct().size != ids.size) throw McpAutomationException("invalid_argument", "duplicate item")
        id to ids.toSet()
    }
    if (selected.distinctBy { it.first }.size != selected.size) {
        throw McpAutomationException("invalid_argument", "duplicate task")
    }
    return selected.map { (id, ids) ->
        try {
            taskDecision("tasks.retry", id, tasks).requireAccess()
            val task = tasks.getTask(id) ?: throw McpAutomationException("not_found", "unknown task")
            if (!task.ownedBy(this) || task.taskType == TaskType.Download) {
                throw McpAutomationException("permission_denied", "delegation mismatch")
            }
            val report = task.report() ?: throw McpAutomationException("unsupported", "no recoverable file report")
            val indexes = report.items.indices.filter { task.itemId(it) in ids }.toSet()
            if (indexes.size != ids.size || !submitter.retryAuthorizedItems(id, report, indexes, McpTransferGrant(this, current))) {
                throw McpAutomationException("invalid_state", "stale retry item")
            }
            McpTaskRetryResult(id, "queued")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: McpAutomationException) {
            McpTaskRetryResult(id, "failed", error.code)
        } catch (_: Exception) {
            McpTaskRetryResult(id, "failed", "io_error")
        }
    }
}

internal fun McpToolRegistry.recoveryTools(facade: () -> McpAutomationFacade): List<McpRegisteredTool> = listOf(
    tool(
        "folderspan_tasks_failures", "List authorized file task failures. Use epoch milliseconds for [from, until).",
        McpTokenScope.TasksFailures, objectSchema(pageProperties() + mapOf(
            "from" to integerSchema(minimum = 0),
            "until" to integerSchema(minimum = 1),
            "status" to enumSchema(listOf("failed", "source_delete_failed")),
        )), readOnly = true, extraScopes = setOf(McpTokenScope.TasksRead),
    ) { args -> json(failurePage(facade().task.tasks, args)) },
    tool(
        "folderspan_tasks_retry", "Retry the selected failure IDs of delegated file tasks.",
        McpTokenScope.TasksRetry, objectSchema(mapOf(
            "requestId" to stringSchema(1, 256),
            "items" to arraySchema(objectSchema(mapOf(
                "taskId" to integerSchema(minimum = 1),
                "itemIds" to arraySchema(stringSchema(1, 128), 1, 200),
            ), setOf("taskId", "itemIds")), 1, 200),
        ), setOf("requestId", "items")), destructive = true,
        extraScopes = setOf(McpTokenScope.TasksControl),
    ) { args ->
        val api = facade()
        val repository = tokens ?: throw McpAutomationException("unsupported", "authorization refresh unavailable")
        val result = retrySelected(api.task.tasks, api.file.submitter, args.getValue("items") as JsonArray) {
            repository.current(lookupId, generation)
        }
        JsonObject(mapOf("items" to json(result)))
    },
)
