package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.ui.state.main.syncDecision
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpSyncFacade
import com.folderspan.ui.state.main.SyncRunRecord
import com.folderspan.ui.state.main.SyncTask
import com.folderspan.ui.state.main.runDetailPage
import com.folderspan.ui.state.main.createSyncPreview
import com.folderspan.ui.state.main.syncPreviewPage
import com.folderspan.ui.state.main.checkMcpTask
import com.folderspan.ui.state.main.syncPreviewFingerprint
import com.folderspan.utils.currentSyncTimeZone
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal fun McpSyncFacade.describe(task: SyncTask): JsonObject = buildJsonObject {
    json(dto(task)).jsonObject.forEach { (key, value) -> put(key, value) }
    put("version", syncPreviewFingerprint(task))
    put("schedule", task.scheduleType.name.lowercase())
    put("timeZone", currentSyncTimeZone().id)
    put("timeMinutes", task.scheduleTimeMinutes)
    put("weekdays", task.scheduleWeekdays)
    put("intervalMinutes", task.intervalMinutes)
    put("requireWifi", task.requireWifi)
    put("requireCharging", task.requireCharging)
    put("notifyLevel", task.notifyLevel.name)
    put("triggerOnDeviceConnect", task.triggerOnDeviceConnect)
    put("triggerOnNetworkAvailable", task.triggerOnNetworkAvailable)
    put("conflictPolicy", task.conflictPolicy.name.lowercase())
    put("includeSubdirectories", task.includeSubdirectories)
    put("includeEmptyDirectories", task.includeEmptyDirectories)
    put("include", task.includeRaw)
    put("exclude", task.filterRaw)
    put("deleteThreshold", task.deleteThreshold)
    put("recycleEnabled", task.recycleEnabled)
    put("recycleRetentionDays", task.recycleRetentionDays)
    put("targets", json(task.destinations.map { target -> buildJsonObject {
        put("protocol", target.type.name)
        put("sourceId", target.ref)
        put("path", target.path)
    } }))
}

private fun SyncRunRecord.summary(): JsonObject = buildJsonObject {
    put("id", taskId)
    put("runId", runId)
    put("startedAt", startedAt)
    put("endedAt", endedAt)
    put("status", status.name)
    put("totalCount", totalCount)
    put("successCount", successCount)
    put("failureCount", failureCount)
    put("skippedCount", skippedCount)
    put("transferredBytes", transferredBytes)
    put("unsavedDetailCount", unsavedDetailCount)
    put("retryOfRunId", retryOfRunId)
}

internal suspend fun McpTokenPrincipal.syncTask(
    api: McpSyncFacade,
    id: Long,
    action: String,
    local: Boolean = true,
): SyncTask {
    val task = api.state.getTask(id) ?: throw McpAutomationException("permission_denied", "task is unavailable")
    syncDecision(action, task).requireAccess()
    if (local && !api.state.isTaskOwnedByCurrentDevice(task)) {
        throw McpAutomationException("invalid_state", "run on the execution device")
    }
    return task
}

internal fun McpToolRegistry.syncReadTools(api: () -> McpSyncFacade): List<McpRegisteredTool> {
    val id = mapOf("id" to integerSchema(minimum = 1))
    val run = id + ("runId" to integerSchema(minimum = 1))
    return listOf(
        tool("folderspan_sync_preview", "Read the proposed changes without confirming or starting the sync.",
            McpTokenScope.SyncPreview, objectSchema(id + pageProperties() + ("pendingDeletionsOnly" to booleanSchema()),
                id.keys), readOnly = true) { args ->
            val sync = api()
            val task = syncTask(sync, args.requiredLong("id"), "sync.preview")
            val state = sync.state
            val onlyDeletes = args.boolean("pendingDeletionsOnly") ?: false
            val initial = if ("cursor" !in args) {
                state.createSyncPreview(task.id, onlyDeletes, this).getOrElse { throw McpAutomationException("invalid_state", "preview unavailable") }
            } else null
            val cached = state.runPreviews[task.id] ?: throw McpAutomationException("conflict", "preview expired")
            val prepared = cached.prepared
            if (prepared.task.mcpDelegation?.matches(this) != true ||
                initial != null && cached.token != initial.token ||
                prepared.previewFingerprint != syncPreviewFingerprint(task) ||
                (cached.pendingRunId > 0) != onlyDeletes
            ) throw McpAutomationException("conflict", "preview changed")
            state.checkMcpTask(prepared.task, action = "sync.preview")
            val page = McpPageWindow(this, "sync.preview." + cached.token, args)
            val rows = state.syncPreviewPage(cached.token, page.offset, page.limit + 1)
            val entries = rows.take(page.limit).map { item -> buildJsonObject {
                put("action", item.action.name)
                put("path", item.relativePath)
                put("participant", item.participant)
                put("size", item.size)
                put("conflict", item.conflict)
            } }
            buildJsonObject {
                put("id", task.id)
                put("version", syncPreviewFingerprint(task))
                initial?.let {
                    put("total", it.itemCount)
                    put("conflicts", it.conflictCount)
                    put("requiresFirstConfirmation", it.requiresFirstConfirmation)
                }
                json(page.result(entries, rows.size > page.limit)).jsonObject.forEach { (key, value) -> put(key, value) }
            }
        },
        tool("folderspan_sync_get", "Inspect a sync definition, schedule, version and run conditions.",
            McpTokenScope.SyncDetails, objectSchema(id, id.keys), readOnly = true) { args ->
            val sync = api()
            sync.describe(syncTask(sync, args.requiredLong("id"), "sync.details", local = false))
        },
        tool("folderspan_sync_runs_list", "List completed runs of an authorized local sync task.",
            McpTokenScope.SyncHistory, objectSchema(id + pageProperties(), id.keys), readOnly = true) { args ->
            val sync = api()
            val task = syncTask(sync, args.requiredLong("id"), "sync.history")
            val page = McpPageWindow(this, "sync.runs.list", args)
            val records = sync.state.recordsFor(task.id).drop(page.offset).take(page.limit + 1)
            json(page.result(records.take(page.limit).map { it.summary() }, records.size > page.limit))
        },
        tool("folderspan_sync_runs_get", "Get a sync result and paged item outcomes, without source credentials.",
            McpTokenScope.SyncHistory, objectSchema(run + pageProperties(), run.keys), readOnly = true) { args ->
            val sync = api()
            val task = syncTask(sync, args.requiredLong("id"), "sync.history")
            val record = sync.state.getRunRecord(task.id, args.requiredLong("runId")) ?: throw NoSuchElementException()
            val page = McpPageWindow(this, "sync.runs.get", args)
            val rows = sync.state.runDetailPage(record, page.offset.toLong(), page.limit + 1)
            val items = rows.take(page.limit).map { row -> buildJsonObject {
                put("ordinal", row.ordinal)
                put("success", row.item.success)
                put("kind", row.item.kind.name)
            } }
            JsonObject(record.summary() + json(page.result(items, rows.size > page.limit)).jsonObject)
        },
    )
}
