package com.folderspan.service.mcp.tools

import com.folderspan.data.file.ShareHistoryStore
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.LinkShareDeviceAccess
import korlibs.crypto.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

private fun deniedShare(): Nothing = throw McpAutomationException("permission_denied", "share not authorized")

private data class ShareView(
    val id: String,
    val device: String?,
    val access: LinkShareDeviceAccess,
    val expires: Long?,
    val pending: Boolean,
    val authorizedOnly: Boolean = false,
) {
    val version: String get() = buildString {
        append(id).append(device).append(expires).append(pending).append(authorizedOnly)
        append(access.allowHidden).append(access.allowUpload)
        access.files.forEach { append(it.protocol).append(it.protocolId).append(it.path).append(it.updatedDate).append(it.size) }
    }.encodeToByteArray().sha256().hexLower

    fun describe() = buildJsonObject {
        put("id", id)
        put("kind", if (id.startsWith("device:")) "device" else "link")
        put("fileCount", access.files.size)
        put("allowHidden", access.allowHidden)
        put("allowUpload", access.allowUpload)
        put("version", version)
        put("status", when { pending -> "waiting"; authorizedOnly -> "authorized"; else -> "active" })
        device?.let { put("recipient", it) }
        expires?.let { put("expiresAt", it) }
    }
}

class McpShareAccess(private val state: FileShareState, private val history: ShareHistoryStore) {
    private fun active(): List<ShareView> {
        val now = Clock.System.now().toEpochMilliseconds()
        return buildList {
            for (ticket in state.linkShareTickets.values.toList()) {
                val id = ticket.access.managementId ?: continue
                if (ticket.expiresAtMillis > now) add(ShareView(id, null, ticket.access, ticket.expiresAtMillis, true))
            }
            for (session in state.linkShareSessions.values.toList()) {
                val id = session.access.managementId ?: continue
                if (session.expiresAtMillis > now) add(ShareView(id, session.clientId, session.access, session.expiresAtMillis, false))
            }
            // An approved client may open another session even after the previous token expires.
            for ((device, access) in state.authorizedLinkShareDevices.toMap()) {
                val id = access.managementId ?: continue
                if (access.validUntil == null || access.validUntil > now) {
                    add(ShareView(id, device.id, access, access.validUntil, pending = false, authorizedOnly = true))
                }
            }
            for ((recipient, values) in state.shareToDevices.toMap()) {
                add(ShareView("device:$recipient", recipient, LinkShareDeviceAccess(values.first, false, values.second), null, false))
            }
        }.distinctBy { it.id }.sortedBy { it.id }
    }

    private fun current(id: String) = active().singleOrNull { it.id == id } ?: throw NoSuchElementException()

    internal suspend fun list(caller: McpTokenPrincipal, args: JsonObject, past: Boolean): JsonObject {
        val action = if (past) "shares.history" else "shares.read"
        val page = McpPageWindow(caller, action, args)
        val items = if (past) {
            withContext(Dispatchers.Default) { history.query() }.filter {
                caller.decide(action, it.id.toString()) == McpAccessDecision.Allow
            }.map { row -> buildJsonObject {
                put("id", row.id)
                put("outgoing", row.isOutgoing)
                put("timestamp", row.timestamp)
                put("status", row.status.name)
                put("bytes", row.fileSize)
            } }
        } else active().filter { caller.decide(action, it.id) == McpAccessDecision.Allow }.map { it.describe() }
        val rows = items.drop(page.offset).take(page.limit + 1)
        return json(page.result(rows.take(page.limit), rows.size > page.limit)).let { it as JsonObject }
    }

    internal fun describe(id: String) = current(id).describe()

    internal suspend fun authorize(caller: McpTokenPrincipal, args: JsonObject) {
        val id = args.requiredString("id")
        if (caller.decide("shares.read", id) != McpAccessDecision.Allow) deniedShare()
        val change = caller.decide("shares.manage", id)
        if (change == McpAccessDecision.Deny) deniedShare()
        val view = current(id)
        if (view.version != args.requiredString("expectedVersion")) throw McpAutomationException("conflict", "share changed")
        val deadline = args.long("expiresAt")
        val deviceShare = id.startsWith("device:")
        if (deviceShare && (deadline != null || "allowUpload" in args)) {
            throw McpAutomationException("unsupported", "not a link")
        }
        if (deadline != null && (view.expires != null && deadline > view.expires || deadline <= Clock.System.now().toEpochMilliseconds())) {
            throw McpAutomationException("invalid_argument", "only shortening an active link is allowed")
        }
        val enableUpload = args.boolean("allowUpload") == true
        val enableHidden = args.boolean("allowHidden") == true && !view.access.allowHidden
        if (enableUpload && (!state.allowUpload.value || McpTokenScope.FilesWrite !in caller.scopes)) deniedShare()
        if (enableUpload || enableHidden) {
            val recipient = if (deviceShare) checkNotNull(view.device) else "link"
            if (view.access.files.isEmpty()) deniedShare()
            for (file in view.access.files) {
                suspend fun allowed(action: String) = caller.decide(
                    action, file.protocolId, file.protocol.name, file.path, recipient, descendants = file.isDirectory,
                ) == McpAccessDecision.Allow
                if (!allowed("files.share") || enableHidden && !allowed("files.read") ||
                    enableUpload && !allowed("files.upload")
                ) deniedShare()
            }
        }
        change.requireAccess()
    }

