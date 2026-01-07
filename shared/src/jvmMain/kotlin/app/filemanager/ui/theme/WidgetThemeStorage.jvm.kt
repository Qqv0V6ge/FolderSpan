package app.filemanager.ui.theme

import java.util.prefs.Preferences
import app.filemanager.widget.DeviceWidgetConstants

actual object WidgetThemeStorage {
    private val prefs = Preferences.userRoot().node("app.filemanager.device_widget")

    actual fun readThemeJson(): String? {
        return prefs.get(DeviceWidgetConstants.THEME_STORAGE_KEY, null)
    }

    actual fun writeThemeJson(json: String) {
        prefs.put(DeviceWidgetConstants.THEME_STORAGE_KEY, json)
    }

    actual fun clear() {
        prefs.remove(DeviceWidgetConstants.THEME_STORAGE_KEY)
    }
}
