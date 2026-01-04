package app.filemanager.service.http.server.websocket

import app.filemanager.data.file.FileSimpleInfo
import kotlinx.serialization.Serializable

@Serializable
data class HttpShareWebSocketMessage(
    val type: HttpShareWebSocketMessageType,
    val message: String? = null,
    val files: List<FileSimpleInfo>? = null,
    val deviceId: String? = null,
    val deviceName: String? = null,
    val selection: List<String>? = null,
    val devices: List<DeviceInfo>? = null,
    val currentPath: String? = null,
    val filePath: String? = null,
    val rangeStart: Long? = null,
    val rangeEnd: Long? = null,
    val fileSize: Long? = null,
    val data: ByteArray? = null,
    val targetDeviceId: String? = null,
    val crypto: Boolean? = null,
)

@Serializable
data class DeviceInfo(
    val id: String,
    val name: String,
    val type: String,
    val isAuthorized: Boolean = false,
    val isPending: Boolean = false,
    val isRejected: Boolean = false,
    val isSelf: Boolean = false,
    val isEncrypted: Boolean = false,
)

@Serializable
enum class HttpShareWebSocketMessageType {
    SNAPSHOT,
    WAITING,
    PASSWORD_REQUIRED,
    REJECTED,
    ERROR,
    PONG,
    SELECTION,
    DEVICES,
    UPLOAD_ACK,
    FILE_RANGE,
    FILE_RANGE_REQUEST,
    LIST_PATH_REQUEST
}
