package com.folderspan.service.webui

import com.folderspan.service.mcp.McpServerSettings
import com.folderspan.service.mcp.http.McpHttpServiceStatus

object AttachedMcpHttpSupport {
    fun statusOrNull(): McpHttpServiceStatus? {
        if (!WebUiAttachment.isAttached) return null
        val snapshot = WebUiAttachment.lastSnapshot?.mcp ?: return McpHttpServiceStatus(
            supported = true,
            running = false,
        )
        return snapshot.toMcpHttpServiceStatus()
    }

    suspend fun apply(settings: McpServerSettings): McpHttpServiceStatus? {
        val host = WebUiAttachment.activeHost() ?: return statusOrNull()
        host.configureMcp(settings.enabled, settings.port, settings.lanAccess)
        return statusOrNull()
    }
}
