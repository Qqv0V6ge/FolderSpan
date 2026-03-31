package app.filemanager.service.data

import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.FileShareStatus
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RenameRequest(
    @ProtoNumber(1) val renameInfos: List<RenameInfo>
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CreateFolderRequest(
    @ProtoNumber(1) val paths: List<String>
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeleteRequest(
    @ProtoNumber(1) val paths: List<String>
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WriteBytesRequest(
    @ProtoNumber(1) val fileSize: Long,
    @ProtoNumber(2) val blockIndex: Long,
    @ProtoNumber(3) val blockLength: Long,
    @ProtoNumber(4) val path: String,
    @ProtoNumber(5) val byteArray: ByteArray,
    @ProtoNumber(6) val actualFileSizeText: String = "",
    @ProtoNumber(7) val blockStartOffset: Long = -1L,
) {
    fun resolveFileSize(): Result<Long> {
        val parsedSize = actualFileSizeText
            .takeIf { it.isNotBlank() }
            ?.toLongOrNull()
            ?: fileSize
        return if (parsedSize >= 0L) {
            Result.success(parsedSize)
        } else {
            Result.failure(IllegalArgumentException("文件大小无效"))
        }
    }

    fun resolveBlockStartOffset(defaultBlockSize: Long): Result<Long> {
        if (blockStartOffset >= 0L) {
            return Result.success(blockStartOffset)
        }
        if (blockIndex < 0L || defaultBlockSize <= 0L) {
            return Result.failure(IllegalArgumentException("块偏移无效"))
        }
        val offset = blockIndex * defaultBlockSize
        return if (blockIndex != 0L && offset / blockIndex != defaultBlockSize) {
            Result.failure(IllegalArgumentException("块偏移溢出"))
        } else {
            Result.success(offset)
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ReadBytesRequest(
    @ProtoNumber(1) val path: String,
    @ProtoNumber(2) val startOffset: Long,
    @ProtoNumber(3) val endOffset: Long
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ReadFileChunksRequest(
    @ProtoNumber(1) val path: String,
    @ProtoNumber(2) val chunkSize: Long
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class GetFileByPathRequest(
    @ProtoNumber(1) val path: String
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class GetFileByPathAndNameRequest(
    @ProtoNumber(1) val path: String,
    @ProtoNumber(2) val name: String
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CreateFileRequest(
    @ProtoNumber(1) val paths: List<String>
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceConnectRequest(
    @ProtoNumber(1) val device: SocketDevice
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceConnectResponse(
    @ProtoNumber(1) val connectType: DeviceConnectType,
    @ProtoNumber(2) val token: String
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ShareRequestPollRequest(
    @ProtoNumber(1) val device: SocketDevice,
    @ProtoNumber(2) val checkOnly: Boolean = false
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ShareRequestPollResponse(
    @ProtoNumber(1) val status: FileShareStatus,
    @ProtoNumber(2) val message: String = ""
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ListRequest(
    @ProtoNumber(1) val path: String
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CopyPathRequest(
    @ProtoNumber(1) val srcPath: String,
    @ProtoNumber(2) val destPath: String,
    @ProtoNumber(3) val requestId: String = "",
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
enum class CopyPathControlAction {
    Pause,
    Resume,
    Cancel,
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CopyPathControlRequest(
    @ProtoNumber(1) val requestId: String,
    @ProtoNumber(2) val action: CopyPathControlAction,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CopyPathProgress(
    @ProtoNumber(1) val progressCur: Long = 0,
    @ProtoNumber(2) val progressMax: Long = 0,
    @ProtoNumber(3) val path: String = "",
    @ProtoNumber(4) val message: String = "",
    @ProtoNumber(5) val done: Boolean = false,
    @ProtoNumber(6) val success: Boolean = false,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CreateBookmarkRequest(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val path: String,
    @ProtoNumber(3) val iconType: DrawerBookmarkType,
    @ProtoNumber(4) val iconPath: String = ""
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class UpdateBookmarkRequest(
    @ProtoNumber(1) val id: Long,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val path: String,
    @ProtoNumber(4) val iconType: DrawerBookmarkType,
    @ProtoNumber(5) val iconPath: String = ""
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeleteBookmarkRequest(
    @ProtoNumber(1) val id: Long
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ReadFileLinesRequest(
    @ProtoNumber(1) val path: String
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AppendToFileRequest(
    @ProtoNumber(1) val path: String,
    @ProtoNumber(2) val content: String
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PathExistsRequest(
    @ProtoNumber(1) val path: String
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CreateDirectoryRequest(
    @ProtoNumber(1) val path: String
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeleteDirectoryRequest(
    @ProtoNumber(1) val path: String
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SerializableColorScheme(
    @ProtoNumber(1) val primary: Long,
    @ProtoNumber(2) val onPrimary: Long,
    @ProtoNumber(3) val primaryContainer: Long,
    @ProtoNumber(4) val onPrimaryContainer: Long,
    @ProtoNumber(5) val secondary: Long,
    @ProtoNumber(6) val onSecondary: Long,
    @ProtoNumber(7) val secondaryContainer: Long,
    @ProtoNumber(8) val onSecondaryContainer: Long,
    @ProtoNumber(9) val tertiary: Long,
    @ProtoNumber(10) val onTertiary: Long,
    @ProtoNumber(11) val tertiaryContainer: Long,
    @ProtoNumber(12) val onTertiaryContainer: Long,
    @ProtoNumber(13) val error: Long,
    @ProtoNumber(14) val onError: Long,
    @ProtoNumber(15) val errorContainer: Long,
    @ProtoNumber(16) val onErrorContainer: Long,
    @ProtoNumber(17) val background: Long,
    @ProtoNumber(18) val onBackground: Long,
    @ProtoNumber(19) val surface: Long,
    @ProtoNumber(20) val onSurface: Long,
    @ProtoNumber(21) val surfaceVariant: Long,
    @ProtoNumber(22) val onSurfaceVariant: Long,
    @ProtoNumber(23) val outline: Long,
    @ProtoNumber(24) val outlineVariant: Long,
    @ProtoNumber(25) val scrim: Long,
    @ProtoNumber(26) val inverseSurface: Long,
    @ProtoNumber(27) val inverseOnSurface: Long,
    @ProtoNumber(28) val inversePrimary: Long,
    @ProtoNumber(29) val surfaceDim: Long,
    @ProtoNumber(30) val surfaceBright: Long,
    @ProtoNumber(31) val surfaceContainerLowest: Long,
    @ProtoNumber(32) val surfaceContainerLow: Long,
    @ProtoNumber(33) val surfaceContainer: Long,
    @ProtoNumber(34) val surfaceContainerHigh: Long,
    @ProtoNumber(35) val surfaceContainerHighest: Long
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceThemeRequest(
    @ProtoNumber(1) val isDark: Boolean
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceThemeResponse(
    @ProtoNumber(1) val colorScheme: SerializableColorScheme
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceHeartbeatRequest(
    @ProtoNumber(1) val clientTimeMillis: Long
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceHeartbeatResponse(
    @ProtoNumber(1) val serverTimeMillis: Long
)
