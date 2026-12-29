package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpToolPageTest {
    private val registry = McpToolRegistry()
    private val caller = McpTokenPrincipal("first", "client", com.folderspan.service.mcp.auth.McpActions.legacyScopes, generation = 4L)

    @Test
    fun cursorBelongsOnlyToTheCallerAndGrantGeneration() = runTest {
        val page = registry.listPage(caller, pageSize = 1)
        val cursor = assertNotNull(page.nextCursor)
        val names = registry.list(caller).map { it.name }
        assertEquals(names.distinct().sorted(), names)
        assertEquals(names[1], registry.listPage(caller, cursor, 1).tools.single().name)
        assertFailsWith<IllegalArgumentException> { registry.listPage(caller.copy(lookupId = "second"), cursor) }
        assertFailsWith<IllegalArgumentException> { registry.listPage(caller.copy(generation = 5L), cursor) }
        assertFailsWith<IllegalArgumentException> { registry.listPage(caller.copy(scopes = emptySet()), cursor) }
        assertFailsWith<IllegalArgumentException> { registry.listPage(caller, "invalid") }
    }

    @Test
    fun absentHostNeverPublishesOrAcceptsPluginTools() = runTest {
        val names = registry.list(caller).map { it.name }
        assertTrue("folderspan_bookmarks_list" in names)
        assertFalse(names.any { it.startsWith("folderspan_plugin") })
        for (name in listOf("folderspan_plugins_list", "folderspan_plugins_invoke", "folderspan_plugin_preview")) {
            assertTrue(registry.call(name, buildJsonObject {}, caller).isError)
        }
    }
}
