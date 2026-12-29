package com.folderspan.service.mcp.tools

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.http.clipboard.sanitizeClipboardDownloadFileName
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.http.isLoopbackHost
import com.folderspan.service.mcp.operations.McpOperationRecord
import com.folderspan.service.mcp.operations.McpOperationStore
import com.folderspan.ui.state.file.CopyDestination
import com.folderspan.ui.state.file.CopyDestinationDiscovery
import com.folderspan.ui.state.file.DownloadConflictMode
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.file.McpDownloadLease
import com.folderspan.ui.state.file.UrlDownloadHistoryFilter
import com.folderspan.ui.state.file.UrlDownloadItem
import com.folderspan.ui.state.file.UrlDownloadManager
import com.folderspan.ui.state.file.UrlDownloadSource
import com.folderspan.ui.state.file.UrlDownloadStatus
import com.folderspan.ui.state.file.downloadOrigin
import com.folderspan.ui.state.file.downloadPermission
import io.ktor.http.Url
import korlibs.crypto.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

private const val WEB_LEASE_MS = 45_000L
internal fun McpTokenPrincipal.webDownloadDeadline(
    origin: String, protocol: FileProtocol, sourceId: String, overwrite: Boolean, checkedAt: Long,
): Long {
    val actions = if (overwrite) setOf("files.create", "files.overwrite") else setOf("files.create")
    // Never extend a host lease beyond an applicable rule, even while the browser is suspended.
    val firstRuleExpiry = policy.rules.asSequence()
        .filter { it.enabled && it.recipient == null && (it.action == "downloads.create" && it.resource == origin ||
            it.action in actions && it.protocol == protocol.name && it.resource == sourceId) }
        .mapNotNull { it.expiresAt }.filter { it > checkedAt }.minOrNull()
    return minOf(checkedAt + WEB_LEASE_MS, policy.expiresAt ?: Long.MAX_VALUE, firstRuleExpiry ?: Long.MAX_VALUE)
}

internal fun Long.activeDownloadDeadline(now: Long): Long = if (this > now) this else 0L

private val terminalDownloads = setOf(UrlDownloadStatus.Cancelled, UrlDownloadStatus.Completed)
private val downloadActions = listOf("start", "pause", "resume", "cancel", "retry", "restart",
    "verify", "keep_both", "overwrite", "update_source")

private fun downloadFailure(code: String): Nothing = throw McpAutomationException(code, "download request failed")

internal fun downloadSourceOrigin(raw: String): String {
    val source = try { UrlDownloadSource(raw) } catch (_: IllegalArgumentException) { downloadFailure("invalid_argument") }
    val url = Url(source.url)
    val name = url.host.removeSurrounding("[", "]").trimEnd('.').lowercase()
    val labels = name.split('.')
    // Reject alternate decimal/octal/hex loopback spellings accepted by some HTTP stacks.
    val numeric = labels.all { it.startsWith("0x") || it.all(Char::isDigit) }
    val ambiguousIp = numeric && (labels.size != 4 || labels.any {
        it.toIntOrNull()?.let { octet -> octet in 0..255 && it == octet.toString() } != true
    })
    val reservedV6 = ':' in name && (name.startsWith(':') || name.substringBefore(':').toIntOrNull(16) == 0)
    if (name.isBlank() || '%' in name || isLoopbackHost(name) || name.startsWith("127.") || name.startsWith("0.") ||
        name.endsWith(".localhost") || ambiguousIp || reservedV6 || url.port !in 1..65535
    ) downloadFailure("permission_denied")
    return url.downloadOrigin()
}

private fun JsonObject.conflictMode(): DownloadConflictMode = when (string("conflictMode") ?: "keep_both") {
    "keep_both" -> DownloadConflictMode.KeepBoth
    "ask" -> DownloadConflictMode.Ask
    "overwrite" -> DownloadConflictMode.Overwrite
    else -> downloadFailure("invalid_argument")
}

internal suspend fun McpTokenPrincipal.downloadDecision(action: String, item: UrlDownloadItem): McpAccessDecision {
    if (item.mcpLease?.belongsTo(this) != true) return McpAccessDecision.Deny
    val effective = policy.rules.map {
        if (it.action == action && it.resource == "own") it.copy(resource = item.id) else it
    }
    return copy(policy = policy.copy(rules = effective)).decide(action, item.id)
}

