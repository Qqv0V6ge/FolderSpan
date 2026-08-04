package com.folderspan.service.mcp

import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class McpServerSettingsTest {
    @Test
    fun defaultsAreDisabledAndUseIndependentPort() {
        SettingsUtils.init(MapSettings())

        val defaults = McpServerSettingsStore().read()
        assertEquals(McpServerSettings(), defaults)
        assertEquals(52137, defaults.port)
    }

    @Test
    fun valuesPersistAndOriginsAreNormalizedWithoutEnteringSyncWhitelist() {
        val settings = MapSettings()
        SettingsUtils.init(settings)
        val stored = McpServerSettingsStore().write(
            McpServerSettings(
                enabled = true,
                port = 13041,
                allowedOrigins = listOf(" https://lan.example/ ", "https://LAN.example", ""),
            ),
        )

        assertTrue(stored.enabled)
        assertEquals(13041, stored.port)
        assertEquals(listOf("https://lan.example"), stored.allowedOrigins)
        assertEquals(stored, McpServerSettingsStore().read())

        val syncableKeys = SettingsUtils.syncableSettings.map { item -> item.key }.toSet()
        assertFalse(SettingsUtils.KEY_MCP_ENABLED in syncableKeys)
        assertFalse(SettingsUtils.KEY_MCP_PORT in syncableKeys)
        assertFalse(SettingsUtils.KEY_MCP_ALLOWED_ORIGINS in syncableKeys)
        assertTrue(settings.keys.none { key -> key.contains("token", ignoreCase = true) || key.contains("secret", ignoreCase = true) })
    }

    @Test
    fun invalidPortIsRejected() {
        SettingsUtils.init(MapSettings())

        assertFailsWith<IllegalArgumentException> {
            McpServerSettingsStore().write(McpServerSettings(port = 0))
        }
    }

    @Test
    fun invalidOriginIsRejected() {
        SettingsUtils.init(MapSettings())

        assertTrue(isValidMcpOrigin("https://lan.example:52137"))
        assertTrue(isValidMcpOrigin("http://[::1]:52137"))
        assertFalse(isValidMcpOrigin("https://lan.example/path"))
        assertFalse(isValidMcpOrigin("http://:52137"))
        assertFailsWith<IllegalArgumentException> {
            McpServerSettingsStore().write(
                McpServerSettings(allowedOrigins = listOf("javascript://lan.example"))
            )
        }
    }
}
