package app.filemanager.widget

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DeviceWidgetSnapshot(
    @SerialName("updatedAtEpochMs")
    val updatedAtEpochMs: Long,
    @SerialName("isScanning")
    val isScanning: Boolean,
    @SerialName("devices")
    val devices: List<DeviceWidgetSnapshotDevice>
)

@Serializable
data class DeviceWidgetSnapshotDevice(
    @SerialName("id")
    val id: String,
    @SerialName("name")
    val name: String,
    @SerialName("pathSeparator")
    val pathSeparator: String,
    @SerialName("host")
    val host: String,
    @SerialName("port")
    val port: Int,
    @SerialName("type")
    val type: String,
    @SerialName("connectType")
    val connectType: String
)