internal fun UrlDownloadStatus.operationStatus() = when (this) {
    UrlDownloadStatus.Queued -> "queued"
    UrlDownloadStatus.Running, UrlDownloadStatus.Publishing -> "running"
    UrlDownloadStatus.Completed -> "succeeded"
    UrlDownloadStatus.Cancelled -> "canceled"
    UrlDownloadStatus.Failed -> "failed"
    UrlDownloadStatus.NeedsVerification -> "uncertain"
    else -> "waiting_conditions"
}

private fun UrlDownloadItem.actions() = when (status) {
    UrlDownloadStatus.WaitingToStart -> listOf("start", "cancel")
    UrlDownloadStatus.Queued, UrlDownloadStatus.Running -> listOf("pause", "cancel")
    UrlDownloadStatus.Paused, UrlDownloadStatus.NeedsNetwork -> listOf("resume", "cancel")
    UrlDownloadStatus.NeedsSource -> listOf("update_source", "resume", "cancel")
    UrlDownloadStatus.NeedsRestart -> listOf("restart", "update_source", "cancel")
    UrlDownloadStatus.NeedsDestination -> if (nameConflict) {
        listOfNotNull("keep_both", "overwrite".takeIf { mcpLease?.allowOverwrite == true && protocol == FileProtocol.Local }, "cancel")
    } else listOf("resume", "cancel")
    UrlDownloadStatus.NeedsVerification -> listOf("verify")
    UrlDownloadStatus.Failed -> listOf("retry", "cancel")
    else -> emptyList()
}

private suspend fun FileState.downloadDestination(manager: UrlDownloadManager, target: FileLocator) =
    withContext(Dispatchers.Main.immediate) {
        val discovery = CopyDestinationDiscovery("mcp", mainScope)
        try {
            val sources = discovery.captureSources(deviceState, networkState)
            discovery.refresh(sources, probeRoots = false)
            val selected = sources.singleOrNull { it.endpoint.endpoint == target.endpoint }
                ?: downloadFailure("not_connected")
            val desk = selected.desk ?: downloadFailure("not_connected")
            if (!manager.supportsTarget(desk)) downloadFailure("unsupported")
            discovery.resolveWritableDirectory(selected.endpoint, FileSimpleInfo.pathFileSimpleInfo(target.path).copy(
                isDirectory = true, protocol = target.endpoint.protocol, protocolId = target.endpoint.sourceId,
            ))
        } finally {
            discovery.close()
        }
    }

private fun McpTokenPrincipal.leaseId(operationId: String) =
    "$lookupId:$generation:$operationId".encodeToByteArray().sha256().hexLower.take(32)

