package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpCatalogFacade
import com.folderspan.service.mcp.automation.McpOpaqueCursor
import com.folderspan.service.mcp.automation.McpTaskFacade
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationDetails
import com.folderspan.service.mcp.operations.McpOperationRecord
import com.folderspan.service.mcp.automation.McpPage
import com.folderspan.service.mcp.automation.McpDeviceGroups
import com.folderspan.service.mcp.automation.McpDeviceDto
import com.folderspan.service.mcp.automation.McpTaskDto
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.ui.state.file.MCP_DELEGATED_DOWNLOAD_KEY
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import korlibs.crypto.sha256
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

internal suspend fun McpTokenPrincipal.access(action: String, locator: FileLocator, recipient: String? = null) =
    decide(action, locator.endpoint.sourceId, locator.endpoint.protocol.name, locator.path, recipient)

internal fun McpAccessDecision.requireAccess() {
    when (this) {
        McpAccessDecision.Allow -> Unit
        McpAccessDecision.Ask -> throw McpAutomationException("approval_required", "approval is required")
        McpAccessDecision.Deny -> throw McpAutomationException("permission_denied", "resource is not authorized")
    }
}

internal suspend fun McpTokenPrincipal.requireAccess(action: String, locator: FileLocator, recipient: String? = null) {
    if (!policy.legacy) access(action, locator, recipient).requireAccess()
}

internal suspend fun McpTokenPrincipal.requireAccess(action: String, resource: String) {
    if (!policy.legacy) decide(action, resource).requireAccess()
}

internal suspend fun McpTokenPrincipal.visibleDevices(action: String, groups: McpDeviceGroups): McpDeviceGroups {
    if (policy.legacy) return groups
    suspend fun visible(items: List<McpDeviceDto>) = items.filter {
        decide(action, it.id) == McpAccessDecision.Allow
    }
    return McpDeviceGroups(
        visible(groups.connected), visible(groups.connecting),
        visible(groups.approvalRequired), visible(groups.discovered),
    )
}

private suspend fun McpTokenPrincipal.recentClearPlan(
    catalog: McpCatalogFacade, includeRequests: Boolean,
): Map<Long, FileLocator> = catalog.recentLocators().filterValues { locator ->
    when (access("recents.clear", locator)) {
        McpAccessDecision.Allow -> true
        McpAccessDecision.Deny -> false
        McpAccessDecision.Ask -> {
            if (!includeRequests) McpAccessDecision.Ask.requireAccess()
            true
        }
    }
}

internal suspend fun McpTokenPrincipal.visibleRecentClear(catalog: McpCatalogFacade): List<Long> =
    recentClearPlan(catalog, includeRequests = false).keys.toList()

internal suspend fun McpApprovalQueue.submitRecentClear(
    caller: McpTokenPrincipal, name: String, args: JsonObject, catalog: McpCatalogFacade,
): McpOperationRecord {
    val selected = caller.recentClearPlan(catalog, includeRequests = true)
    if (selected.isEmpty()) throw McpAutomationException("conflict", "recent records changed")
    val summary = selected.entries.joinToString("\n") { (id, locator) ->
        "#$id · ${locator.endpoint.protocol} ${locator.endpoint.sourceId} ${locator.path}"
    }
    // Bind deduplication and consent to the exact records. New arrivals are never included.
    val plan = JsonObject(args + ("selection" to JsonPrimitive(summary.encodeToByteArray().sha256().hexLower)))
    return submit(caller, name, plan, summary) { current ->
        val allowed = current.recentClearPlan(catalog, includeRequests = true)
        if (selected.any { (id, locator) -> allowed[id] != locator }) {
            throw McpAutomationException("conflict", "recent records changed")
        }
        catalog.deleteRecents(selected.keys.toList())
        McpOperationDetails()
    }
}

private fun McpTokenPrincipal.permitsTaskKind(task: Task): Boolean =
    if (policy.legacy) "mcpCaller" !in task.values && MCP_DELEGATED_DOWNLOAD_KEY !in task.values
    else task.taskType != TaskType.Download

