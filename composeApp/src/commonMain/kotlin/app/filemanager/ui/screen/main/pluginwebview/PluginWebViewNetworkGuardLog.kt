package app.filemanager.ui.screen.main.pluginwebview

import kotlinx.serialization.Serializable

internal const val PLUGIN_WEBVIEW_NETWORK_GUARD_LOG_HANDLER = "__pluginNetworkGuardLog"
internal const val PLUGIN_WEBVIEW_RUNTIME_LOG_HANDLER = "__pluginRuntimeLog"

@Serializable
internal data class PluginWebViewNetworkGuardLogPayload(
    val kind: String,
    val target: String,
)

@Serializable
internal data class PluginWebViewRuntimeLogPayload(
    val level: String,
    val kind: String,
    val message: String,
    val source: String? = null,
    val line: Int? = null,
    val column: Int? = null,
    val stack: String? = null,
    val url: String? = null,
)
