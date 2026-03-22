package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.ui.state.main.ToolboxPluginState

internal suspend fun ensureBridgeCapability(
    sessionContext: PluginWebViewSessionContext?,
    capability: PluginBridgeCapability,
    pluginState: ToolboxPluginState,
) {
    if (sessionContext == null) return
    if (sessionContext.hasBridgeCapability(capability)) return

    val optionalPermission = sessionContext.findOptionalBridgePermission(capability)
    if (optionalPermission != null) {
        val granted = pluginState.requestOptionalPermission(sessionContext, optionalPermission)
        if (granted) return
    }

    throw IllegalStateException("未授予 ${capability.permissionId} 能力权限")
}
