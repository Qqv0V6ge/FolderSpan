package app.filemanager.ui.screen.main.pluginwebview.page

import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewBridge
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewSessionContext
import io.github.kdroidfilter.webview.jsbridge.IJsMessageHandler
import io.github.kdroidfilter.webview.jsbridge.JsMessage
import io.github.kdroidfilter.webview.web.WebViewNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class PluginPreferencesJsBridgeHandler(
    private val scope: CoroutineScope,
    private val sessionContext: PluginWebViewSessionContext?,
) : IJsMessageHandler {
    override fun methodName(): String = PluginWebViewBridge.PLUGIN_PREFERENCES_HANDLER

    override fun handle(
        message: JsMessage,
        navigator: WebViewNavigator?,
        callback: (String) -> Unit,
    ) {
        scope.launch {
            callback(PluginWebViewBridge.executePluginBridgeCall(sessionContext, methodName(), message.params))
        }
    }
}
