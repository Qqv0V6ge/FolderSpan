package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpCapabilitiesTest {
    private val registry = McpToolRegistry()
    private val caller = McpTokenPrincipal(
        "caller", "test", setOf(McpTokenScope.CapabilitiesRead, McpTokenScope.DevicesRead),
        McpAccessPolicy(listOf(McpAccessRule("devices.list", "private-device", McpAccessDecision.Allow))),
    )

    @Test
    fun delegatedTransfersDeclareTheSourceReadScopeAndHideWhenItIsRemoved() = runTest {
        val delegated = caller.copy(
            scopes = setOf(McpTokenScope.CapabilitiesRead, McpTokenScope.FilesWrite, McpTokenScope.FilesRead),
            policy = McpAccessPolicy(listOf(
                McpAccessRule("files.read", "phone", McpAccessDecision.Allow, "Device", "/photos"),
                McpAccessRule("files.delete", "phone", McpAccessDecision.Allow, "Device", "/photos"),
                McpAccessRule("files.create", "nas", McpAccessDecision.Allow, "Network", "/backup"),
            )),
        )
        val restricted = delegated.copy(scopes = delegated.scopes - McpTokenScope.FilesRead)
        val result = registry.call("folderspan_capabilities_list", JsonObject(emptyMap()), delegated)
        val items = assertNotNull(result.structuredContent).getValue("items").jsonArray
        for (name in listOf("folderspan_files_copy", "folderspan_files_move")) {
            val tool = items.single { it.jsonObject.getValue("name").jsonPrimitive.content == name }.jsonObject
            assertEquals(setOf("files.write", "files.read"), tool.getValue("scopes").jsonArray.map { it.jsonPrimitive.content }.toSet())
            assertFalse(registry.list(restricted).any { it.name == name })
            assertTrue(registry.list(setOf(McpTokenScope.FilesWrite)).any { it.name == name })
        }
    }

    @Test
    fun catalogAndDispatchUseTheSameAuthorizedActions() = runTest {
        val name = "folderspan_capabilities_list"
        val expected = listOf(name, "folderspan_devices_list")
        assertEquals(expected, registry.list(caller).map { it.name })
        val result = assertNotNull(registry.call(name, JsonObject(emptyMap()), caller).structuredContent)
        val tools = result.getValue("items").jsonArray
        assertEquals(expected, tools.map { it.jsonObject.getValue("name").jsonPrimitive.content })
        assertFalse(result.toString().contains("private-device"))
        assertFalse(result.toString().contains("plugins"))
        val denied = caller.copy(policy = McpAccessPolicy())
        assertEquals(listOf(name), registry.list(denied).map { it.name })
        assertTrue(registry.call("folderspan_devices_list", JsonObject(emptyMap()), denied).isError)
        assertTrue(registry.call(name, buildJsonObject { put("caller", "other") }, caller).isError)
    }
}
