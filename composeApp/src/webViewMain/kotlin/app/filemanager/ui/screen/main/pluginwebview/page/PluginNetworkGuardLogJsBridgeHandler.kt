package app.filemanager.ui.screen.main.pluginwebview.page

import app.filemanager.ui.screen.main.pluginwebview.PLUGIN_WEBVIEW_NETWORK_GUARD_LOG_HANDLER
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewNetworkGuardLogPayload
import app.filemanager.utils.LogKit
import io.github.kdroidfilter.webview.jsbridge.IJsMessageHandler
import io.github.kdroidfilter.webview.jsbridge.JsMessage
import io.github.kdroidfilter.webview.web.WebViewNavigator
import kotlinx.serialization.json.Json

internal class PluginNetworkGuardLogJsBridgeHandler : IJsMessageHandler {
    override fun methodName(): String = PLUGIN_WEBVIEW_NETWORK_GUARD_LOG_HANDLER

    override fun handle(
        message: JsMessage,
        navigator: WebViewNavigator?,
        callback: (String) -> Unit,
    ) {
        val payload = Json.decodeFromString<PluginWebViewNetworkGuardLogPayload>(message.params)
        LogKit.w("Plugin WebView 已拦截外部请求: kind=${payload.kind}, target=${payload.target}")
        callback("")
    }
}
