package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import kotlinx.serialization.json.JsonObject

data class McpPluginPlan(val summary: String, val version: String, val approvalRequired: Boolean)

interface McpPluginHost {
    suspend fun list(caller: McpTokenPrincipal): List<JsonObject>
    suspend fun get(caller: McpTokenPrincipal, id: String, logs: Boolean): JsonObject
    suspend fun plan(caller: McpTokenPrincipal, args: JsonObject): McpPluginPlan
    suspend fun apply(caller: McpTokenPrincipal, args: JsonObject, approvedVersion: String? = null): JsonObject
    suspend fun invoke(caller: McpTokenPrincipal, args: JsonObject): JsonObject
}

internal fun McpToolRegistry.pluginTools(host: McpPluginHost?): List<McpRegisteredTool> {
    if (host == null) return emptyList()
    val id = mapOf("id" to stringSchema(1, 128))
    val change = id + ("requestId" to stringSchema(1, 256))
    val invoke = change + mapOf(
        "version" to stringSchema(1, 64),
        "action" to stringSchema(1, 128),
        "directory" to locatorObjectSchema(),
        "arguments" to objectSchema(emptyMap()),
        "files" to arraySchema(locatorObjectSchema(), 1, 128),
    )
    return listOf(
        tool("folderspan_plugins_list", "List authorized installed plugins and license states.",
            McpTokenScope.PluginsRead, objectSchema(pageProperties()), readOnly = true) { args ->
            val page = McpPageWindow(this, "plugins.list", args)
            val items = host.list(this)
            json(page.result(items.drop(page.offset).take(page.limit), items.size > page.offset + page.limit))
        },
        tool("folderspan_plugins_get", "Read one plugin and optionally its sanitized diagnostics.",
            McpTokenScope.PluginsRead, objectSchema(id + ("logs" to booleanSchema()), id.keys), readOnly = true) { args ->
            host.get(this, args.requiredString("id"), args.boolean("logs") == true)
        },
        tool("folderspan_plugins_manage", "Manage an authorized plugin through its installed permission and consent flow.",
            McpTokenScope.PluginsManage, objectSchema(change + mapOf(
                "operation" to enumSchema(listOf("install", "upgrade", "enable", "disable", "uninstall", "clear",
                    "revoke", "restore", "directories")),
                "package" to locatorObjectSchema(),
                "permission" to stringSchema(1, 128),
            ), change.keys + "operation"), destructive = true) { args -> host.apply(this, args) },
        tool("folderspan_plugins_invoke", "Run an explicitly delegated background command in an isolated instance.",
            McpTokenScope.PluginsInvoke, objectSchema(invoke, invoke.keys - "arguments"),
            extraScopes = setOf(McpTokenScope.FilesRead)) { args -> host.invoke(this, args) },
    )
}
