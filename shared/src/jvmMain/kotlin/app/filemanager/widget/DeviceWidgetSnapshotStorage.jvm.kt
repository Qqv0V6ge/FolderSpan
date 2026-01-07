package app.filemanager.widget

import java.util.prefs.Preferences

actual object DeviceWidgetSnapshotStorage {
    private val prefs = Preferences.userRoot().node("app.filemanager.device_widget")

    actual fun readSnapshotJson(): String? {
        return prefs.get(DeviceWidgetConstants.SNAPSHOT_STORAGE_KEY, null)
    }

    actual fun writeSnapshotJson(json: String) {
        prefs.put(DeviceWidgetConstants.SNAPSHOT_STORAGE_KEY, json)
    }

    actual fun clear() {
        prefs.remove(DeviceWidgetConstants.SNAPSHOT_STORAGE_KEY)
    }
}

