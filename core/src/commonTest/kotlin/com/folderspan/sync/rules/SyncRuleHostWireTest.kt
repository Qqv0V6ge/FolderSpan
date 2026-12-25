package com.folderspan.sync.rules

import com.folderspan.service.webui.WebUiHostInfo
import com.folderspan.service.webui.WebUiPlatformClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncRuleHostWireTest {
    @Test
    fun scopedHostCarriesExplicitDirectoriesAndDoesNotUseLegacyPathsAsFallbacks() {
        val oldHost = """{"separator":"/","home":"/scoped","cache":"/session-cache","app":"/scoped","roots":[{"path":"/scoped","totalSpace":0,"freeSpace":0}]}"""
        val json = WebUiPlatformClient.json
        assertTrue(json.decodeFromString<WebUiHostInfo>(oldHost).toSyncRuleEnvironment().directories.isEmpty())
        val linux = oldHost.dropLast(1) + ""","os":"linux","osVersion":"6.17","arch":"arm64","deviceType":"headless","deviceId":"host-id","deviceName":"NAS","directories":{"photos":"/scoped/照片"}}"""
        val host = json.decodeFromString<WebUiHostInfo>(linux)
        assertTrue(host.copy(roots = emptyList()).toSyncRuleEnvironment().directories.isEmpty())
        val mixed = host.copy(cache = "/scoped/cache", directories = host.directories + mapOf(
            "documents" to "/scoped-other/私人",
            "temporary" to "/scoped/cache/tmp",
            "downloads" to "/scoped/../private",
            "backup" to "/scoped/未经选择",
        ))
        assertEquals(host.directories, mixed.toSyncRuleEnvironment().directories)
        assertEquals(
            SyncRuleEnvironment("linux", "6.17", "arm64", "NAS", "headless", mapOf("photos" to "/scoped/照片"), "host-id"),
            json.decodeFromString<WebUiHostInfo>(json.encodeToString(WebUiHostInfo.serializer(), host)).toSyncRuleEnvironment(),
        )
    }
}
