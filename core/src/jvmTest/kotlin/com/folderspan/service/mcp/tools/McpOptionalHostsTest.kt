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
    fun pluginConfirmationIsBoundToThePreparedVersionAndOutputIsNotInHistory() = runTest {
        val principal = owner(McpTokenScope.PluginsManage to "sample", McpTokenScope.PluginsInvoke to "sample@1/inspect",
            McpTokenScope.FilesRead to "/approved")
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        var applied = 0
        var invoked = 0
        val host = object : McpPluginHost {
            override suspend fun list(caller: McpTokenPrincipal) = emptyList<JsonObject>()
            override suspend fun get(caller: McpTokenPrincipal, id: String, logs: Boolean) = error("unused")
            override suspend fun plan(caller: McpTokenPrincipal, args: JsonObject) = McpPluginPlan("sample", "v1", true)
            override suspend fun apply(caller: McpTokenPrincipal, args: JsonObject, approvedVersion: String?): JsonObject {
                assertEquals("v1", approvedVersion)
                applied++
                return buildJsonObject {}
            }
            override suspend fun invoke(caller: McpTokenPrincipal, args: JsonObject): JsonObject {
                invoked++
                return buildJsonObject { put("id", "privateOutput"); put("taskId", 12) }
            }
        }
        val registry = McpToolRegistry(operations = store, approvals = queue, plugins = host)
        assertTrue(McpToolRegistry().list(principal).none { "plugins_" in it.name })
        val missingRead = owner(McpTokenScope.PluginsInvoke to "sample@1/inspect")
        assertTrue(registry.list(missingRead).none { it.name == "folderspan_plugins_invoke" })
        val approve = buildJsonObject {
            put("id", "sample"); put("operation", "enable"); put("requestId", "enable")
        }
        repeat(2) { assertFalse(registry.call("folderspan_plugins_manage", approve, principal).isError) }
        assertEquals(0, applied)
        assertTrue(queue.respond(queue.pending.value.single().operationId, true))
        assertEquals(1, applied)
        val run = buildJsonObject {
            put("id", "sample"); put("version", "1"); put("requestId", "execute"); put("action", "inspect")
            put("arguments", buildJsonObject {})
            put("directory", buildJsonObject { put("protocol", "Local"); put("path", "/approved") })
            put("files", buildJsonArray {
                add(buildJsonObject { put("protocol", "Local"); put("path", "/approved/a") })
            })
        }
        val result = registry.call("folderspan_plugins_invoke", run, principal)
        assertFalse(result.isError, result.toString())
        val retry = registry.call("folderspan_plugins_invoke", run, principal)
        assertEquals(1, invoked)
        assertFalse(retry.structuredContent.toString().contains("privateOutput"))
        assertEquals("succeeded", retry.structuredContent!!.getValue("status").jsonPrimitive.content)
        val conflict = JsonObject(run + ("action" to JsonPrimitive("different")))
        assertTrue(registry.call("folderspan_plugins_invoke", conflict, principal).isError)
        assertEquals(1, invoked)
    }
}
