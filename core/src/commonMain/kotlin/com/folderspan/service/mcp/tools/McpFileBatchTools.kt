package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.automation.toMcpAutomationException
import com.folderspan.service.mcp.file.FileConflictPolicy
import com.folderspan.service.mcp.file.FileEndpointEntry
import com.folderspan.service.mcp.file.FileEndpointErrorCode
import com.folderspan.service.mcp.file.FileEndpointException
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.file.freezeTransfer
import com.folderspan.service.mcp.file.joinEndpointPath
import com.folderspan.service.mcp.file.parentAndName
import com.folderspan.service.mcp.file.validateEndpointLeafName
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationDetails
import com.folderspan.service.mcp.operations.McpOperationRecord
import com.folderspan.service.mcp.operations.McpOperationItem
import com.folderspan.utils.FileSensitivity
import korlibs.crypto.SecureRandom
import korlibs.crypto.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

private fun unsupportedPlan(): Nothing =
    throw McpAutomationException("unsupported", "transfer cannot be reliably previewed")

private fun deniedPlan(): Nothing = throw McpAutomationException("permission_denied", "batch not authorized")
private fun stalePlan(): Nothing = throw McpAutomationException("conflict", "batch plan changed")

internal data class RenameRow(
    val source: FileLocator,
    val target: FileLocator,
    val newName: String,
    val snapshot: Map<FileLocator, FileEndpointEntry>,
    val status: String,
)

internal class McpRenamePreviews {
    private class Plan(
        val owner: String,
        val generation: Long,
        val items: List<RenameRow>,
        val expiresAt: Long,
        var requestId: String? = null,
    )

    private val lock = Mutex()
    private val plans = mutableMapOf<String, Plan>()

    suspend fun save(caller: McpTokenPrincipal, items: List<RenameRow>): String = lock.withLock {
        val now = Clock.System.now().toEpochMilliseconds()
        plans.entries.removeAll { it.value.expiresAt <= now }
        if (plans.size >= 64) plans.remove(plans.keys.first())
        val id = ByteArray(24).also(SecureRandom::nextBytes).sha256().hexLower
        plans[id] = Plan(caller.lookupId, caller.generation, items, now + 15 * 60_000)
        id
    }

    suspend fun get(caller: McpTokenPrincipal, args: JsonObject, consume: Boolean = false): List<RenameRow> = lock.withLock {
        val plan = plans[args.requiredString("planId")] ?: stalePlan()
        if (plan.owner != caller.lookupId || plan.generation != caller.generation) deniedPlan()
        val inputs = args.getValue("items").jsonArray
        val requestId = args.requiredString("requestId")
        if (plan.expiresAt <= Clock.System.now().toEpochMilliseconds() ||
            plan.requestId != null && (consume || plan.requestId != requestId) ||
            inputs.size != plan.items.size
        ) stalePlan()
        plan.items.forEachIndexed { i, row ->
            val input = inputs[i].jsonObject
            if (input.locator() != row.source || input.requiredString("newName") != row.newName) stalePlan()
        }
        if (consume) plan.requestId = requestId
        plan.items
    }
}

private suspend fun McpTokenPrincipal.checkBatch(locator: FileLocator, rename: Boolean = false): Boolean {
    if (access("files.list", locator) != McpAccessDecision.Allow) deniedPlan()
    val batch = access("files.batch", locator)
    val edit = if (rename) access("files.rename", locator) else McpAccessDecision.Allow
    if (batch == McpAccessDecision.Deny || edit == McpAccessDecision.Deny) deniedPlan()
    return batch == McpAccessDecision.Ask || edit == McpAccessDecision.Ask
}

internal suspend fun McpTokenPrincipal.authorizeBatchRename(args: JsonObject, previews: McpRenamePreviews) {
    var ask = false
    for (row in previews.get(this, args)) {
        if (checkBatch(row.source, true)) ask = true
        if (checkBatch(row.target, true)) ask = true
    }
    if (ask) throw McpAutomationException("approval_required", "review batch rename")
}

