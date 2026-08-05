package com.folderspan.service.mcp.tools

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpTokenScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpFileWriteToolTest {
    @Test
    fun toolsRequireFilesWriteAndExposeStrictSchemas() = runTest {
        val registry = McpToolRegistry()
        val directory = Files.createTempDirectory("mcp-write-tool-schema-").toFile()
        try {
            val target = File(directory, "notes.txt")
            val readToolNames = registry.list(setOf(McpTokenScope.FilesRead)).map { definition -> definition.name }
            val writeTools = registry.list(setOf(McpTokenScope.FilesWrite))
            val writeToolNames = writeTools.map { definition -> definition.name }

            assertFalse("folderspan_file_write" in readToolNames)
            assertFalse("folderspan_directory_create" in readToolNames)
            assertTrue("folderspan_file_write" in writeToolNames)
            assertTrue("folderspan_directory_create" in writeToolNames)
            assertTrue(writeTools.single { it.name == "folderspan_file_write" }.annotations?.destructiveHint == true)

            val writeSchema = writeTools.single { it.name == "folderspan_file_write" }.inputSchema
            assertEquals(false, writeSchema["additionalProperties"]?.jsonPrimitive?.content?.toBoolean())
            assertTrue(writeSchema["required"]?.toString()?.contains("data") == true)
            assertTrue(writeSchema["properties"]?.jsonObject?.keys?.containsAll(
                setOf("locator", "data", "encoding", "mode", "expectedSize", "expectedUpdatedAt")
            ) == true)

            val denied = registry.call("folderspan_file_write", writeArgs(target, "hello"), emptySet())
            assertTrue(denied.isError)
            assertEquals("permission_denied", denied.structuredContent?.get("code")?.jsonPrimitive?.content)
            assertFalse(target.exists())

            val unknownArgument = registry.call(
                "folderspan_file_write",
                buildJsonObject {
                    put("locator", locatorObject(target))
                    put("data", "hello")
                    put("unknown", true)
                },
                setOf(McpTokenScope.FilesWrite),
            )
            assertToolError(unknownArgument, "invalid_argument")

            val missingData = registry.call(
                "folderspan_file_write",
                buildJsonObject { put("locator", locatorObject(target)) },
                setOf(McpTokenScope.FilesWrite),
            )
            assertToolError(missingData, "invalid_argument")

            val invalidMode = registry.call(
                "folderspan_file_write",
                writeArgs(target, "hello", mode = "patch"),
                setOf(McpTokenScope.FilesWrite),
            )
            assertToolError(invalidMode, "invalid_argument")

            val negativePrecondition = registry.call(
                "folderspan_file_write",
                buildJsonObject {
                    put("locator", locatorObject(target))
                    put("data", "hello")
                    put("expectedSize", -1)
                },
                setOf(McpTokenScope.FilesWrite),
            )
            assertToolError(negativePrecondition, "invalid_argument")

            val emptyDataPassedSchema = registry.call(
                "folderspan_file_write",
                writeArgs(target, ""),
                setOf(McpTokenScope.FilesWrite),
            )
            assertToolError(emptyDataPassedSchema, "internal_error")

            val directoryPassedSchema = registry.call(
                "folderspan_directory_create",
                buildJsonObject { put("locator", locatorObject(File(directory, "created"))) },
                setOf(McpTokenScope.FilesWrite),
            )
            assertToolError(directoryPassedSchema, "internal_error")
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun writeArgs(file: File, data: String, mode: String? = null) = buildJsonObject {
        put("locator", locatorObject(file))
        put("data", data)
        mode?.let { value -> put("mode", value) }
    }

    private fun locatorObject(file: File) = buildJsonObject {
        put("protocol", FileProtocol.Local.name)
        put("path", file.absolutePath)
    }

    private fun assertToolError(result: com.folderspan.service.mcp.protocol.McpCallToolResult, code: String) {
        assertTrue(result.isError)
        assertEquals(code, result.structuredContent?.get("code")?.jsonPrimitive?.content)
    }
}
