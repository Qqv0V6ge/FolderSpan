package com.folderspan.service.mcp.tools

import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.file.DEFAULT_FILE_RANGE_BYTES
import com.folderspan.service.mcp.file.FileEndpointEntry
import com.folderspan.service.mcp.file.FileEndpointErrorCode
import com.folderspan.service.mcp.file.FileEndpointException
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.file.MAX_FILE_RANGE_BYTES
import com.folderspan.service.mcp.file.joinEndpointPath
import com.folderspan.service.mcp.file.validateEndpointLeafName
import com.folderspan.utils.FileSensitivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8

private const val CONTENT_BUDGET = 64L * 1024 * 1024
private const val MAX_DEPTH = 128
internal const val MCP_METADATA_FILTER_HINT = "Content search unavailable. Omit content and filter by name, type, mimeType, size or updated time."

internal fun McpToolRegistry.searchTools(fileFacade: () -> McpFileFacade): List<McpRegisteredTool> {
    val schema = objectSchema(
        mapOf(
            "locator" to locatorObjectSchema(),
            "recursive" to booleanSchema(),
            "name" to stringSchema(1, 256),
            "type" to enumSchema(listOf("file", "directory")),
            "mimeType" to stringSchema(1, 256),
            "minSize" to integerSchema(0),
            "maxSize" to integerSchema(0),
            "updatedFrom" to integerSchema(0),
            "updatedTo" to integerSchema(0),
            "content" to stringSchema(1, 1024),
        ) + pageProperties(),
        setOf("locator"),
    )
    return listOf(
        tool(
            "folderspan_files_search",
            "Search visible entries under locator. Name is a substring. Recursion and literal UTF-8 content search are opt-in.",
            McpTokenScope.FilesSearch, schema, readOnly = true, extraScopes = setOf(McpTokenScope.FilesRead),
        ) { args -> scanFiles(fileFacade(), args, analyze = false) },
        tool(
            "folderspan_files_analyze",
            "Count matching files, directories and bytes. Items page through MIME type counts. Check complete for skipped entries.",
            McpTokenScope.FilesAnalyze, schema, readOnly = true, extraScopes = setOf(McpTokenScope.FilesRead),
        ) { args -> scanFiles(fileFacade(), args, analyze = true) },
    )
}

