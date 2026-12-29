package com.folderspan.service.mcp.tools

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.file.DEFAULT_FILE_RANGE_BYTES
import com.folderspan.service.mcp.file.FileContentReader
import com.folderspan.service.mcp.file.FileEndpointDirectory
import com.folderspan.service.mcp.file.FileEndpointEntry
import com.folderspan.service.mcp.file.FileEndpointErrorCode
import com.folderspan.service.mcp.file.FileEndpointException
import com.folderspan.service.mcp.file.FileEndpointGateway
import com.folderspan.service.mcp.file.FileEndpointPermissions
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.file.FileGatewayTaskSubmitter
import com.folderspan.service.mcp.file.FileGatewayTransferCoordinator
import com.folderspan.service.mcp.file.FileRangeResult
import com.folderspan.service.mcp.file.LocalFileEndpointGateway
import com.folderspan.service.mcp.file.MAX_FILE_RANGE_BYTES
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TestTaskFailureResultStore
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpFileSearchToolsTest {
    @Test
    fun recursiveFiltersAndCountsExcludeDeniedSubtreesAndLinks() = runTest {
        val gateway = SearchGateway()
        val registry = registry(gateway)
        fun query(cursor: String? = null) = gateway.args {
            put("recursive", true)
            put("type", "file")
            put("name", "REPORT")
            put("mimeType", "text/plain")
            put("minSize", 4)
            put("maxSize", 6)
            put("updatedFrom", 10)
            put("updatedTo", 12)
            put("limit", 1)
            cursor?.let { put("cursor", it) }
        }
        val caller = gateway.caller()
        val first = registry.call("folderspan_files_search", query(), caller).structuredContent!!
        assertEquals("false", first["complete"].toString())
        val cursor = first.getValue("nextCursor").jsonPrimitive.content
        val last = registry.call("folderspan_files_search", query(cursor), caller).structuredContent!!
        assertEquals(
            setOf("/report.txt", "/work/report.txt"),
            listOf(first, last).map { it.getValue("items").jsonArray.single().jsonObject.getValue("path").jsonPrimitive.content }.toSet(),
        )
        val invalid = registry.call("folderspan_files_search", query(cursor), caller.copy(generation = 3))
        assertEquals("invalid_argument", invalid.structuredContent?.get("code")?.jsonPrimitive?.content)
        val result = registry.call("folderspan_files_analyze", query(), caller).structuredContent!!
        assertEquals("false", result["complete"].toString())
        assertEquals("2", result["fileCount"].toString())
        assertEquals("10", result["totalSize"].toString())
        assertEquals("2", result.getValue("items").jsonArray.single().jsonObject["fileCount"].toString())
        assertEquals(setOf("/", "/work"), gateway.opened.toSet())
        assertEquals(0, gateway.reads)
        assertFalse("private" in result.toString())
    }

    @Test
    fun metadataAccessDoesNotPermitContentOrTriggerStaging() = runTest {
        val gateway = SearchGateway(FileProtocol.Network)
        val registry = registry(gateway)
        val request = gateway.args { put("content", "hello") }
        val denied = registry.call("folderspan_files_search", request, gateway.caller())
        assertEquals("permission_denied", denied.structuredContent?.get("code")?.jsonPrimitive?.content)
        assertEquals(MCP_METADATA_FILTER_HINT, denied.structuredContent?.get("message")?.jsonPrimitive?.content)
        assertEquals(0, gateway.reads)
        assertTrue(gateway.opened.isEmpty())
        val unavailable = this.registry(null).call("folderspan_files_search", request, gateway.caller(content = true))
        assertEquals("not_connected", unavailable.structuredContent?.get("code")?.jsonPrimitive?.content)
    }

    @Test
    fun metadataOnlyEndpointSupportsCompleteAnalysisButRejectsContent() = runTest {
        val gateway = SearchGateway()
        val registry = registry(gateway)
        val caller = gateway.caller(content = true)
        val args = gateway.args("/work") { put("updatedFrom", 10) }
        val result = registry.call("folderspan_files_analyze", args, caller).structuredContent!!
        assertEquals("true", result["complete"].toString())
        assertEquals("1", result["fileCount"].toString())
        assertEquals("5", result["totalSize"].toString())
        assertEquals(0, gateway.reads)

        gateway.supportsContent = false
        val request = gateway.args("/work") { put("content", "hello") }
        val error = registry.call("folderspan_files_search", request, caller).structuredContent!!
        assertEquals("unsupported", error.getValue("code").jsonPrimitive.content)
        assertEquals(MCP_METADATA_FILTER_HINT, error.getValue("message").jsonPrimitive.content)
        assertEquals(0, gateway.reads)
    }

    @Test
    fun matchesSplitUtf8AcrossRangesAndLimitsNetworkStagingToOneRead() = runTest {
        for (protocol in listOf(FileProtocol.Device, FileProtocol.Network)) {
            val gateway = SearchGateway(protocol)
            gateway.data = ("x".repeat(DEFAULT_FILE_RANGE_BYTES - 1) + "报告").encodeToByteArray()
            val registry = registry(gateway)
            val request = gateway.args { put("content", "报告") }
            val found = registry.call("folderspan_files_search", request, gateway.caller(content = true)).structuredContent!!
            assertEquals(1, found.getValue("items").jsonArray.size)
            assertEquals(if (protocol == FileProtocol.Network) 1 else 2, gateway.reads)
            if (protocol == FileProtocol.Network) {
                gateway.data = ByteArray(MAX_FILE_RANGE_BYTES + 1)
                val skipped = registry.call("folderspan_files_search", request, gateway.caller(content = true)).structuredContent!!
                assertTrue(skipped.getValue("items").jsonArray.isEmpty())
                assertEquals("false", skipped["complete"].toString())
                assertEquals(1, gateway.reads)
            }
        }
    }

    @Test
    fun disconnectAfterTheFirstResultNeverReturnsAnIncompleteSuccessPage() = runTest {
        val gateway = SearchGateway().apply { disconnectInWork = true }
        val result = registry(gateway).call("folderspan_files_search",
            gateway.args { put("recursive", true) }, gateway.caller())
        assertTrue(result.isError)
        assertTrue("not_connected" in result.toString())
        assertFalse("report.txt" in result.toString())
        assertEquals(listOf("/work", "/"), gateway.closed)
    }

    @Test
    fun cancellationClosesEveryOpenDirectory() = runTest {
        val gateway = SearchGateway()
        gateway.cancelInWork = true
        val registry = registry(gateway)
        assertFailsWith<CancellationException> {
            registry.call("folderspan_files_search", gateway.args { put("recursive", true) }, gateway.caller())
        }
        assertEquals(listOf("/work", "/"), gateway.closed)
    }

    private fun TestScope.registry(gateway: SearchGateway?): McpToolRegistry {
        val resolver = FileEndpointResolver()
        if (gateway != null) resolver.register(gateway.endpoint.protocol) { gateway }
        val submitter = FileGatewayTaskSubmitter(
            TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore()),
            FileGatewayTransferCoordinator(resolver),
            backgroundScope,
        )
        return McpToolRegistry(fileFacade = McpFileFacade(resolver, FileContentReader(resolver), submitter))
    }
}