internal fun McpTokenPrincipal.checkedTaskId(state: TaskState, id: Long): Long {
    val task = state.getTask(id)
    if (task != null && !permitsTaskKind(task)) {
        throw McpAutomationException(if (policy.legacy) "not_found" else "permission_denied", "task is unavailable")
    }
    return id
}

internal suspend fun McpTokenPrincipal.visibleTasks(facade: McpTaskFacade, args: JsonObject): McpPage<McpTaskDto> {
    val state = facade.tasks
    val ids = state.snapshotTasks().filter { task ->
        permitsTaskKind(task) && (policy.legacy || taskDecision("tasks.list", task.key, state) == McpAccessDecision.Allow)
    }.map { it.key }.sortedDescending()
    val page = if (policy.legacy) {
        McpOpaqueCursor.page(ids, args.string("cursor"), (args["limit"] as? JsonPrimitive)?.intOrNull)
    } else {
        val window = McpPageWindow(this, "tasks.list", args)
        val batch = McpOpaqueCursor.page(ids, window.rawCursor, window.limit)
        window.result(batch.items, batch.nextCursor != null)
    }
    return McpPage(page.items.map { visibleTask(facade.get(checkedTaskId(state, it)), state) }, page.nextCursor)
}

internal suspend fun McpTokenPrincipal.visibleTask(task: McpTaskDto, state: TaskState): McpTaskDto {
    if (policy.legacy) return task
    return task.copy(
        values = emptyMap(),
        failurePath = null,
        failureMessage = null,
        availableActions = task.availableActions.filter {
            (it !in setOf("resume", "delete") || state.getTask(task.id)?.ownedBy(this) == true) &&
                taskDecision("tasks.$it", task.id, state) == McpAccessDecision.Allow
        },
    )
}

// Filter before counting visible rows. Never return a cursor into the unfiltered source.
internal suspend fun <T> McpTokenPrincipal.visiblePage(
    action: String,
    args: JsonObject,
    fetch: suspend (String?, Int?) -> McpPage<T>,
    visible: suspend (T) -> Boolean,
): McpPage<T> {
    val cursor = (args["cursor"] as? JsonPrimitive)?.contentOrNull
    val limit = (args["limit"] as? JsonPrimitive)?.intOrNull
    if (policy.legacy) return fetch(cursor, limit)
    val paging = McpPageWindow(this, action, args)
    val page = ArrayList<T>(paging.limit)
    var skipped = 0
    var raw: String? = null
    do {
        val batch = fetch(raw, McpOpaqueCursor.MAX_LIMIT)
        for (item in batch.items) {
            if (!visible(item)) continue
            if (skipped < paging.offset) {
                skipped++
                continue
            }
            if (page.size == paging.limit) return paging.result(page, true)
            page += item
        }
        raw = batch.nextCursor
    } while (raw != null)
    if (skipped < paging.offset) throw McpAutomationException("invalid_argument", "cursor is out of range")
    return paging.result(page, false)
}

internal class McpPageWindow(caller: McpTokenPrincipal, action: String, args: JsonObject) {
    val limit = McpOpaqueCursor.limit((args["limit"] as? JsonPrimitive)?.intOrNull)
    private val prefix: String
    val rawCursor: String?
    val offset: Int

    init {
        val filters = JsonObject(args - "cursor" - "limit")
        val identity = "${caller.lookupId}:${caller.generation}:$action:$filters"
        prefix = identity.encodeToByteArray().sha256().hexLower + "."
        val cursor = (args["cursor"] as? JsonPrimitive)?.contentOrNull
        if (cursor != null && !cursor.startsWith(prefix)) {
            throw McpAutomationException("invalid_argument", "cursor does not match this request")
        }
        rawCursor = cursor?.removePrefix(prefix)
        offset = McpOpaqueCursor.offset(rawCursor)
    }

    fun <T> result(items: List<T>, more: Boolean): McpPage<T> {
        val next = if (more) McpOpaqueCursor.next(offset, items.size, offset + items.size + 1) else null
        return McpPage(items, next?.let { prefix + it })
    }
}
