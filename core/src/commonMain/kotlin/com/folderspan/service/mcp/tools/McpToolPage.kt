package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpOpaqueCursor
import com.folderspan.service.mcp.automation.McpPage
import com.folderspan.service.mcp.protocol.McpJson
import com.folderspan.service.mcp.protocol.McpToolDefinition
import korlibs.crypto.sha256
import kotlinx.serialization.encodeToString

data class McpToolPage(
    val tools: List<McpToolDefinition>,
    val nextCursor: String?,
    val definitionVersion: String,
)

internal fun String.catalogDigest(): String = encodeToByteArray().sha256().hexLower.take(32)

internal fun List<McpToolDefinition>.definitionVersion(): String = McpJson.encodeToString(this).catalogDigest()

internal fun <T> List<T>.catalogPage(
    caller: McpTokenPrincipal,
    version: String,
    cursor: String?,
    limit: Int?,
): McpPage<T> {
    val grants = caller.scopes.map { it.value }.sorted().joinToString(",")
    val prefix = "${caller.lookupId}:${caller.generation}:$grants:$version".catalogDigest() + ":"
    val offset = cursor?.let {
        require(it.startsWith(prefix) && it.length > prefix.length) { "invalid or expired catalog cursor" }
        it.removePrefix(prefix)
    }
    val page = try {
        McpOpaqueCursor.page(this, offset, limit)
    } catch (_: McpAutomationException) {
        throw IllegalArgumentException("invalid or expired catalog cursor")
    }
    return page.copy(nextCursor = page.nextCursor?.let { prefix + it })
}