internal suspend fun McpTokenPrincipal.batchRenameSummary(args: JsonObject, previews: McpRenamePreviews): String =
    previews.get(this, args).joinToString("\n") { row ->
        val entry = row.snapshot.getValue(row.source)
        val endpoint = row.source.endpoint
        "${endpoint.protocol} ${JsonPrimitive(endpoint.sourceId)} · ${JsonPrimitive(row.source.path)} → " +
            "${JsonPrimitive(row.target.path)} · ${entry.size} B · ${entry.updatedAt} · ${row.status}"
    }

internal fun McpToolRegistry.batchTools(fileFacade: () -> McpFileFacade): List<McpRegisteredTool> {
    val items = arraySchema(
        objectSchema(
            mapOf("locator" to locatorObjectSchema(), "newName" to stringSchema(1, 255)),
            setOf("locator", "newName"),
        ),
        minItems = 1, maxItems = 200,
    )
    val permissions = setOf(McpTokenScope.FilesRead, McpTokenScope.FilesWrite)
    return listOf(
        tool(
            "folderspan_files_preview",
            "Preview rename with items, or copy/move/delete with sources. Copy/move also require target.",
            McpTokenScope.FilesBatch,
            objectSchema(
                mapOf(
                    "action" to enumSchema(listOf("rename", "copy", "move", "delete")),
                    "items" to items,
                    "sources" to arraySchema(locatorObjectSchema(), 1, 200),
                    "target" to locatorObjectSchema(),
                    "conflictPolicy" to enumSchema(listOf("error", "skip", "overwrite", "rename")),
                ),
                setOf("action"),
            ),
            readOnly = true, extraScopes = permissions,
        ) { args ->
            val resolver = fileFacade().resolver
            val action = args.requiredString("action")
            if (action == "rename") {
                if (args.keys != setOf("action", "items")) throw IllegalArgumentException("rename expects items")
                val rows = resolver.renameRows(this, args)
                val planId = renamePreviews.save(this, rows)
                buildJsonObject {
                    put("planId", planId)
                    put("items", json(rows.mapIndexed { index, row ->
                        previewItem(index, row.source, row.target, row.status)
                    }))
                }
            } else {
                if ("items" in args || action == "delete" && ("target" in args || "conflictPolicy" in args)) {
                    throw IllegalArgumentException("unexpected preview argument")
                }
                val target = if (action == "delete") null else args.locator("target")
                val entries = resolver.previewTransfer(this, args.locators("sources"), target, action == "move", args.conflictPolicy())
                buildJsonObject { put("items", json(entries)) }
            }
        },
        tool(
            "folderspan_files_batch_rename",
            "Rename only the exact items from a rename preview. A changed or occupied path fails without replacement.",
            McpTokenScope.FilesBatch,
            objectSchema(
                mapOf("items" to items, "planId" to stringSchema(64, 64), "requestId" to stringSchema(1, 128)),
                setOf("items", "planId", "requestId"),
            ),
            destructive = true, extraScopes = permissions,
        ) { args ->
            authorizeBatchRename(args, renamePreviews)
            val rows = renamePreviews.get(this, args, consume = true)
            val resolver = fileFacade().resolver
            val results = rows.mapIndexed { index, row ->
                currentCoroutineContext().ensureActive()
                try {
                    if (row.status == "conflict") stalePlan()
                    if (row.status == "skipped") return@mapIndexed McpOperationItem(index, "skipped")
                    val current = tokens?.current(lookupId, generation) ?: deniedPlan()
                    if (current.scopes != scopes) deniedPlan()
                    val snapshot = resolver.renameSnapshot(this, row.source, row.target)
                    if (snapshot != row.snapshot || resolver.occupied(row.target)) stalePlan()
                    val (gateway, path) = resolver.resolve(row.source)
                    if (tokens?.current(lookupId, generation) == null) deniedPlan()
                    val actual = gateway.rename(path, row.newName).getOrThrow()
                    if (actual.path != row.target.path || actual.endpoint != row.target.endpoint) stalePlan()
                    McpOperationItem(index, "succeeded")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    McpOperationItem(index, "failed", failure.toMcpAutomationException().code)
                }
            }
            buildJsonObject { put("items", json(results)) }
        },
    )
}

