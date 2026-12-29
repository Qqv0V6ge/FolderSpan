package com.folderspan.service.mcp.tools

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.network.buildProtocolId
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpSyncFacade
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.ui.state.main.SyncConflictPolicy
import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.SyncMode
import com.folderspan.ui.state.main.SyncNotifyLevel
import com.folderspan.ui.state.main.SyncReverseTaskException
import com.folderspan.ui.state.main.SyncScheduleType
import com.folderspan.ui.state.main.SyncState
import com.folderspan.ui.state.main.SyncTask
import com.folderspan.ui.state.main.bindMcpTask
import com.folderspan.ui.state.main.retryFromMcp
import com.folderspan.ui.state.main.storageDestination
import com.folderspan.ui.state.main.syncPreviewFingerprint
import com.folderspan.utils.currentSyncTimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val modes = mapOf(
    "update" to SyncMode.Update, "mirror" to SyncMode.Mirror,
    "backup_then_clean" to SyncMode.BackupThenClean, "bidirectional" to SyncMode.Bidirectional,
)

private fun invalidSync(): Nothing = throw McpAutomationException("invalid_argument", "invalid sync definition")
private fun syncConflict(): Nothing = throw McpAutomationException("conflict", "sync definition has changed or is busy")

private fun FileLocator.syncType(): SyncEndpointType = when (endpoint.protocol) {
    FileProtocol.Device -> SyncEndpointType.Device
    FileProtocol.Local -> SyncEndpointType.Local
    FileProtocol.Network -> SyncEndpointType.Network
    else -> invalidSync()
}

internal fun syncDefinition(args: JsonObject, base: SyncTask, state: SyncState): SyncTask {
    val source = args["source"]?.let { args.locator("source") }
    val targets = args["targets"]?.let { args.locators("targets") }
    val target = targets?.firstOrNull()
    if (base.selectedSources.isNotEmpty() || base.selectRecommended || base.protectedRuleSource != null) {
        throw McpAutomationException("unsupported", "edit this protected or dynamic definition in the application")
    }
    val destinations = when {
        targets == null -> base.destinations
        targets.size == 1 -> emptyList()
        else -> targets.map { item ->
            if (item.syncType() != SyncEndpointType.Network) invalidSync()
            state.networkState.entries.singleOrNull {
                it.network.buildProtocolId() == item.endpoint.sourceId && it.isPersisted
            }?.storageDestination(item.path) ?: throw McpAutomationException("not_connected", "select a saved network")
        }
    }
    val schedule = args.string("schedule")?.let { value ->
        SyncScheduleType.entries.single { it.name.lowercase() == value }
    } ?: base.scheduleType
    val interval = args.long("intervalMinutes") ?: base.intervalMinutes
    if (schedule == SyncScheduleType.Interval && interval !in 1..525600) invalidSync()
    if (args.string("timeZone")?.let { it != currentSyncTimeZone().id } == true) invalidSync()
    return base.copy(
        name = args.string("name")?.trim() ?: base.name,
        sourceType = source?.syncType() ?: base.sourceType,
        sourceRef = source?.endpoint?.sourceId ?: base.sourceRef,
        sourcePath = source?.path ?: base.sourcePath,
        sourceStorageReference = base.sourceStorageReference.takeIf { source == null },
        targetType = target?.syncType() ?: base.targetType,
        targetRef = target?.endpoint?.sourceId ?: base.targetRef,
        targetPath = target?.path ?: base.targetPath,
        targetStorageReference = base.targetStorageReference.takeIf { targets == null },
        destinations = destinations,
        mode = args.string("mode")?.let { modes.getValue(it) } ?: base.mode,
        conflictPolicy = args.string("conflictPolicy")?.let { value ->
            SyncConflictPolicy.entries.single { it.name.lowercase() == value }
        } ?: base.conflictPolicy,
        includeEmptyDirectories = args.boolean("includeEmptyDirectories") ?: base.includeEmptyDirectories,
        includeSubdirectories = args.boolean("includeSubdirectories") ?: base.includeSubdirectories,
        includeRaw = args.string("include") ?: base.includeRaw,
        filterRaw = args.string("exclude") ?: base.filterRaw,
        recycleEnabled = args.boolean("recycleEnabled") ?: base.recycleEnabled,
        recycleRetentionDays = args.long("recycleRetentionDays")?.toInt() ?: base.recycleRetentionDays,
        deleteThreshold = args.long("deleteThreshold")?.toInt() ?: base.deleteThreshold,
        scheduleType = schedule,
        intervalMinutes = interval,
        scheduleTimeMinutes = args.long("timeMinutes")?.toInt() ?: base.scheduleTimeMinutes,
        scheduleWeekdays = args.long("weekdays")?.toInt() ?: base.scheduleWeekdays,
        requireWifi = args.boolean("requireWifi") ?: base.requireWifi,
        requireCharging = args.boolean("requireCharging") ?: base.requireCharging,
        triggerOnDeviceConnect = args.boolean("triggerOnDeviceConnect") ?: base.triggerOnDeviceConnect,
        triggerOnNetworkAvailable = args.boolean("triggerOnNetworkAvailable") ?: base.triggerOnNetworkAvailable,
        notifyLevel = args.string("notifyLevel")?.let(SyncNotifyLevel::valueOf) ?: base.notifyLevel,
    )
}

private suspend fun McpSyncFacade.save(task: SyncTask, principal: McpTokenPrincipal, recurring: Boolean): JsonObject {
    if ((task.requireWifi || task.requireCharging) && !state.conditionsMonitor.state.value.supportsConditions) {
        throw McpAutomationException("unsupported", "the execution device cannot enforce these sync conditions")
    }
    val bound = state.bindMcpTask(task, principal, recurring)
    val saved = state.createOrUpdateTask(bound).getOrElse {
        if (it is SyncReverseTaskException) throw McpAutomationException("invalid_state", "reverse sync requires confirmation")
        throw it
    }
    return describe(saved)
}

