package app.filemanager.widget

import android.content.Context
import app.filemanager.androidContext
import androidx.core.content.edit

actual object DeviceWidgetSnapshotStorage {
    private const val PREFS_NAME = "device_widget"

    private fun prefs() = androidContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    actual fun readSnapshotJson(): String? = prefs().getString(DeviceWidgetConstants.SNAPSHOT_STORAGE_KEY, null)

    actual fun writeSnapshotJson(json: String) {
        prefs().edit { putString(DeviceWidgetConstants.SNAPSHOT_STORAGE_KEY, json) }
    }

    actual fun clear() {
        prefs().edit { remove(DeviceWidgetConstants.SNAPSHOT_STORAGE_KEY) }
    }
}

