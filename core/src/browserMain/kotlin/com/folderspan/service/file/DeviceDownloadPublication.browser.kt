package com.folderspan.service.file

import kotlinx.coroutines.flow.Flow

internal actual val deviceDownloadPublicationSupported: Boolean = false
internal actual suspend fun createDeviceDownloadStage(request: DeviceDownloadPublication): String =
    throw UnsupportedOperationException()

internal actual suspend fun publishDeviceDownload(request: DeviceDownloadPublication): Boolean =
    throw UnsupportedOperationException()

internal actual suspend fun verifyDeviceDownload(request: DeviceDownloadPublication): DeviceDownloadPublicationState =
    throw UnsupportedOperationException()

internal actual suspend fun discardDeviceDownloadStage(request: DeviceDownloadPublication): Boolean =
    throw UnsupportedOperationException()

internal actual suspend fun bindDeviceDownloadDirectory(path: String): DeviceDownloadDirectory =
    throw UnsupportedOperationException()

internal actual suspend fun deviceDownloadTargetExists(request: DeviceDownloadTarget): Boolean =
    throw UnsupportedOperationException()

internal actual suspend fun writeDeviceDownloadStage(
    request: DeviceDownloadPublication,
    chunks: Flow<ByteArray>,
    onWritten: suspend (Int) -> Unit,
): String = throw UnsupportedOperationException()
