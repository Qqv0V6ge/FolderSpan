package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.automation.McpAutomationFacade

internal fun deviceToolAlias(name: String): String? = null

internal fun McpToolRegistry.additionalDeviceTools(facade: () -> McpAutomationFacade): List<McpRegisteredTool> =
    emptyList()
