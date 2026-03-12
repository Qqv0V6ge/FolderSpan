package app.filemanager.ui.screen.main.pluginwebview

import kotlinx.serialization.Serializable

internal const val PLUGIN_WEBVIEW_NETWORK_GUARD_LOG_HANDLER = "__pluginNetworkGuardLog"

@Serializable
internal data class PluginWebViewNetworkGuardLogPayload(
    val kind: String,
    val target: String,
)
