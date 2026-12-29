package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// The session identity is local to the account module. No access token enters a plan.
class McpAccountOwner(val id: String, val session: Any, val hint: String)
data class McpBoundDevice(val id: String, val type: String, val current: Boolean)

interface McpAccountHost {
    fun current(): McpAccountOwner?
    suspend fun membership(owner: McpAccountOwner): String
    suspend fun devices(owner: McpAccountOwner): List<McpBoundDevice>
    suspend fun remove(owner: McpAccountOwner, device: McpBoundDevice)
}

internal class McpDeviceRemoval(val owner: McpAccountOwner, val device: McpBoundDevice) {
    val summary: String get() = "${owner.hint} · ${owner.id} → ${device.type} · ${device.id}"
}

private fun unavailable(): Nothing = throw McpAutomationException("permission_denied", "account is unavailable")

private fun McpAccountHost.requireCurrent(owner: McpAccountOwner) {
    val actual = current() ?: unavailable()
    if (actual.id != owner.id || actual.session !== owner.session) unavailable()
}

private suspend fun McpAccountHost.authorizedOwner(caller: McpTokenPrincipal, args: JsonObject): McpAccountOwner {
    val id = args.requiredString("account")
    if (caller.decide("account.devices.read", id) != McpAccessDecision.Allow) unavailable()
    return current()?.takeIf { it.id == id } ?: unavailable()
}

internal suspend fun McpAccountHost.prepareRemoval(caller: McpTokenPrincipal, args: JsonObject): McpDeviceRemoval {
    val owner = authorizedOwner(caller, args)
    val id = args.requiredString("id")
    if (caller.decide("account.devices.manage", id) == McpAccessDecision.Deny) unavailable()
    val device = devices(owner).singleOrNull { it.id == id && !it.current } ?: unavailable()
    requireCurrent(owner)
    return McpDeviceRemoval(owner, device)
}

internal suspend fun McpAccountHost.confirmRemoval(caller: McpTokenPrincipal, args: JsonObject, plan: McpDeviceRemoval) {
    requireCurrent(plan.owner)
    val current = prepareRemoval(caller, args)
    if (current.device != plan.device || current.owner.session !== plan.owner.session) unavailable()
    remove(plan.owner, plan.device)
}

internal fun McpToolRegistry.accountTools(host: McpAccountHost): List<McpRegisteredTool> {
    val account = mapOf("account" to stringSchema(1, 128))
    val change = account + mapOf("id" to stringSchema(1, 128), "requestId" to stringSchema(1, 256),
        "action" to enumSchema(listOf("remove")))
    return listOf(
        tool("folderspan_account_get", "Read login state, masked profile and membership. Never initiates login.",
            McpTokenScope.AccountRead, emptySchema(), readOnly = true) {
            requireAccess("account.read", "current")
            val owner = host.current()
            if (owner == null) return@tool buildJsonObject {
                put("signedIn", false)
                put("nextAction", "sign_in_in_app")
            }
            val tier = host.membership(owner)
            host.requireCurrent(owner)
            buildJsonObject {
                put("signedIn", true)
                put("account", owner.id)
                put("profile", owner.hint)
                put("membership", tier)
            }
        },
        tool("folderspan_account_devices_list", "List opaque device identifiers for the specified signed-in account.",
            McpTokenScope.AccountDevicesRead, objectSchema(account + pageProperties(), account.keys), readOnly = true) { args ->
            val owner = host.authorizedOwner(this, args)
            val page = McpPageWindow(this, "account.devices.read", args)
            val items = host.devices(owner)
            host.requireCurrent(owner)
            val rows = items.drop(page.offset).take(page.limit + 1)
            json(page.result(rows.take(page.limit).map { device ->
                buildJsonObject {
                    put("id", device.id)
                    put("type", device.type)
                    put("current", device.current)
                }
            }, rows.size > page.limit))
        },
        tool("folderspan_account_devices_manage", "Request removal of one other login device. Requires in-app confirmation.",
            McpTokenScope.AccountDevicesManage, objectSchema(change, change.keys),
            extraScopes = setOf(McpTokenScope.AccountDevicesRead), destructive = true) {
            throw McpAutomationException("approval_required", "device removal requires confirmation")
        },
    )
}
