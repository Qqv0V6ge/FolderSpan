package app.filemanager.ui.screen.main.pluginwebview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class PluginDebugWidgetTest {
    @Test
    fun normalizesHttpUrlAndExtractsOriginPermission() {
        val url = normalizeDebugWidgetHttpUrl("  http://LOCALHOST:3000/widget/index.html?mode=debug  ")

        assertEquals("http://localhost:3000/widget/index.html?mode=debug", url)
        assertEquals("http://localhost:3000/", resolveDebugWidgetOriginPermission(url.orEmpty()))
    }

    @Test
    fun rejectsNonHttpDebugWidgetUrl() {
        assertEquals(null, normalizeDebugWidgetHttpUrl(""))
        assertEquals(null, normalizeDebugWidgetHttpUrl("https://localhost:3000/widget"))
        assertEquals(null, normalizeDebugWidgetHttpUrl("localhost:3000/widget"))
    }

    @Test
    fun resolvesManifestUrlFromEntryOrManifestAddress() {
        assertEquals(
            "http://127.0.0.1:5173/widget/manifest.json",
            resolveDebugWidgetManifestUrl("http://127.0.0.1:5173/widget/index.html?mode=debug")
        )
        assertEquals(
            "http://127.0.0.1:5173/widget/manifest.json",
            resolveDebugWidgetManifestUrl("http://127.0.0.1:5173/widget")
        )
        assertEquals(
            "http://127.0.0.1:5173/widget/manifest.json",
            resolveDebugWidgetManifestUrl("http://127.0.0.1:5173/widget/manifest.json")
        )
    }

    @Test
    fun loadsRemoteManifestAndBuildsSessionContext() = runBlocking {
        val manifestInfo = loadDebugWidgetRemoteManifestInfo("http://127.0.0.1:5173/widget/index.html?mode=debug") { url ->
            assertEquals("http://127.0.0.1:5173/widget/manifest.json", url)
            """
                {
                  "manifest_version": 1,
                  "id": "debug-plugin",
                  "name": "Debug Plugin",
                  "version": "1.0.0",
                  "entry": "index.html",
                  "permissions": ["network", "path", "/tmp/debug/"],
                  "host_permissions": ["http://api.local/"],
                  "optional_permissions": ["file"]
                }
            """.trimIndent()
        }
        val context = buildDebugWidgetSessionContext(manifestInfo)

        assertFalse(context.allowOpenDetails)
        assertEquals("Debug Plugin", context.pluginName)
        assertEquals(listOf("network", "path", "/tmp/debug/"), context.permissions)
        assertEquals(listOf("file"), context.optionalPermissions)
        assertTrue(context.hasBridgeCapability(PluginBridgeCapability.Network))
        assertTrue(context.hasBridgeCapability(PluginBridgeCapability.Path))
        assertEquals("file", context.findOptionalBridgePermission(PluginBridgeCapability.File))
        assertEquals("http://127.0.0.1:5173/widget/index.html", manifestInfo.entryUrl)
        assertTrue(context.isUrlAllowed("http://127.0.0.1:5173/assets/app.js"))
        assertTrue(context.isUrlAllowed("http://127.0.0.1:5173/api/ping"))
        assertTrue(context.isUrlAllowed("http://api.local/ping"))
        assertFalse(context.isUrlAllowed("http://127.0.0.1:8080/api/ping"))
    }

    @Test
    fun rejectsInvalidRemoteManifest() {
        runBlocking {
            assertFailsWith<IllegalArgumentException> {
                loadDebugWidgetRemoteManifestInfo("http://127.0.0.1:5173/widget/index.html") {
                    """{"manifest_version":1,"id":"debug-plugin","name":"","version":"1.0.0","entry":"index.html"}"""
                }
            }
        }
    }
}
