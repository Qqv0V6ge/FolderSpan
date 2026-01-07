package app.filemanager.widget

object DeviceWidgetLinks {
    fun scanUrl(): String {
        return "${DeviceWidgetConstants.URL_SCHEME}://${DeviceWidgetConstants.URL_HOST}?${DeviceWidgetConstants.URL_PARAM_ACTION}=${DeviceWidgetConstants.ACTION_SCAN}"
    }

    fun deviceUrl(deviceId: String, verb: String): String {
        return buildString {
            append(DeviceWidgetConstants.URL_SCHEME)
            append("://")
            append(DeviceWidgetConstants.URL_HOST)
            append("?")
            append(DeviceWidgetConstants.URL_PARAM_ACTION)
            append("=")
            append(DeviceWidgetConstants.ACTION_DEVICE)
            append("&")
            append(DeviceWidgetConstants.URL_PARAM_VERB)
            append("=")
            append(verb)
            append("&")
            append(DeviceWidgetConstants.URL_PARAM_DEVICE_ID)
            append("=")
            append(deviceId)
        }
    }
}