class McpDownloadAccess internal constructor(
    private val managerProvider: () -> UrlDownloadManager?,
    private val scope: CoroutineScope,
    private val tokens: McpTokenRepository,
    private val operations: McpOperationStore,
    private val resolve: suspend (UrlDownloadManager, FileLocator) -> CopyDestination,
) {
    constructor(fileState: FileState, tokens: McpTokenRepository, operations: McpOperationStore) :
        this({ fileState.urlDownloadManager }, fileState.mainScope, tokens, operations, { manager, target ->
            fileState.downloadDestination(manager, target)
        })

    val available: Boolean get() = managerProvider()?.supportsMcpDelegation == true
    private val renewals = mutableMapOf<String, Job>()
    private fun manager() = managerProvider()?.takeIf { it.supportsMcpDelegation }
        ?: downloadFailure("unsupported")

    suspend fun authorizeCreate(caller: McpTokenPrincipal, args: JsonObject, approved: Boolean = false) {
        val source = downloadSourceOrigin(args.requiredString("url"))
        val file = args.requiredString("fileName")
        if (sanitizeClipboardDownloadFileName(file) != file) downloadFailure("invalid_argument")
        val target = args.locator("target")
        val mode = args.conflictMode()
        if (target.endpoint.protocol == FileProtocol.Share || mode !in manager().conflictModes(target.endpoint.protocol)) {
            downloadFailure("unsupported")
        }
        val decision = caller.downloadPermission(source, target.endpoint.protocol, target.endpoint.sourceId, target.path,
            file, mode == DownloadConflictMode.Overwrite)
        if (decision != McpAccessDecision.Ask || !approved) decision.requireAccess()
    }

    fun approvalSummary(args: JsonObject): String {
        val target = args.locator("target")
        return "${downloadSourceOrigin(args.requiredString("url"))} → ${target.endpoint.protocol} " +
            "${target.endpoint.sourceId} ${target.path} / ${args.requiredString("fileName")} · ${args.conflictMode()}"
    }

    internal suspend fun create(caller: McpTokenPrincipal, args: JsonObject, approved: Boolean = false): JsonObject {
        authorizeCreate(caller, args, approved)
        val manager = manager()
        val target = args.locator("target")
        val operation = operations.replay(caller, "folderspan_downloads_create", args, args.requiredString("requestId"))
            ?.takeIf { it.status == "running" } ?: downloadFailure("invalid_state")
        val destination = resolve(manager, target)
        val current = tokens.current(caller.lookupId, caller.generation) ?: downloadFailure("permission_denied")
        authorizeCreate(current, args, approved)
        val location = destination.directory.location
        val fileName = args.requiredString("fileName")
        val source = args.requiredString("url")
        val origin = downloadSourceOrigin(source)
        val mode = args.conflictMode()
        val overwrite = mode == DownloadConflictMode.Overwrite
        if (location.protocol != target.endpoint.protocol || location.protocolId != target.endpoint.sourceId ||
            destination.directory.endpoint.pathKey(target.path) != destination.directory.endpoint.pathKey(location.path)
        ) downloadFailure("conflict")
        // A rule that expires during a suspending path check must still cap the host grant.
        val checkedAt = Clock.System.now().toEpochMilliseconds()
        val access = current.downloadPermission(origin, location.protocol, location.protocolId, location.path, fileName, overwrite)
        if (!approved || access != McpAccessDecision.Ask) access.requireAccess()
        val owner = caller.lookupId.encodeToByteArray().sha256().hexLower
        val leaseId = caller.leaseId(operation.operationId)
        val expiresAt = if (manager.hosted) current.webDownloadDeadline(
            origin, location.protocol, location.protocolId, overwrite, checkedAt,
        ).activeDownloadDeadline(Clock.System.now().toEpochMilliseconds()) else current.policy.expiresAt ?: Long.MAX_VALUE
        if (expiresAt == 0L) downloadFailure("permission_denied")
        val lease = McpDownloadLease(owner, caller.generation, leaseId, expiresAt, origin, overwrite)
        val id = manager.enqueue(source, fileName, destination, args.boolean("startImmediately") ?: true, leaseId,
            conflictMode = mode, mcpLease = lease)
        if (manager.hosted) watch(manager, current, id, lease)
        return buildJsonObject { put("downloadId", id); put("accepted", true) }
    }

    private suspend fun refreshLease(
        manager: UrlDownloadManager, caller: McpTokenPrincipal, item: UrlDownloadItem,
    ): Boolean {
        val lease = item.mcpLease ?: return false
        // A temporarily detached network is not a new target or an explicit revocation.
        if (!item.targetResolved) downloadFailure("not_connected")
        val current = tokens.current(caller.lookupId, caller.generation)
        val checkedAt = Clock.System.now().toEpochMilliseconds()
        val allowed = current != null && lease.belongsTo(current) && lease.expiresAt > 0 &&
            current.downloadPermission(lease.boundOrigin, item.protocol, item.sourceId, item.targetPath,
                item.fileName, lease.allowOverwrite) != McpAccessDecision.Deny
        val deadline = if (allowed && current != null) current.webDownloadDeadline(
            lease.boundOrigin, item.protocol, item.sourceId, lease.allowOverwrite, checkedAt,
        ).activeDownloadDeadline(Clock.System.now().toEpochMilliseconds()) else 0L
        return manager.refreshMcpLease(item.id, lease.copy(expiresAt = deadline)) && deadline > 0
    }

    private suspend fun watch(manager: UrlDownloadManager, caller: McpTokenPrincipal, id: String, lease: McpDownloadLease) =
        withContext(Dispatchers.Main.immediate) {
            if (renewals[id]?.isActive == true) return@withContext
            renewals[id] = scope.launch {
                try {
                    while (true) {
                        val revision = tokens.policyRevision.value
                        if (tokens.current(caller.lookupId, caller.generation) == null) {
                            manager.refreshMcpLease(id, lease.copy(expiresAt = 0L))
                            break
                        }
                        val item = manager.task(id) ?: break
                        if (item.status in terminalDownloads || item.mcpLease?.leaseId != lease.leaseId) break
                        if (item.targetResolved && !refreshLease(manager, caller, item)) break
                        withTimeoutOrNull(15_000L) { tokens.policyRevision.first { it != revision } }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The host fails closed when a renewal is missing.
                } finally {
                    renewals.remove(id)
                }
            }
        }

    private suspend fun info(manager: UrlDownloadManager, caller: McpTokenPrincipal, item: UrlDownloadItem) = buildJsonObject {
        put("downloadId", item.id)
        put("fileName", item.fileName)
        put("protocol", item.protocol.name)
        put("sourceId", item.sourceId)
        put("directory", item.targetPath)
        put("phase", item.phase.name)
        put("state", item.status.name)
        put("nameConflict", item.nameConflict)
        val progress = manager.progress(item.id) ?: item.progress
        progress?.let {
            put("bytes", it.bytes)
            put("total", JsonPrimitive(it.total))
            put("bytesPerSecond", JsonPrimitive(it.bytesPerSecond))
            put("remainingMillis", JsonPrimitive(it.remainingMillis))
        }
        if (caller.downloadDecision("downloads.control", item) == McpAccessDecision.Allow) {
            put("availableActions", json(item.actions()))
        }
    }

    internal suspend fun list(caller: McpTokenPrincipal, args: JsonObject): JsonObject {
        val manager = manager()
        manager.restore()
        val page = McpPageWindow(caller, "downloads.read", args)
        val rows = mutableListOf<UrlDownloadItem>()
        var offset = page.offset
        suspend fun collect(items: List<UrlDownloadItem>) {
            for (item in items) {
                if (caller.downloadDecision("downloads.read", item) != McpAccessDecision.Allow) continue
                if (offset > 0) offset-- else rows += item
                if (rows.size > page.limit) break
            }
        }
        collect(manager.tasks.first())
        if (manager.supportsHistoryPaging && rows.size <= page.limit) {
            var before: Long? = null
            do {
                val history = manager.history(UrlDownloadHistoryFilter(), before, 100)
                collect(history.items)
                before = history.nextCursor
            } while (before != null && rows.size <= page.limit)
        }
        return json(page.result(rows.take(page.limit).map { info(manager, caller, it) }, rows.size > page.limit)) as JsonObject
    }

    internal suspend fun get(caller: McpTokenPrincipal, id: String): JsonObject {
        val manager = manager()
        val item = manager.task(id) ?: downloadFailure("not_found")
        caller.downloadDecision("downloads.read", item).requireAccess()
        return info(manager, caller, item)
    }

    suspend fun authorizeGet(caller: McpTokenPrincipal, args: JsonObject) {
        val item = manager().task(args.requiredString("id")) ?: downloadFailure("not_found")
        caller.downloadDecision("downloads.read", item).requireAccess()
    }

    suspend fun authorizeControl(caller: McpTokenPrincipal, args: JsonObject) {
        val manager = manager()
        // A requested approval must be resolved before applying the first batch item.
        for (row in args.getValue("items") as JsonArray) {
            val request = row as JsonObject
            val item = try {
                manager.task(request.requiredString("id"))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: continue
            val decision = caller.downloadDecision("downloads.control", item)
            if (decision == McpAccessDecision.Ask) decision.requireAccess()
        }
    }

    fun controlSummary(args: JsonObject): String = (args.getValue("items") as JsonArray).joinToString("\n") { row ->
        val request = row as JsonObject
        val origin = request.string("url")?.let { " · " + downloadSourceOrigin(it) }.orEmpty()
        "${request.requiredString("action")} · ${request.requiredString("id")}$origin"
    }

    private suspend fun apply(
        manager: UrlDownloadManager, caller: McpTokenPrincipal, request: JsonObject, approved: Boolean,
    ) {
        val id = request.requiredString("id")
        val action = request.requiredString("action")
        val item = manager.task(id) ?: downloadFailure("not_found")
        val current = tokens.current(caller.lookupId, caller.generation) ?: downloadFailure("permission_denied")
        val decision = current.downloadDecision("downloads.control", item)
        if (!approved || decision != McpAccessDecision.Ask) decision.requireAccess()
        val lease = checkNotNull(item.mcpLease)
        if (action == "overwrite" && (item.protocol != FileProtocol.Local || !lease.allowOverwrite)) downloadFailure("unsupported")
        if (action !in item.actions()) downloadFailure("invalid_state")
        if ((action == "update_source") != ("url" in request)) downloadFailure("invalid_argument")
        if (action == "update_source" && downloadSourceOrigin(request.requiredString("url")) != lease.boundOrigin) {
            downloadFailure("permission_denied")
        }
        if (action != "cancel" && action != "pause" && manager.hosted) {
            if (!refreshLease(manager, current, item)) downloadFailure("permission_denied")
            watch(manager, current, id, lease)
        }
        val applied = when (action) {
            "start", "resume", "retry", "verify" -> manager.startOrResume(id, item.status, false)
            "pause" -> manager.pause(id)
            "cancel" -> manager.cancel(id)
            "restart" -> manager.restart(id)
            "keep_both" -> manager.resolveNameConflict(id, DownloadConflictMode.KeepBoth)
            "overwrite" -> manager.resolveNameConflict(id, DownloadConflictMode.Overwrite)
            "update_source" -> manager.updateSource(id, request.requiredString("url"))
            else -> false
        }
        if (!applied) downloadFailure("invalid_state")
    }

    internal suspend fun control(caller: McpTokenPrincipal, args: JsonObject, approved: Boolean = false): JsonObject {
        val manager = manager()
        manager.restore()
        val requests = args.getValue("items") as JsonArray
        val items = requests.mapIndexed { index, row ->
            val request = row as JsonObject
            val failure = try {
                apply(manager, caller, request, approved)
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: McpAutomationException) {
                error.code
            } catch (_: Exception) {
                "io_error"
            }
            buildJsonObject {
                put("index", index)
                put("id", request.requiredString("id"))
                put("status", if (failure == null) "succeeded" else "failed")
                if (failure != null) put("code", failure)
            }
        }
        return buildJsonObject { put("items", JsonArray(items)) }
    }

    suspend fun refresh(caller: McpTokenPrincipal, operation: McpOperationRecord): McpOperationRecord {
        if (operation.status !in setOf("queued", "running", "waiting_conditions", "uncertain")) return operation
        val manager = managerProvider()?.takeIf { it.supportsMcpDelegation } ?: return operation
        // A host may commit admission and lose the reply. Recover the existing task without resubmitting.
        val item = try {
            val known = operation.details.downloadId
            when {
                known != null -> manager.task(known)
                operation.action == "folderspan_downloads_create" && operation.status == "uncertain" ->
                    manager.taskByLease(caller.leaseId(operation.operationId))
                else -> null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { null } ?: return operation
        if (item.mcpLease?.belongsTo(caller) != true) return operation
        if (operation.action == "folderspan_downloads_create" &&
            item.mcpLease.leaseId != caller.leaseId(operation.operationId)
        ) return operation
        val id = item.id
        val status = item.status.operationStatus()
        val progress = manager.progress(id) ?: item.progress
        val actions = if (caller.downloadDecision("downloads.control", item) == McpAccessDecision.Allow) item.actions() else emptyList()
        val details = operation.details.copy(
            downloadId = id,
            progressCurrent = progress?.bytes, progressTotal = progress?.total, availableActions = actions,
            code = when (item.status) {
                UrlDownloadStatus.Failed -> "io_error"
                UrlDownloadStatus.NeedsNetwork -> "not_connected"
                UrlDownloadStatus.NeedsVerification -> "uncertain"
                UrlDownloadStatus.NeedsSource, UrlDownloadStatus.NeedsDestination -> if (item.nameConflict) "conflict" else "waiting_conditions"
                else -> null
            },
        )
        if (status != operation.status || details != operation.details) {
            operations.transition(caller, operation.operationId, operation.status, status, details)
            return operations.get(caller, operation.operationId) ?: operation
        }
        return operation
    }
}

internal fun McpToolRegistry.downloadTools(access: McpDownloadAccess): List<McpRegisteredTool> {
    val id = stringSchema(1, 32)
    val request = stringSchema(1, 256)
    val source = stringSchema(1, 16_384)
    val item = objectSchema(mapOf("id" to id, "action" to enumSchema(downloadActions), "url" to source), setOf("id", "action"))
    return listOf(
        tool("folderspan_downloads_list", "List permitted downloads including history.",
            McpTokenScope.DownloadsRead, objectSchema(pageProperties()), readOnly = true) { access.list(this, it) },
        tool("folderspan_downloads_get", "Inspect progress, delivery and available actions.",
            McpTokenScope.DownloadsRead, objectSchema(mapOf("id" to id), setOf("id")), readOnly = true) {
            access.get(this, it.requiredString("id"))
        },
        tool("folderspan_downloads_create", "Download an approved origin to a specific writable directory.",
            McpTokenScope.DownloadsCreate, objectSchema(mapOf(
                "url" to source, "target" to locatorObjectSchema(), "fileName" to stringSchema(1, 255),
                "requestId" to request, "startImmediately" to booleanSchema(),
                "conflictMode" to enumSchema(listOf("keep_both", "ask", "overwrite")),
            ), setOf("url", "target", "fileName", "requestId")),
            extraScopes = setOf(McpTokenScope.FilesWrite)) { access.create(this, it) },
        tool("folderspan_downloads_control", "Control explicit downloads. Use update_source only with a fresh URL for the same origin.",
            McpTokenScope.DownloadsControl, objectSchema(mapOf("items" to arraySchema(item, 1, 100),
                "requestId" to request), setOf("items", "requestId")), destructive = true) { access.control(this, it) },
    )
}
