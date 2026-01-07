package app.filemanager.widget

expect object DeviceWidgetSnapshotStorage {
    fun readSnapshotJson(): String?
    fun writeSnapshotJson(json: String)
    fun clear()
}

