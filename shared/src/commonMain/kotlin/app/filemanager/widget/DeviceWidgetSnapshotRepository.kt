package app.filemanager.widget

import app.filemanager.ui.theme.WidgetSnapshot
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object DeviceWidgetSnapshotRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun read(): WidgetSnapshot? {
        val raw = DeviceWidgetSnapshotStorage.readSnapshotJson() ?: return null
        return runCatching { json.decodeFromString<WidgetSnapshot>(raw) }.getOrNull()
    }

    fun write(snapshot: WidgetSnapshot) {
        val raw = json.encodeToString(snapshot)
        DeviceWidgetSnapshotStorage.writeSnapshotJson(raw)
    }

    fun clear() {
        DeviceWidgetSnapshotStorage.clear()
    }
}
