package com.folderspan

enum class PluginMainRecoveryRoute {
    SignIn,
    Marketplace,
    Orders,
    ManagePlugins,
    WelcomeAgreement,
}

data class PluginWindowTarget(
    val pluginId: String,
    val pageId: String,
    val projectId: String? = null,
) {
    val containerKey: String get() = "${projectId?.let { "dev:$it:" }.orEmpty()}$pluginId/$pageId"
}
