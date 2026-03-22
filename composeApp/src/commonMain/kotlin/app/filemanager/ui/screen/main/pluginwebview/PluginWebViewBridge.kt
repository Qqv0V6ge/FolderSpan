package app.filemanager.ui.screen.main.pluginwebview

internal object PluginWebViewBridge {
    internal const val PLUGIN_DEVICE_HANDLER = "device"
    internal const val PLUGIN_PATH_UTILS_HANDLER = "path"
    internal const val PLUGIN_FILE_UTILS_HANDLER = "file"
    internal const val PLUGIN_THEME_HANDLER = "theme"
    internal const val PLUGIN_PREFERENCES_HANDLER = "preferences"

    internal fun pluginWebViewBridgeInjectionScript(): String =
        buildPluginWebViewBridgeInjectionScript()

    internal suspend fun executePluginBridgeCall(
        sessionContext: PluginWebViewSessionContext?,
        handlerName: String,
        rawParams: String,
    ): String {
        val response = runCatching {
            val request = decodePluginBridgeRequest(rawParams)
            when (handlerName) {
                PLUGIN_DEVICE_HANDLER -> handleDeviceRequest(sessionContext, request)
                PLUGIN_PATH_UTILS_HANDLER -> handlePathUtilsRequest(sessionContext, request)
                PLUGIN_FILE_UTILS_HANDLER -> handleFileUtilsRequest(sessionContext, request)
                PLUGIN_THEME_HANDLER -> handleThemeRequest(sessionContext, request)
                PLUGIN_PREFERENCES_HANDLER -> handlePreferencesRequest(sessionContext, request)
                else -> errorResponse("不支持的处理器: $handlerName")
            }
        }.getOrElse { throwable ->
            errorResponse(throwable.readableMessage())
        }
        return encodePluginBridgeResponse(response)
    }
}
