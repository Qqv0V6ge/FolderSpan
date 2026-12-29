package com.folderspan.service.mcp.file

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.utils.FileSensitivity

class McpTransferGrant private constructor(
    val principal: McpTokenPrincipal,
    private val current: suspend () -> McpTokenPrincipal?,
    internal val approval: McpTransferApproval?,
) {
    constructor(principal: McpTokenPrincipal, current: suspend () -> McpTokenPrincipal?) : this(principal, current, null)

    internal fun approved(plan: McpTransferApproval) = McpTransferGrant(principal, current, plan)

    internal suspend fun check(action: String, locator: FileLocator) {
        val effective = current()
        if (effective == null || effective.lookupId != principal.lookupId || effective.generation != principal.generation ||
            effective.policy != principal.policy || effective.scopes != principal.scopes
        ) deny()
        if (approval != null && !approval.covers(action, locator)) deny()
        val endpoint = locator.endpoint
        when (effective.decide(action, endpoint.sourceId, endpoint.protocol.name, locator.path)) {
            McpAccessDecision.Allow -> Unit
            McpAccessDecision.Ask -> if (approval == null) {
                throw McpAutomationException("approval_required", "transfer needs approval")
            }
            McpAccessDecision.Deny -> deny()
        }
    }

    internal suspend fun preflight(sources: List<FileLocator>, target: FileLocator?, delete: Boolean) {
        require(sources.isNotEmpty()) { "sources must not be empty" }
        for (source in sources) {
            if (target != null) check("files.read", source)
            if (delete) check("files.delete", source)
        }
        if (target != null) check("files.create", target)
    }

    internal fun verify(locator: FileLocator, entry: FileEndpointEntry, deleting: Boolean = false) {
        approval?.verify(locator, entry, deleting)
        if (entry.path != locator.path || entry.endpoint != locator.endpoint || !entry.isSymbolicLinkKnown ||
            entry.isSymbolicLink || entry.sensitivity != FileSensitivity.None
        ) deny()
    }

    private fun deny(): Nothing = throw McpAutomationException("permission_denied", "transfer is not authorized")
}
