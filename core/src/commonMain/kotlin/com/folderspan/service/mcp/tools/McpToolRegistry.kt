package com.folderspan.service.mcp.tools

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.file.McpTransferGrant
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpAutomationFacade
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.automation.toMcpAutomationException
import com.folderspan.service.mcp.file.DEFAULT_FILE_RANGE_BYTES
import com.folderspan.service.mcp.file.FileContentEncoding
import com.folderspan.service.mcp.file.FileConflictPolicy
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.mcp.file.FileEndpointEntry
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.file.FileWriteMode
import com.folderspan.service.mcp.file.joinEndpointPath
import com.folderspan.service.mcp.file.parentAndName
import com.folderspan.service.mcp.file.validateEndpointLeafName
import com.folderspan.service.mcp.file.MAX_FILE_WRITE_BYTES
import com.folderspan.service.mcp.protocol.McpCallToolResult
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationDetails
import com.folderspan.service.mcp.operations.McpOperationItem
import com.folderspan.service.mcp.operations.McpOperationRecord
import com.folderspan.service.mcp.operations.McpOperationStore
import com.folderspan.service.mcp.protocol.McpContent
import com.folderspan.service.mcp.protocol.McpToolAnnotations
import com.folderspan.service.mcp.protocol.McpToolDefinition
import com.folderspan.ui.state.main.runFromMcp
import com.folderspan.ui.state.main.syncDecision
import com.folderspan.ui.state.main.requiresSyncPreview
import com.folderspan.ui.state.main.syncPreviewFingerprint
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.encodeToJsonElement

data class McpRegisteredTool(
    val definition: McpToolDefinition,
    val requiredScopes: Set<McpTokenScope>,
    val handler: suspend McpTokenPrincipal.(JsonObject) -> JsonElement,
) {
    constructor(
        definition: McpToolDefinition,
        scope: McpTokenScope,
        handler: suspend McpTokenPrincipal.(JsonObject) -> JsonElement,
    ) : this(definition, setOf(scope), handler)

    init {
        require(requiredScopes.isNotEmpty()) { "MCP tool must declare at least one scope" }
    }
}

