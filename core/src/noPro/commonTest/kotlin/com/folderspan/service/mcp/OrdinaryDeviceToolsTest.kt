package com.folderspan.service.mcp

import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.tools.McpToolRegistry
import kotlin.test.Test
import kotlin.test.assertEquals

class OrdinaryDeviceToolsTest {
    @Test
    fun onlyLocalDeviceToolsAreAvailable() {
        val names = McpToolRegistry().list(setOf(McpTokenScope.DevicesRead, McpTokenScope.DevicesConnect))
            .map { it.name }.toSet()
        assertEquals(setOf("folderspan_devices_list", "folderspan_device_connect"), names)
    }
}
