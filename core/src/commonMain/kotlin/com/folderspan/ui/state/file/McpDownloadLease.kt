package com.folderspan.ui.state.file

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import io.ktor.http.Url
import korlibs.crypto.sha256
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@ConsistentCopyVisibility
@Serializable
data class McpDownloadLease internal constructor(
    val owner: String,
    val generation: Long,
    val leaseId: String,
    val expiresAt: Long,
    val boundOrigin: String,
    val allowOverwrite: Boolean,
) {
    internal fun belongsTo(caller: McpTokenPrincipal) =
        generation == caller.generation && owner == caller.lookupId.encodeToByteArray().sha256().hexLower
}

internal fun Url.downloadOrigin(): String {
    val name = host.lowercase().removeSurrounding("[", "]")
    val address = if (':' in name) "[$name]" else name
    return "${protocol.name}://$address:$port"
}

internal suspend fun McpTokenPrincipal.downloadPermission(
    origin: String,
    protocol: FileProtocol,
    sourceId: String,
    directory: String,
    fileName: String,
    overwrite: Boolean,
): McpAccessDecision {
    val separator = if (directory.contains('\\') && !directory.startsWith('/')) "\\" else "/"
    val file = directory.trimEnd('/', '\\') + separator + fileName
    val decisions = listOfNotNull(
        decide("downloads.create", origin),
        decide("files.create", sourceId, protocol.name, directory, descendants = true),
        decide("files.create", sourceId, protocol.name, file),
        if (overwrite) decide("files.overwrite", sourceId, protocol.name, file) else null,
    )
    return when {
        McpAccessDecision.Deny in decisions -> McpAccessDecision.Deny
        // Ask still requires the same real-path checks as Allow. Only evaluate this specific download.
        McpAccessDecision.Ask in decisions && protocol == FileProtocol.Local -> {
            val resolved = copy(policy = policy.copy(rules = policy.rules.map {
                if (it.decision == McpAccessDecision.Ask && it.action in setOf("files.create", "files.overwrite", "downloads.create"))
                    it.copy(decision = McpAccessDecision.Allow) else it
            }))
            if (resolved.downloadPermission(origin, protocol, sourceId, directory, fileName, overwrite) ==
                McpAccessDecision.Allow
            ) McpAccessDecision.Ask else McpAccessDecision.Deny
        }
        McpAccessDecision.Ask in decisions -> McpAccessDecision.Ask
        else -> McpAccessDecision.Allow
    }
}

internal suspend fun McpTokenRepository.checkDownload(
    record: UrlDownloadRecord,
    fileName: String,
) {
    val lease = record.mcpLease ?: return
    val destination = record.destination
    val folder = destination.directory
    val token = list().singleOrNull { it.lookupId.encodeToByteArray().sha256().hexLower == lease.owner }
    val caller = token?.let { current(it.lookupId, lease.generation) }
    val overwrite = destination.conflictMode == DownloadConflictMode.Overwrite
    if (caller == null || lease.expiresAt <= Clock.System.now().toEpochMilliseconds() ||
        overwrite && !lease.allowOverwrite ||
        caller.downloadPermission(lease.boundOrigin, folder.protocol, folder.protocolId, folder.path, fileName, overwrite) ==
            McpAccessDecision.Deny
    ) throw McpAutomationException("permission_denied", "download delegation expired")
}
