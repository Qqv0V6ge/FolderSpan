package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.automation.McpFileFacade

internal actual fun McpToolRegistry.archiveTools(fileFacade: () -> McpFileFacade): List<McpRegisteredTool> = emptyList()
