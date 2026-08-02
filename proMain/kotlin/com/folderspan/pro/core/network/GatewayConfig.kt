package com.folderspan.pro.core.network

private const val USER_PREFIX = "/api/v1/user"
private const val PLUGIN_PREFIX = "/api/v1/plugins"
private const val PLUGIN_SIMPLE_PREFIX = "/api/v1/plugins/simple"
private const val ORDER_PREFIX = "/api/v1/orders"
private const val SETTINGS_PREFIX = "/api/v1/settings"

data class GatewayConfig(
    val baseUrl: String = runtimeGatewayBaseUrl(),
    val userPrefix: String = USER_PREFIX,
    val pluginPrefix: String = PLUGIN_PREFIX,
    val pluginSimplePrefix: String = PLUGIN_SIMPLE_PREFIX,
    val orderPrefix: String = ORDER_PREFIX,
    val settingsPrefix: String = SETTINGS_PREFIX,
) {
    init {
        requireSecureGatewayBaseUrl(baseUrl)
    }
}

class RouteBuilder(private val config: GatewayConfig) {
    private fun build(prefix: String, path: String): String {
        val normalizedBase = requireSecureGatewayBaseUrl(config.baseUrl)
        val normalizedPrefix = prefix.trimEnd('/')
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        val prefixSection = if (normalizedPrefix.isEmpty()) "" else if (normalizedPrefix.startsWith("/")) normalizedPrefix else "/$normalizedPrefix"
        return normalizedBase + prefixSection + normalizedPath
    }

    fun user(path: String) = build(config.userPrefix, path)
    fun plugin(path: String) = build(config.pluginPrefix, path)
    fun pluginSimple(path: String = "") = build(config.pluginSimplePrefix, path)
    fun order(path: String) = build(config.orderPrefix, path)
    fun settings(path: String) = build(config.settingsPrefix, path)
}
