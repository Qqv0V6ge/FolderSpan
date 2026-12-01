package com.folderspan.service.file

import com.folderspan.service.http.clipboard.sanitizeClipboardDownloadFileName
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class DeviceDownloadPublication(
    val directory: String,
    val temporaryName: String,
    val finalName: String,
    val size: Long,
    val sha256: String,
    val expectedIdentity: String? = null,
    @ProtoNumber(7) val expectedDirectoryIdentity: String? = null,
) {
    fun validate() {
        require(directory.isNotBlank() && directory.none { it.isISOControl() })
        require(temporaryName.startsWith(".folderspan-download-"))
        require(sanitizeClipboardDownloadFileName(temporaryName.drop(1)) == temporaryName.drop(1))
        require(sanitizeClipboardDownloadFileName(finalName) == finalName && finalName != temporaryName)
        require(expectedIdentity == null || expectedIdentity.length in 1..1024 && expectedIdentity.none { it.isISOControl() })
        require(expectedDirectoryIdentity == null ||
            expectedDirectoryIdentity.length in 1..1024 && expectedDirectoryIdentity.none { it.isISOControl() })
        require(size >= 0 && sha256.length == 64 && sha256.all { it in '0'..'9' || it in 'a'..'f' })
    }
}

@Serializable
internal data class DeviceDownloadDirectory(val identity: String, val separator: String)

@Serializable
@OptIn(ExperimentalSerializationApi::class)
internal data class DeviceDownloadTarget(
    @ProtoNumber(1) val directory: String,
    @ProtoNumber(2) val fileName: String,
    @ProtoNumber(3) val expectedDirectoryIdentity: String,
) {
    fun validate() {
        require(directory.isNotBlank() && directory.none { it.isISOControl() })
        require(sanitizeClipboardDownloadFileName(fileName) == fileName)
        require(expectedDirectoryIdentity.length in 1..1024 && expectedDirectoryIdentity.none { it.isISOControl() })
    }
}

@Serializable
internal data class DeviceDownloadStageReply(val identity: String)

@Serializable
enum class DeviceDownloadPublicationState {
    Published,
    Staged,
    Uncertain,
}

internal expect val deviceDownloadPublicationSupported: Boolean
internal expect suspend fun createDeviceDownloadStage(request: DeviceDownloadPublication): String
internal expect suspend fun publishDeviceDownload(request: DeviceDownloadPublication): Boolean
internal expect suspend fun verifyDeviceDownload(request: DeviceDownloadPublication): DeviceDownloadPublicationState
internal expect suspend fun discardDeviceDownloadStage(request: DeviceDownloadPublication): Boolean
internal expect suspend fun bindDeviceDownloadDirectory(path: String): DeviceDownloadDirectory
internal expect suspend fun deviceDownloadTargetExists(request: DeviceDownloadTarget): Boolean
internal expect suspend fun writeDeviceDownloadStage(
    request: DeviceDownloadPublication,
    chunks: Flow<ByteArray>,
    onWritten: suspend (Int) -> Unit,
): String
