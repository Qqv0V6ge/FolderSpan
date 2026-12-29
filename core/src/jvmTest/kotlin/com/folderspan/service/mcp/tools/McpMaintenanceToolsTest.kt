package com.folderspan.service.mcp.tools

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.editor.EDITOR_LINE_INDEX_CACHE_DIRECTORY
import com.folderspan.editor.EditorIndexActivity
import com.folderspan.service.mcp.auth.*
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import java.nio.file.Files
import java.nio.file.SecureDirectoryStream
import kotlin.test.*

class McpMaintenanceToolsTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val db = createMcpHttpTestDatabase(driver)
    private val store = McpOperationStore(db, driver)
    private val tokens = McpTokenRepository(db, driver)
    private val scopes = setOf(McpTokenScope.MaintenanceInspect, McpTokenScope.MaintenanceCleanup,
        McpTokenScope.OperationsRead)
    private val rules = McpAccessPolicy(listOf(
        McpAccessRule("maintenance.inspect", "editor_index", McpAccessDecision.Allow),
        McpAccessRule("maintenance.cleanup", "editor_index", McpAccessDecision.Allow),
        McpAccessRule("maintenance.inspect", "failures", McpAccessDecision.Allow),
    ))

    @AfterTest
    fun close() = driver.close()

    @Test
    fun onlyUnchangedIdleIndexesCanBeDeleted() = runTest {
        val root = Files.createTempDirectory("mcp-maintenance")
        try {
            if (!Files.newDirectoryStream(root).use { it is SecureDirectoryStream<*> }) return@runTest
            val dir = Files.createDirectory(root.resolve(EDITOR_LINE_INDEX_CACHE_DIRECTORY))
            fun file(i: Int) = Files.write(dir.resolve("${i}_none__UTF8.fsli"), byteArrayOf(1, 2, 3))
            val replaced = file(1)
            val inUse = file(2)
            val idle = file(3)
            val recovery = Files.write(dir.resolve("recovery.data"), byteArrayOf(4))
            Files.createSymbolicLink(dir.resolve("8_none__UTF8.fsli"), recovery)
            val cache = LocalIndexCache(root)
            val preview = cache.inspect()
            assertEquals(3, preview.size)
            Files.move(replaced, dir.resolve("old"))
            file(1)
            val later = file(4)
            EditorIndexActivity.acquire("2_none__UTF8")
            try {
                assertEquals(listOf(false, false, true), preview.map { cache.remove(it) })
            } finally {
                EditorIndexActivity.release("2_none__UTF8")
            }
            assertTrue(listOf(replaced, later, recovery, inUse).all { Files.exists(it) })
            assertFalse(Files.exists(idle))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun cleanupRequiresTheOwnerAndConfirmationAndReturnsOnlyActualBytes() = runTest {
        suspend fun caller(name: String) = assertNotNull(tokens.authenticate(tokens.create(name, scopes, rules).token))
        val owner = caller("a")
        val other = caller("b")
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        var calls = 0
        val cache = object : IndexCache {
            override suspend fun inspect() = (1..3).map { IndexCacheEntry("private-$it", "secret", it.toLong()) }
            override suspend fun remove(entry: IndexCacheEntry): Boolean = when (++calls) {
                1 -> true
                2 -> false
                else -> error("private details")
            }
        }
        val access = McpMaintenanceAccess(McpUpdateCheck { error("not permitted") }, cache) { 2 }
        val registry = McpToolRegistry(operations = store, tokens = tokens, approvals = queue, maintenance = access)
        val inspect = "folderspan_maintenance_inspect"
        val cleanup = "folderspan_maintenance_cleanup"
        assertTrue(registry.call(inspect, buildJsonObject { put("category", "updates") }, owner).isError)
        val diagnostic = registry.call(inspect, buildJsonObject { put("category", "failures") }, owner)
        assertEquals(2, diagnostic.structuredContent!!.getValue("failedTasks").jsonPrimitive.int)
        val preview = registry.call(inspect, buildJsonObject { put("category", "editor_index") }, owner).structuredContent!!
        assertFalse("private" in preview.toString())
        val args = buildJsonObject {
            put("category", "editor_index")
            put("requestId", "clean")
            put("previewId", preview.getValue("previewId"))
        }
        assertTrue(registry.call(cleanup, args, other).isError)
        assertTrue(registry.call(cleanup, JsonObject(args + ("path" to JsonPrimitive("/"))), owner).isError)
        val pending = registry.call(cleanup, args, owner).structuredContent!!
        assertEquals("pending_approval", pending.getValue("status").jsonPrimitive.content)
        assertEquals(0, calls)
        val id = queue.pending.value.single().operationId
        assertTrue(queue.respond(id, true))
        val record = assertNotNull(store.get(owner, id))
        assertEquals("partial", record.status)
        assertEquals(1L, record.details.releasedBytes)
        assertEquals(listOf("succeeded", "skipped", "failed"), record.details.items.map { it.status })
        assertFalse(record.details.toString().contains("private"))
        assertFalse(registry.call(cleanup, args, owner).isError)
        assertEquals(3, calls)
    }
}
