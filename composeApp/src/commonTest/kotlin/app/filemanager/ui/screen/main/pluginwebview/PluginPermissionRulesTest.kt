package app.filemanager.ui.screen.main.pluginwebview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PluginPermissionRulesTest {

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
            mandatoryPermissions = emptyList(),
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
    fun sessionContextFindsOptionalPermissions() {
        val context = PluginWebViewSessionContext(
            pluginId = "demo",
            pluginName = "Demo",
            pluginPath = "/plugins/demo",
            mandatoryPermissions = listOf("/tmp/base/"),
            hostPermissions = listOf("https://api.example.com/base/"),
            optionalPermissions = listOf("/tmp/secret/", "https://api.example.com/extra/"),
            grantedOptionalPermissions = mutableSetOf(),
        )

        assertEquals("/tmp/secret/", context.findOptionalLocalPermission("/tmp/secret/notes.txt"))
        assertEquals("https://api.example.com/extra/", context.findOptionalUrlPermission("https://api.example.com/extra/list"))
        assertEquals(null, context.findOptionalLocalPermission("/tmp/base/readme.txt"))
        assertEquals(null, context.findOptionalUrlPermission("https://api.example.com/base/list"))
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