class McpToolRegistry(
    private val facade: McpAutomationFacade? = null,
    tools: List<McpRegisteredTool> = emptyList(),
    private val fileFacade: McpFileFacade? = facade?.file,
    internal val operations: McpOperationStore? = null,
    private val approvals: McpApprovalQueue? = null,
    private val settings: McpSettingsAccess? = null,
    private val services: McpServiceAccess? = null,
    private val deviceAccess: McpDeviceAccessService? = null,
    private val shares: McpShareAccess? = null,
    internal val tokens: McpTokenRepository? = null,
    private val downloads: McpDownloadAccess? = null,
    private val plugins: McpPluginHost? = null,
    private val account: McpAccountHost? = null,
    private val maintenance: McpMaintenanceAccess? = null,
) {
    private val tools = linkedMapOf<String, McpRegisteredTool>()
    internal val renamePreviews = McpRenamePreviews()
    internal val archivePlans = McpArchivePlans()
    val supportsP2p: Boolean get() = "folderspan_p2p_devices_list" in tools

    init {
        (tools.ifEmpty { builtInTools() }).forEach(::register)
    }

    fun register(tool: McpRegisteredTool) {
        require(tool.definition.name.startsWith("folderspan_")) { "FolderSpan tool name must use the folderspan_ prefix" }
        require(this.tools.put(tool.definition.name, tool) == null) { "duplicate MCP tool: ${tool.definition.name}" }
    }

    private fun available(tool: McpRegisteredTool): Boolean =
        !tool.definition.name.startsWith("folderspan_downloads_") || downloads?.available == true

    fun list(principal: McpTokenPrincipal): List<McpToolDefinition> =
        tools.values.filter { available(it) && it.visibleTo(principal) }.map { it.definition }

    internal fun list(scopes: Set<McpTokenScope>): List<McpToolDefinition> = tools.values
        .filter { tool -> scopes.containsAll(tool.requiredScopes) }
        .map { tool -> tool.definition }

    internal suspend fun call(
        name: String,
        arguments: JsonObject,
        scopes: Set<McpTokenScope>,
    ): McpCallToolResult = call(name, arguments, McpTokenPrincipal("", "", scopes))

    suspend fun call(
        name: String,
        arguments: JsonObject,
        principal: McpTokenPrincipal?,
    ): McpCallToolResult {
        if (principal == null) return errorResult("permission_denied", "authorization is no longer valid")
        val scopes = principal.scopes
        val tool = tools[name] ?: deviceToolAlias(name)?.let(tools::get) ?: return when (name) {
            "folderspan_archives_create", "folderspan_archives_extract" -> errorResult("unsupported", "ZIP is unavailable on this platform")
            else -> errorResult("not_found", "tool was not found")
        }
        if (!tool.visibleTo(principal)) {
            return errorResult("permission_denied", "token does not allow this tool")
        }
        if (!available(tool)) return errorResult("unsupported", "host does not support this tool")
        return try {
            McpJsonSchemaValidator.validate(arguments, tool.definition.inputSchema)
            if (
                name == "folderspan_files_share_link" &&
                arguments.boolean("allowUpload") == true &&
                McpTokenScope.FilesWrite !in scopes
            ) {
                return errorResult("permission_denied", "writable link share requires files.write")
            }
            if (!principal.policy.legacy && tool.definition.name == "folderspan_sync_run") {
                pendingSyncPreview(principal, arguments)?.let { return it }
            }
            val result = execute(principal, tool, arguments)
            val structured = result as? JsonObject ?: buildJsonObject { put("value", result) }
            McpCallToolResult(
                content = listOf(McpContent(type = "text", text = TOOL_JSON.encodeToString(result))),
                structuredContent = structured,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val mapped = error.toMcpAutomationException()
            operations?.recordAudit(principal, tool.definition.name, "failed", mapped.code)
            val message = when {
                mapped.message == MCP_METADATA_FILTER_HINT -> MCP_METADATA_FILTER_HINT
                mapped.message == "local ZIP is unavailable" -> "当前端点不支持安全处理 ZIP，请使用支持 ZIP 的本机目录。"
                mapped.message == "new_host_requires_new_connection" -> "请为新主机建立独立的可信连接。已有凭据及依赖此位置的任务不会转移。"
                mapped.message == "transfer cannot be reliably previewed" ->
                    "无法核实文件清单或版本，请选择可以核实版本的文件，或在 FolderSpan 中处理。"
                principal.policy.legacy -> mapped.message ?: "operation failed"
                else -> mapped.code
            }
            val result = errorResult(mapped.code, message)
            val impact = mapped.cause as? McpNetworkDependencyImpact
            if (impact == null) result else {
                val data = JsonObject(checkNotNull(result.structuredContent) + mapOf(
                    "affectedSyncTasks" to JsonPrimitive(impact.visibleCount),
                    "nextAction" to JsonPrimitive("create_trusted_connection"),
                ))
                result.copy(content = listOf(McpContent(type = "text", text = TOOL_JSON.encodeToString(data))),
                    structuredContent = data)
            }
        }
    }

    private suspend fun pendingSyncPreview(caller: McpTokenPrincipal, args: JsonObject): McpCallToolResult? {
        val store = operations ?: return null
        val sync = facade?.sync ?: return null
        val task = caller.syncTask(sync, args.requiredLong("id"), "sync.run")
        if (!sync.state.requiresSyncPreview(task)) return null
        val plan = JsonObject(args + ("version" to JsonPrimitive(syncPreviewFingerprint(task))))
        val submission = store.begin(caller, "folderspan_sync_run", plan, null, "pending_business")
        val id = submission.operation.operationId
        if (submission.created) {
            try {
                sync.state.runFromMcp(task.id, caller, id, syncPreviewFingerprint(task))
            } catch (error: McpAutomationException) {
                if (error.code != "invalid_state" || !sync.state.requiresSyncPreview(task)) {
                    store.transition(caller, id, "pending_business", "failed", McpOperationDetails(code = error.code))
                    throw error
                }
            }
        }
        return errorResult("invalid_state", "sync task requires preview confirmation", id)
    }

    private suspend fun execute(
        caller: McpTokenPrincipal,
        tool: McpRegisteredTool,
        args: JsonObject,
    ): JsonElement {
        val name = tool.definition.name
        val action = name.removePrefix("folderspan_")
        val store = operations
        val requestId = args.string("requestId")
        if (requestId != null && store != null) {
            store.replay(caller, name, args, requestId)?.let { return json(refresh(caller, it)) }
        }
        if (action == "plugins_manage") {
            val host = checkNotNull(plugins)
            val plan = host.plan(caller, args)
            if (plan.approvalRequired) {
                val queue = approvals ?: throw McpAutomationException("approval_required", "plugin review required")
                return json(queue.submit(caller, name, args, plan.summary, requestId) { current ->
                    host.apply(current, args, plan.version)
                    McpOperationDetails()
                })
            }
        }
        if (action == "plugins_invoke") {
            val host = checkNotNull(plugins)
            val summary = "${args.requiredString("id")} · ${args.requiredString("version")} · ${args.requiredString("action")} · ${(args["files"] as? JsonArray)?.size ?: 0} files"
            return json(checkNotNull(approvals).submit(caller, name, args, summary, args.requiredString("requestId")) { current ->
                val result = host.invoke(current, args)
                val status = result.string("status") ?: "succeeded"
                McpOperationDetails(
                    code = result.string("errorCode"),
                    items = listOf(McpOperationItem(0, status, result.string("errorCode"))),
                )
            })
        }
        if (action == "maintenance_cleanup") {
            val access = checkNotNull(maintenance)
            val plan = access.preview(caller, args)
            val queue = approvals ?: throw McpAutomationException("approval_required", "cleanup review required")
            return json(queue.submit(caller, name, args, plan.summary, requestId) { current ->
                access.clean(current, args, plan) { tokens?.current(current.lookupId, current.generation) }
            })
        }
        if (action == "account_devices_manage") {
            val host = checkNotNull(account)
            val plan = host.prepareRemoval(caller, args)
            val queue = approvals ?: throw McpAutomationException("approval_required", "device review required")
            return json(queue.submit(caller, name, args, plan.summary, requestId) { current ->
                host.confirmRemoval(current, args, plan)
                McpOperationDetails(businessId = plan.device.id)
            })
        }
        if (!caller.policy.legacy) {
            try {
                authorize(caller, action, args)
            } catch (failure: McpAutomationException) {
                if (failure.code != "approval_required" || approvals == null) throw failure
                return requestApproval(caller, tool, args)
            }
        }
        if (requestId == null) {
            val result = try {
                tool.handler(caller, args)
            } catch (failure: McpAutomationException) {
                if (failure.code != "approval_required" || approvals == null ||
                    action !in setOf("files_copy", "files_move", "files_delete")
                ) throw failure
                val submitter = checkNotNull(fileFacade).submitter
                val frozen = submitter.prepareTransferApproval(
                    caller, args.locators("sources"), if (action == "files_delete") null else args.locator("target"),
                    move = action == "files_move", policy = args.conflictPolicy(),
                )
                val plan = JsonObject(args + ("version" to JsonPrimitive(frozen.version)))
                return json(approvals.submit(caller, name, plan, frozen.summary) { current ->
                    McpOperationDetails(taskId = submitter.submitApproved(frozen, checkNotNull(current.transferGrant())))
                })
            }
            if ((result as? JsonObject)?.string("status") == "pending_approval") return result
            val accepted = (result as? JsonObject)?.containsKey("taskId") == true || action == "sync_run"
            store?.recordAudit(caller, name, if (accepted) "accepted" else "succeeded")
            return result
        }
        if (store == null) throw McpAutomationException("unsupported", "operation tracking is unavailable")
        val submission = store.begin(caller, name, args, requestId)
        if (!submission.created) return json(submission.operation)
        val id = submission.operation.operationId
        check(store.transition(caller, id, "accepted", "running"))
        try {
            val result = tool.handler(caller, args)
            val details = if (action.startsWith("plugins_")) McpOperationDetails() else result.operationDetails()
            val status = details.resultStatus()
            if (action == "sync_retry") {
                val current = store.get(caller, id) ?: throw NoSuchElementException()
                return json(current)
            }
            check(store.transition(caller, id, "running", status, details))
            return buildJsonObject {
                put("operationId", id)
                put("status", status)
                put("result", result)
            }
        } catch (failure: Throwable) {
            val code = failure.toMcpAutomationException().code
            val status = if (code == "internal_error" || code == "uncertain") "uncertain" else "failed"
            store.transition(caller, id, "running", status, McpOperationDetails(code = code))
            throw failure
        }
    }

    private fun JsonElement.operationDetails(): McpOperationDetails {
        val result = this as? JsonObject ?: return McpOperationDetails()
        return McpOperationDetails(
            taskId = result.long("taskId"),
            runId = result.long("runId"),
            downloadId = result.string("downloadId"),
            businessId = result.string("id"),
            progressCurrent = result.long("progressCurrent"),
            progressTotal = result.long("progressTotal"),
            items = (result["items"] as? JsonArray).orEmpty().mapIndexed { index, row ->
                val data = row.jsonObject
                McpOperationItem(data.int("index") ?: index, data.requiredString("status"), data.string("code"), data.long("taskId"))
            },
        )
    }

    private suspend fun requestApproval(
        caller: McpTokenPrincipal,
        tool: McpRegisteredTool,
        args: JsonObject,
    ): JsonElement {
        val name = tool.definition.name
        val action = name.removePrefix("folderspan_")
        if (action == "recents_clear") {
            return json(checkNotNull(approvals).submitRecentClear(caller, name, args, checkNotNull(facade).catalog))
        }
        if (action == "file_rename") {
            return json(checkNotNull(approvals).submitRename(caller, args, checkNotNull(fileFacade)))
        }
        if (action == "device_message_send") {
            val device = checkNotNull(facade).device
            val recipient = device.messageTarget(args)
            val bytes = args.requiredString("body").encodeToByteArray().size
            val summary = "${recipient.route.name} · ${recipient.peerDeviceId} · $bytes B"
            return json(checkNotNull(approvals).submit(caller, name, args, summary, args.requiredString("requestId")) { current ->
                if (current.decide("devices.message", recipient.peerDeviceId) == McpAccessDecision.Deny) {
                    throw McpAutomationException("permission_denied", "message permission changed")
                }
                device.sendMessage(args, recipient).operationDetails()
            })
        }
        if (action == "downloads_create" || action == "downloads_control") {
            val service = checkNotNull(downloads)
            val create = action == "downloads_create"
            val summary = if (create) service.approvalSummary(args) else service.controlSummary(args)
            return json(checkNotNull(approvals).submit(caller, name, args, summary,
                args.requiredString("requestId")) { current ->
                if (create) service.create(current, args, approved = true).operationDetails()
                else service.control(current, args, approved = true).operationDetails()
            })
        }
        if (action == "device_permissions_manage") {
            val service = checkNotNull(deviceAccess)
            val plan = service.plan(caller, args)
            return json(checkNotNull(approvals).submit(caller, name, args, plan.summary, args.requiredString("requestId")) {
                service.apply(it, args, plan.version).operationDetails()
            })
        }
        val summary = when (action) {
            "downloads_get" -> "ID ${args.requiredString("id")}"
            "shares_stop", "shares_update" -> checkNotNull(shares).describe(args.requiredString("id")).toString() +
                " → " + JsonObject(args - "requestId" - "expectedVersion")
            "devices_disconnect" -> "${args.requiredString("transport")} · ID ${args.requiredString("id")}"
            "networks_create" -> {
                val ref = args.long("referenceId")
                if (ref != null) caller.checkNetworkReference(ref)
                val candidate = networkCandidate(args, ref?.let { checkNotNull(facade).networkEntry(it).network })
                "${candidate.protocol} · ${candidate.name} · ${if (ref != null) "ID $ref" else candidate.host}"
            }
            "networks_delete", "networks_disconnect", "networks_update" -> {
                val (entry, affected) = checkNotNull(facade).networkChange(action, args, caller)
                "ID ${entry.id} · ${entry.network.name} · ${args.string("name").orEmpty()} · sync $affected"
            }
            "services_control" -> checkNotNull(services).approvalSummary(args)
            "archives_create", "archives_extract" -> caller.archiveSummary(action, args, archivePlans)
            "files_batch_rename" -> caller.batchRenameSummary(args, renamePreviews)
            "settings_update" -> {
                checkNotNull(settings).validateUpdate(args)
                "${args.requiredString("key")} → ${args["value"]}"
            }
            "bookmarks_create" -> "${args.requiredString("name")} · ${args.protocol()} ${args.sourceId()} ${args.requiredString("path")}"
            "directory_create" -> args.locator().let { "${it.endpoint.protocol} ${it.endpoint.sourceId} ${it.path}" }
            "tasks_pause", "tasks_cancel" -> "ID ${args.requiredLong("id")}"
            "device_connect", "p2p_device_connect" -> "ID ${args.requiredString("id")}"
            else -> throw McpAutomationException("approval_required", "review the operation in FolderSpan")
        }
        val operation = checkNotNull(approvals).submit(caller, name, args, summary, args.string("requestId")) { current ->
            // Confine the one-time decision to these immutable arguments and the same policy generation.
            val approved = current.copy(policy = current.policy.copy(rules = current.policy.rules.map {
                if (it.decision == McpAccessDecision.Ask && it.action in tool.actions()) {
                    it.copy(decision = McpAccessDecision.Allow)
                } else it
            }))
            if (action == "services_control") checkNotNull(services).authorize(current, args, approved = true)
            else authorize(approved, action, args)
            val result = tool.handler(approved, args)
            if (action == "downloads_get") {
                // A single read approval must not grant a live subscription.
                val item = result.jsonObject
                McpOperationDetails(businessId = item.requiredString("downloadId"),
                    progressCurrent = item.long("bytes"), progressTotal = item.long("total"))
            } else result.operationDetails()
        }
        return json(operation)
    }

    private fun McpTokenPrincipal.transferGrant(): McpTransferGrant? {
        if (policy.legacy) return null
        val repository = tokens ?: throw McpAutomationException("unsupported", "authorization refresh is unavailable")
        return McpTransferGrant(this) { repository.current(lookupId, generation) }
    }

    private suspend fun authorize(caller: McpTokenPrincipal, name: String, args: JsonObject) {
        val action = name.replaceFirst('_', '.')
        fun id() = args.requiredLong("id")
        fun unavailable(): Nothing = throw McpAutomationException("permission_denied", "resource is not authorized")
        when (name) {
            "downloads_create" -> checkNotNull(downloads).authorizeCreate(caller, args)
            "downloads_get" -> checkNotNull(downloads).authorizeGet(caller, args)
            "downloads_control" -> checkNotNull(downloads).authorizeControl(caller, args)
            "maintenance_inspect", "downloads_list", "account_get", "account_devices_list",
            "plugins_get", "plugins_list", "plugins_manage", "plugins_invoke" -> Unit // Hosts check each resource.
            "shares_list", "shares_history" -> Unit
            "shares_get" -> caller.requireAccess("shares.read", args.requiredString("id"))
            "shares_stop", "shares_update" -> checkNotNull(shares).authorize(caller, args)
            "files_share_link", "files_share_device" -> {
                val recipient = if (name == "files_share_link") "link" else args.requiredString("deviceId")
                for (file in args.locators("locators")) {
                    for (effect in listOf("files.read", "files.share", "files.upload")) {
                        if (effect == "files.upload" && args.boolean("allowUpload") != true) continue
                        caller.decide(effect, file.endpoint.sourceId, file.endpoint.protocol.name,
                            file.path, recipient, descendants = true).requireAccess()
                    }
                }
            }
            "devices_get" -> caller.requireAccess("devices.details", args.requiredString("id"))
            "devices_disconnect" -> caller.requireAccess("devices.disconnect", args.requiredString("id"))
            "device_message_send" -> caller.requireAccess("devices.message", args.requiredString("id"))
            "device_roles_list" -> Unit
            "device_permissions_manage" -> {
                checkNotNull(deviceAccess).plan(caller, args)
                throw McpAutomationException("approval_required", "review device permissions")
            }
            "networks_get", "networks_test", "networks_disconnect", "networks_create",
            "networks_update", "networks_delete" -> caller.checkNetwork(name, args)
            "services_list" -> Unit
            "services_get" -> caller.requireAccess("services.read", args.requiredString("id"))
            "services_control" -> checkNotNull(services).authorize(caller, args)
            "archives_create", "archives_extract" -> caller.authorizeArchive(name, args, archivePlans)
            "files_batch_rename" -> caller.authorizeBatchRename(args, renamePreviews)
            "sync_get", "sync_runs_list", "sync_runs_get", "sync_create", "sync_update", "sync_control",
            "sync_retry", "sync_preview", "sync_run" -> Unit
            "settings_get" -> caller.requireAccess("settings.read", args.requiredString("key"))
            "settings_update" -> {
                if (caller.decide("settings.read", args.requiredString("key")) != McpAccessDecision.Allow) unavailable()
                caller.requireAccess("settings.write", args.requiredString("key"))
            }
            "files_copy", "files_move", "files_delete", "tasks_failures", "tasks_retry", "files_preview" -> Unit // Validate each item in the plan.
            "settings_list", "files_search", "files_analyze", "capabilities_list", "operations_list", "operations_get",
            "favorites_list", "recents_list", "tasks_list",
            "devices_list", "p2p_devices_list", "networks_list", "sync_list", "bookmarks_list" -> Unit
            "bookmarks_create", "bookmarks_update", "bookmarks_delete" -> {
                val endpoint = FileEndpointRef(args.protocol(), args.sourceId().trim())
                if (name != "bookmarks_create") {
                    val existing = facade?.catalog?.bookmarkLocator(endpoint.protocol, endpoint.sourceId, id())
                    caller.requireAccess(action, existing ?: unavailable())
                }
                if (name != "bookmarks_delete") {
                    caller.requireAccess(action, FileLocator(endpoint, args.requiredString("path").trim()))
                }
            }
            "favorites_add", "favorites_remove" -> {
                caller.requireAccess(action, args.locator())
                caller.requireAccess("files.list", args.locator())
            }
            "favorites_pin" -> caller.requireAccess(action, facade?.catalog?.favoriteLocator(id()) ?: unavailable())
            "recents_clear" -> caller.visibleRecentClear(checkNotNull(facade).catalog)
            "recents_delete" -> {
                val items = facade?.catalog?.recentLocators() ?: unavailable()
                args.longArray("ids").forEach { caller.requireAccess(action, items[it] ?: unavailable()) }
            }
            "device_connect", "p2p_device_connect" -> caller.requireAccess(action, args.requiredString("id"))
            "network_connect" -> caller.requireAccess(action, id().toString())
            "tasks_get", "tasks_pause", "tasks_cancel", "tasks_resume", "tasks_delete" -> {
                val state = facade?.task?.tasks
                if (state == null) caller.requireAccess(action, id().toString())
                else {
                    if (state.getTask(id())?.taskType == com.folderspan.ui.state.main.TaskType.Download) unavailable()
                    if (name in setOf("tasks_resume", "tasks_delete") && state.getTask(id())?.ownedBy(caller) != true) unavailable()
                    caller.taskDecision(action, id(), state).requireAccess()
                }
            }
            "files_list", "file_info" -> caller.requireAccess("files.list", args.locator())
            "file_read" -> caller.requireAccess("files.read", args.locator())
            "directory_create" -> caller.requireAccess("files.create", args.locator())
            "file_rename" -> {
                val source = args.locator()
                val newName = args.requiredString("newName")
                validateEndpointLeafName(newName)
                val separator = checkNotNull(fileFacade).pathSeparator(source.endpoint)
                val (parent, _) = parentAndName(source.path, separator)
                val target = source.copy(path = joinEndpointPath(parent, newName, separator))
                val decisions = listOf(source, target).map {
                    val direct = caller.access("files.rename", it)
                    if (direct == McpAccessDecision.Allow) {
                        caller.decide("files.rename", it.endpoint.sourceId, it.endpoint.protocol.name, it.path, descendants = true)
                    } else direct
                }
                if (McpAccessDecision.Deny in decisions) unavailable()
                if (McpAccessDecision.Ask in decisions) McpAccessDecision.Ask.requireAccess()
            }
            "file_write" -> {
                val target = args.locator()
                if (args.string("mode") == "append") {
                    if (caller.access("files.append", target) == McpAccessDecision.Deny) unavailable()
                } else if (caller.access("files.create", target) == McpAccessDecision.Deny &&
                    caller.access("files.overwrite", target) == McpAccessDecision.Deny
                ) unavailable()
            }
            else -> unavailable()
        }
    }

    private fun errorResult(code: String, message: String, previewOperationId: String? = null): McpCallToolResult {
        val data = buildJsonObject {
            put("code", code)
            put("message", message)
            if (previewOperationId != null) {
                put("operationId", previewOperationId)
                put("pendingState", "preview_required")
                put("nextAction", "open_preview")
            }
        }
        return McpCallToolResult(
            content = listOf(McpContent(type = "text", text = TOOL_JSON.encodeToString(data))),
            structuredContent = data,
            isError = true,
        )
    }

    private suspend fun writeFile(
        api: McpFileFacade, caller: McpTokenPrincipal, args: JsonObject,
    ): JsonElement {
        val locator = args.locator()
        val mode = parseWriteMode(args.string("mode") ?: "overwrite")
        var pending: Pair<String, FileEndpointEntry?>? = null
        suspend fun write(principal: McpTokenPrincipal, approved: Pair<String, FileEndpointEntry?>? = null) =
            api.write(locator, args.requiredStringAllowingEmpty("data"),
                parseContentEncoding(args.string("encoding") ?: "utf8"), mode,
                args.long("expectedSize"), args.long("expectedUpdatedAt")) { exists, current ->
                val action = when {
                    mode == FileWriteMode.Append -> "files.append"
                    exists -> "files.overwrite"
                    else -> "files.create"
                }
                if (!principal.policy.legacy && exists && current == null) {
                    throw McpAutomationException("unsupported", "transfer cannot be reliably previewed")
                }
                val decision = principal.access(action, locator)
                if (decision == McpAccessDecision.Deny) decision.requireAccess()
                if (approved != null) {
                    if (approved.first != action || approved.second != current) {
                        throw McpAutomationException("conflict", "write target changed since review")
                    }
                } else if (decision == McpAccessDecision.Ask) {
                    if (current != null && (current.updatedAt <= 0L || current.size < 0L)) {
                        throw McpAutomationException("unsupported", "transfer cannot be reliably previewed")
                    }
                    if (mode == FileWriteMode.Append && !exists) throw NoSuchElementException()
                    pending = action to current
                    decision.requireAccess()
                }
            }
        return try {
            json(write(caller))
        } catch (failure: McpAutomationException) {
            val review = pending ?: throw failure
            val queue = approvals ?: throw failure
            val target = review.second
            val plan = buildJsonObject {
                put("input", args)
                put("action", review.first)
                target?.let { put("size", it.size); put("updated", it.updatedAt); put("created", it.createdAt) }
            }
            val summary = "${review.first} · ${locator.endpoint.protocol} ${locator.endpoint.sourceId} ${locator.path}"
            json(queue.submit(caller, "folderspan_file_write", plan, summary) { current ->
                write(current, review)
                McpOperationDetails()
            })
        }
    }

    private fun builtInTools(): List<McpRegisteredTool> {
        val facade by lazy(LazyThreadSafetyMode.NONE) {
            checkNotNull(this@McpToolRegistry.facade) { "McpAutomationFacade is required to call built-in tools" }
        }
        val fileFacade by lazy(LazyThreadSafetyMode.NONE) {
            checkNotNull(this@McpToolRegistry.fileFacade) { "McpFileFacade is required to call built-in file tools" }
        }
        return listOf(
        tool(
            "folderspan_capabilities_list",
            "List this caller's available tools, actions, requirements and confirmation conditions.",
            McpTokenScope.CapabilitiesRead,
            pageSchema(),
            readOnly = true,
        ) { args ->
            capabilities(tools.values.filter(::available), args)
        },
        tool("folderspan_bookmarks_list", "List scoped bookmarks.", McpTokenScope.BookmarksRead, scopePageSchema(), readOnly = true) { args ->
            json(visiblePage("bookmarks.list", args, { cursor, limit ->
                facade.catalog.listBookmarks(args.protocol(), args.sourceId(), cursor, limit)
            }) { access("bookmarks.list", FileLocator(FileEndpointRef(it.protocol, it.sourceId), it.path)) == McpAccessDecision.Allow })
        },
        tool("folderspan_bookmarks_create", "Create a scoped bookmark.", McpTokenScope.BookmarksWrite, bookmarkMutationSchema(includeId = false)) { args ->
            json(
                facade.catalog.createBookmark(
                    args.protocol(), args.sourceId(), args.requiredString("name"), args.requiredString("bookmarkType"),
                    args.requiredString("path"), args.string("icon"), args.long("sort"),
                ),
            )
        },
        tool("folderspan_bookmarks_update", "Update a scoped bookmark.", McpTokenScope.BookmarksWrite, bookmarkMutationSchema(includeId = true)) { args ->
            json(
                facade.catalog.updateBookmark(
                    args.protocol(), args.sourceId(), args.requiredLong("id"), args.requiredString("name"),
                    args.requiredString("bookmarkType"), args.requiredString("path"), args.string("icon"), args.long("sort"),
                ),
            )
        },
        tool("folderspan_bookmarks_delete", "Delete a scoped bookmark.", McpTokenScope.BookmarksWrite, scopeIdSchema(), destructive = true) { args ->
            jsonObject("deleted", facade.catalog.deleteBookmark(args.protocol(), args.sourceId(), args.requiredLong("id")))
        },
        tool("folderspan_favorites_list", "List favorites.", McpTokenScope.FavoritesRead, pageSchema(), readOnly = true) { args ->
            json(visiblePage("favorites.list", args, facade.catalog::listFavorites) {
                access("favorites.list", it.locator) == McpAccessDecision.Allow
            })
        },
        tool(
            "folderspan_favorites_add",
            "Add a favorite by file locator.",
            McpTokenScope.FavoritesWrite,
            locatorSchema(),
            extraScopes = setOf(McpTokenScope.FilesRead),
        ) { args ->
            json(facade.catalog.addFavorite(args.locator()))
        },
        tool(
            "folderspan_favorites_remove",
            "Remove a favorite by file locator.",
            McpTokenScope.FavoritesWrite,
            locatorSchema(),
            destructive = true,
            extraScopes = setOf(McpTokenScope.FilesRead),
        ) { args ->
            jsonObject("removed", facade.catalog.removeFavorite(args.locator()))
        },
        tool("folderspan_favorites_pin", "Pin or unpin a favorite.", McpTokenScope.FavoritesWrite, idBooleanSchema("pinned")) { args ->
            json(facade.catalog.pinFavorite(args.requiredLong("id"), args.requiredBoolean("pinned")))
        },
        tool("folderspan_recents_list", "List existing recent records.", McpTokenScope.RecentsRead, pageSchema(), readOnly = true) { args ->
            json(visiblePage("recents.list", args, facade.catalog::listRecents) {
                access("recents.list", it.locator) == McpAccessDecision.Allow
            })
        },
        tool("folderspan_recents_delete", "Delete recent records.", McpTokenScope.RecentsWrite, idsSchema(), destructive = true) { args ->
            jsonObject("deletedCount", facade.catalog.deleteRecents(args.longArray("ids")))
        },
        tool("folderspan_recents_clear", "Clear all recent records.", McpTokenScope.RecentsWrite, emptySchema(), destructive = true) {
            val count = if (policy.legacy) facade.catalog.clearRecents() else {
                val ids = visibleRecentClear(facade.catalog)
                if (ids.isEmpty()) 0 else facade.catalog.deleteRecents(ids)
            }
            jsonObject("deletedCount", count)
        },
        tool("folderspan_tasks_list", "List FolderSpan file-operation tasks.", McpTokenScope.TasksRead, pageSchema(), readOnly = true) { args ->
            json(visibleTasks(facade.task, args))
        },
        tool("folderspan_tasks_get", "Get a file-operation task.", McpTokenScope.TasksRead, idSchema(), readOnly = true) { args ->
            json(visibleTask(facade.task.get(checkedTaskId(facade.task.tasks, args.requiredLong("id"))), facade.task.tasks))
        },
        tool("folderspan_tasks_pause", "Pause a running task.", McpTokenScope.TasksControl, idSchema()) { args ->
            json(visibleTask(facade.task.pause(checkedTaskId(facade.task.tasks, args.requiredLong("id"))), facade.task.tasks))
        },
        tool("folderspan_tasks_resume", "Resume a paused task.", McpTokenScope.TasksControl, idSchema()) { args ->
            json(visibleTask(facade.task.resume(checkedTaskId(facade.task.tasks, args.requiredLong("id"))), facade.task.tasks))
        },
        tool("folderspan_tasks_cancel", "Cancel a running or paused task.", McpTokenScope.TasksControl, idSchema(), destructive = true) { args ->
            json(visibleTask(facade.task.cancel(checkedTaskId(facade.task.tasks, args.requiredLong("id"))), facade.task.tasks))
        },
        tool("folderspan_tasks_delete", "Delete a terminal task.", McpTokenScope.TasksControl, idSchema(), destructive = true) { args ->
            jsonObject("deleted", facade.task.delete(checkedTaskId(facade.task.tasks, args.requiredLong("id"))))
        },
        tool("folderspan_devices_list", "List currently online HTTP devices by status.", McpTokenScope.DevicesRead, emptySchema(), readOnly = true) {
            json(visibleDevices("devices.list", facade.device.list(DeviceTransportType.Session)))
        },
        tool("folderspan_device_connect", "Connect a discovered online HTTP device.", McpTokenScope.DevicesConnect, stringIdSchema()) { args ->
            json(facade.device.connect(args.requiredString("id"), DeviceTransportType.Session))
        },
        tool("folderspan_networks_list", "List configured network sources without credentials.", McpTokenScope.NetworksRead, pageSchema(), readOnly = true) { args ->
            json(visiblePage("networks.list", args, facade.network::list) {
                decide("networks.list", it.id.toString()) == McpAccessDecision.Allow
            })
        },
        tool("folderspan_network_connect", "Probe and connect a configured network source.", McpTokenScope.NetworksConnect, idSchema()) { args ->
            json(facade.network.connect(args.requiredLong("id")))
        },
        tool("folderspan_sync_list", "List synchronization tasks.", McpTokenScope.SyncRead, pageSchema(), readOnly = true) { args ->
            json(visiblePage("sync.list", args, { cursor, limit ->
                facade.sync.list(cursor, limit)
            }) { item ->
                facade.sync.state.getTask(item.id)?.let { syncDecision("sync.list", it) } == McpAccessDecision.Allow
            })
        },
        tool("folderspan_sync_run", "Run an idle synchronization task now.", McpTokenScope.SyncRun, idSchema()) { args ->
            val id = args.requiredLong("id")
            if (policy.legacy) json(facade.sync.run(id)) else {
                val accepted = facade.sync.state.runFromMcp(id, this)
                    ?: throw McpAutomationException("conflict", "sync task is busy")
                json(facade.sync.dto(accepted))
            }
        },
        tool("folderspan_files_list", "List direct children of a file locator.", McpTokenScope.FilesRead, locatorPageSchema(), readOnly = true) { args ->
            val locator = args.locator()
            if (policy.legacy) {
                json(fileFacade.list(locator, args.string("cursor"), args.int("limit")))
            } else {
                val page = McpPageWindow(this, "files.list", args)
                val raw = fileFacade.list(locator, page.rawCursor, page.limit) { entry ->
                    access("files.list", FileLocator(entry.endpoint, entry.path)) == McpAccessDecision.Allow
                }
                json(page.result(raw.items, raw.nextCursor != null))
            }
        },
        tool("folderspan_file_info", "Read metadata for a file locator.", McpTokenScope.FilesRead, locatorSchema(), readOnly = true) { args ->
            json(fileFacade.info(args.locator()))
        },
        tool("folderspan_file_read", "Read a bounded file range as UTF-8 or base64.", McpTokenScope.FilesRead, fileReadSchema(), readOnly = true) { args ->
            json(
                fileFacade.read(
                    args.locator(),
                    args.long("offset") ?: 0L,
                    args.int("length") ?: DEFAULT_FILE_RANGE_BYTES,
                    parseContentEncoding(args.string("encoding") ?: "utf8"),
                ),
            )
        },
        tool(
            "folderspan_file_write",
            "Create, replace, or append bounded UTF-8 or base64 file content.",
            McpTokenScope.FilesWrite,
            fileWriteSchema(),
            destructive = true,
        ) { args -> writeFile(fileFacade, this, args) },
        tool(
            "folderspan_directory_create",
            "Create one directory, or return an existing directory.",
            McpTokenScope.FilesWrite,
            locatorSchema(),
            destructive = true,
        ) { args ->
            json(fileFacade.createDirectory(args.locator()))
        },
        tool("folderspan_file_rename", "Rename one endpoint item.", McpTokenScope.FilesWrite, renameSchema(), destructive = true) { args ->
            json(fileFacade.rename(args.locator(), args.requiredString("newName")))
        },
        tool("folderspan_files_copy", "Start an asynchronous cross-endpoint copy task.", McpTokenScope.FilesWrite, transferSchema()) { args ->
            jsonObject("taskId", fileFacade.copy(args.locators("sources"), args.locator("target"), args.conflictPolicy(), transferGrant()))
        },
        tool("folderspan_files_move", "Start an asynchronous cross-endpoint move task.", McpTokenScope.FilesWrite, transferSchema(), destructive = true) { args ->
            jsonObject("taskId", fileFacade.move(args.locators("sources"), args.locator("target"), args.conflictPolicy(), transferGrant()))
        },
        tool("folderspan_files_delete", "Start an asynchronous delete task.", McpTokenScope.FilesWrite, locatorsSchema(), destructive = true) { args ->
            jsonObject("taskId", fileFacade.delete(args.locators("sources"), transferGrant()))
        },
        tool(
            "folderspan_files_share_link",
            "Create a time-limited LAN link share.",
            McpTokenScope.FilesShare,
            shareLinkSchema(),
            extraScopes = setOf(McpTokenScope.FilesRead),
        ) { args ->
            json(
                fileFacade.shareLink(
                    args.locators("locators"),
                    args.boolean("allowHidden") ?: false,
                    args.boolean("allowUpload") ?: false,
                ),
            )
        },
        tool(
            "folderspan_files_share_device",
            "Start the existing share flow to an online connected device.",
            McpTokenScope.FilesShare,
            shareDeviceSchema(),
            extraScopes = setOf(McpTokenScope.FilesRead),
        ) { args ->
            json(
                fileFacade.shareDevice(
                    args.locators("locators"),
                    args.requiredString("deviceId"),
                    args.boolean("allowHidden") ?: false,
                ),
            )
        },
        ) + additionalDeviceTools { facade } + operationTools() + searchTools { fileFacade } +
            batchTools { fileFacade } + recoveryTools { facade } + syncReadTools { facade.sync } +
            syncControlTools { facade.sync } + deviceTools({ facade.device }, deviceAccess) + networkTools { facade } +
            archiveTools { fileFacade } + services?.let { serviceTools(it) }.orEmpty() +
            shares?.let { shareTools(it) }.orEmpty() + settings?.let { settingsTools(it) }.orEmpty() +
            downloads?.let { downloadTools(it) }.orEmpty() + pluginTools(plugins) +
            account?.let { accountTools(it) }.orEmpty() + maintenance?.let { maintenanceTools(it) }.orEmpty()
    }

    private suspend fun refresh(caller: McpTokenPrincipal, record: McpOperationRecord): McpOperationRecord {
        if (record.action == "folderspan_downloads_create") return downloads?.refresh(caller, record) ?: record
        if (record.status in setOf("queued", "running", "waiting_conditions", "uncertain") &&
            record.action in setOf("folderspan_tasks_retry", "folderspan_files_copy", "folderspan_files_move", "folderspan_files_delete")
        ) {
            val tasks = facade?.task?.tasks ?: return record
            val store = operations ?: return record
            val (status, details) = caller.transferProgress(record.details, tasks)
            if (status != record.status || details != record.details) {
                store.transition(caller, record.operationId, record.status, status, details)
                return store.get(caller, record.operationId) ?: record
            }
        }
        return record
    }

    private fun operationTools(): List<McpRegisteredTool> {
        val store = operations ?: return emptyList()
        return listOf(
            tool("folderspan_operations_list", "List your requests and their current status.",
                McpTokenScope.OperationsRead, pageSchema(), readOnly = true) { args ->
                val page = McpPageWindow(this, "operations.list", args)
                val rows = store.list(this, page.offset, page.limit + 1)
                json(page.result(rows.take(page.limit).map { refresh(this, it) }, rows.size > page.limit))
            },
            tool("folderspan_operations_get", "Check your request by operationId.", McpTokenScope.OperationsRead,
                objectSchema(mapOf("operationId" to stringSchema(1, 128)), setOf("operationId")), readOnly = true) { args ->
                json(refresh(this, store.get(this, args.requiredString("operationId")) ?: throw NoSuchElementException()))
            },
        )
    }

    internal fun tool(
        name: String,
        description: String,
        scope: McpTokenScope,
        schema: JsonObject,
        readOnly: Boolean = false,
        destructive: Boolean = false,
        extraScopes: Set<McpTokenScope> = emptySet(),
        handler: suspend McpTokenPrincipal.(JsonObject) -> JsonElement,
    ): McpRegisteredTool = McpRegisteredTool(
        definition = McpToolDefinition(
            name = name,
            description = description,
            inputSchema = schema,
            annotations = McpToolAnnotations(
                readOnlyHint = readOnly,
                destructiveHint = destructive,
                openWorldHint = false,
            ),
        ),
        requiredScopes = setOf(scope) + extraScopes,
        handler = handler,
    )
}

object McpJsonSchemaValidator {
    fun validate(value: JsonElement, schema: JsonObject, path: String = "$") {
        val nullable = schema["nullable"]?.jsonPrimitive?.booleanOrNull == true
        if (value is JsonNull && nullable) return
        schema["type"]?.jsonPrimitive?.contentOrNull?.let { type -> validateType(value, type, path) }
        schema["enum"]?.jsonArray?.let { allowed ->
            if (value !in allowed) invalid("$path must be one of the allowed values")
        }
        when (value) {
            is JsonObject -> validateObject(value, schema, path)
            is JsonArray -> validateArray(value, schema, path)
            is JsonPrimitive -> validatePrimitive(value, schema, path)
        }
    }

    private fun validateType(value: JsonElement, type: String, path: String) {
        val valid = when (type) {
            "object" -> value is JsonObject
            "array" -> value is JsonArray
            "string" -> value is JsonPrimitive && value.isString
            "integer" -> value is JsonPrimitive && !value.isString && value.longOrNull != null
            "number" -> value is JsonPrimitive && !value.isString && value.content.toDoubleOrNull()?.isFinite() == true
            "boolean" -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
            "null" -> value is JsonNull
            else -> false
        }
        if (!valid) invalid("$path must be $type")
    }

    private fun validateObject(value: JsonObject, schema: JsonObject, path: String) {
        val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
        val required = (schema["required"] as? JsonArray).orEmpty().mapNotNull { item -> item.jsonPrimitive.contentOrNull }
        required.forEach { key -> if (value[key] == null || value[key] is JsonNull) invalid("$path.$key is required") }
        if (schema["additionalProperties"]?.jsonPrimitive?.booleanOrNull == false) {
            value.keys.firstOrNull { key -> key !in properties }?.let { key -> invalid("$path.$key is not allowed") }
        }
        value.forEach { (key, child) ->
            (properties[key] as? JsonObject)?.let { childSchema -> validate(child, childSchema, "$path.$key") }
        }
    }

    private fun validateArray(value: JsonArray, schema: JsonObject, path: String) {
        val minimum = schema["minItems"]?.jsonPrimitive?.intOrNull
        val maximum = schema["maxItems"]?.jsonPrimitive?.intOrNull
        if (minimum != null && value.size < minimum) invalid("$path must contain at least $minimum items")
        if (maximum != null && value.size > maximum) invalid("$path must contain at most $maximum items")
        (schema["items"] as? JsonObject)?.let { itemSchema ->
            value.forEachIndexed { index, child -> validate(child, itemSchema, "$path[$index]") }
        }
    }

    private fun validatePrimitive(value: JsonPrimitive, schema: JsonObject, path: String) {
        if (value.isString) {
            val minimum = schema["minLength"]?.jsonPrimitive?.intOrNull
            val maximum = schema["maxLength"]?.jsonPrimitive?.intOrNull
            if (minimum != null && value.content.length < minimum) invalid("$path is too short")
            if (maximum != null && value.content.length > maximum) invalid("$path is too long")
        }
        val number = value.longOrNull ?: return
        schema["minimum"]?.jsonPrimitive?.longOrNull?.let { minimum -> if (number < minimum) invalid("$path is below minimum") }
        schema["maximum"]?.jsonPrimitive?.longOrNull?.let { maximum -> if (number > maximum) invalid("$path exceeds maximum") }
    }

    private fun invalid(message: String): Nothing = throw McpAutomationException("invalid_argument", message)
}

internal fun emptySchema(): JsonObject = objectSchema(emptyMap())

private fun pageSchema(): JsonObject = objectSchema(
    mapOf(
        "cursor" to stringSchema(),
        "limit" to integerSchema(minimum = 1, maximum = 200),
    ),
)

private fun scopeSchemaProperties(): Map<String, JsonObject> = mapOf(
    "protocol" to enumSchema(FileEndpointRef.SUPPORTED_PROTOCOLS.map { item -> item.name }),
    "sourceId" to stringSchema(),
)

private fun scopePageSchema(): JsonObject = objectSchema(scopeSchemaProperties() + pageProperties(), setOf("protocol"))

private fun bookmarkMutationSchema(includeId: Boolean): JsonObject = objectSchema(
    scopeSchemaProperties() + buildMap {
        if (includeId) put("id", integerSchema(minimum = 1))
        put("name", stringSchema(minLength = 1, maxLength = 256))
        put("bookmarkType", enumSchema(listOf("home", "image", "audio", "video", "document", "download", "custom")))
        put("path", stringSchema(minLength = 1))
        put("icon", stringSchema(maxLength = 2048))
        put("sort", integerSchema(minimum = 0))
    },
    scopeSchemaProperties().keys + setOf("name", "bookmarkType", "path") + if (includeId) setOf("id") else emptySet(),
)

private fun scopeIdSchema(): JsonObject = objectSchema(scopeSchemaProperties() + ("id" to integerSchema(minimum = 1)), scopeSchemaProperties().keys + "id")

private fun idSchema(): JsonObject = objectSchema(mapOf("id" to integerSchema(minimum = 1)), setOf("id"))

internal fun stringIdSchema(): JsonObject = objectSchema(mapOf("id" to stringSchema(minLength = 1)), setOf("id"))

private fun idBooleanSchema(name: String): JsonObject = objectSchema(
    mapOf("id" to integerSchema(minimum = 1), name to booleanSchema()),
    setOf("id", name),
)

private fun idsSchema(): JsonObject = objectSchema(
    mapOf("ids" to arraySchema(integerSchema(minimum = 1), minItems = 1, maxItems = 200)),
    setOf("ids"),
)

internal fun locatorObjectSchema(): JsonObject = objectSchema(
    mapOf(
        "protocol" to enumSchema(FileEndpointRef.SUPPORTED_PROTOCOLS.map { item -> item.name }),
        "sourceId" to stringSchema(),
        "path" to stringSchema(minLength = 1),
    ),
    setOf("protocol", "path"),
)

private fun locatorSchema(): JsonObject = objectSchema(mapOf("locator" to locatorObjectSchema()), setOf("locator"))

private fun locatorPageSchema(): JsonObject = objectSchema(mapOf("locator" to locatorObjectSchema()) + pageProperties(), setOf("locator"))

private fun fileReadSchema(): JsonObject = objectSchema(
    mapOf(
        "locator" to locatorObjectSchema(),
        "offset" to integerSchema(minimum = 0),
        "length" to integerSchema(minimum = 1, maximum = 4 * 1024 * 1024L),
        "encoding" to enumSchema(listOf("utf8", "base64")),
    ),
    setOf("locator"),
)

private fun fileWriteSchema(): JsonObject = objectSchema(
    mapOf(
        "locator" to locatorObjectSchema(),
        "data" to stringSchema(maxLength = ((MAX_FILE_WRITE_BYTES + 2) / 3) * 4),
        "encoding" to enumSchema(listOf("utf8", "base64")),
        "mode" to enumSchema(listOf("overwrite", "append")),
        "expectedSize" to integerSchema(minimum = 0),
        "expectedUpdatedAt" to integerSchema(minimum = 0),
    ),
    setOf("locator", "data"),
)

private fun renameSchema(): JsonObject = objectSchema(
    mapOf("locator" to locatorObjectSchema(), "newName" to stringSchema(minLength = 1, maxLength = 1024)),
    setOf("locator", "newName"),
)

private fun locatorsSchema(): JsonObject = objectSchema(
    mapOf("sources" to arraySchema(locatorObjectSchema(), minItems = 1, maxItems = 200)),
    setOf("sources"),
)

private fun transferSchema(): JsonObject = objectSchema(
    mapOf(
        "sources" to arraySchema(locatorObjectSchema(), minItems = 1, maxItems = 200),
        "target" to locatorObjectSchema(),
        "conflictPolicy" to enumSchema(listOf("error", "skip", "overwrite", "rename")),
    ),
    setOf("sources", "target"),
)

private fun shareLinkSchema(): JsonObject = objectSchema(
    mapOf(
        "locators" to arraySchema(locatorObjectSchema(), minItems = 1, maxItems = 200),
        "allowHidden" to booleanSchema(),
        "allowUpload" to booleanSchema(),
    ),
    setOf("locators"),
)

private fun shareDeviceSchema(): JsonObject = objectSchema(
    mapOf(
        "locators" to arraySchema(locatorObjectSchema(), minItems = 1, maxItems = 200),
        "deviceId" to stringSchema(minLength = 1, maxLength = 256),
        "allowHidden" to booleanSchema(),
    ),
    setOf("locators", "deviceId"),
)

internal fun pageProperties(): Map<String, JsonObject> = mapOf(
    "cursor" to stringSchema(),
    "limit" to integerSchema(minimum = 1, maximum = 200),
)

internal fun objectSchema(properties: Map<String, JsonObject>, required: Set<String> = emptySet()): JsonObject = buildJsonObject {
    put("type", "object")
    put("properties", JsonObject(properties))
    if (required.isNotEmpty()) put("required", JsonArray(required.sorted().map(::JsonPrimitive)))
    put("additionalProperties", false)
}

internal fun stringSchema(minLength: Int? = null, maxLength: Int? = null): JsonObject = buildJsonObject {
    put("type", "string")
    minLength?.let { value -> put("minLength", value) }
    maxLength?.let { value -> put("maxLength", value) }
}

internal fun integerSchema(minimum: Long? = null, maximum: Long? = null): JsonObject = buildJsonObject {
    put("type", "integer")
    minimum?.let { value -> put("minimum", value) }
    maximum?.let { value -> put("maximum", value) }
}

internal fun booleanSchema(): JsonObject = buildJsonObject { put("type", "boolean") }

internal fun enumSchema(values: List<String>): JsonObject = buildJsonObject {
    put("type", "string")
    put("enum", JsonArray(values.map(::JsonPrimitive)))
}

internal fun arraySchema(items: JsonObject, minItems: Int? = null, maxItems: Int? = null): JsonObject = buildJsonObject {
    put("type", "array")
    put("items", items)
    minItems?.let { value -> put("minItems", value) }
    maxItems?.let { value -> put("maxItems", value) }
}

private fun JsonObject.protocol(): FileProtocol {
    val value = requiredString("protocol")
    return FileEndpointRef.SUPPORTED_PROTOCOLS.firstOrNull { item -> item.name.equals(value, ignoreCase = true) }
        ?: throw McpAutomationException("invalid_argument", "protocol is invalid")
}

private fun JsonObject.sourceId(): String = string("sourceId").orEmpty()

internal fun JsonObject.locator(name: String = "locator"): FileLocator {
    val value = this[name] as? JsonObject ?: throw McpAutomationException("invalid_argument", "$name is required")
    val protocol = value.protocol()
    return try {
        FileLocator(FileEndpointRef(protocol, value.sourceId()), value.requiredString("path"))
    } catch (error: IllegalArgumentException) {
        throw McpAutomationException("invalid_argument", error.message ?: "locator is invalid")
    }
}

internal fun JsonObject.locators(name: String): List<FileLocator> =
    (this[name] as? JsonArray)?.mapIndexed { index, item ->
        val objectValue = item as? JsonObject
            ?: throw McpAutomationException("invalid_argument", "$name[$index] must be an object")
        buildJsonObject { put("locator", objectValue) }.locator()
    } ?: throw McpAutomationException("invalid_argument", "$name is required")

internal fun JsonObject.conflictPolicy(): FileConflictPolicy = when (string("conflictPolicy") ?: "error") {
    "error" -> FileConflictPolicy.Error
    "skip" -> FileConflictPolicy.Skip
    "overwrite" -> FileConflictPolicy.Overwrite
    "rename" -> FileConflictPolicy.Rename
    else -> throw McpAutomationException("invalid_argument", "conflictPolicy is invalid")
}

private fun parseContentEncoding(value: String): FileContentEncoding = when (value) {
    "utf8" -> FileContentEncoding.Utf8
    "base64" -> FileContentEncoding.Base64
    else -> throw McpAutomationException("invalid_argument", "encoding is invalid")
}

private fun parseWriteMode(value: String): FileWriteMode = when (value) {
    "overwrite" -> FileWriteMode.Overwrite
    "append" -> FileWriteMode.Append
    else -> throw McpAutomationException("invalid_argument", "mode is invalid")
}

internal fun JsonObject.requiredString(name: String): String = string(name)?.takeIf(String::isNotBlank)
    ?: throw McpAutomationException("invalid_argument", "$name is required")

internal fun JsonObject.requiredStringAllowingEmpty(name: String): String = string(name)
    ?: throw McpAutomationException("invalid_argument", "$name is required")

internal fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.requiredLong(name: String): Long = long(name)
    ?: throw McpAutomationException("invalid_argument", "$name is required")

internal fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull

private fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.intOrNull

private fun JsonObject.requiredBoolean(name: String): Boolean = (this[name] as? JsonPrimitive)?.booleanOrNull
    ?: throw McpAutomationException("invalid_argument", "$name is required")

internal fun JsonObject.boolean(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.longArray(name: String): List<Long> = (this[name] as? JsonArray)
    ?.map { item -> item.jsonPrimitive.longOrNull ?: throw McpAutomationException("invalid_argument", "$name must contain integers") }
    ?: throw McpAutomationException("invalid_argument", "$name is required")

internal inline fun <reified T> json(value: T): JsonElement = TOOL_JSON.encodeToJsonElement(value)

private fun jsonObject(name: String, value: Boolean): JsonObject = buildJsonObject { put(name, value) }
private fun jsonObject(name: String, value: Int): JsonObject = buildJsonObject { put(name, value) }
private fun jsonObject(name: String, value: Long): JsonObject = buildJsonObject { put(name, value) }

private val TOOL_JSON = Json {
    encodeDefaults = true
    explicitNulls = false
}
