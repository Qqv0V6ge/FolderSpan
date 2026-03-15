package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.PlatformType
import app.filemanager.getSocketDevice

internal fun handleDeviceRequest(request: PluginBridgeRequest): PluginBridgeResponse {
    return when (request.action) {
        "getPlatformType" -> stringResponse(PlatformType.name)
        "getSocketDevice" -> socketDeviceResponse(getSocketDevice())
        else -> errorResponse("不支持的 Device 方法: ${request.action}")
    }
}
