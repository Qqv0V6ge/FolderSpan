package app.filemanager.widget

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object DeviceWidgetSnapshotRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun read(): DeviceWidgetSnapshot? {
        val raw = DeviceWidgetSnapshotStorage.readSnapshotJson() ?: return null
        return runCatching { json.decodeFromString<DeviceWidgetSnapshot>(raw) }.getOrNull()
    }

    fun write(snapshot: DeviceWidgetSnapshot) {
        val raw = json.encodeToString(snapshot)
        DeviceWidgetSnapshotStorage.writeSnapshotJson(raw)
    }

    fun clear() {
        DeviceWidgetSnapshotStorage.clear()
    }
}

