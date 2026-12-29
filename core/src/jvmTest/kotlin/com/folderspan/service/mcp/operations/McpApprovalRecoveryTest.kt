package com.folderspan.service.mcp.operations

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpApprovalRecoveryTest {
    @Test
    fun reopenedDatabaseCannotResumeAnApprovalOrReuseAPreview() = runTest {
        val directory = Files.createTempDirectory("mcp-approval-recovery")
        val url = "jdbc:sqlite:${directory.resolve("fixture.db")}"
        val args = buildJsonObject { put("id", 7) }
        val action = "folderspan_tasks_pause"
        try {
            val writer = JdbcSqliteDriver(url)
            val credential: String
            val approvalId: String
            val previewId: String
            try {
                val db = createMcpHttpTestDatabase(writer)
                val tokens = McpTokenRepository(db, writer)
                credential = tokens.create("Fixture", setOf(McpTokenScope.TasksControl, McpTokenScope.SyncRun),
                    McpAccessPolicy(listOf(
                        McpAccessRule("tasks.pause", "7", McpAccessDecision.Ask),
                        McpAccessRule("sync.run", "7", McpAccessDecision.Allow),
                    ))).token
                val caller = assertNotNull(tokens.authenticate(credential))
                val store = McpOperationStore(db, writer)
                val queue = McpApprovalQueue(store, tokens, backgroundScope)
                approvalId = queue.submit(caller, action, args, "ID 7", "pause-once") {
                    error("A previous process cannot run this continuation")
                }.operationId
                previewId = store.begin(caller, "folderspan_sync_run", args, null, "pending_business").operation.operationId
                assertEquals(approvalId, queue.pending.value.single().operationId)
            } finally {
                writer.close()
            }
            val reader = JdbcSqliteDriver(url)
            try {
                val db = createMcpHttpTestDatabase(reader, createSchema = false)
                val tokens = McpTokenRepository(db, reader)
                val caller = assertNotNull(tokens.authenticate(credential))
                val store = McpOperationStore(db, reader)
                val queue = McpApprovalQueue(store, tokens, backgroundScope)
                store.recoverInterrupted()
                assertTrue(queue.pending.value.isEmpty())
                assertFalse(queue.respond(approvalId, true))
                assertFalse(store.transition(caller, previewId, "pending_business", "queued"))
                for (id in listOf(approvalId, previewId)) assertEquals("expired", store.get(caller, id)?.status)
                val replay = queue.submit(caller, action, args, "ID 7", "pause-once") {
                    error("Replaying an expired request must not execute")
                }
                assertEquals(approvalId, replay.operationId)
                assertEquals("expired", replay.status)
                assertTrue(queue.pending.value.isEmpty())
            } finally {
                reader.close()
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