private fun previewItem(index: Int, source: FileLocator, target: FileLocator?, status: String) = buildJsonObject {
    put("index", index)
    put("source", json(source))
    target?.let { put("target", json(it)) }
    put("status", status)
    if (status == "conflict" || status == "skipped") put("code", if (source == target) "unchanged" else "conflict")
}

private suspend fun FileEndpointResolver.occupied(target: FileLocator): Boolean {
    val (gateway, path) = resolve(target)
    return gateway.info(path).fold(
        onSuccess = { true },
        onFailure = {
            if (it is CancellationException) throw it
            if ((it as? FileEndpointException)?.code != FileEndpointErrorCode.NotFound) unsupportedPlan()
            false
        },
    )
}

// A folded duplicate can collide on endpoints that do not report case sensitivity.
private fun FileLocator.folded() = copy(path = path.lowercase())

private suspend fun FileEndpointResolver.renameRows(caller: McpTokenPrincipal, args: JsonObject): List<RenameRow> {
    val rows = args.getValue("items").jsonArray.map { item ->
        val source = item.jsonObject.locator()
        val name = item.jsonObject.requiredString("newName")
        validateEndpointLeafName(name)
        val gateway = resolve(source.endpoint)
        val (parent, _) = parentAndName(source.path, gateway.pathSeparator)
        val target = source.copy(path = joinEndpointPath(parent, name, gateway.pathSeparator))
        val askSource = caller.checkBatch(source, true)
        val askTarget = caller.checkBatch(target, true)
        val snapshot = renameSnapshot(caller, source, target)
        val status = when {
            source == target -> "skipped"
            occupied(target) -> "conflict"
            askSource || askTarget -> "approval_required"
            else -> "ready"
        }
        RenameRow(source, target, name, snapshot, status)
    }
    val sources = rows.groupingBy { it.source.folded() }.eachCount()
    val targets = rows.groupingBy { it.target.folded() }.eachCount()
    return rows.map { row ->
        if (sources.getValue(row.source.folded()) > 1 || targets.getValue(row.target.folded()) > 1) {
            row.copy(status = "conflict")
        } else row
    }
}

internal suspend fun McpApprovalQueue.submitRename(
    owner: McpTokenPrincipal, args: JsonObject, api: McpFileFacade,
): McpOperationRecord {
    val source = args.locator()
    val name = args.requiredString("newName")
    validateEndpointLeafName(name)
    val separator = api.pathSeparator(source.endpoint)
    val (parent, _) = parentAndName(source.path, separator)
    val target = source.copy(path = joinEndpointPath(parent, name, separator))
    val frozen = api.resolver.renameSnapshot(owner, source, target, batch = false)
    if (api.resolver.occupied(target)) stalePlan()
    val review = buildJsonObject {
        put("input", args)
        put("entries", json(frozen.values.sortedBy { it.path }))
    }
    val summary = "${source.endpoint.protocol} · ${source.endpoint.sourceId} · ${source.path} → ${target.path} · ${frozen.size}"
    return submit(owner, "folderspan_file_rename", review, summary) { current ->
        if (api.resolver.renameSnapshot(current, source, target, batch = false) != frozen ||
            api.resolver.occupied(target)) stalePlan()
        api.rename(source, name)
        McpOperationDetails()
    }
}

