package com.folderspan.service.mcp.tools

import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.db.SqlDriver
import com.folderspan.db.DevicePermission
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpDeviceFacade
import com.folderspan.service.mcp.file.normalizeEndpointPath
import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import com.folderspan.service.message.DeviceMessageStatus
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessageValidationException
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DevicePermissionState
import com.folderspan.ui.state.device.DeviceRoleState
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SensitiveFileAccessPolicy
import com.folderspan.utils.SyncSnapshotChangeNotifier
import com.folderspan.utils.executeAsListAwait
import com.folderspan.utils.executeAsOneAwait
import com.folderspan.utils.isRestrictedAliasFilesystemPath
import korlibs.crypto.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

private fun unavailable(): Nothing = throw McpAutomationException("not_connected", "device is not connected")
private fun denied(): Nothing = throw McpAutomationException("permission_denied", "device operation is not authorized")
private fun invalid(): Nothing = throw McpAutomationException("invalid_argument", "invalid device operation")

internal fun resolveMcpDevice(
    devices: List<SocketDevice>, id: String, transport: DeviceTransportType, connected: Boolean,
): SocketDevice {
    val selected = devices.singleOrNull { it.id == id && it.transportType == transport } ?: unavailable()
    if (selected.connectType == ConnectType.Fail || selected.connectType == ConnectType.Rejected) unavailable()
    if (connected && (selected.connectType != ConnectType.Connect || !selected.hasActiveConnection())) unavailable()
    return selected
}

private suspend fun McpDeviceFacade.selected(args: JsonObject, connected: Boolean): SocketDevice {
    val transport = DeviceTransportType.entries.singleOrNull { it.name.lowercase() == args.string("transport") } ?: invalid()
    return resolveMcpDevice(state.snapshotSocketDevices(transport), args.requiredString("id"), transport, connected)
}

internal suspend fun McpDeviceFacade.messageTarget(args: JsonObject): DeviceMessageEndpointIdentity =
    state.resolveDeviceMessageEndpoint(selected(args, connected = true)) ?: unavailable()

internal suspend fun McpDeviceFacade.sendMessage(args: JsonObject, recipient: DeviceMessageEndpointIdentity): JsonObject {
    if (messageTarget(args) != recipient) unavailable()
    val receipt = state.sendDeviceMessage(recipient, args.requiredString("body")).getOrElse { error ->
        when {
            error is CancellationException -> throw error
            error is DeviceMessageValidationException -> invalid()
            error is DeviceMessageTransferException && error.deliveryUncertain ->
                throw McpAutomationException("uncertain", "message was not acknowledged")
            else -> throw McpAutomationException("io_error", "message delivery failed")
        }
    }
    if (receipt.peerDeviceId != recipient.peerDeviceId || receipt.status != DeviceMessageStatus.Delivered || receipt.receivedAtMillis == null) {
        throw McpAutomationException("uncertain", "message was not acknowledged")
    }
    return buildJsonObject { put("id", receipt.messageId); put("peerDeviceId", recipient.peerDeviceId); put("receivedAt", receipt.receivedAtMillis) }
}

internal fun McpToolRegistry.deviceTools(
    api: () -> McpDeviceFacade,
    access: McpDeviceAccessService?,
): List<McpRegisteredTool> {
    val device = mapOf("id" to stringSchema(1, 256), "transport" to enumSchema(DeviceTransportType.entries.map { it.name.lowercase() }))
    val mutating = device + ("requestId" to stringSchema(1, 256))
    val message = mutating + ("body" to stringSchema(1, DEVICE_MESSAGE_MAX_BODY_BYTES))
    return listOf(
        tool("folderspan_devices_get", "Get one discovered device by stable id and transport.",
            McpTokenScope.DevicesDetails, objectSchema(device, device.keys), readOnly = true) { args ->
            val facade = api()
            val peer = facade.selected(args, connected = false)
            val groups = facade.list(peer.transportType)
            json((groups.connected + groups.approvalRequired + groups.connecting + groups.discovered)
                .singleOrNull { it.id == peer.id } ?: unavailable())
        },
        tool("folderspan_devices_disconnect", "Disconnect only the specified live device transport.",
            McpTokenScope.DevicesDisconnect, objectSchema(mutating, mutating.keys), destructive = true) { args ->
            val facade = api()
            val peer = withContext(Dispatchers.Main) {
                val selected = facade.selected(args, connected = true)
                if (!facade.state.disconnectSocketDevice(selected)) unavailable()
                selected
            }
            buildJsonObject { put("id", peer.id); put("transport", peer.transportType.name.lowercase()); put("disconnected", true) }
        },
        tool("folderspan_device_message_send", "Send text to one active device session and verify its receipt.",
            McpTokenScope.DevicesMessage, objectSchema(message, message.keys)) { args ->
            val facade = api()
            facade.sendMessage(args, facade.messageTarget(args))
        },
    ) + if (access == null) emptyList() else listOf(
        tool("folderspan_device_roles_list", "Read authorized roles and path rules.",
            McpTokenScope.DevicesRoles, objectSchema(pageProperties()), readOnly = true) { args -> access.list(this, args) },
        tool("folderspan_device_permissions_manage", "Prepare a versioned role or path change for user approval.",
            McpTokenScope.DevicesPermissions, permissionSchema(), destructive = true) { args -> access.apply(this, args) },
    )
}

