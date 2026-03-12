package app.filemanager.ui.screen.main.pluginwebview

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginWebViewRequestPolicyTest {

    @Test
    fun allowsLocalSchemes() {
        assertTrue(PluginWebViewRequestPolicy.isAllowed("file:///tmp/plugin/index.html"))
        assertTrue(PluginWebViewRequestPolicy.isAllowed("about:blank"))
        assertTrue(PluginWebViewRequestPolicy.isAllowed("data:text/plain;base64,SGVsbG8="))
        assertTrue(PluginWebViewRequestPolicy.isAllowed("blob:file:///tmp/plugin/runtime"))
    }

    @Test
    fun rejectsExternalSchemes() {
        assertFalse(PluginWebViewRequestPolicy.isAllowed("https://example.com"))
        assertFalse(PluginWebViewRequestPolicy.isAllowed("http://example.com"))
        assertFalse(PluginWebViewRequestPolicy.isAllowed("wss://example.com/socket"))
        assertFalse(PluginWebViewRequestPolicy.isAllowed("ws://example.com/socket"))
        assertFalse(PluginWebViewRequestPolicy.isAllowed("ftp://example.com/archive.zip"))
    }

    @Test
    fun rejectsBlankAndUnknownValues() {
        assertFalse(PluginWebViewRequestPolicy.isAllowed(""))
        assertFalse(PluginWebViewRequestPolicy.isAllowed("   "))
        assertFalse(PluginWebViewRequestPolicy.isAllowed("example.com/plugin.js"))
        assertFalse(PluginWebViewRequestPolicy.isAllowed("mailto:test@example.com"))
    }

    @Test
    fun allowsHttpRequestsWhenPrefixMatches() {
        assertTrue(
            PluginWebViewRequestPolicy.isAllowed(
                url = "https://api.example.com/plugin/manifest.json",
                allowedUrlPrefixes = listOf("https://api.example.com/plugin/"),
            )
        )
        assertFalse(
            PluginWebViewRequestPolicy.isAllowed(
                url = "https://api.example.com/other/manifest.json",
                allowedUrlPrefixes = listOf("https://api.example.com/plugin/"),
            )
        )
    }
}
