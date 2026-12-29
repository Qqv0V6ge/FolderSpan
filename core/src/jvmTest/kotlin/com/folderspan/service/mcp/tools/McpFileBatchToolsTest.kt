package com.folderspan.service.mcp.tools

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.file.FileContentReader
import com.folderspan.service.mcp.file.FileEndpointGateway
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileGatewayTransferCoordinator
import com.folderspan.service.mcp.file.LocalFileEndpointGateway
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationStore
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TestTaskFailureResultStore
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpFileBatchToolsTest {
    private val root = Files.createTempDirectory("folderspan-batch-").toRealPath().toFile()
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val database = createMcpHttpTestDatabase(driver)
    private val tokens = McpTokenRepository(database, driver)
    private val store = McpOperationStore(database, driver)
    private val local = LocalFileEndpointGateway()
    private val scopes = setOf(McpTokenScope.FilesRead, McpTokenScope.FilesWrite, McpTokenScope.FilesBatch, McpTokenScope.OperationsRead)

    @AfterTest
    fun cleanup() {
        driver.close()
        root.deleteRecursively()
    }

    private suspend fun caller(ask: Boolean = false): McpTokenPrincipal {
        val rules = listOf("files.list", "files.batch", "files.rename", "files.read", "files.create", "files.delete").map {
            val decision = if (ask && it == "files.rename") McpAccessDecision.Ask else McpAccessDecision.Allow
            McpAccessRule(it, "", decision, "Local", root.path)
        }
        return assertNotNull(tokens.authenticate(tokens.create("test", scopes, McpAccessPolicy(rules)).token))
    }

    private fun TestScope.registry(
        gateway: FileEndpointGateway = local,
        queue: McpApprovalQueue? = null,
    ): McpToolRegistry {
        val resolver = FileEndpointResolver(mapOf(FileProtocol.Local to { gateway }))
        val submitter = FileGatewayTaskSubmitter(
            TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore()),
            FileGatewayTransferCoordinator(resolver),
            backgroundScope,
        )
        return McpToolRegistry(
            fileFacade = McpFileFacade(resolver, FileContentReader(resolver), submitter),
            operations = store, approvals = queue, tokens = tokens,
        )
    }

    private fun locator(name: String) = buildJsonObject {
        put("protocol", "Local")
        put("path", root.resolve(name).path)
    }

    private fun renames(vararg pairs: Pair<String, String>) = buildJsonObject {
        put("action", "rename")
        put("items", JsonArray(pairs.map { (name, target) ->
            buildJsonObject {
                put("locator", locator(name))
                put("newName", target)
            }
        }))
    }

    private fun apply(preview: JsonObject, request: JsonObject, requestId: String = "rename") = buildJsonObject {
        put("planId", preview.getValue("planId"))
        put("items", request.getValue("items"))
        put("requestId", requestId)
    }

    @Test
    fun singleRenameApprovalCannotReplaceALaterFile() = runTest {
        val owner = caller(ask = true)
        val approvals = McpApprovalQueue(store, tokens, backgroundScope)
        val api = registry(queue = approvals)
        val source = root.resolve("old").apply { writeText("original") }
        val target = root.resolve("new")
        val args = buildJsonObject {
            put("locator", locator("old"))
            put("newName", "new")
        }
        val pending = api.call("folderspan_file_rename", args, owner)
        assertFalse(pending.isError, pending.structuredContent.toString())
        val op = approvals.pending.value.single()
        target.writeText("unrelated file")
        assertTrue(approvals.respond(op.operationId, true))
        assertEquals("failed", store.get(owner, op.operationId)?.status)
        assertEquals("original", source.readText())
        assertEquals("unrelated file", target.readText())
        assertTrue(target.delete())
        api.call("folderspan_file_rename", args, owner)
        assertTrue(approvals.respond(approvals.pending.value.single().operationId, true))
        assertFalse(source.exists())
        assertEquals("original", target.readText())
    }

    @Test
    fun foldedNameCollisionAndOccupiedDestinationNeverOverwrite() = runTest {
        val api = registry()
        val owner = caller()
        for (name in listOf("one", "two", "three", "occupied")) root.resolve(name).writeText(name)
        val request = renames("one" to "Photo", "two" to "photo", "three" to "occupied")
        val preview = api.call("folderspan_files_preview", request, owner).structuredContent!!
        assertEquals(List(3) { "conflict" }, preview.getValue("items").jsonArray.map { it.jsonObject["status"]!!.jsonPrimitive.content })
        val result = api.call("folderspan_files_batch_rename", apply(preview, request), owner).structuredContent!!
        assertEquals("failed", result.getValue("status").jsonPrimitive.content)
        for (name in listOf("one", "two", "three", "occupied")) assertEquals(name, root.resolve(name).readText())
    }

    @Test
    fun changedSourceFailsIndependentlyAndReplayDoesNotRenameTwice() = runTest {
        val api = registry()
        val owner = caller()
        root.resolve("one").writeText("first")
        root.resolve("two").writeText("second")
        val request = renames("one" to "one-new", "two" to "two-new")
        val preview = api.call("folderspan_files_preview", request, owner).structuredContent!!
        assertTrue(root.resolve("one").exists())
        assertFalse(root.resolve("one-new").exists())
        root.resolve("one").writeText("replaced during preview")
        val args = apply(preview, request)
        val result = api.call("folderspan_files_batch_rename", args, owner).structuredContent!!
        assertEquals("partial", result.getValue("status").jsonPrimitive.content)
        val rows = result.getValue("result").jsonObject.getValue("items").jsonArray
        assertEquals("conflict", rows[0].jsonObject.getValue("code").jsonPrimitive.content)
        assertEquals("succeeded", rows[1].jsonObject.getValue("status").jsonPrimitive.content)
        assertEquals("replaced during preview", root.resolve("one").readText())
        assertFalse(root.resolve("one-new").exists())
        assertEquals("second", root.resolve("two-new").readText())
        val replay = api.call("folderspan_files_batch_rename", args, owner).structuredContent!!
        assertEquals(result["operationId"], replay["operationId"])
        assertTrue(api.call("folderspan_files_batch_rename", apply(preview, request, "again"), owner).isError)
    }

    @Test
    fun approvalCannotChangeItemsOrAuthorizeLateReplacement() = runTest {
        val queue = McpApprovalQueue(store, tokens, backgroundScope)
        val api = registry(queue = queue)
        val owner = caller(ask = true)
        root.resolve("before").writeText("original")
        val request = renames("before" to "after")
        val preview = api.call("folderspan_files_preview", request, owner).structuredContent!!
        val changed = apply(preview, renames("before" to "different"))
        assertTrue(api.call("folderspan_files_batch_rename", changed, owner).isError)
        assertTrue(api.call("folderspan_files_batch_rename", apply(preview, request), caller()).isError)
        assertTrue(queue.pending.value.isEmpty())
        val accepted = api.call("folderspan_files_batch_rename", apply(preview, request), owner)
        assertEquals("pending_approval", accepted.structuredContent?.get("status")?.jsonPrimitive?.content)
        val id = queue.pending.value.single().operationId
        root.resolve("before").writeText("replacement")
        assertTrue(queue.respond(id, true))
        assertEquals("failed", store.get(owner, id)?.status)
        assertEquals("replacement", root.resolve("before").readText())
        assertFalse(root.resolve("after").exists())
    }

    @Test
    fun transferPreviewsAreReadOnlyAndShowSkipPolicy() = runTest {
        val api = registry()
        val owner = caller()
        root.resolve("source").writeText("original")
        val destination = root.resolve("out").also { it.mkdir() }.resolve("source")
        suspend fun preview(action: String, skip: Boolean = false) = api.call("folderspan_files_preview", buildJsonObject {
            put("action", action)
            put("sources", JsonArray(listOf(locator("source"))))
            if (action != "delete") put("target", locator("out"))
            if (skip) put("conflictPolicy", "skip")
        }, owner).structuredContent!!.getValue("items").jsonArray.single().jsonObject.getValue("status").jsonPrimitive.content
        for (action in listOf("copy", "move", "delete")) assertEquals("ready", preview(action))
        assertFalse(destination.exists())
        destination.writeText("existing")
        assertEquals("skipped", preview("copy", skip = true))
        assertEquals("existing", destination.readText())
        assertEquals("original", root.resolve("source").readText())
    }

    @Test
    fun unverifiedVersionStopsTheEntirePreview() = runTest {
        val gateway = object : FileEndpointGateway by local {
            override suspend fun info(path: String) = local.info(path).map { it.copy(updatedAt = 0L) }
        }
        root.resolve("before").writeText("original")
        val result = registry(gateway).call("folderspan_files_preview", renames("before" to "after"), caller())
        assertEquals("unsupported", result.structuredContent?.get("code")?.jsonPrimitive?.content)
        assertEquals("original", root.resolve("before").readText())
        assertFalse(root.resolve("after").exists())
    }
}
