package com.folderspan.service.mcp.tools

import com.folderspan.service.data.DeviceTransportType
import com.folderspan.service.mcp.auth.McpTokenScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class McpLegacyToolSnapshotTest {
    private val hasP2p = DeviceTransportType.entries.any { it.name == "P2p" }

    @Test
    fun originalPermissionsKeepTheirExactToolSets() {
        val toolsByPermission = mapOf(
            "bookmarks.read" to setOf("bookmarks_list"),
            "bookmarks.write" to setOf("bookmarks_create", "bookmarks_update", "bookmarks_delete"),
            "favorites.read" to setOf("favorites_list"),
            "favorites.write" to setOf("favorites_add", "favorites_remove", "favorites_pin"),
            "recents.read" to setOf("recents_list"),
            "recents.write" to setOf("recents_delete", "recents_clear"),
            "tasks.read" to setOf("tasks_list", "tasks_get"),
            "tasks.control" to setOf("tasks_pause", "tasks_resume", "tasks_cancel", "tasks_delete"),
            "devices.read" to if (hasP2p) setOf("devices_list", "p2p_devices_list") else setOf("devices_list"),
            "devices.connect" to if (hasP2p) setOf("device_connect", "p2p_device_connect") else setOf("device_connect"),
            "networks.read" to setOf("networks_list"),
            "networks.connect" to setOf("network_connect"),
            "sync.read" to setOf("sync_list"),
            "sync.run" to setOf("sync_run"),
            "files.read" to setOf(
                "files_list", "file_info", "file_read", "favorites_add", "favorites_remove",
                "files_share_link", "files_share_device",
            ),
            "files.write" to setOf("file_write", "directory_create", "file_rename", "files_copy", "files_move", "files_delete"),
            "files.share" to setOf("files_share_link", "files_share_device"),
        )
        val scopes = toolsByPermission.keys.map { assertNotNull(McpTokenScope.fromValue(it), it) }.toSet()
        val registry = McpToolRegistry()
        val expected = toolsByPermission.values.flatten().toSet()
        assertEquals(if (hasP2p) 36 else 34, expected.size)
        assertEquals(expected.map { "folderspan_$it" }.toSet(), registry.list(scopes).map { it.name }.toSet())

        for (scope in scopes) {
            val visible = registry.list(scopes - scope).map { it.name }.toSet()
            val remaining = expected - toolsByPermission.getValue(scope.value)
            assertEquals(remaining.map { "folderspan_$it" }.toSet(), visible, scope.value)
        }
    }

    @Test
    fun oldDeviceNamesResolveOnlyToTheirMatchingProTools() {
        for (name in listOf("devices_list", "device_connect")) {
            assertEquals(if (hasP2p) "folderspan_p2p_$name" else null, deviceToolAlias("folderspan_webrtc_$name"))
        }
    }
}
