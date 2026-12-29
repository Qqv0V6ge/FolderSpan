package com.folderspan.service.session

import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.file.DeviceFileClient
import com.folderspan.service.http.archive.FolderSpanArchiveTransferResult
import strings.AppStrings

/** Optional platform acceleration. Native and browser-owned carriers keep their shared flow path. */
internal interface HostDeviceFileClient {
    val hostTransfersAvailable: Boolean
    val downloadHostHandle: String? get() = null
    suspend fun hostFileTransfer(
        open: DeviceSessionStreamOpen,
        transfer: DeviceSessionHostTransfer,
        onProgress: suspend (Map<String, Long>) -> Unit,
        isPaused: suspend () -> Boolean = { false },
    ): Result<FolderSpanArchiveTransferResult>
    suspend fun hostRelay(
        target: HostDeviceFileClient,
        sourceOpen: DeviceSessionStreamOpen,
        targetOpen: DeviceSessionStreamOpen,
        transfer: DeviceSessionHostTransfer,
        onProgress: suspend (Map<String, Long>) -> Unit,
        isPaused: suspend () -> Boolean = { false },
    ): Result<FolderSpanArchiveTransferResult>
}

// A managed device stream must never be paired with a browser-side file pump.
internal fun requiresHostRelay(
    source: DeviceFileClient?,
    target: DeviceFileClient?,
    platform: DeviceType = PlatformType,
): Boolean = source != null && target != null && (
    platform == DeviceType.JS ||
        (source as? HostDeviceFileClient)?.hostTransfersAvailable == true ||
        (target as? HostDeviceFileClient)?.hostTransfersAvailable == true
    )

internal suspend fun relayDeviceFileRange(
    source: DeviceFileClient,
    target: DeviceFileClient,
    sourcePath: String,
    targetPath: String,
    fileSize: Long,
    start: Long,
    end: Long,
    onProgress: suspend (Map<String, Long>) -> Unit,
    isPaused: suspend () -> Boolean,
): Result<Boolean> {
    if (source !is HostDeviceFileClient || target !is HostDeviceFileClient ||
        !source.hostTransfersAvailable || !target.hostTransfersAvailable
    ) return Result.failure(IllegalStateException(AppStrings.ui_not_supported_for_copying))
    return source.hostRelay(
        target,
        DeviceSessionStreamOpen(DEVICE_SESSION_STREAM_READ, sourcePath, fileSize, start, end),
        DeviceSessionStreamOpen(DEVICE_SESSION_STREAM_WRITE, targetPath, fileSize, start, end),
        DeviceSessionHostTransfer(0, DeviceSessionHostTransferKind.Relay, sourcePath, fileSize, start, end),
        onProgress, isPaused,
    ).mapCatching {
        check(it.committedFileBytes == end - start) { AppStrings.ui_write_failed }
        true
    }
}
