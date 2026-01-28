package app.filemanager.ui.theme

import android.content.Context
import app.filemanager.androidContext
import app.filemanager.widget.DeviceWidgetConstants
import androidx.core.content.edit

actual object WidgetThemeStorage {
    private const val PREFS_NAME = "device_widget"

    private fun prefs() = androidContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    actual fun readThemeJson(): String? = prefs().getString(DeviceWidgetConstants.THEME_STORAGE_KEY, null)

    actual fun writeThemeJson(json: String) {
        prefs().edit { putString(DeviceWidgetConstants.THEME_STORAGE_KEY, json) }
    }

    actual fun clear() {
        prefs().edit { remove(DeviceWidgetConstants.THEME_STORAGE_KEY) }
    }
}
