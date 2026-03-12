package app.filemanager.ui.screen.main.pluginwebview.page

import app.filemanager.ui.screen.main.pluginwebview.PLUGIN_WEBVIEW_RUNTIME_LOG_HANDLER
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewRuntimeLogPayload
import app.filemanager.utils.LogKit
import io.github.kdroidfilter.webview.jsbridge.IJsMessageHandler
import io.github.kdroidfilter.webview.jsbridge.JsMessage
import io.github.kdroidfilter.webview.web.WebViewNavigator
import kotlinx.serialization.json.Json

internal class PluginRuntimeLogJsBridgeHandler : IJsMessageHandler {
    override fun methodName(): String = PLUGIN_WEBVIEW_RUNTIME_LOG_HANDLER

    override fun handle(
        message: JsMessage,
        navigator: WebViewNavigator?,
        callback: (String) -> Unit,
    ) {
        val payload = Json.decodeFromString<PluginWebViewRuntimeLogPayload>(message.params)
        val details = buildString {
            append("Plugin WebView 运行时日志: level=${payload.level} kind=${payload.kind} message=${payload.message}")
            payload.url?.takeIf { it.isNotBlank() }?.let { value -> append(" url=$value") }
            payload.source?.takeIf { it.isNotBlank() }?.let { value -> append(" source=$value") }
            if (payload.line != null || payload.column != null) {
                append(" position=${payload.line ?: -1}:${payload.column ?: -1}")
            }
            payload.stack?.takeIf { it.isNotBlank() }?.let { value -> append(" stack=$value") }
        }

        when (payload.level.lowercase()) {
            "error" -> LogKit.e(details)
            "warn" -> LogKit.w(details)
            else -> LogKit.i(details)
        }
        callback("")
    }
}
