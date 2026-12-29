package com.folderspan.service.mcp.tools

import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkDriveExtras
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.network.NetworkEntry
import com.folderspan.data.main.network.NetworkProtocol
import com.folderspan.data.main.network.NetworkShare
import com.folderspan.data.main.network.SmbDriveExtras
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpAutomationFacade
import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.syncDecision
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.parseNetworkAddress
import com.folderspan.utils.parseSmbAddress
import com.folderspan.utils.parseWebDavBaseUrl
import korlibs.crypto.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private fun invalidNetwork(): Nothing = throw McpAutomationException("invalid_argument", "invalid network input")

private fun safeHost(host: String): String {
    if (host.any { it in "@?#" || it.isISOControl() || it.isWhitespace() }) invalidNetwork()
    return host
}

internal fun networkCandidate(args: JsonObject, reference: Network? = null): Network {
    val name = args.string("name")?.trim() ?: reference?.name ?: invalidNetwork()
    if (name.isBlank()) invalidNetwork()
    val pinned = args.boolean("pinned") ?: reference?.pinned ?: false
    if (reference != null) {
        if ("host" in args || "protocol" in args) invalidNetwork()
        return if (reference is NetworkShare) NetworkShare(name, reference.host, reference.password,
            pathSeparator = reference.pathSeparator, username = reference.username, pinned = pinned)
        else Network(name, reference.pathSeparator, reference.protocol, reference.host,
            reference.username, reference.password, pinned, reference.extras)
    }
    val host = safeHost(args.requiredString("host"))
    val protocol = args.requiredString("protocol")
    var extras = NetworkDriveExtras()
    val normalized = when (protocol) {
        "FTP" -> parseNetworkAddress(host, 21)?.normalizedHost
        "SFTP" -> parseNetworkAddress(host, 22)?.normalizedHost
        "SMB" -> parseSmbAddress(host, 445)?.let {
            if (it.shareName.isBlank()) invalidNetwork()
            extras = NetworkDriveExtras(smb = SmbDriveExtras(share = it.shareName))
            it.normalizedHost
        }
        "WebDav", "HttpDirectory" -> parseWebDavBaseUrl(host)?.normalizedBaseUrl
        else -> invalidNetwork()
    } ?: invalidNetwork()
    return Network(name, if (protocol == "SMB") "\\" else "/", protocol, normalized, "", "", pinned, extras)
}

private fun NetworkEntry.version() =
    json(listOf(id.toString(), network.protocolId, network.name, network.pinned.toString(), isPersisted.toString()))
        .toString().encodeToByteArray().sha256().hexLower

private fun NetworkEntry.details(connected: Boolean, affected: Int = 0) = buildJsonObject {
    put("id", id)
    put("name", network.name)
    put("protocol", network.protocol)
    put("pinned", network.pinned)
    put("connected", connected)
    put("persisted", isPersisted)
    put("version", version())
    put("affectedSyncTasks", affected)
}

internal suspend fun McpAutomationFacade.networkEntry(id: Long): NetworkEntry {
    if (!network.state.loadPersisted()) throw McpAutomationException("io_error", "network locations unavailable")
    return network.state.snapshotEntries().singleOrNull { it.id == id } ?: throw NoSuchElementException()
}

internal suspend fun McpTokenPrincipal.checkNetworkReference(referenceId: Long) {
    val ref = referenceId.toString()
    if (decide("networks.details", ref) != McpAccessDecision.Allow ||
        decide("networks.manage", ref) != McpAccessDecision.Allow
    ) throw McpAutomationException("permission_denied", "reference is not authorized")
}

internal suspend fun McpTokenPrincipal.checkNetwork(action: String, args: JsonObject) {
    args.long("referenceId")?.let { checkNetworkReference(it) }
    val subject = if ("id" in args) args.requiredLong("id").toString() else "create"
    when (action) {
        "networks_get" -> requireAccess("networks.details", subject)
        "networks_test" -> requireAccess("networks.test", subject)
        else -> requireAccess("networks.manage", subject)
    }
}

internal class McpNetworkDependencyImpact(val visibleCount: Int) : Exception()

private suspend fun McpAutomationFacade.affectedTasks(caller: McpTokenPrincipal, entry: NetworkEntry): Int {
    val ref = entry.network.protocolId
    return sync.state.snapshotTasks().count { task ->
        val affected = task.sourceType == SyncEndpointType.Network && task.sourceRef == ref ||
            task.targetType == SyncEndpointType.Network && task.targetRef == ref ||
            task.selectedSources.any { it.protocol == FileProtocol.Network && it.protocolId == ref } ||
            task.destinations.any { it.type == SyncEndpointType.Network && it.ref == ref }
        affected && (caller.syncDecision("sync.list", task) == McpAccessDecision.Allow ||
            caller.syncDecision("sync.details", task) == McpAccessDecision.Allow)
    }
}

