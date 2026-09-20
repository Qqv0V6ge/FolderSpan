package com.folderspan.service.mcp.http

import com.folderspan.service.mcp.McpServerSettings
import com.folderspan.service.webui.AttachedMcpHttpSupport

actual class McpHttpService actual constructor(
    @Suppress("unused") handler: McpHttpRequestHandler,
) : McpHttpServiceInterface {
    private val unsupported = McpHttpServiceStatus(
        supported = false,
        running = false,
        errorCode = "unsupported",
        errorMessage = "MCP HTTP service is not supported on Wasm",
    )

    actual override suspend fun start(settings: McpServerSettings): McpHttpServiceStatus =
        AttachedMcpHttpSupport.apply(settings) ?: unsupported

    actual override suspend fun stop(): McpHttpServiceStatus =
        AttachedMcpHttpSupport.apply(
            McpServerSettings(enabled = false, port = status().port ?: 52137, lanAccess = false),
        ) ?: unsupported

    actual override suspend fun restart(settings: McpServerSettings): McpHttpServiceStatus = start(settings)

    actual override fun status(): McpHttpServiceStatus = AttachedMcpHttpSupport.statusOrNull() ?: unsupported
}
