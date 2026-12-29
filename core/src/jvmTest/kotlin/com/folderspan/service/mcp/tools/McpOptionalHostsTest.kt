package com.folderspan.service.mcp.tools

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.service.mcp.auth.*
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class McpOptionalHostsTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val db = createMcpHttpTestDatabase(driver)
    private val store = McpOperationStore(db, driver)
    private val tokens = McpTokenRepository(db, driver)

    @AfterTest
    fun close() = driver.close()

    private suspend fun owner(vararg rules: Pair<McpTokenScope, String>): McpTokenPrincipal {
        val policy = McpAccessPolicy(rules.map { (scope, id) ->
            if (scope == McpTokenScope.FilesRead) McpAccessRule("files.read", "", McpAccessDecision.Allow, "Local", id)
            else McpAccessRule(scope.value, id, McpAccessDecision.Allow)
        })
        val scopes = rules.map { it.first }.toSet() + McpTokenScope.OperationsRead
        return assertNotNull(tokens.authenticate(tokens.create("assistant", scopes, policy).token))
    }

    @Test
    fun accountChangeCancelsTheOriginalRequestWithoutReadingTheNextAccount() = runTest {
        val caller = owner(McpTokenScope.AccountRead to "current", McpTokenScope.AccountDevicesRead to "acct",
            McpTokenScope.AccountDevicesManage to "other", McpTokenScope.AccountDevicesManage to "self")
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        var active: McpAccountOwner? = null
        var requests = 0
        var removals = 0
        val host = object : McpAccountHost {
            override fun current() = active
            override suspend fun membership(owner: McpAccountOwner) = "basic"
            override suspend fun devices(owner: McpAccountOwner): List<McpBoundDevice> {
                requests++
                return listOf(McpBoundDevice("self", "linux", true), McpBoundDevice("other", "ios", false))
            }
            override suspend fun remove(owner: McpAccountOwner, device: McpBoundDevice) { removals++ }
        }
        val registry = McpToolRegistry(operations = store, approvals = queue, account = host)
        assertFalse(McpToolRegistry().list(caller).any { "account" in it.name })
        val state = registry.call("folderspan_account_get", buildJsonObject {}, caller)
        assertEquals(false, state.structuredContent?.get("signedIn")?.jsonPrimitive?.boolean)
        assertEquals(0, requests)
        active = McpAccountOwner("acct", Any(), "a***")
        val tool = "folderspan_account_devices_manage"
        fun args(id: String, key: String) = buildJsonObject {
            put("account", "acct"); put("id", id); put("requestId", key); put("action", "remove")
        }
        assertTrue(registry.call(tool, args("self", "blocked"), caller).isError)
        assertTrue(queue.pending.value.isEmpty())
        val input = args("other", "one")
        val first = registry.call(tool, input, caller)
        val id = first.structuredContent!!.getValue("operationId").jsonPrimitive.content
        val before = requests
        active = McpAccountOwner("second", Any(), "b***")
        assertTrue(queue.respond(id, true))
        assertEquals(before, requests)
        assertEquals("failed", store.get(caller, id)?.status)
        assertEquals(0, removals)
        active = McpAccountOwner("acct", Any(), "a***")
        val valid = args("other", "two")
        registry.call(tool, valid, caller)
        val approved = queue.pending.value.single().operationId
        assertTrue(queue.respond(approved, true))
        assertFalse(queue.respond(approved, true))
        assertEquals(1, removals)
        val replay = registry.call(tool, valid, caller)
        assertEquals(approved, replay.structuredContent!!.getValue("operationId").jsonPrimitive.content)
        assertEquals(1, removals)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun ordinaryBuildRejectsPluginCommandsEvenWithPreExistingGrants() = runTest {
        val principal = owner(
            McpTokenScope.PluginsRead to "sample",
            McpTokenScope.PluginsManage to "sample",
            McpTokenScope.PluginsInvoke to "sample@1/inspect",
        )
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        val registry = McpToolRegistry(operations = store, approvals = queue)
        assertTrue(registry.list(principal).none { it.name.startsWith("folderspan_plugin") })
        for (name in listOf("folderspan_plugins_list", "folderspan_plugins_get", "folderspan_plugins_manage",
            "folderspan_plugins_invoke", "folderspan_plugin_sample_inspect")) {
            val result = registry.call(name, buildJsonObject {}, principal)
            assertTrue(result.isError)
            assertEquals("not_found", result.structuredContent!!.getValue("code").jsonPrimitive.content)
        }
        assertTrue(queue.pending.value.isEmpty())
    }
}
