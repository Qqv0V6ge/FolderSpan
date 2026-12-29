package com.folderspan.service.mcp.operations

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpOperationStoreTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val database = createMcpHttpTestDatabase(driver)
    private var now = 100_000L
    private val store = McpOperationStore(database, driver) { now }
    private val owner = McpTokenPrincipal("token-a", "Work", setOf(McpTokenScope.FilesRead), generation = 2L)
    private val action = "folderspan_downloads_create"
    private val arguments = buildJsonObject { put("name", "a"); put("destination", "/files") }

    @AfterTest
    fun closeDriver() {
        driver.close()
    }

    @Test
    fun requestOwnershipIsAtomicAndIndependentOfArgumentOrderOrSession() = runTest {
        val attempts = List(8) {
            async(Dispatchers.Default) { store.begin(owner.copy(), action, arguments, "key") }
        }.awaitAll()
        val operationId = attempts.single { it.created }.operation.operationId
        assertTrue(attempts.all { it.operation.operationId == operationId })
        val reordered = buildJsonObject { put("destination", "/files"); put("name", "a") }
        assertFalse(store.begin(owner, action, reordered, "key").created)
        val changed = buildJsonObject { put("destination", "/other"); put("name", "a") }
        assertEquals("conflict", assertFailsWith<McpAutomationException> {
            store.begin(owner, action, changed, "key")
        }.code)
        assertEquals("invalid_argument", assertFailsWith<McpAutomationException> {
            store.begin(owner, action, arguments, null)
        }.code)
        for (other in listOf(owner.copy(lookupId = "token-b"), owner.copy(generation = 3))) {
            assertNull(store.get(other, operationId))
            assertTrue(store.list(other).isEmpty())
            assertFalse(store.transition(other, operationId, "accepted", "succeeded"))
            assertTrue(store.begin(other, action, arguments, "key").created)
        }
    }

    @Test
    fun preserveBusinessIdentityAndNeverRedispatchAnInterruptedOperation() = runTest {
        val id = store.begin(owner, action, arguments, "key").operation.operationId
        val details = McpOperationDetails(downloadId = "download-1", progressCurrent = 4L, progressTotal = 10L)
        assertTrue(store.transition(owner, id, "accepted", "queued", details))
        assertFalse(store.transition(owner, id, "accepted", "succeeded"))
        assertEquals("queued", store.list(owner).single().status)
        val waiting = store.begin(owner, "folderspan_files_share_link", arguments, null, "pending_approval")
        val restarted = McpOperationStore(database, driver) { now }
        restarted.recoverInterrupted()
        val retry = restarted.begin(owner, action, arguments, "key")
        assertFalse(retry.created)
        assertEquals(id, retry.operation.operationId)
        assertEquals("uncertain", retry.operation.status)
        assertEquals("download-1", retry.operation.details.downloadId)
        assertEquals(4L, retry.operation.details.progressCurrent)
        assertEquals("expired", restarted.get(owner, waiting.operation.operationId)?.status)
        assertTrue(restarted.transition(owner, id, "uncertain", "succeeded", details.copy(progressCurrent = 10L)))
        assertFalse(restarted.transition(owner, id, "succeeded", "accepted"))
        assertEquals("succeeded", restarted.list(owner).first { it.operationId == id }.status)
    }

    @Test
    fun pendingApprovalsAreSingleUseAndHaveBoundedLifetimes() = runTest {
        val first = store.begin(owner, action, arguments, null, "pending_approval")
        val again = store.begin(owner, action, arguments, null, "pending_approval")
        assertEquals(first.operation.operationId, again.operation.operationId)
        assertFalse(again.created)
        assertTrue(store.transition(owner, first.operation.operationId, "pending_approval", "accepted"))
        assertFalse(store.transition(owner, first.operation.operationId, "pending_approval", "accepted"))
        val next = store.begin(owner, action, arguments, null, "pending_approval", expiresAt = now + 10L)
        assertTrue(next.created)
        now += 10
        assertFalse(store.transition(owner, next.operation.operationId, "pending_approval", "accepted"))
        assertEquals("expired", store.get(owner, next.operation.operationId)?.status)
        assertEquals("expired", store.audit(status = "expired").single().status)
    }

    @Test
    fun auditFiltersAndCleanupAreIndependentFromRetryProtectionAndNeverExposeInput() = runTest {
        val payload = buildJsonObject {
            put("url", "https://example.invalid/?signature=private")
            put("authorization", "Bearer fmcp_secret")
            put("data", "private bytes")
        }
        val id = store.begin(owner, action, payload, "private-request").operation.operationId
        val details = McpOperationDetails(
            code = "/private/path", businessId = "fmcp_secret", downloadId = "download-2",
            items = listOf(McpOperationItem(0, "failed", "plugin private output")),
            availableActions = listOf("retry", "Bearer fmcp_secret"),
        )
        now++
        assertTrue(store.transition(owner, id, "accepted", "partial", details))
        val record = assertNotNull(store.get(owner, id))
        assertEquals("internal_error", record.details.items.single().code)
        assertEquals(listOf("retry"), record.details.availableActions)
        assertNull(record.details.businessId)
        val row = database.mcpOperationQueries.owned(owner.lookupId, owner.generation, id).executeAsOne()
        val persisted = row.toString() + store.audit().toString()
        assertFalse("private" in persisted)
        assertFalse("fmcp_secret" in persisted)
        assertFalse("token-a" in Json.encodeToString(record))
        assertTrue(store.audit(lookupId = "token-b").isEmpty())
        assertEquals("accepted", store.audit(until = now).single().status)
        assertEquals("partial", store.audit(owner.lookupId, from = now, action = action).single().status)
        store.clearAudit()
        assertTrue(store.audit().isEmpty())
        assertFalse(store.begin(owner, action, payload, "private-request").created)
        store.recordAudit(owner, "folderspan_files_list", "denied", "permission_denied")
        now += 30L * 86_400_000L
        assertTrue(store.audit().isEmpty())
        assertNull(store.get(owner, id))
    }
}