private class SearchGateway(protocol: FileProtocol = FileProtocol.Device) : FileEndpointGateway by LocalFileEndpointGateway() {
    override val endpoint = FileEndpointRef(protocol, "source")
    override val permissions = FileEndpointPermissions.None.copy(read = true)
    override val pathSeparator = "/"
    var data = "hello".encodeToByteArray()
    val opened = mutableListOf<String>()
    val closed = mutableListOf<String>()
    var reads = 0
    var cancelInWork = false
    var disconnectInWork = false
    var supportsContent = true

    fun args(path: String = "/", block: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
        put("locator", buildJsonObject {
            put("protocol", endpoint.protocol.name)
            put("sourceId", endpoint.sourceId)
            put("path", path)
        })
        block()
    }

    fun caller(content: Boolean = false): McpTokenPrincipal {
        fun rule(action: String) = McpAccessRule(action, "source", McpAccessDecision.Allow, endpoint.protocol.name, "/")
        val rules = listOf(
            rule("files.list"), rule("files.search"), rule("files.analyze"),
            rule("files.list").copy(directory = "/private", decision = McpAccessDecision.Deny),
        ) + if (content) listOf(rule("files.read")) else emptyList()
        return McpTokenPrincipal(
            "test", "test", setOf(McpTokenScope.FilesRead, McpTokenScope.FilesSearch, McpTokenScope.FilesAnalyze),
            McpAccessPolicy(rules),
        )
    }

    private fun entry(path: String, directory: Boolean = false) = FileEndpointEntry(
        name = path.substringAfterLast('/'), path = path, isDirectory = directory, mimeType = "text/plain",
        size = if (directory) -1 else data.size.toLong(), createdAt = 1, updatedAt = 11,
        endpoint = endpoint, permissions = permissions, isHidden = false, isSymbolicLink = false, isSymbolicLinkKnown = true,
    )

    override suspend fun info(path: String) = Result.success(entry(path, directory = true))

    override suspend fun openDirectory(path: String): FileEndpointDirectory {
        opened += path
        val children = when (path) {
            "/" -> listOf(
                entry("/report.txt"), entry("/work", true), entry("/private", true),
                entry("/alias", true).copy(isSymbolicLink = true),
            )
            "/work" -> listOf(entry("/work/report.txt"), entry("/work/older.txt").copy(updatedAt = 1))
            else -> error("Access outside the allowed tree")
        }.iterator()
        return object : FileEndpointDirectory {
            override suspend fun next(): Result<FileEndpointEntry>? {
                if (cancelInWork && path == "/work") throw CancellationException("cancelled")
                if (disconnectInWork && path == "/work") {
                    return Result.failure(FileEndpointException(FileEndpointErrorCode.NotConnected, "offline"))
                }
                return if (children.hasNext()) Result.success(children.next()) else null
            }

            override fun close() {
                closed += path
            }
        }
    }

    override suspend fun readRange(path: String, offset: Long, length: Int): Result<FileRangeResult> {
        if (!supportsContent) return Result.failure(FileEndpointException(FileEndpointErrorCode.Unsupported, "metadata only"))
        reads++
        return Result.success(FileRangeResult(data.copyOfRange(offset.toInt(), offset.toInt() + length), data.size.toLong(), offset))
    }
}
