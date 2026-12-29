package com.folderspan.service.mcp.tools

import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileGatewayTransferCoordinator
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.file.FileTransferItemResult
import com.folderspan.service.mcp.file.FileTransferItemStatus
import com.folderspan.service.mcp.file.FileTransferReport
import com.folderspan.service.mcp.operations.McpOperationDetails
import com.folderspan.service.mcp.operations.McpOperationItem
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import com.folderspan.ui.state.main.TestTaskFailureResultStore
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpTaskRecoveryToolsTest {
    private val caller = McpTokenPrincipal(
        "owner", "Owner", setOf(McpTokenScope.TasksFailures, McpTokenScope.TasksRetry,
            McpTokenScope.TasksRead, McpTokenScope.TasksControl, McpTokenScope.FilesWrite),
        McpAccessPolicy(listOf(
            McpAccessRule("tasks.failures", "own", McpAccessDecision.Allow),
            McpAccessRule("tasks.retry", "own", McpAccessDecision.Allow),
            McpAccessRule("tasks.retry", "11", McpAccessDecision.Ask),
            McpAccessRule("tasks.failures", "12", McpAccessDecision.Deny),
            McpAccessRule("files.delete", "source", McpAccessDecision.Allow, "Device", "/"),
        )), generation = 3,
    )

    private val failedItem = FileTransferItemResult(
        FileLocator(FileEndpointRef(FileProtocol.Device, "source"), "/private/path"),
        FileLocator(FileEndpointRef(FileProtocol.Network, "target"), "/copy"),
        FileTransferItemStatus.SourceDeleteFailed, "io_error", "private details", 32L, 1000L,
    )

    private fun task(id: Long, time: Long = 1000L, version: Long = 3L) = Task(
        TaskType.Move, id, StatusEnum.FAILURE,
        values = mapOf(
            "mcpCaller" to "owner", "mcpGeneration" to version.toString(), "mcpFailedAt" to time.toString(),
            "mcpTransferReport" to Json.encodeToString(FileTransferReport(listOf(
                failedItem.copy(status = FileTransferItemStatus.Copied), failedItem,
            ))),
        ),
    )

    @Test
    fun operationProgressDoesNotReportAcceptanceAsCompletionOrRevealPaths() {
        val tasks = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        tasks.addOrUpdate(task(10))
        tasks.addOrUpdate(task(11).copy(status = StatusEnum.LOADING))
        val details = McpOperationDetails(taskId = 10)
        val (status, result) = caller.transferProgress(details, tasks)
        assertEquals("partial", status)
        assertEquals(listOf("succeeded", "failed"), result.items.map { it.status })
        assertFalse("private" in Json.encodeToString(result))
        assertEquals("uncertain", caller.copy(generation = 4).transferProgress(details, tasks).first)
        val batch = McpOperationDetails(items = listOf(
            McpOperationItem(0, "queued", taskId = 11), McpOperationItem(1, "failed", "invalid_state"),
        ))
        assertEquals("queued", batch.resultStatus())
        val progress = caller.transferProgress(batch, tasks)
        assertEquals("running", progress.first)
        assertEquals(1L, progress.second.progressCurrent)
        tasks.addOrUpdate(task(11).copy(status = StatusEnum.SUCCESS))
        assertEquals("partial", caller.transferProgress(progress.second, tasks).first)
    }

    @Test
    fun timeWindowAndOwnRulesRejectOtherGenerationsAndRespectStricterTaskRules() = runTest {
        val tasks = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        listOf(task(10), task(11), task(12), task(13, version = 2), task(14, time = 1500),
            task(15).copy(taskType = TaskType.Download), task(16).copy(status = StatusEnum.SUCCESS))
            .forEach { tasks.addOrUpdate(it) }
        val filter = buildJsonObject { put("from", 1000); put("until", 1500); put("status", "source_delete_failed") }
        val failures = caller.failurePage(tasks, filter).items
        assertEquals(setOf(10L, 11L), failures.map { it.taskId }.toSet())
        assertEquals("delete_source", failures.first().stage)
        assertTrue(failures.first { it.taskId == 10L }.retryable)
        assertFalse(failures.first { it.taskId == 11L }.retryable)
        assertFalse("private" in Json.encodeToString(failures))
        assertTrue(caller.copy(lookupId = "other").failurePage(tasks, filter).items.isEmpty())
        assertEquals(McpAccessDecision.Ask, caller.taskDecision("tasks.retry", 11L, tasks))
    }

    @Test
    fun staleIdsAndRevokedAccessRejectOnlyTheirOwnRows() = runTest {
        val tasks = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        tasks.addOrUpdate(task(10))
        tasks.addOrUpdate(task(11))
        val submitter = FileGatewayTaskSubmitter(tasks, FileGatewayTransferCoordinator(FileEndpointResolver()), backgroundScope)
        val id = caller.failurePage(tasks, JsonObject(emptyMap())).items.first { it.taskId == 10L }.itemId
        fun selection(task: Long, item: String) = buildJsonObject {
            put("taskId", task)
            put("itemIds", buildJsonArray { add(item) })
        }
        val batch = buildJsonArray { add(selection(10, id)); add(selection(11, "other")) }
        val revoked = caller.retrySelected(tasks, submitter, batch) { null }
        assertEquals(listOf("permission_denied", "approval_required"), revoked.map { it.code })
        val stale = caller.retrySelected(tasks, submitter, buildJsonArray { add(selection(10, "stale")) }) { caller }
        assertEquals("invalid_state", stale.single().code)
        assertEquals(StatusEnum.FAILURE, tasks.getTask(10)?.status)
    }
}
