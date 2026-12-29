package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpDeviceDto
import com.folderspan.service.mcp.automation.McpDeviceGroups
import com.folderspan.service.mcp.automation.McpOpaqueCursor
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class McpResourceVisibilityTest {
    private val caller = McpTokenPrincipal(
        "alpha", "test", setOf(McpTokenScope.TasksRead, McpTokenScope.DevicesRead, McpTokenScope.FilesRead),
        McpAccessPolicy(listOf(
            McpAccessRule("tasks.list", "5", McpAccessDecision.Allow),
            McpAccessRule("tasks.list", "222", McpAccessDecision.Allow),
            McpAccessRule("tasks.get", "5", McpAccessDecision.Allow),
            McpAccessRule("devices.list", "original", McpAccessDecision.Allow),
            McpAccessRule("files.list", "nas", McpAccessDecision.Allow, "Device", "/photos"),
        )),
        generation = 8,
    )

    @Test
    fun pageCountAndContinuationUseVisibleRowsOnly() = runTest {
        suspend fun page(principal: McpTokenPrincipal, cursor: String? = null) = principal.visiblePage(
            "tasks.list",
            buildJsonObject {
                put("limit", 1)
                if (cursor != null) put("cursor", cursor)
            },
            { raw, limit -> McpOpaqueCursor.page((1..430).toList(), raw, limit) },
        ) { principal.decide("tasks.list", it.toString()) == McpAccessDecision.Allow }

        val first = page(caller)
        assertEquals(listOf(5), first.items)
        val cursor = assertNotNull(first.nextCursor)
        val second = page(caller, cursor)
        assertEquals(listOf(222), second.items)
        assertNull(second.nextCursor)
        assertFailsWith<McpAutomationException> { page(caller.copy(generation = 9), cursor) }
        assertFailsWith<McpAutomationException> { page(caller.copy(lookupId = "beta"), cursor) }
    }

    @Test
    fun rejectsDirectLookupsBeforeReadingResourceData() = runTest {
        val registry = McpToolRegistry()
        val byId = registry.call("folderspan_tasks_get", buildJsonObject { put("id", 21) }, caller)
        assertEquals("permission_denied", byId.structuredContent?.get("code")?.jsonPrimitive?.content)
        val listing = registry.call("folderspan_files_list", buildJsonObject {
            put("locator", buildJsonObject {
                put("protocol", "Device")
                put("sourceId", "nas")
                put("path", "/photos-private")
            })
        }, caller)
        assertEquals("permission_denied", listing.structuredContent?.get("code")?.jsonPrimitive?.content)
    }

    @Test
    fun compatibilityAliasesDoNotInheritHttpGrantsOrBypassMissingSupport() = runTest {
        val registry = McpToolRegistry()
        for (suffix in listOf("devices_list", "device_connect")) {
            val args = buildJsonObject { if (suffix == "device_connect") put("id", "original") }
            val canonical = registry.call("folderspan_p2p_$suffix", args, caller)
            val alias = registry.call("folderspan_webrtc_$suffix", args, caller)
            val expected = if (registry.supportsP2p) "permission_denied" else "not_found"
            assertEquals(expected, canonical.structuredContent?.get("code")?.jsonPrimitive?.content)
            assertEquals(expected, alias.structuredContent?.get("code")?.jsonPrimitive?.content)
        }
    }

    @Test
    fun peerGroupsNeverUseTheDeviceNameToDetermineAccess() = runTest {
        val first = McpDeviceDto("original", "phone", "host", 1, "android", "http", "connected")
        val other = first.copy(id = "replacement")
        val groups = McpDeviceGroups(listOf(first), listOf(other), listOf(other), listOf(other))
        val visible = caller.visibleDevices("devices.list", groups)
        assertEquals(McpDeviceGroups(listOf(first), emptyList(), emptyList(), emptyList()), visible)
    }
}
