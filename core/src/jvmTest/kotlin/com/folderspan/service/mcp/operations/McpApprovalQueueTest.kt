package com.folderspan.service.mcp.operations

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.mcp.tools.McpToolRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpApprovalQueueTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val db = createMcpHttpTestDatabase(driver)
    private val store = McpOperationStore(db, driver)
    private val tokens = McpTokenRepository(db, driver)
    private val scopes = setOf(McpTokenScope.OperationsRead, McpTokenScope.TasksControl)
    private val policy = McpAccessPolicy(listOf(McpAccessRule("tasks.pause", "19", McpAccessDecision.Ask)))
    private val args = buildJsonObject { put("id", 19) }

    @AfterTest
    fun close() = driver.close()

    @Test
    fun unsafeNoticesAreRefusedBeforeCreatingAPendingOperation() = runTest {
        val caller = assertNotNull(tokens.authenticate(tokens.create("test", scopes, policy).token))
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        for (unsafe in listOf("Authorization: Bearer sample", "https://example.org/file?key=sample", "fmcp_secret")) {
            kotlin.test.assertFailsWith<com.folderspan.service.mcp.automation.McpAutomationException> {
                queue.submit(caller, "folderspan_tasks_pause", args, unsafe) { error("never") }
            }
        }
        assertTrue(queue.pending.value.isEmpty())
        val record = queue.submit(caller, "folderspan_tasks_pause", args, "ID 19") { error("never") }
        assertEquals(listOf("review"), record.details.availableActions)
        assertTrue(queue.respond(record.operationId, false))
        assertEquals("denied", store.get(caller, record.operationId)?.status)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun planExpiryRemovesTheNoticeAndPreventsLateDispatch() = runTest {
        val caller = assertNotNull(tokens.authenticate(tokens.create("test", scopes, policy).token))
        val clock = { 1_000L + testScheduler.currentTime }
        val operations = McpOperationStore(db, driver, clock)
        val queue = McpApprovalQueue(operations, tokens, backgroundScope, clock)
        val pending = queue.submit(caller, "folderspan_plugins_invoke", args, "Rename", "once",
            planExpiresAt = 1_050L) { error("expired plan dispatched") }
        assertEquals(1_050L, queue.pending.value.single().expiresAt)
        testScheduler.advanceTimeBy(50)
        testScheduler.runCurrent()
        assertTrue(queue.pending.value.isEmpty())
        assertFalse(queue.respond(pending.operationId, true))
        assertEquals("expired", operations.get(caller, pending.operationId)?.status)
        assertEquals("expired", operations.replay(caller, pending.action, args, "once")?.status)
    }

    @Test
    fun revocationAndLostReceiptsKeepVerifiedPluginProgress() = runTest {
        val owner = assertNotNull(tokens.authenticate(tokens.create("test", scopes, policy).token))
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        for (status in listOf("partial", "uncertain")) {
            val progress = McpOperationDetails(progressCurrent = 1, progressTotal = 2,
                items = listOf(McpOperationItem(0, "succeeded")))
            lateinit var pending: McpOperationRecord
            pending = queue.submit(owner, "folderspan_plugins_invoke", args, "Rename", status) {
                assertTrue(store.transition(owner, pending.operationId, "running", "running", progress))
                if (status == "partial") throw McpAutomationException("permission_denied", "private")
                error("lost reply")
            }
            assertTrue(queue.respond(pending.operationId, true))
            val replay = assertNotNull(store.replay(owner, pending.action, args, status))
            assertEquals(status, replay.status)
            assertEquals(progress.items, replay.details.items)
            assertEquals(1L, replay.details.progressCurrent)
            assertEquals(2L, replay.details.progressTotal)
            assertFalse(queue.respond(pending.operationId, true))
        }
    }

    @Test
    fun businessRefusalAndLicenseFailuresPreserveOnlyKnownCodes() = runTest {
        val owner = assertNotNull(tokens.authenticate(tokens.create("first", scopes, policy).token))
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        for (code in listOf("denied", "revoked", "signer_mismatch", "confirmation_unavailable", "private/path")) {
            val request = queue.submit(owner, "folderspan_plugins_manage", args, "Plugin") {
                throw McpAutomationException(code, "private detail")
            }
            assertTrue(queue.respond(request.operationId, true))
            val record = assertNotNull(store.get(owner, request.operationId))
            val expected = if (code == "private/path") "internal_error" else code
            assertEquals(if (code == "denied") "denied" else "failed", record.status)
            assertEquals(expected, record.details.code)
            val audit = store.audit(status = record.status).single { it.operationId == request.operationId }
            assertEquals(expected, audit.code)
            assertFalse(queue.respond(request.operationId, true))
        }
    }

    @Test
    fun simultaneousApprovalsResumeOnlyOnceAndCannotBeReusedByAnotherCaller() = runTest {
        val caller = assertNotNull(tokens.authenticate(tokens.create("first", scopes, policy).token))
        val other = assertNotNull(tokens.authenticate(tokens.create("other", scopes, policy).token))
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        var resumed = 0
        val first = queue.submit(caller, "folderspan_tasks_pause", args, "ID 19") {
            resumed++
            McpOperationDetails()
        }
        val second = queue.submit(caller, "folderspan_tasks_pause", args, "ID 19") { error("duplicate") }
        assertEquals(first.operationId, second.operationId)
        assertEquals(1, queue.pending.value.size)
        assertEquals(0, resumed)
        assertEquals(1, List(2) { async { queue.respond(first.operationId, true) } }.awaitAll().count { it })
        assertTrue(queue.pending.value.isEmpty())
        assertEquals(1, resumed)
        val registry = McpToolRegistry(operations = store, approvals = queue)
        val input = buildJsonObject { put("operationId", first.operationId) }
        val result = registry.call("folderspan_operations_get", input, caller)
        assertEquals("succeeded", result.structuredContent?.get("status")?.jsonPrimitive?.content)
        assertFalse(result.structuredContent.toString().contains(caller.lookupId))
        assertTrue(registry.call("folderspan_operations_get", input, other).isError)
    }

    @Test
    fun ordinaryApprovalCannotOutliveTheOwnerOrExpandItsPolicy() = runTest {
        val caller = assertNotNull(tokens.authenticate(tokens.create("test", scopes, policy).token))
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        val registry = McpToolRegistry(operations = store, approvals = queue)
        val name = "folderspan_tasks_pause"
        val first = registry.call(name, args, caller)
        assertEquals("pending_approval", first.structuredContent?.get("status")?.jsonPrimitive?.content)
        val firstId = queue.pending.value.single().operationId
        assertTrue(queue.respond(firstId, false))
        assertFalse(queue.respond(firstId, true))
        assertEquals("denied", store.get(caller, firstId)?.status)
        assertTrue(registry.call(name, buildJsonObject { put("id", 20) }, caller).isError)
        assertTrue(queue.pending.value.isEmpty())
        registry.call(name, args, caller)
        val secondId = queue.pending.value.single().operationId
        tokens.setEnabled(caller.lookupId, false)
        queue.respond(secondId, true)
        assertEquals("expired", store.get(caller, secondId)?.status)
        assertEquals(policy, tokens.get(caller.lookupId)?.policy)
    }
}
