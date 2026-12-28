package com.folderspan.service.session

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.share.ShareSession
import com.folderspan.service.data.CopyPathControlAction
import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.data.ListRequest
import com.folderspan.service.data.RenameInfo
import com.folderspan.service.file.ContinuousRangeDeviceFileClient
import com.folderspan.service.http.archive.FolderSpanArchiveTransferResult
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.DEVICE_DIRECT_MAX_LENGTH
import com.folderspan.service.message.DeviceAttachment
import com.folderspan.service.operation.HttpTransferStatus
import com.folderspan.service.path.DevicePathClient
import com.folderspan.utils.PrivateFileStorage
import com.folderspan.utils.isPathInsideRootLexically
import kotlinx.coroutines.flow.flow
import kotlin.concurrent.Volatile

internal fun attachmentShareSession(session: DeviceAttachmentSession, items: List<DeviceAttachment>): ShareSession {
    val client = AttachmentFiles(session, items)
    return ReadOnlyShareSessionAdapter(client, client, { client.active }, client::disconnect)
}

/** Restrict the device copy engine to the offered files, including after a task is restored. */
private class AttachmentFiles(
    private val session: DeviceAttachmentSession,
    items: List<DeviceAttachment>,
) : DevicePathClient, ContinuousRangeDeviceFileClient, HostDeviceFileClient {
    private val entries = items.associateBy { "/${it.itemId}" }
    @Volatile
    private var closed = false
    val active get() = !closed && session.isActive

    fun disconnect(): Boolean {
        closed = true
        return true
    }

    private fun entry(path: String): DeviceAttachment {
        check(active)
        return requireNotNull(entries[path])
    }

    private fun info(path: String): FileSimpleInfo {
        val file = entry(path)
        return FileSimpleInfo(
            name = file.name, path = path, size = file.size, isHidden = false, isDirectory = false,
            createdDate = 0L, updatedDate = 0L, mineType = "", isSymbolicLinkKnown = true, protocol = FileProtocol.Share,
        )
    }

    override fun transferStatus() = HttpTransferStatus.default()

    override suspend fun listPath(request: ListRequest, requestId: String?, batchId: String?) = runCatching {
        require(request.path == "/")
        entries.keys.map(::info)
    }

    override fun traversePath(path: String, requestId: String?, batchId: String?) = flow {
        emit(listPath(ListRequest(path)))
    }

    override suspend fun exists(path: String) = Result.success(active && (path == "/" || path in entries))
    override suspend fun getFileByPath(path: String) = runCatching { info(path) }
    override suspend fun getFileByPathAndName(path: String, name: String) = runCatching {
        require(path == "/")
        info(entries.entries.single { it.value.name == name }.key)
    }

    override suspend fun readStream(
        path: String, startOffset: Long, endOffset: Long, onChunk: suspend (ByteArray) -> Unit,
    ) = runCatching {
        session.streams.read(entry(path), startOffset, endOffset) { chunk ->
            check(active)
            onChunk(chunk)
        }
        true
    }

    override suspend fun readBytes(path: String, startOffset: Long, endOffset: Long) = runCatching {
        require(startOffset >= 0 && endOffset >= startOffset && endOffset - startOffset <= DEVICE_DIRECT_MAX_LENGTH)
        val bytes = ByteArray((endOffset - startOffset).toInt())
        var offset = 0
        readStream(path, startOffset, endOffset) { chunk ->
            chunk.copyInto(bytes, offset)
            offset += chunk.size
        }.getOrThrow()
        bytes
    }

    override val hostTransfersAvailable get() = session.streams.hostTransfersAvailable

    override suspend fun downloadRangeToFile(
        remotePath: String, startOffset: Long, endOffset: Long, localPath: String, fileSize: Long,
        localOffset: Long, onBytesWritten: suspend (Long, Int) -> Unit,
    ): Result<Boolean> {
        if (!hostTransfersAvailable || isPathInsideRootLexically(
                PrivateFileStorage.getAppPath(), localPath, PrivateFileStorage.getPathSeparator(),
            )
        ) return super.downloadRangeToFile(remotePath, startOffset, endOffset, localPath, fileSize, localOffset, onBytesWritten)
        return runCatching {
            require(startOffset == localOffset && fileSize == entry(remotePath).size)
            var committed = startOffset
            suspend fun checkpoint(offset: Long) {
                require(offset <= endOffset)
                while (committed < offset) {
                    val count = minOf(offset - committed, Int.MAX_VALUE.toLong()).toInt()
                    onBytesWritten(committed, count)
                    committed += count
                }
            }
            hostFileTransfer(
                DeviceSessionStreamOpen(DEVICE_SESSION_STREAM_READ, remotePath, fileSize, startOffset, endOffset),
                DeviceSessionHostTransfer(0, DeviceSessionHostTransferKind.ReceiveFile, localPath, fileSize, startOffset, endOffset),
                onProgress = { checkpoint(startOffset + it.values.sum()) },
            ).getOrThrow()
            checkpoint(endOffset)
            true
        }
    }

    override suspend fun hostFileTransfer(
        open: DeviceSessionStreamOpen, transfer: DeviceSessionHostTransfer,
        onProgress: suspend (Map<String, Long>) -> Unit, isPaused: suspend () -> Boolean,
    ): Result<FolderSpanArchiveTransferResult> = runCatching {
        check(hostTransfersAvailable && transfer.kind == DeviceSessionHostTransferKind.ReceiveFile)
        require(open.kind == DEVICE_SESSION_STREAM_READ && open.startOffset == transfer.startOffset &&
            open.endOffset == transfer.endOffset && transfer.fileSize == entry(open.path).size)
        checkNotNull(session.streams.read(
            entry(open.path), open.startOffset, open.endOffset, transfer, onProgress, isPaused,
        ) { error("Unexpected browser payload") })
    }

    private fun unsupported() = Result.failure<Nothing>(UnsupportedOperationException("Read-only attachment"))

    override suspend fun hostRelay(
        target: HostDeviceFileClient, sourceOpen: DeviceSessionStreamOpen, targetOpen: DeviceSessionStreamOpen,
        transfer: DeviceSessionHostTransfer, onProgress: suspend (Map<String, Long>) -> Unit, isPaused: suspend () -> Boolean,
    ) = unsupported()
    override suspend fun getRootPaths(requestId: String?, batchId: String?) = unsupported()
    override suspend fun getFileInfoByPath(path: String) = unsupported()
    override suspend fun getFileInfoByPathAndName(path: String, name: String) = unsupported()
    override suspend fun readFileLines(path: String) = unsupported()
    override suspend fun appendToFile(path: String, content: String) = unsupported()
    override suspend fun createDirectory(path: String) = unsupported()
    override suspend fun deleteDirectory(path: String) = unsupported()
    override suspend fun renames(renameInfos: List<RenameInfo>) = unsupported()
    override suspend fun createFolders(paths: List<String>) = unsupported()
    override suspend fun createFiles(paths: List<String>) = unsupported()
    override suspend fun deletes(paths: List<String>) = unsupported()
    override suspend fun writeBytes(
        fileSize: Long, blockIndex: Long, blockLength: Long, path: String, byteArray: ByteArray, startOffset: Long,
    ) = unsupported()
    override suspend fun copyPath(
        srcPath: String, destPath: String, onProgress: (suspend (CopyPathProgress) -> Unit)?, requestId: String?,
    ) = unsupported()
    override suspend fun controlCopy(requestId: String, action: CopyPathControlAction) = unsupported()
}
