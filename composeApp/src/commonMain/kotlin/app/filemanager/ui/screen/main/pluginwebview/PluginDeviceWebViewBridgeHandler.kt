package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.PlatformType
import app.filemanager.getSocketDevice
import app.filemanager.ui.state.main.ToolboxPluginState
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private object PluginDeviceBridgeState : KoinComponent {
    val pluginState: ToolboxPluginState by inject()
}

internal suspend fun handleDeviceRequest(
    sessionContext: PluginWebViewSessionContext?,
    request: PluginBridgeRequest,
): PluginBridgeResponse {
    ensureBridgeCapability(sessionContext, PluginBridgeCapability.Device, PluginDeviceBridgeState.pluginState)
    return when (request.action) {
        "getPlatformType" -> stringResponse(PlatformType.name)
        "getSocketDevice" -> socketDeviceResponse(getSocketDevice())
        else -> errorResponse("不支持的 Device 方法: ${request.action}")
    }
}