private suspend fun FileEndpointResolver.renameSnapshot(
    caller: McpTokenPrincipal,
    source: FileLocator,
    target: FileLocator,
    batch: Boolean = true,
): Map<FileLocator, FileEndpointEntry> {
    val (gateway, path) = resolve(source)
    if (source.path != path || !gateway.permissions.read || !gateway.permissions.rename) deniedPlan()
    val entries = mutableMapOf<FileLocator, FileEndpointEntry>()
    suspend fun inspect(from: FileLocator, to: FileLocator, depth: Int) {
        currentCoroutineContext().ensureActive()
        if (depth > 128 || entries.size >= 1024 || from in entries) unsupportedPlan()
        if (batch) {
            val needsSourceApproval = caller.checkBatch(from, true)
            val needsTargetApproval = caller.checkBatch(to, true)
            if (depth > 0 && (needsSourceApproval || needsTargetApproval)) unsupportedPlan()
        } else {
            for (locator in listOf(from, to)) {
                if (caller.access("files.list", locator) != McpAccessDecision.Allow ||
                    caller.access("files.rename", locator) == McpAccessDecision.Deny) deniedPlan()
            }
        }
        val entry = gateway.info(from.path).getOrElse {
            if (it is CancellationException) throw it
            unsupportedPlan()
        }
        if (entry.endpoint != from.endpoint || entry.path != from.path || !entry.isSymbolicLinkKnown ||
            entry.isSymbolicLink || entry.sensitivity != FileSensitivity.None || !entry.permissions.rename
        ) deniedPlan()
        if (entry.updatedAt <= 0L || !entry.isDirectory && entry.size < 0) unsupportedPlan()
        entries[from] = entry
        if (!entry.isDirectory) return
        gateway.openDirectory(from.path).use { directory ->
            while (true) {
                val child = directory.next()?.getOrThrow() ?: break
                validateEndpointLeafName(child.name)
                if (child.endpoint != from.endpoint ||
                    child.path != joinEndpointPath(from.path, child.name, gateway.pathSeparator)
                ) deniedPlan()
                inspect(from.copy(path = child.path), to.copy(path = joinEndpointPath(to.path, child.name, gateway.pathSeparator)), depth + 1)
            }
        }
    }
    inspect(source, target, 0)
    return entries
}

private suspend fun FileEndpointResolver.previewTransfer(
    caller: McpTokenPrincipal,
    sources: List<FileLocator>,
    target: FileLocator?,
    move: Boolean,
    policy: FileConflictPolicy,
): List<JsonObject> {
    if (policy == FileConflictPolicy.Rename) unsupportedPlan()
    val outputs = sources.map { source ->
        caller.checkBatch(source)
        target?.let {
            caller.checkBatch(it)
            val (_, name) = parentAndName(source.path, resolve(source.endpoint).pathSeparator)
            it.copy(path = joinEndpointPath(it.path, name, resolve(it.endpoint).pathSeparator)).also { output ->
                caller.checkBatch(output)
            }
        }
    }
    val duplicates = outputs.filterNotNull().groupingBy { it.folded() }.eachCount()
    return sources.mapIndexed { index, source ->
        val output = outputs[index]
        val conflict = output != null && (duplicates.getValue(output.folded()) > 1 ||
            policy != FileConflictPolicy.Overwrite && occupied(output))
        val status = if (conflict) {
            if (policy == FileConflictPolicy.Skip) "skipped" else "conflict"
        } else {
            val frozen = freezeTransfer(caller, listOf(source), target, move, policy)
            var ask = false
            for (locator in frozen.entries.keys) {
                if (caller.checkBatch(locator)) ask = true
                for (op in listOf("files.read", "files.delete", "files.create", "files.overwrite")) {
                    if (frozen.covers(op, locator) && caller.access(op, locator) == McpAccessDecision.Ask) ask = true
                }
            }
            if (ask) "approval_required" else "ready"
        }
        previewItem(index, source, output, status)
    }
}
