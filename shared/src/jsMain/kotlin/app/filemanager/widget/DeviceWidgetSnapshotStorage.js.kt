package app.filemanager.widget

actual object DeviceWidgetSnapshotStorage {
    private var snapshotJson: String? = null

    actual fun readSnapshotJson(): String? = snapshotJson

    actual fun writeSnapshotJson(json: String) {
        snapshotJson = json
    }

    actual fun clear() {
        snapshotJson = null
    }
}

