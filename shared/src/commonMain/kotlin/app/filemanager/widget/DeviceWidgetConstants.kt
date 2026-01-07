package app.filemanager.widget

object DeviceWidgetConstants {
    const val URL_SCHEME = "app.filemanager"
    const val URL_HOST = "widget"

    const val URL_PARAM_ACTION = "action"
    const val URL_PARAM_VERB = "verb"
    const val URL_PARAM_DEVICE_ID = "deviceId"

    const val ACTION_SCAN = "scan"
    const val ACTION_DEVICE = "device"

    const val VERB_OPEN = "open"
    const val VERB_CONNECT = "connect"
    const val VERB_DISCONNECT = "disconnect"
    const val VERB_CANCEL = "cancel"
    const val VERB_NEW = "new"

    const val SNAPSHOT_STORAGE_KEY = "device_widget_snapshot_json"
    const val THEME_STORAGE_KEY = "device_widget_theme_json"
    const val SELECTED_TAB_STORAGE_KEY = "device_widget_selected_tab"

    const val IOS_APP_GROUP_ID = "group.app.filemanager.FileManager"
}
