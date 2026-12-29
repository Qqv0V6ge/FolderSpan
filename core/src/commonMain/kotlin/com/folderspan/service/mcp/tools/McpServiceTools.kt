package com.folderspan.service.mcp.tools

import com.folderspan.service.http.server.ManagedShareListener
import com.folderspan.service.http.server.ShareListenerState
import com.folderspan.service.http.server.isPortInUseFailure
import com.folderspan.service.http.server.managedDeviceListener
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.http.McpHttpServiceStatus
import com.folderspan.service.mcp.http.isLoopbackHost
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.settings.SettingsState
import korlibs.crypto.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.time.Clock
import strings.AppStrings

private const val Device = "device"
private const val Link = "link-share"
private const val Mcp = "mcp"
private val ids = listOf(Device, Link, Mcp)
private val actions = listOf("start", "stop", "restart", "configure")

private fun serviceFailure(code: String): Nothing = throw McpAutomationException(code, "service control failed")

private data class ServiceView(
    val id: String,
    val state: ShareListenerState,
    val configuredPort: Int?,
    val sessionIds: List<String> = emptyList(),
    val scope: String = "lan",
    val uncertain: Boolean = false,
    val resources: String = "",
) {
    val version = listOf(id, state, configuredPort, sessionIds, scope, resources)
        .joinToString("\n").encodeToByteArray().sha256().hexLower

    fun result() = buildJsonObject {
        put("id", id)
        put("running", state.port != null)
        put("port", JsonPrimitive(state.port))
        put("configuredPort", JsonPrimitive(configuredPort))
        put("scope", scope)
        put("version", version)
        put("readOnly", id == Mcp)
        if (id == Link) put("sharedWith", "quick-share")
        if (id != Mcp) {
            put("activeRequests", state.activeRequests)
            put("activeSessions", sessionIds.size)
            put("impactKnown", !uncertain)
            if (uncertain) put("reason", "host_delivery_unverified")
        }
        state.error?.let { put("error", it) }
    }
}

