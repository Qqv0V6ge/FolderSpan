package app.filemanager.widget

import io.ktor.http.Url

sealed interface DeviceWidgetCommand {
    data object Scan : DeviceWidgetCommand

    data class Device(
        val verb: DeviceWidgetVerb,
        val deviceId: String
    ) : DeviceWidgetCommand
}

enum class DeviceWidgetVerb {
    Open,
    Connect,
    Disconnect,
    Cancel,
    New
}

fun parseDeviceWidgetCommand(urlString: String): DeviceWidgetCommand? {
    val url = runCatching { Url(urlString) }.getOrNull() ?: return null
    if (url.protocol.name != DeviceWidgetConstants.URL_SCHEME) return null
    if (url.host != DeviceWidgetConstants.URL_HOST) return null

    return when (url.parameters[DeviceWidgetConstants.URL_PARAM_ACTION]) {
        DeviceWidgetConstants.ACTION_SCAN -> DeviceWidgetCommand.Scan
        DeviceWidgetConstants.ACTION_DEVICE -> {
            val verbRaw = url.parameters[DeviceWidgetConstants.URL_PARAM_VERB]?.trim().orEmpty()
            val deviceId = url.parameters[DeviceWidgetConstants.URL_PARAM_DEVICE_ID]?.trim().orEmpty()
            if (verbRaw.isEmpty() || deviceId.isEmpty()) return null
            val verb = when (verbRaw) {
                DeviceWidgetConstants.VERB_OPEN -> DeviceWidgetVerb.Open
                DeviceWidgetConstants.VERB_CONNECT -> DeviceWidgetVerb.Connect
                DeviceWidgetConstants.VERB_DISCONNECT -> DeviceWidgetVerb.Disconnect
                DeviceWidgetConstants.VERB_CANCEL -> DeviceWidgetVerb.Cancel
                DeviceWidgetConstants.VERB_NEW -> DeviceWidgetVerb.New
                else -> return null
            }
            DeviceWidgetCommand.Device(verb = verb, deviceId = deviceId)
        }

        else -> null
    }
}

