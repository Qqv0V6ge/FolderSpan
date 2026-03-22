package app.filemanager.ui.screen.main.pluginwebview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PluginPermissionRulesTest {

    @Test
    fun parsesBridgeCapabilityPermission() {
        assertEquals(PluginBridgeCapability.File, parsePluginBridgeCapabilityPermission("file"))
        assertEquals(PluginBridgeCapability.Network, parsePluginBridgeCapabilityPermission("network"))
        assertEquals(PluginBridgeCapability.Theme, parsePluginBridgeCapabilityPermission(" Theme "))
        assertEquals(null, parsePluginBridgeCapabilityPermission("/tmp/test/"))
    }

    @Test
    fun parsesExplicitWebsitePermission() {
        val rule = parsePluginPermissionRule("http://test.com/test/")
        assertTrue(rule is PluginPermissionRule.UrlPrefix)
        assertEquals("http://test.com/test/", rule.normalizedPrefix)
    }

    @Test
    fun parsesExplicitFilePermission() {
        val rule = parsePluginPermissionRule("/tmp/test/ddd")
        assertTrue(rule is PluginPermissionRule.LocalFile)
        assertEquals("/tmp/test/ddd", rule.normalizedPath)
    }

    @Test
    fun parsesExplicitDirectoryPermission() {
        val rule = parsePluginPermissionRule("/tmp/test/")
        assertTrue(rule is PluginPermissionRule.LocalDirectory)
        assertEquals("/tmp/test", rule.normalizedDirectory)
    }

    @Test
    fun rejectsWildcardPermissions() {
        assertEquals(null, parsePluginPermissionRule("https://*.example.com/*"))
        assertEquals(null, parsePluginPermissionRule("/tmp/test/*"))
    }

    @Test
    fun matchesUrlByExplicitPrefix() {
        val rule = parsePluginPermissionRule("https://api.example.com/plugin/") as PluginPermissionRule.UrlPrefix
        assertTrue(rule.matchesUrl("https://api.example.com/plugin/index.json"))
        assertFalse(rule.matchesUrl("https://api.example.com/other/index.json"))
    }

    @Test
    fun matchesLocalPathByDirectoryPrefix() {
        val rule = parsePluginPermissionRule("/tmp/test/") as PluginPermissionRule.LocalDirectory
        assertTrue(rule.matchesLocalPath("/tmp/test"))
        assertTrue(rule.matchesLocalPath("/tmp/test/child/data.json"))
        assertFalse(rule.matchesLocalPath("/tmp/other"))
    }

    @Test
    fun sessionContextAutoGrantsPluginDataAndCacheDirectories() {
        val context = PluginWebViewSessionContext(
            pluginId = "demo",
            pluginName = "Demo",
            pluginPath = "/plugins/demo",
            permissions = emptyList(),
            hostPermissions = emptyList(),
            optionalPermissions = emptyList(),
            grantedOptionalPermissions = mutableSetOf(),
        )

        assertTrue(context.isLocalPathAllowed("/plugins/demo/data/settings.json"))
        assertTrue(context.isLocalPathAllowed("/plugins/demo/cache/runtime.bin"))
        assertFalse(context.isLocalPathAllowed("/plugins/demo/index.html"))
        assertFalse(context.isLocalPathAllowed("/tmp/outside.txt"))
    }

    @Test
    fun sessionContextSeparatesBridgeCapabilitiesAndResourceScopes() {
        val context = PluginWebViewSessionContext(
            pluginId = "demo",
            pluginName = "Demo",
            pluginPath = "/plugins/demo",
            permissions = listOf("network", "path", "/tmp/base/"),
            hostPermissions = listOf("https://api.example.com/base/"),
            optionalPermissions = listOf("file", "theme"),
            grantedOptionalPermissions = mutableSetOf(),
        )

        assertTrue(context.hasBridgeCapability(PluginBridgeCapability.Network))
        assertTrue(context.hasBridgeCapability(PluginBridgeCapability.Path))
        assertFalse(context.hasBridgeCapability(PluginBridgeCapability.File))
        assertEquals("file", context.findOptionalBridgePermission(PluginBridgeCapability.File))
        assertEquals("theme", context.findOptionalBridgePermission(PluginBridgeCapability.Theme))
        assertEquals(null, context.findOptionalBridgePermission(PluginBridgeCapability.Path))
        assertTrue(context.isLocalPathAllowed("/tmp/base/readme.txt"))
        assertFalse(context.isLocalPathAllowed("/tmp/secret/notes.txt"))
        assertTrue(context.isUrlAllowed("https://api.example.com/base/list"))
        assertFalse(context.isUrlAllowed("https://api.example.com/extra/list"))
    }

    @Test
    fun sessionContextReflectsRuntimeGrantedOptionalCapabilities() {
        val context = PluginWebViewSessionContext(
            pluginId = "demo",
            pluginName = "Demo",
            pluginPath = "/plugins/demo",
            permissions = listOf("/tmp/base/"),
            hostPermissions = emptyList(),
            optionalPermissions = listOf("theme"),
            grantedOptionalPermissions = mutableSetOf(),
        )

        assertFalse(context.hasBridgeCapability(PluginBridgeCapability.Theme))
        context.grantedOptionalPermissions.add("theme")
        assertTrue(context.hasBridgeCapability(PluginBridgeCapability.Theme))
        assertEquals(null, context.findOptionalBridgePermission(PluginBridgeCapability.Theme))
    }

    @Test
    fun choosesMostSpecificPermissionRule() {
        val rules = listOfNotNull(
            parsePluginPermissionRule("/tmp/test/"),
            parsePluginPermissionRule("/tmp/test/deeper/"),
        )

        val match = findBestMatchingLocalPermission(rules, "/tmp/test/deeper/file.txt")
        assertNotNull(match)
        assertTrue(match is PluginPermissionRule.LocalDirectory)
        assertEquals("/tmp/test/deeper", match.normalizedDirectory)
    }
}