class McpServiceAccess internal constructor(
    private val settings: SettingsState,
    private val shares: FileShareState,
    private val device: ManagedShareListener,
    private val link: ManagedShareListener,
    private val mcpStatus: () -> McpHttpServiceStatus,
) {
    companion object {
        val readResources = ids
        val controlResources = listOf(Device, Link).flatMap { id -> actions.map { "$id.$it" } }
    }

    constructor(settings: SettingsState, shares: FileShareState, mcpStatus: () -> McpHttpServiceStatus) :
        this(settings, shares, managedDeviceListener, shares.httpServer as ManagedShareListener, mcpStatus)

    private fun listener(id: String) = when (id) {
        Device -> device
        Link -> link
        Mcp -> serviceFailure("permission_denied")
        else -> serviceFailure("invalid_argument")
    }

    private fun view(id: String, state: ShareListenerState): ServiceView {
        if (id == Device) return ServiceView(id, state, settings.fileSharePort.value)
        val now = Clock.System.now().toEpochMilliseconds()
        val sessions = if (state.port == null) emptyList() else shares.linkShareSessions.values.toList()
            .filter { it.expiresAtMillis > now }.map { it.token }.sorted()
        return ServiceView(
            id, state, settings.easyFileSharePort.value, sessions,
            uncertain = state.unverifiedHostTransfer,
            resources = shares.files.toList().joinToString("\n") {
                listOf(it.protocol.name, it.protocolId, it.path, it.size, it.updatedDate).joinToString("\u0000")
            }.encodeToByteArray().sha256().hexLower,
        )
    }

    internal suspend fun describe(id: String): JsonObject {
        if (id != Mcp) return view(id, listener(id).state()).result()
        val status = mcpStatus()
        val state = ShareListenerState(status.port.takeIf { status.running }, 0L, 0,
            if (status.errorCode == null) null else "unavailable")
        return ServiceView(Mcp, state, status.port,
            scope = if (status.endpoints.any { !isLoopbackHost(it.host) }) "lan" else "loopback").result()
    }

    private fun validate(args: JsonObject, state: ShareListenerState): ServiceView {
        val id = args.requiredString("id")
        val action = args.requiredString("action")
        val current = view(id, state)
        if (args.requiredString("expectedVersion") != current.version) serviceFailure("conflict")
        if (action !in actions || ("port" in args) != (action == "configure")) serviceFailure("invalid_argument")
        if (action == "start" && state.port != null ||
            (action == "stop" || action == "restart") && state.port == null) serviceFailure("invalid_state")
        if (current.uncertain) serviceFailure("unsupported")
        if (action == "start" && id == Device && !settings.fileShareEnabled.value) serviceFailure("invalid_state")
        if (action == "start" && id == Link && shares.files.isEmpty()) serviceFailure("invalid_state")
        if (action == "start" || action == "configure") {
            val port = if (action == "configure") args.port() else current.configuredPort
            val other = if (id == Device) settings.easyFileSharePort.value else settings.fileSharePort.value
            if (port == other || port == mcpStatus().port) serviceFailure("conflict")
        }
        return current
    }

    suspend fun authorize(caller: McpTokenPrincipal, args: JsonObject, approved: Boolean = false) {
        val id = args.requiredString("id")
        val action = args.requiredString("action")
        val read = caller.decide("services.read", id)
        val control = caller.decide("services.control", "$id.$action")
        if (id == Mcp || read != McpAccessDecision.Allow || control == McpAccessDecision.Deny) serviceFailure("permission_denied")
        val current = validate(args, listener(id).state())
        if (!approved && (control == McpAccessDecision.Ask || current.sessionIds.isNotEmpty() ||
                current.state.activeRequests > 0 || id == Link && (action == "start" || action == "restart"))) {
            serviceFailure("approval_required")
        }
    }

    suspend fun approvalSummary(args: JsonObject): String {
        val id = args.requiredString("id")
        val current = validate(args, listener(id).state())
        return buildString {
            append("$id · ${args.requiredString("action")}\n")
            append("${AppStrings.ui_mcp_approval_port} · ${current.state.port ?: current.configuredPort}")
            if (args.contains("port")) append(" → ${args.port()}")
            append("\n${AppStrings.ui_mcp_approval_sessions} · ${current.sessionIds.size}")
            append("\n${AppStrings.ui_mcp_approval_transfers} · ${current.state.activeRequests}")
            if (id == Link) append("\n${AppStrings.ui_mcp_approval_shared} · ${shares.files.size}")
        }
    }

    internal suspend fun control(args: JsonObject): JsonObject {
        val id = args.requiredString("id")
        val action = args.requiredString("action")
        val service = listener(id)
        val initial = validate(args, service.state())
        val port = if (action == "configure") args.port() else initial.configuredPort
        try {
            service.change(action, port, { validate(args, it) }) { next ->
                if (id == Device) settings.setFileSharePort(next) else settings.setEasyFileSharePort(next)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: McpAutomationException) {
            throw error
        } catch (error: Exception) {
            serviceFailure(if (error.isPortInUseFailure() || action == "configure") "conflict" else "io_error")
        }
        return describe(id)
    }

    private fun JsonObject.port(): Int {
        val port = get("port") as? JsonPrimitive ?: serviceFailure("invalid_argument")
        if (port.isString) serviceFailure("invalid_argument")
        return port.intOrNull?.takeIf { it in 1024..65535 } ?: serviceFailure("invalid_argument")
    }
}

internal fun McpToolRegistry.serviceTools(access: McpServiceAccess): List<McpRegisteredTool> = listOf(
    tool("folderspan_services_list", "List authorized listeners. Link and quick sharing share one listener.",
        McpTokenScope.ServicesRead, objectSchema(pageProperties()), readOnly = true) { args ->
        val page = McpPageWindow(this, "services.read", args)
        val rows = ids.filter { decide("services.read", it) == McpAccessDecision.Allow }.drop(page.offset)
        json(page.result(rows.take(page.limit).map { access.describe(it) }, rows.size > page.limit))
    },
    tool("folderspan_services_get", "Read actual listener status and version.",
        McpTokenScope.ServicesRead, objectSchema(mapOf("id" to enumSchema(ids)), setOf("id")), readOnly = true) {
        access.describe(it.requiredString("id"))
    },
    tool("folderspan_services_control", "Start, stop, restart or configure one listener. Only configure accepts a port.",
        McpTokenScope.ServicesControl,
        objectSchema(mapOf(
            "id" to enumSchema(listOf(Device, Link)),
            "action" to enumSchema(actions),
            "port" to integerSchema(1024, 65535),
            "requestId" to stringSchema(1, 256),
            "expectedVersion" to stringSchema(1, 64),
        ), setOf("id", "action", "requestId", "expectedVersion")),
        destructive = true, extraScopes = setOf(McpTokenScope.ServicesRead),
    ) { args -> access.control(args) },
)