internal suspend fun McpAutomationFacade.networkChange(
    action: String, args: JsonObject, caller: McpTokenPrincipal,
): Pair<NetworkEntry, Int> {
    val entry = networkEntry(args.requiredLong("id"))
    if (entry.version() != args.requiredString("expectedVersion")) {
        throw McpAutomationException("conflict", "network entry changed")
    }
    val affected = affectedTasks(caller, entry)
    if (action == "networks_update" && ("protocol" in args || "host" in args)) {
        throw McpAutomationException("invalid_state", "new_host_requires_new_connection", McpNetworkDependencyImpact(affected))
    }
    return entry to affected
}

internal fun McpToolRegistry.networkTools(api: () -> McpAutomationFacade): List<McpRegisteredTool> {
    val id = mapOf("id" to integerSchema())
    val request = mapOf("requestId" to stringSchema(1, 256))
    val identity = id + request + ("expectedVersion" to stringSchema(1, 128))
    val descriptive = mapOf("name" to stringSchema(1, 256), "pinned" to booleanSchema())
    val protocol = mapOf("host" to stringSchema(1, 2048), "protocol" to enumSchema(NetworkProtocol.entries.map { it.name }))
    val create = request + descriptive + protocol + mapOf("referenceId" to integerSchema(), "persist" to booleanSchema())
    return listOf(
        tool("folderspan_networks_get", "Read a configured location by stable id, without credentials.",
            McpTokenScope.NetworksDetails, objectSchema(id, id.keys), readOnly = true) { args ->
            val entry = api().networkEntry(args.requiredLong("id"))
            entry.details(entry.id in api().network.state.snapshotConnectedEntryIds(), api().affectedTasks(this, entry))
        },
        tool("folderspan_networks_test", "Probe an authorized configured location without saving or mounting it.",
            McpTokenScope.NetworksTest, objectSchema(id, id.keys), readOnly = true) { args ->
            val entry = api().networkEntry(args.requiredLong("id"))
            if (!SettingsUtils.ensureSoftwareConsent()) throw McpAutomationException("permission_denied", "consent required")
            try {
                entry.network.getList(entry.network.pathSeparator).getOrThrow()
                buildJsonObject {
                    put("id", entry.id)
                    put("reachable", true)
                    put("read", entry.network.menuPermission.read)
                    put("write", entry.network.menuPermission.write)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw McpAutomationException("not_connected", "connection failed")
            }
        },
        tool("folderspan_networks_create", "Create an unmounted location or use an authorized connection reference. Do not send credentials.",
            McpTokenScope.NetworksManage, objectSchema(create, setOf("name", "requestId"))) { args ->
            val state = api().network.state
            val reference = args.long("referenceId")?.let { api().networkEntry(it) }
            if (reference?.isPersisted == false && args.boolean("persist") == true) invalidNetwork()
            val candidate = networkCandidate(args, reference?.network)
            if (!state.loadPersisted()) throw McpAutomationException("io_error", "network locations unavailable")
            if (state.snapshotEntries().any { it.network.name == candidate.name }) {
                throw McpAutomationException("conflict", "choose a unique name")
            }
            state.addNetworkEntry(candidate, args.boolean("persist") == true).details(false)
        },
        tool("folderspan_networks_update", "Edit name or pin state. Changing hosts requires a new trusted connection.",
            McpTokenScope.NetworksManage, objectSchema(identity + descriptive + protocol, identity.keys), destructive = true) { args ->
            val (entry, affected) = api().networkChange("networks_update", args, this)
            if ("name" !in args && "pinned" !in args) invalidNetwork()
            val state = api().network.state
            val candidate = networkCandidate(args, entry.network)
            if (state.snapshotEntries().any { it.id != entry.id && it.network.name == candidate.name }) {
                throw McpAutomationException("conflict", "choose a unique name")
            }
            state.updateEntry(entry, candidate)
            api().networkEntry(entry.id).details(entry.id in state.snapshotConnectedEntryIds(), affected)
        },
        tool("folderspan_networks_disconnect", "Disconnect a location without deleting its configuration.",
            McpTokenScope.NetworksManage, objectSchema(identity, identity.keys), destructive = true) { args ->
            val (entry, affected) = api().networkChange("networks_disconnect", args, this)
            if (!entry.network.disconnect()) throw McpAutomationException("io_error", "disconnect failed")
            api().network.state.connectedEntries.removeAll { it.id == entry.id }
            buildJsonObject { put("id", entry.id); put("affectedSyncTasks", affected); put("connected", false) }
        },
        tool("folderspan_networks_delete", "Delete a configured location without deleting its remote files.",
            McpTokenScope.NetworksManage, objectSchema(identity, identity.keys), destructive = true) { args ->
            val (entry, affected) = api().networkChange("networks_delete", args, this)
            api().network.state.removeEntry(entry)
            buildJsonObject { put("id", entry.id); put("affectedSyncTasks", affected); put("deleted", true) }
        },
    )
}