private val permissionOperations = listOf(
    "create_role", "update_role", "delete_role", "create_permission", "update_permission", "delete_permission",
)

private fun permissionSchema() = objectSchema(mapOf(
    "requestId" to stringSchema(1, 256),
    "operation" to enumSchema(permissionOperations),
    "id" to integerSchema(1),
    "name" to stringSchema(1, 128),
    "permissionIds" to arraySchema(integerSchema(1), 0, 200),
    "path" to stringSchema(1, 4096),
    "read" to booleanSchema(), "write" to booleanSchema(), "rename" to booleanSchema(), "remove" to booleanSchema(),
    "useAll" to booleanSchema(),
), setOf("requestId", "operation"))

data class McpDevicePlan(val summary: String, val version: String)

class McpDeviceAccessService(
    private val db: FolderSpanDatabase,
    driver: SqlDriver,
    private val roles: DeviceRoleState,
    private val permissions: DevicePermissionState,
    private val certificates: DeviceCertificateState,
) {
    private val transactions = object : SuspendingTransacterImpl(driver) {}
    private val lock = Mutex()

    internal suspend fun list(caller: McpTokenPrincipal, args: JsonObject): JsonObject {
        DatabaseReady.await()
        val page = McpPageWindow(caller, "devices.roles", args)
        val allowed = mutableListOf<JsonObject>()
        val links = db.deviceRoleDevicePermissionQueries.queryAll().executeAsListAwait()
        for (role in db.deviceRoleQueries.selectAll().executeAsListAwait()) {
            if (caller.decide("devices.roles", "role:${role.id}") != McpAccessDecision.Allow) continue
            val ids = links.filter { it.deviceRoleId == role.id }.map { it.devicePermissionId }
                .filter { caller.decide("devices.roles", "permission:$it") == McpAccessDecision.Allow }
            allowed += buildJsonObject {
                put("kind", "role"); put("id", role.id); put("name", role.name); put("permissionIds", json(ids))
            }
        }
        for (rule in db.devicePermissionQueries.select().executeAsListAwait()) {
            if (caller.decide("devices.roles", "permission:${rule.id}") != McpAccessDecision.Allow) continue
            if (rule.path != "bookmark" && rule.path != "rootPaths" &&
                caller.decide("files.list", "", "Local", rule.path) != McpAccessDecision.Allow) continue
            allowed += buildJsonObject {
                put("kind", "permission"); put("id", rule.id); put("path", rule.path); put("useAll", rule.useAll)
                put("read", rule.read); put("write", rule.write); put("rename", rule.rename); put("remove", rule.remove)
            }
        }
        return json(page.result(allowed.drop(page.offset).take(page.limit), allowed.size > page.offset + page.limit)).jsonObject
    }

    suspend fun plan(caller: McpTokenPrincipal, args: JsonObject): McpDevicePlan = lock.withLock {
        DatabaseReady.await()
        transactions.transactionWithResult { inspect(caller, args) }
    }

    suspend fun apply(caller: McpTokenPrincipal, args: JsonObject, approvedVersion: String? = null): JsonObject {
        if (approvedVersion == null) denied()
        val id = lock.withLock {
            DatabaseReady.await()
            transactions.transactionWithResult {
                val current = inspect(caller, args)
                if (current.version != approvedVersion) throw McpAutomationException("conflict", "device permissions changed")
                write(args)
            }
        }
        withContext(Dispatchers.Main) { roles.refresh(); permissions.refresh() }
        SyncSnapshotChangeNotifier.onRoleConfigurationChanged()
        return buildJsonObject { put("id", id); put("operation", args.requiredString("operation")) }
    }

    private suspend fun inspect(caller: McpTokenPrincipal, args: JsonObject): McpDevicePlan {
        val op = args.requiredString("operation")
        if (op !in permissionOperations) invalid()
        val isRole = op.endsWith("_role")
        val create = op.startsWith("create_")
        val delete = op.startsWith("delete_")
        val id = if (create) null else args.long("id") ?: invalid()
        val expectedFields = setOf("operation", "requestId") + (if (create) emptySet() else setOf("id")) + when {
            delete -> emptySet()
            isRole -> setOf("name", "permissionIds")
            else -> setOf("path", "read", "write", "remove", "rename", "useAll")
        }
        if (args.keys != expectedFields) invalid()
        suspend fun requireResource(resource: String) {
            if (caller.decide("devices.permissions", resource) == McpAccessDecision.Deny) denied()
        }
        requireResource(if (create) "create" else if (isRole) "role:$id" else "permission:$id")
        val allRoles = db.deviceRoleQueries.selectAll().executeAsListAwait()
        val allRules = db.devicePermissionQueries.select().executeAsListAwait()
        val links = db.deviceRoleDevicePermissionQueries.queryAll().executeAsListAwait()
        val affectedRoles = if (isRole) setOfNotNull(id) else links.filter { it.devicePermissionId == id }.map { it.deviceRoleId }.toSet()
        if (affectedRoles.any { it <= 2L } || !isRole && id != null && id <= 4L) denied()
        val previousIds = if (isRole) links.filter { it.deviceRoleId == id }.map { it.devicePermissionId }.toSet() else setOfNotNull(id)
        val requested = args.permissionIds()
        if (requested.size != requested.distinct().size) invalid()
        val affected = previousIds + requested
        for (role in affectedRoles) requireResource("role:$role")
        for (rule in affected) requireResource("permission:$rule")
        val oldRoles = allRoles.filter { it.id in affectedRoles }
        val oldRules = allRules.filter { it.id in affected }
        if (oldRoles.size != affectedRoles.size || oldRules.size != affected.size) invalid()
        val devices = db.deviceConnectQueries.queryAll().executeAsListAwait()
            .filter { it.roleId in affectedRoles }.map { it.id }.toSet() +
            (certificates.deviceIdsForRoles(affectedRoles) ?: denied())
        for (device in devices) requireResource("device:$device")
        if (delete && (isRole && devices.isNotEmpty() || !isRole && affectedRoles.isNotEmpty())) {
            throw McpAutomationException("conflict", "device policy is in use")
        }
        if (!delete && isRole) {
            val name = args.requiredString("name")
            if (name.any { it.isISOControl() } || name.startsWith("@")) invalid()
        }
        val paths = oldRules.map { it.path } + listOfNotNull(args.string("path"))
        for (path in paths.distinct()) {
            val separator = PathUtils.getPathSeparator()
            if (path != normalizeEndpointPath(path, separator) || isRestrictedAliasFilesystemPath(path, separator) ||
                SensitiveFileAccessPolicy.classify(path).isProtected || path.any { it.isISOControl() }) denied()
            if (caller.decide("files.list", "", "Local", path) != McpAccessDecision.Allow) denied()
            if (PathUtils.resolveCanonicalPath(FileAccessPermission.Allowed, path) != path) denied()
        }
        val summary = buildString {
            append(op).append(" · ").append(id ?: "+")
            for (role in oldRoles) append("\n").append(role.id).append(" · ").append(role.name)
            for (rule in oldRules) append("\n").append(rule.summary())
            append("\n→ ").append(JsonObject(args - "requestId"))
            if (devices.isNotEmpty()) append("\n").append(devices.sorted().joinToString())
        }
        val digest = (caller.lookupId + ":" + caller.generation + ":" + summary + ":" + links.filter { it.deviceRoleId in affectedRoles })
            .encodeToByteArray().sha256().hexLower
        return McpDevicePlan(summary, digest)
    }

    private suspend fun write(args: JsonObject): Long {
        val op = args.requiredString("operation")
        val id = args.long("id")
        if (op.endsWith("_role")) {
            val roles = db.deviceRoleQueries
            val links = db.deviceRoleDevicePermissionQueries
            if (op == "delete_role") {
                links.deleteByRoleId(requireNotNull(id)).await()
                roles.deleteRoleById(id).await()
                return id
            }
            val name = args.requiredString("name")
            val roleId = if (id == null) {
                roles.insert(name, null, 0).await()
                roles.lastInsertRowId().executeAsOneAwait()
            } else {
                val role = roles.selectById(id).executeAsOneAwait()
                roles.updateRoleById(name, role.comment, id).await()
                links.deleteByRoleId(id).await()
                id
            }
            args.permissionIds().forEach { links.insert(roleId, it).await() }
            return roleId
        }
        val rules = db.devicePermissionQueries
        if (op == "delete_permission") {
            rules.deleteById(requireNotNull(id)).await()
            return id
        }
        val path = args.requiredString("path")
        val ruleId = id ?: run {
            rules.insert(path, null).await()
            rules.lastInsertRowId().executeAsOneAwait()
        }
        val rule = rules.selectById(ruleId).executeAsOneAwait()
        rules.updateById(path, checkNotNull(args.boolean("useAll")), checkNotNull(args.boolean("read")),
            checkNotNull(args.boolean("write")), checkNotNull(args.boolean("remove")), checkNotNull(args.boolean("rename")),
            rule.sortOrder, rule.comment, ruleId).await()
        return ruleId
    }
}

private fun JsonObject.permissionIds() = (this["permissionIds"] as? JsonArray).orEmpty().map { it.jsonPrimitive.long }
private fun DevicePermission.summary() =
    "$id · $path · read=$read write=$write remove=$remove rename=$rename useAll=$useAll"
