package app.filemanager.widget

import platform.Foundation.NSUserDefaults

actual object DeviceWidgetSnapshotStorage {
    private val defaults: NSUserDefaults = NSUserDefaults(suiteName = DeviceWidgetConstants.IOS_APP_GROUP_ID)
        ?: NSUserDefaults.standardUserDefaults

    actual fun readSnapshotJson(): String? {
        return defaults.stringForKey(DeviceWidgetConstants.SNAPSHOT_STORAGE_KEY)
    }

    actual fun writeSnapshotJson(json: String) {
        defaults.setObject(json, forKey = DeviceWidgetConstants.SNAPSHOT_STORAGE_KEY)
        defaults.synchronize()
    }

    actual fun clear() {
        defaults.removeObjectForKey(DeviceWidgetConstants.SNAPSHOT_STORAGE_KEY)
        defaults.synchronize()
    }
}

