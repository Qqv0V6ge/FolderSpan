package app.filemanager.ui.screen.main.pluginwebview

import kotlin.test.Test
import kotlin.test.assertTrue

class PluginWebViewNetworkGuardScriptTest {

    @Test
    fun scriptContainsCriticalNetworkApis() {
        val script = buildPluginWebViewNetworkGuardScript()

        assertTrue(script.contains(PLUGIN_WEBVIEW_NETWORK_GUARD_LOG_HANDLER))
        assertTrue(script.contains("emitGuardLog"))
        assertTrue(script.contains("window.fetch"))
        assertTrue(script.contains("XMLHttpRequest.prototype.open"))
        assertTrue(script.contains("installConstructorGuard('WebSocket')"))
        assertTrue(script.contains("installConstructorGuard('EventSource')"))
        assertTrue(script.contains("navigator.sendBeacon"))
        assertTrue(script.contains("navigator.serviceWorker.register"))
    }

    @Test
    fun scriptContainsNavigationAndResourceGuards() {
        val script = buildPluginWebViewNetworkGuardScript()

        assertTrue(script.contains("window.open"))
        assertTrue(script.contains("window.location.assign"))
        assertTrue(script.contains("window.location.replace"))
        assertTrue(script.contains("HTMLScriptElement"))
        assertTrue(script.contains("HTMLImageElement"))
        assertTrue(script.contains("HTMLIFrameElement"))
        assertTrue(script.contains("HTMLLinkElement"))
        assertTrue(script.contains("HTMLFormElement"))
        assertTrue(script.contains("Element.prototype.setAttribute"))
    }

    @Test
    fun scriptEmbedsAllowedSchemesAndGuardMarker() {
        val script = buildPluginWebViewNetworkGuardScript()

        assertTrue(script.contains(PLUGIN_WEBVIEW_NETWORK_GUARD_MARKER))
        PluginWebViewRequestPolicy.allowedSchemes.forEach { scheme ->
            assertTrue(script.contains("'$scheme'"))
        }
    }

    @Test
    fun scriptEmbedsContentSecurityPolicy() {
        val script = buildPluginWebViewNetworkGuardScript(
            allowedUrlPrefixes = listOf("https://api.example.com/plugin/")
        )

        assertTrue(script.contains("Content-Security-Policy"))
        assertTrue(script.contains("connect-src 'self' file: data: blob: about: https://api.example.com;"))
        assertTrue(script.contains("form-action 'self' file: data: blob: about: https://api.example.com;"))
    }

    @Test
    fun scriptEmbedsAllowedUrlPrefixes() {
        val script = buildPluginWebViewNetworkGuardScript(
            allowedUrlPrefixes = listOf("https://api.example.com/plugin/")
        )

        assertTrue(script.contains("ALLOWED_URL_PREFIXES"))
        assertTrue(script.contains("https://api.example.com/plugin/"))
    }

    @Test
    fun bridgeScriptExposesPluginManagedPathApis() {
        val script = buildPluginWebViewBridgeInjectionScript()

        assertTrue(script.contains("device.getPlatformType"))
        assertTrue(script.contains("device.getSocketDevice"))
        assertTrue(script.contains("path.getPluginDataPath"))
        assertTrue(script.contains("path.getPluginCachePath"))
        assertTrue(script.contains("preferences.getString"))
        assertTrue(script.contains("preferences.putString"))
        assertTrue(script.contains("preferences.removeByPrefix"))
    }
}
