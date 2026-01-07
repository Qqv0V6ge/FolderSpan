package app.filemanager.ui.theme

import platform.Foundation.NSUserDefaults
import app.filemanager.widget.DeviceWidgetConstants

actual object WidgetThemeStorage {
    private val defaults: NSUserDefaults = NSUserDefaults(suiteName = DeviceWidgetConstants.IOS_APP_GROUP_ID)
        ?: NSUserDefaults.standardUserDefaults

    actual fun readThemeJson(): String? {
        return defaults.stringForKey(DeviceWidgetConstants.THEME_STORAGE_KEY)
    }

    actual fun writeThemeJson(json: String) {
        defaults.setObject(json, forKey = DeviceWidgetConstants.THEME_STORAGE_KEY)
        defaults.synchronize()
    }

    actual fun clear() {
        defaults.removeObjectForKey(DeviceWidgetConstants.THEME_STORAGE_KEY)
        defaults.synchronize()
    }
}
