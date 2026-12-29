package com.folderspan.service.mcp.file

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.utils.FileSensitivity
import korlibs.crypto.sha256
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.sync.withLock

/** Only held by the trusted pending request. Never serialized to an MCP response. */
class McpTransferApproval internal constructor(
    internal val caller: McpTokenPrincipal,
    internal val sources: List<FileLocator>,
    internal val target: FileLocator?,
    internal val move: Boolean,
    internal val policy: FileConflictPolicy,
    internal val entries: Map<FileLocator, FileEndpointEntry?>,
    private val actions: Set<Pair<String, FileLocator>>,
) {
    private var consumed = false
    private val mutex = Mutex()

    val summary: String = actions.joinToString("\n") { (action, locator) ->
        val entry = entries[locator]
        val endpoint = locator.endpoint
        val version = if (entry == null) "+" else "${entry.size} B · ${entry.updatedAt}"
        "$action · ${endpoint.protocol} ${endpoint.sourceId} · ${locator.path} · $version"
    }

    val version: String = (Json.encodeToString(entries.toList()) + Json.encodeToString(actions.toList()))
        .encodeToByteArray().sha256().hexLower

    internal fun covers(action: String, locator: FileLocator): Boolean = (action to locator) in actions

    internal suspend fun consume(actual: McpTransferApproval) = mutex.withLock {
        if (consumed || caller != actual.caller || entries != actual.entries || actions != actual.actions) changed()
        consumed = true
    }

    internal fun verify(locator: FileLocator, actual: FileEndpointEntry?, deleting: Boolean = false) {
        if (locator !in entries) changed()
        val original = entries[locator]
        if (deleting && original?.isDirectory == true && actual?.isDirectory == true) return
        if (original != actual) changed()
    }

    private fun changed(): Nothing = throw McpAutomationException("conflict", "transfer plan changed")
}

internal suspend fun FileEndpointResolver.freezeTransfer(
    principal: McpTokenPrincipal,
    sources: List<FileLocator>,
    target: FileLocator?,
    move: Boolean,
    policy: FileConflictPolicy,
): McpTransferApproval {
    val entries = mutableMapOf<FileLocator, FileEndpointEntry?>()
    val actions = mutableSetOf<Pair<String, FileLocator>>()
    fun unsupported(): Nothing = throw McpAutomationException("unsupported", "transfer cannot be reliably previewed")
    fun denied(): Nothing = throw McpAutomationException("permission_denied", "transfer cannot be authorized")
    if (sources.isEmpty() || policy == FileConflictPolicy.Rename) unsupported()

    suspend fun action(name: String, locator: FileLocator, requireAuto: Boolean = false) {
        val endpoint = locator.endpoint
        val decision = principal.decide(name, endpoint.sourceId, endpoint.protocol.name, locator.path)
        if (decision == McpAccessDecision.Deny || requireAuto && decision != McpAccessDecision.Allow) denied()
        if (!requireAuto) actions += name to locator
    }

    suspend fun inspect(gateway: FileEndpointGateway, locator: FileLocator, mayBeMissing: Boolean): FileEndpointEntry? {
        if (locator in entries) unsupported()
        action("files.list", locator, requireAuto = true)
        val info = gateway.info(locator.path).getOrElse {
            if (!mayBeMissing || (it as? FileEndpointException)?.code != FileEndpointErrorCode.NotFound) unsupported()
            null
        }
        if (info != null) {
            if (info.path != locator.path || info.endpoint != locator.endpoint || info.isSymbolicLink ||
                !info.isSymbolicLinkKnown || info.sensitivity != FileSensitivity.None
            ) denied()
            if (info.updatedAt <= 0L || !info.isDirectory && info.size < 0L) unsupported()
        }
        entries[locator] = info
        return info
    }

    val destination = target?.let {
        val (gateway, path) = resolve(it)
        if (!gateway.permissions.write || it.path != path) denied()
        action("files.create", it)
        if (inspect(gateway, it, false)?.isDirectory != true) unsupported()
        gateway
    }

    suspend fun visit(source: FileLocator, targetParent: FileLocator?, parentExists: Boolean) {
        val (gateway, path) = resolve(source)
        if (path != source.path) unsupported()
        if (targetParent != null) {
            if (!gateway.permissions.read) denied()
            action("files.read", source)
        }
        if (targetParent == null || move) {
            if (!gateway.permissions.delete) denied()
            action("files.delete", source)
        }
        val entry = inspect(gateway, source, false) ?: unsupported()
        validateEndpointLeafName(entry.name)
        var childTarget: FileLocator? = null
        if (destination != null && targetParent != null) {
            val output = targetParent.copy(path = joinEndpointPath(targetParent.path, entry.name, destination.pathSeparator))
            childTarget = output
            action("files.create", output)
            if (parentExists) {
                val existing = inspect(destination, output, true)
                if (existing != null) {
                    if (policy != FileConflictPolicy.Overwrite || existing.isDirectory || entry.isDirectory) unsupported()
                    action("files.overwrite", output)
                }
            } else {
                if (output in entries) unsupported()
                entries[output] = null
            }
        }
        if (entry.isDirectory) {
            for (child in gateway.list(path).getOrThrow()) {
                validateEndpointLeafName(child.name)
                if (child.endpoint != source.endpoint || child.path != joinEndpointPath(path, child.name, gateway.pathSeparator)) denied()
                visit(source.copy(path = child.path), childTarget, parentExists = false)
            }
        }
    }

    sources.forEach { visit(it, target, parentExists = true) }
    return McpTransferApproval(principal, sources.toList(), target, move, policy, entries, actions)
}