    internal fun change(args: JsonObject, stop: Boolean): JsonObject {
        val id = args.requiredString("id")
        val before = current(id)
        if (before.version != args.requiredString("expectedVersion")) throw McpAutomationException("conflict", "share changed")
        if (stop) {
            if (id.startsWith("device:")) state.clearShareToDevice(checkNotNull(before.device))
            else {
                state.linkShareTickets.entries.removeAll { it.value.access.managementId == id }
                state.linkShareSessions.entries.removeAll { it.value.access.managementId == id }
                state.authorizedLinkShareDevices.entries.filter { it.value.managementId == id }
                    .map { it.key.id }.forEach { state.removeAuthorizedLinkShareDevice(it, revokeExistingSessions = false) }
            }
            if (active().any { it.id == id }) throw McpAutomationException("conflict", "share changed")
            return buildJsonObject { put("id", id); put("status", "stopped") }
        }
        val until = args.long("expiresAt")
        val upload = args.boolean("allowUpload")
        val hidden = args.boolean("allowHidden")
        if (until == null && upload == null && hidden == null) throw McpAutomationException("invalid_argument", "no change requested")
        if (upload == true && !state.allowUpload.value) deniedShare()
        if (id.startsWith("device:")) {
            val recipient = checkNotNull(before.device)
            val current = state.shareToDevices[recipient] ?: throw NoSuchElementException()
            state.shareToDevices[recipient] = current.copy(first = checkNotNull(hidden))
            return describe(id)
        }
        fun LinkShareDeviceAccess.updated() = copy(
            allowHidden = hidden ?: allowHidden,
            allowUpload = upload ?: allowUpload,
            validUntil = if (until == null) validUntil else minOf(validUntil ?: Long.MAX_VALUE, until),
        )
        state.linkShareTickets.toMap().forEach { (key, ticket) ->
            if (ticket.access.managementId == id) state.linkShareTickets[key] =
                ticket.copy(access = ticket.access.updated(), expiresAtMillis = until ?: ticket.expiresAtMillis)
        }
        state.linkShareSessions.toMap().forEach { (key, session) ->
            if (session.access.managementId == id) state.linkShareSessions[key] =
                session.copy(access = session.access.updated(), expiresAtMillis = minOf(until ?: Long.MAX_VALUE, session.expiresAtMillis))
        }
        state.authorizedLinkShareDevices.toMap().forEach { (device, access) ->
            if (access.managementId == id) state.authorizedLinkShareDevices[device] = access.updated()
        }
        return describe(id)
    }
}

internal fun McpToolRegistry.shareTools(access: McpShareAccess): List<McpRegisteredTool> {
    val id = mapOf("id" to stringSchema(1, 256))
    val mutation = id + mapOf("requestId" to stringSchema(1, 256), "expectedVersion" to stringSchema(64, 64))
    return listOf(
        tool("folderspan_shares_list", "List visible active share IDs, without bearer links.",
            McpTokenScope.SharesRead, objectSchema(pageProperties()), readOnly = true) { access.list(this, it, false) },
        tool("folderspan_shares_get", "Check one current share and its version.",
            McpTokenScope.SharesRead, objectSchema(id, id.keys), readOnly = true) { access.describe(it.requiredString("id")) },
        tool("folderspan_shares_history", "List redacted share history.",
            McpTokenScope.SharesHistory, objectSchema(pageProperties()), readOnly = true) { access.list(this, it, true) },
        tool("folderspan_shares_stop", "Revoke this link or device share without stopping other listeners.",
            McpTokenScope.SharesManage, objectSchema(mutation, mutation.keys), destructive = true,
            extraScopes = setOf(McpTokenScope.SharesRead)) { access.change(it, true) },
        tool("folderspan_shares_update", "Restrict expiry, change link uploads or manage hidden file visibility.",
            McpTokenScope.SharesManage, objectSchema(mutation + mapOf(
                "expiresAt" to integerSchema(1), "allowUpload" to booleanSchema(), "allowHidden" to booleanSchema(),
            ), mutation.keys), destructive = true, extraScopes = setOf(McpTokenScope.SharesRead)) { access.change(it, false) },
    )
}
