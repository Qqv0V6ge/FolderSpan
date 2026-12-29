package com.folderspan.service.mcp.tools

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.file.FileContentReader
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileGatewayTransferCoordinator
import com.folderspan.service.mcp.file.LocalFileEndpointGateway
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.mcp.operations.McpOperationStore
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TestTaskFailureResultStore
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpArchiveToolsTest {
    private val root = Files.createTempDirectory("mcp-zip-test").toRealPath().toFile()
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val database = createMcpHttpTestDatabase(driver)
    private val tokens = McpTokenRepository(database, driver)
    private val scopes = setOf(McpTokenScope.FilesArchive, McpTokenScope.FilesRead, McpTokenScope.FilesWrite)
    private val policy = McpAccessPolicy(listOf("files.list", "files.create", "files.archive", "files.read").map {
        McpAccessRule(it, "", McpAccessDecision.Allow, "Local", root.path)
    })

    @AfterTest
    fun cleanup() {
        driver.close()
        root.deleteRecursively()
    }

    private fun TestScope.registry(): McpToolRegistry {
        val gateway = LocalFileEndpointGateway()
        val resolver = FileEndpointResolver(mapOf(FileProtocol.Local to { gateway }))
        val submitter = FileGatewayTaskSubmitter(
            TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore()),
            FileGatewayTransferCoordinator(resolver),
            backgroundScope,
        )
        return McpToolRegistry(
            fileFacade = McpFileFacade(resolver, FileContentReader(resolver), submitter),
            operations = McpOperationStore(database, driver), tokens = tokens,
        )
    }

    private suspend fun caller() = assertNotNull(tokens.authenticate(tokens.create("zip", scopes, policy).token))

    private fun local(name: String) = buildJsonObject {
        put("protocol", "Local")
        put("path", root.resolve(name).path)
    }

    private fun preview(create: Boolean) = buildJsonObject {
        put("action", "preview")
        if (create) put("sources", JsonArray(listOf(local("source")))) else put("locator", local("sample.zip"))
        put("target", local(if (create) "sample.zip" else "out"))
    }

    private fun command(plan: JsonObject, action: String, requestId: String = action) = buildJsonObject {
        put("planId", plan.getValue("planId"))
        put("action", action)
        if (action != "status") put("requestId", requestId)
    }

    @Test
    fun previewDoesNotWriteAndRoundTripReportsProgress() = runTest {
        val api = registry()
        val owner = caller()
        val source = root.resolve("source").also { it.mkdir() }
        source.resolve("notes.txt").writeText("hello")
        val create = "folderspan_archives_create"
        val extract = "folderspan_archives_extract"
        val plan = api.call(create, preview(true), owner).structuredContent!!
        assertFalse(root.resolve("sample.zip").exists())
        assertEquals("2", plan["progressTotal"].toString())
        val result = api.call(create, command(plan, "run", "create"), owner)
        assertFalse(result.isError, result.toString())
        assertTrue(root.resolve("sample.zip").exists())
        val status = api.call(create, command(plan, "status"), owner).structuredContent!!
        assertEquals("2", status["progressCurrent"].toString())

        val output = root.resolve("out").also { it.mkdir() }
        val unpack = api.call(extract, preview(false), owner).structuredContent!!
        assertTrue(output.listFiles()!!.isEmpty())
        val delivered = api.call(extract, command(unpack, "run", "extract"), owner)
        assertFalse(delivered.isError, delivered.toString())
        assertEquals("hello", output.resolve("source/notes.txt").readText())
        assertTrue(api.call(extract, preview(false), owner).isError)
    }

    @Test
    fun unsafePathsLinksAndExcessExpansionNeverTouchDestination() = runTest {
        val api = registry()
        val owner = caller()
        val output = root.resolve("out").also { it.mkdir() }
        val sentinel = root.resolve("sentinel").also { it.writeText("keep") }
        for (name in listOf("../sentinel", "/sentinel", "C:/sentinel", "link", "huge", "many")) {
            val bytes = zip(name, if (name == "many") 513 else 1)
            val central = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val offset = central.getInt(bytes.size - 22 + 16)
            if (name == "link") central.putInt(offset + 38, 0xa000 shl 16)
            if (name == "huge") central.putInt(offset + 24, 33 * 1024 * 1024)
            root.resolve("sample.zip").writeBytes(bytes)
            val result = api.call("folderspan_archives_extract", preview(false), owner)
            assertTrue(result.isError, name)
            assertEquals("keep", sentinel.readText())
            assertTrue(output.listFiles()!!.isEmpty())
        }
    }

    @Test
    fun canceledPlanAndChangedInputCannotPublish() = runTest {
        val api = registry()
        val owner = caller()
        val source = root.resolve("source").also { it.writeText("first") }
        val zip = "folderspan_archives_create"
        val plan = api.call(zip, preview(true), owner).structuredContent!!
        assertFalse(api.call(zip, command(plan, "cancel"), owner).isError)
        assertTrue(api.call(zip, command(plan, "run", "late"), owner).isError)
        val changed = api.call(zip, preview(true), owner).structuredContent!!
        source.writeText("replacement")
        assertTrue(api.call(zip, command(changed, "run", "changed"), owner).isError)
        assertEquals("replacement", source.readText())
        assertFalse(root.resolve("sample.zip").exists())
    }

    @Test
    fun remoteDestinationNeverFallsBackToLocal() = runTest {
        val input = buildJsonObject {
            put("action", "preview")
            put("sources", JsonArray(listOf(local("source"))))
            put("target", buildJsonObject {
                put("protocol", "Network")
                put("sourceId", "nas")
                put("path", "/sample.zip")
            })
        }
        val result = registry().call("folderspan_archives_create", input, caller())
        assertEquals("unsupported", result.structuredContent?.get("code")?.jsonPrimitive?.content)
        assertTrue(root.listFiles()!!.isEmpty())
    }

    private fun zip(name: String, count: Int): ByteArray {
        val data = ByteArrayOutputStream()
        ZipOutputStream(data).use { stream ->
            repeat(count) { index ->
                stream.putNextEntry(ZipEntry(if (count == 1) name else "$name-$index"))
                stream.write(1)
                stream.closeEntry()
            }
        }
        return data.toByteArray()
    }
}