private suspend fun McpTokenPrincipal.scanFiles(facade: McpFileFacade, args: JsonObject, analyze: Boolean): JsonObject {
    val action = if (analyze) "files.analyze" else "files.search"
    val root = args.locator()
    val page = McpPageWindow(this, action, args)
    val recursive = args.boolean("recursive") == true
    val name = args.string("name")
    val type = args.string("type")
    val mime = args.string("mimeType")
    val content = args.string("content")?.encodeUtf8()
    val sizes = (args.long("minSize") ?: Long.MIN_VALUE)..(args.long("maxSize") ?: Long.MAX_VALUE)
    val dates = (args.long("updatedFrom") ?: Long.MIN_VALUE)..(args.long("updatedTo") ?: Long.MAX_VALUE)
    if (sizes.isEmpty() || dates.isEmpty() || type == "directory" && content != null) {
        throw McpAutomationException("invalid_argument", "incompatible file filters")
    }
    access(action, root).requireAccess()
    access("files.list", root).requireAccess()
    if (content != null) {
        val decision = access("files.read", root)
        if (decision == McpAccessDecision.Deny) throw McpAutomationException("permission_denied", MCP_METADATA_FILTER_HINT)
        decision.requireAccess()
    }
    currentCoroutineContext().ensureActive()
    val (gateway, rootPath) = facade.resolver.resolve(root)
    if (!gateway.permissions.read) throw McpAutomationException("permission_denied", "endpoint does not allow listing")
    val separator = gateway.pathSeparator
    if (root.endpoint.protocol != FileProtocol.Local && rootPath != separator && !rootPath.endsWith(":$separator")) {
        val start = gateway.info(rootPath).getOrThrow()
        if (start.path != rootPath || start.endpoint != root.endpoint || start.isSymbolicLink || !start.isSymbolicLinkKnown ||
            !start.permissions.read || start.sensitivity != FileSensitivity.None
        ) throw McpAutomationException("permission_denied", "search root is not accessible")
        if (!start.isDirectory) throw McpAutomationException("invalid_argument", "search root must be a directory")
    }
    val matches = ArrayList<FileEndpointEntry>(page.limit)
    val byType = mutableMapOf<String, Long>()
    var files = 0L
    var directories = 0L
    var bytes = 0L
    var complete = true
    var remaining = CONTENT_BUDGET

    suspend fun containsText(locator: FileLocator, size: Long): Boolean {
        val pattern = content ?: return true
        val stage = locator.endpoint.protocol == FileProtocol.Network
        // Network range reads stage the entire file. Limit these to one bounded request per file.
        if (size < 0 || size > remaining || stage && size > MAX_FILE_RANGE_BYTES) {
            complete = false
            return false
        }
        if (stage) remaining -= size
        val buffer = Buffer()
        var offset = 0L
        while (offset < size) {
            currentCoroutineContext().ensureActive()
            if (access("files.read", locator) != McpAccessDecision.Allow) {
                complete = false
                return false
            }
            val length = if (stage) size.toInt() else minOf(DEFAULT_FILE_RANGE_BYTES.toLong(), size - offset).toInt()
            val range = gateway.readRange(locator.path, offset, length).getOrElse { error ->
                if (error is FileEndpointException &&
                    (error.code == FileEndpointErrorCode.PermissionDenied || error.code == FileEndpointErrorCode.Unsupported)
                ) throw McpAutomationException(error.code.wireValue, MCP_METADATA_FILTER_HINT)
                throw error
            }
            if (range.totalSize != size || range.offset != offset || range.bytes.size !in 1..length ||
                stage && range.bytes.size != length
            ) {
                complete = false
                return false
            }
            offset += range.bytes.size
            if (!stage) remaining -= range.bytes.size
            buffer.write(range.bytes)
            if (buffer.indexOf(pattern) >= 0) return true
            // Keep a possible prefix of a match spanning two chunks.
            if (buffer.size >= pattern.size) buffer.skip(buffer.size - pattern.size + 1L)
        }
        return false
    }

    suspend fun visit(path: String, depth: Int) {
        if (depth > MAX_DEPTH) {
            complete = false
            return
        }
        gateway.openDirectory(path).use { directory ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val next = directory.next() ?: break
                val error = next.exceptionOrNull()
                if (error is CancellationException) throw error
                if (error is FileEndpointException && error.code == FileEndpointErrorCode.NotConnected) throw error
                if (error != null) {
                    complete = false
                    continue
                }
                try {
                    val entry = next.getOrThrow()
                    validateEndpointLeafName(entry.name)
                    val locator = FileLocator(root.endpoint, entry.path)
                    if (entry.endpoint != root.endpoint || entry.path != joinEndpointPath(path, entry.name, separator) ||
                        entry.sensitivity != FileSensitivity.None || !entry.isSymbolicLinkKnown || entry.isSymbolicLink ||
                        !entry.permissions.read || access(action, locator) != McpAccessDecision.Allow ||
                        access("files.list", locator) != McpAccessDecision.Allow
                    ) {
                        complete = false
                        continue
                    }
                    if (entry.isDirectory && recursive) visit(entry.path, depth + 1)
                    if (name != null && !entry.name.contains(name, ignoreCase = true) ||
                        type != null && (type == "directory") != entry.isDirectory ||
                        mime != null && !mime.equals(entry.mimeType, ignoreCase = true) ||
                        entry.size !in sizes || entry.updatedAt !in dates ||
                        content != null && (entry.isDirectory || !containsText(locator, entry.size))
                    ) continue

                    if (!analyze && files + directories >= page.offset && matches.size < page.limit) matches.add(entry)
                    if (entry.isDirectory) {
                        directories++
                    } else {
                        files++
                        if (entry.size < 0 || entry.size > Long.MAX_VALUE - bytes) complete = false else bytes += entry.size
                        if (analyze) {
                            val key = entry.mimeType.lowercase().ifBlank { "application/octet-stream" }
                            byType[key] = (byType[key] ?: 0L) + 1L
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: FileEndpointException) {
                    if (failure.code == FileEndpointErrorCode.NotConnected) throw failure
                    complete = false
                }
            }
        }
    }

    visit(rootPath, 0)
    if (page.offset > (if (analyze) byType.size.toLong() else files + directories)) {
        throw McpAutomationException("invalid_argument", "cursor is out of range")
    }
    val result = if (analyze) {
        val types = byType.entries.sortedBy { it.key }.drop(page.offset).take(page.limit).map { (mimeType, count) ->
            buildJsonObject {
                put("mimeType", mimeType)
                put("fileCount", count)
            }
        }
        json(page.result(types, page.offset + types.size < byType.size))
    } else {
        json(page.result(matches, page.offset + matches.size < files + directories))
    }
    return buildJsonObject {
        result.jsonObject.forEach { (key, value) -> put(key, value) }
        put("complete", complete)
        if (analyze) {
            put("fileCount", files)
            put("directoryCount", directories)
            put("totalSize", bytes)
        }
    }
}