private suspend fun McpTokenPrincipal.currentDefinition(api: McpSyncFacade, args: JsonObject): SyncTask {
    val task = syncTask(api, args.requiredLong("id"), "sync.manage")
    if (syncPreviewFingerprint(task) != args.requiredString("expectedVersion")) syncConflict()
    return task
}

internal fun McpToolRegistry.syncControlTools(api: () -> McpSyncFacade): List<McpRegisteredTool> {
    val request = mapOf("requestId" to stringSchema(1, 256))
    val existing = request + mapOf("id" to integerSchema(1), "expectedVersion" to stringSchema(1, 128))
    val fields = mapOf(
        "name" to stringSchema(1, 256),
        "source" to locatorObjectSchema(), "targets" to arraySchema(locatorObjectSchema(), 1, 32),
        "mode" to enumSchema(modes.keys.toList()),
        "conflictPolicy" to enumSchema(SyncConflictPolicy.entries.map { it.name.lowercase() }),
        "includeEmptyDirectories" to booleanSchema(), "includeSubdirectories" to booleanSchema(),
        "include" to stringSchema(), "exclude" to stringSchema(),
        "recycleEnabled" to booleanSchema(), "recycleRetentionDays" to integerSchema(1, 365),
        "deleteThreshold" to integerSchema(1, 100000),
        "schedule" to enumSchema(SyncScheduleType.entries.map { it.name.lowercase() }),
        "timeZone" to stringSchema(1, 128), "intervalMinutes" to integerSchema(1, 525600),
        "timeMinutes" to integerSchema(0, 1439), "weekdays" to integerSchema(1, 127),
        "requireWifi" to booleanSchema(), "requireCharging" to booleanSchema(),
        "triggerOnDeviceConnect" to booleanSchema(), "triggerOnNetworkAvailable" to booleanSchema(),
        "notifyLevel" to enumSchema(SyncNotifyLevel.entries.map { it.name }),
        "recurring" to booleanSchema(),
    )
    val control = existing + ("action" to enumSchema(listOf("enable", "disable", "cancel", "duplicate", "delete")))
    val retry = request + mapOf("id" to integerSchema(1), "runId" to integerSchema(1))
    return listOf(
        tool("folderspan_sync_create", "Create an update task by default. Use recurring only for preauthorized schedules.",
            McpTokenScope.SyncManage, objectSchema(request + fields, request.keys + setOf("source", "targets", "name"))) { args ->
            val sync = api()
            decide("sync.manage", "create").requireAccess()
            withContext(Dispatchers.Main.immediate) {
                val base = sync.state.newTaskTemplate().copy(conflictPolicy = SyncConflictPolicy.Skip)
                sync.save(syncDefinition(args, base, sync.state), this@tool, args.boolean("recurring") == true)
            }
        },
        tool("folderspan_sync_update", "Change an idle sync definition at the expected version.",
            McpTokenScope.SyncManage, objectSchema(existing + fields, existing.keys), destructive = true) { args ->
            val sync = api()
            withContext(Dispatchers.Main.immediate) {
                val base = this@tool.currentDefinition(sync, args)
                if (sync.state.hasActiveSyncRun(base.id)) syncConflict()
                sync.save(syncDefinition(args, base, sync.state), this@tool, args.boolean("recurring") == true)
            }
        },
        tool("folderspan_sync_control", "Enable, disable, cancel, duplicate or delete a sync definition.",
            McpTokenScope.SyncManage, objectSchema(control, control.keys), destructive = true) { args ->
            val sync = api()
            val state = sync.state
            withContext(Dispatchers.Main.immediate) {
                val task = this@tool.currentDefinition(sync, args)
                val action = args.requiredString("action")
                if (action != "cancel" && state.hasActiveSyncRun(task.id)) syncConflict()
                when (action) {
                    "cancel" -> state.cancelActiveRun(task.id)
                    "delete" -> state.deleteTask(task.id)
                    "disable" -> if (!state.updateEnabled(task.id, false)) syncConflict()
                    "enable" -> return@withContext sync.save(task.copy(enabled = true), this@tool, true)
                    "duplicate" -> {
                        this@tool.decide("sync.manage", "create").requireAccess()
                        return@withContext sync.save(task.copy(id = 0, enabled = false, name = task.name + " (copy)",
                            lastRunAt = 0, nextRunAt = 0, createdAt = 0, updatedAt = 0), this@tool, false)
                    }
                    else -> invalidSync()
                }
                buildJsonObject { put("id", task.id); put("action", action) }
            }
        },
        tool("folderspan_sync_retry", "Retry eligible failures of the specified execution.",
            McpTokenScope.SyncRetry, objectSchema(retry, retry.keys), extraScopes = setOf(McpTokenScope.SyncRun)) { args ->
            val sync = api()
            val id = args.requiredLong("id")
            val run = args.requiredLong("runId")
            syncTask(sync, id, "sync.retry")
            val op = operations?.replay(this, "folderspan_sync_retry", args, args.requiredString("requestId"))
                ?: throw McpAutomationException("unsupported", "tracking is required")
            val accepted = withContext(Dispatchers.Main.immediate) {
                sync.state.retryFromMcp(id, run, this@tool, op.operationId)
            }
            if (!accepted) throw McpAutomationException("invalid_state", "retry was not accepted")
            buildJsonObject { put("taskId", id); put("retryOfRunId", run) }
        },
    )
}
