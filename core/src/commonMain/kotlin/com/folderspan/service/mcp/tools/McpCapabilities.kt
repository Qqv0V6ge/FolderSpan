package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpActions
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

internal fun McpRegisteredTool.actions(): Set<String> = when (val name = definition.name.removePrefix("folderspan_")) {
    "capabilities_list", "operations_list", "operations_get" -> emptySet()
    "settings_get", "settings_list" -> setOf("settings.read")
    "settings_update" -> setOf("settings.read", "settings.write")
    "services_list", "services_get" -> setOf("services.read")
    "services_control" -> setOf("services.read", "services.control")
    "archives_create", "archives_extract" -> setOf("files.archive", "files.list", "files.read", "files.create")
    "sync_get" -> setOf("sync.details")
    "sync_runs_list", "sync_runs_get" -> setOf("sync.history")
    "sync_create", "sync_update", "sync_control" -> setOf("sync.manage")
    "sync_retry" -> setOf("sync.retry", "sync.run")
    "shares_list", "shares_get" -> setOf("shares.read")
    "shares_update", "shares_stop" -> setOf("shares.manage", "shares.read")
    "plugins_get", "plugins_list" -> setOf("plugins.read")
    "plugins_invoke" -> setOf("plugins.invoke", "files.read")
    "account_get" -> setOf("account.read")
    "account_devices_list" -> setOf("account.devices.read")
    "account_devices_manage" -> setOf("account.devices.read", "account.devices.manage")
    "maintenance_cleanup" -> setOf("maintenance.inspect", "maintenance.cleanup")
    "downloads_get", "downloads_list" -> setOf("downloads.read")
    "downloads_create" -> setOf("downloads.create", "files.create")
    "devices_get" -> setOf("devices.details")
    "device_message_send" -> setOf("devices.message")
    "device_roles_list" -> setOf("devices.roles")
    "device_permissions_manage" -> setOf("devices.permissions")
    "networks_get" -> setOf("networks.details")
    "networks_create", "networks_update", "networks_delete", "networks_disconnect" -> setOf("networks.manage")
    "files_search" -> setOf("files.search", "files.list")
    "files_analyze" -> setOf("files.analyze", "files.list")
    "files_batch_rename" -> setOf("files.batch", "files.rename", "files.list")
    "files_preview" -> setOf("files.batch", "files.list")
    "files_list", "file_info" -> setOf("files.list")
    "file_read" -> setOf("files.read")
    "file_write" -> setOf("files.create", "files.overwrite", "files.append")
    "directory_create" -> setOf("files.create")
    "file_rename" -> setOf("files.rename")
    "files_copy" -> setOf("files.read", "files.create")
    "files_move" -> setOf("files.read", "files.create", "files.delete")
    "files_delete" -> setOf("files.delete")
    "files_share_device", "files_share_link" -> setOf("files.read", "files.share")
    else -> setOf(name.replaceFirst('_', '.'))
}

private fun McpTokenPrincipal.permits(action: String): Boolean {
    val now = Clock.System.now().toEpochMilliseconds()
    return policy.rules.any {
        it.action == action && it.enabled && it.decision != McpAccessDecision.Deny &&
            (it.expiresAt == null || it.expiresAt > now)
    }
}

// Legacy transfers only required files.write. Delegated transfers also check every source.
private fun McpRegisteredTool.scopesFor(caller: McpTokenPrincipal): Set<McpTokenScope> =
    if (!caller.policy.legacy && (definition.name == "folderspan_files_copy" || definition.name == "folderspan_files_move")) {
        requiredScopes + McpTokenScope.FilesRead
    } else requiredScopes

internal fun McpRegisteredTool.visibleTo(caller: McpTokenPrincipal): Boolean {
    if (!caller.scopes.containsAll(scopesFor(caller))) return false
    if (caller.policy.legacy) return requiredScopes.all { it in McpActions.legacyScopes }
    if (definition.name == "folderspan_file_write") return actions().any { caller.permits(it) }
    return actions().all { caller.permits(it) }
}

internal fun McpTokenPrincipal.capabilities(
    tools: Collection<McpRegisteredTool>,
    args: kotlinx.serialization.json.JsonObject,
): JsonElement {
    val items = tools.filter { it.visibleTo(this) }.map { tool ->
        val name = tool.definition.name.removePrefix("folderspan_")
        val actions = tool.actions().filter { permits(it) }
        buildJsonObject {
            put("name", tool.definition.name)
            put("module", tool.requiredScopes.first().value.substringBefore('.'))
            put("actions", json(actions))
            put("scopes", json(tool.scopesFor(this@capabilities).map { it.value }))
            put("readOnly", tool.definition.annotations?.readOnlyHint == true)
            put("mayRequireApproval", policy.rules.any { it.action in actions && it.decision == McpAccessDecision.Ask })
            when (name) {
                "device_connect", "p2p_device_connect" -> put("requires", "discovered_device_and_peer_approval")
                "network_connect" -> put("requires", "saved_or_session_network_and_valid_credentials")
                "sync_run" -> put("requires", "execution_device_preview_and_run_conditions")
                "account_devices_manage" -> {
                    put("mayRequireApproval", true)
                    put("requires", "same_session_and_device_confirmation")
                }
                "plugins_manage" -> {
                    put("mayRequireApproval", true)
                    put("requires", "plugin_license_and_user_consent")
                }
                "maintenance_cleanup" -> {
                    put("mayRequireApproval", true)
                    put("requires", "unchanged_cleanup_preview_and_confirmation")
                }
                "files_share_link" -> put("requires", "files.write_and_upload_grant_for_uploads")
            }
        }
    }
    val page = McpPageWindow(this, "capabilities.list", args)
    val rows = items.drop(page.offset).take(page.limit + 1)
    return json(page.result(rows.take(page.limit), rows.size > page.limit))
}
