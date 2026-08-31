package com.folderspan.service.webrtc.client

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.data.CopyPathControlAction
import com.folderspan.service.data.CopyPathProgress
import com.folderspan.service.data.CopyPathRequest
import com.folderspan.service.data.CopyPathControlRequest
import com.folderspan.service.data.resolveRequiredCopyRequestId
import com.folderspan.service.data.AppendToFileRequest
import com.folderspan.service.data.CreateFileRequest
import com.folderspan.service.data.CreateFolderRequest
import com.folderspan.service.data.DeleteRequest
import com.folderspan.service.data.GetFileByPathAndNameRequest
import com.folderspan.service.data.GetFileByPathRequest
import com.folderspan.service.data.ReadBytesRequest
import com.folderspan.service.data.ReadFileLinesRequest
import com.folderspan.service.data.RenameInfo
import com.folderspan.service.data.RenameRequest
import com.folderspan.service.data.WriteBytesRequest
import com.folderspan.service.file.DeviceFileClient
import com.folderspan.service.http.archive.FolderSpanArchiveReadRequest
import com.folderspan.service.http.archive.FolderSpanArchiveStreamCapabilities
import com.folderspan.service.http.archive.FolderSpanArchiveTransferResult
import com.folderspan.service.http.archive.FolderSpanArchiveWriteRequest
import com.folderspan.service.webrtc.controller.MultiPeerWebRtcController
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriter
import strings.AppStrings
import kotlinx.coroutines.flow.Flow

class WebRtcDeviceFileClient(
    private val controller: MultiPeerWebRtcController,
    private val remoteId: String,
) : DeviceFileClient {
    override suspend fun archiveCapabilities(): FolderSpanArchiveStreamCapabilities =
        controller.archivePeerCapabilities(remoteId).getOrElse {
            FolderSpanArchiveStreamCapabilities.unsupported()
        }

    override suspend fun readArchiveStream(
        request: FolderSpanArchiveReadRequest,
        onChunk: suspend (ByteArray) -> Unit,
    ): Result<Boolean> = controller.readPeerArchiveStream(remoteId, request, onChunk).map { true }

    override suspend fun writeArchiveStream(
        request: FolderSpanArchiveWriteRequest,
        chunks: Flow<ByteArray>,
    ): Result<FolderSpanArchiveTransferResult> = controller.writePeerArchiveStream(remoteId, request, chunks)

    suspend fun uploadLocalFile(
        source: FileSimpleInfo,
        destPath: String,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        requestId: String = "",
    ): Result<Boolean> {
        return controller.uploadLocalFileToPeer(remoteId, source, destPath, onProgress, requestId)
    }

    suspend fun downloadRemoteFile(
        source: FileSimpleInfo,
        destPath: String,
        onProgress: (suspend (Long, Long) -> Unit)? = null,
        requestId: String = "",
        writer: IncomingFileChunkWriter? = null,
    ): Result<Boolean> {
        return controller.downloadPeerFileToLocal(remoteId, source, destPath, onProgress, requestId, writer)
    }

    suspend fun pauseTransfer(requestId: String): Result<Boolean> {
        return controller.pauseFileStreamTransfer(requestId)
    }

    suspend fun resumeTransfer(requestId: String): Result<Boolean> {
        return controller.resumeFileStreamTransfer(requestId)
    }

    suspend fun cancelTransfer(
        requestId: String,
        reason: String = AppStrings.message_task_cancelled,
    ): Result<Boolean> {
        return controller.cancelFileStreamTransfer(requestId, reason)
    }

    override suspend fun renames(renameInfos: List<RenameInfo>): Result<List<Result<Boolean>>> {
        return controller.renamePeerFiles(remoteId, RenameRequest(renameInfos))
    }

    override suspend fun createFolders(paths: List<String>): Result<List<Result<Boolean>>> {
        return controller.createPeerFolders(remoteId, CreateFolderRequest(paths))
    }

    override suspend fun createFiles(paths: List<String>): Result<List<Result<Boolean>>> {
        return controller.createPeerFiles(remoteId, CreateFileRequest(paths))
    }

    override suspend fun deletes(paths: List<String>): Result<List<Result<Boolean>>> {
        return controller.deletePeerFiles(remoteId, DeleteRequest(paths))
    }

    override suspend fun writeBytes(
        fileSize: Long,
        blockIndex: Long,
        blockLength: Long,
        path: String,
        byteArray: ByteArray,
        startOffset: Long,
    ): Result<Boolean> {
        return controller.writePeerBytes(
            remoteId,
            WriteBytesRequest(
                fileSize = fileSize,
                blockIndex = blockIndex,
                blockLength = blockLength,
                path = path,
                byteArray = byteArray,
                actualFileSizeText = fileSize.toString(),
                blockStartOffset = startOffset,
            )
        )
    }

    override suspend fun readBytes(
        path: String,
        startOffset: Long,
        endOffset: Long,
    ): Result<ByteArray> {
        return controller.readPeerBytes(remoteId, ReadBytesRequest(path, startOffset, endOffset))
    }

    override suspend fun getFileByPath(path: String): Result<FileSimpleInfo> {
        return controller.getPeerFileByPath(remoteId, GetFileByPathRequest(path))
    }

    override suspend fun getFileByPathAndName(path: String, name: String): Result<FileSimpleInfo> {
        return controller.getPeerFileByPathAndName(remoteId, GetFileByPathAndNameRequest(path, name))
    }

    override suspend fun getFileInfoByPath(path: String): Result<FileInfo> {
        return controller.getPeerFileInfoByPath(remoteId, GetFileByPathRequest(path))
    }

    override suspend fun getFileInfoByPathAndName(path: String, name: String): Result<FileInfo> {
        return controller.getPeerFileInfoByPathAndName(remoteId, GetFileByPathAndNameRequest(path, name))
    }

    override suspend fun readFileLines(path: String): Result<List<String>> {
        return controller.readPeerFileLines(remoteId, ReadFileLinesRequest(path))
    }

    override suspend fun appendToFile(path: String, content: String): Result<Boolean> {
        return controller.appendPeerFile(remoteId, AppendToFileRequest(path, content))
    }

    override suspend fun copyPath(
        srcPath: String,
        destPath: String,
        onProgress: (suspend (CopyPathProgress) -> Unit)?,
        requestId: String?,
    ): Result<Boolean> {
        return controller.copyPeerPath(
            remoteId = remoteId,
            request = CopyPathRequest(srcPath = srcPath, destPath = destPath, requestId = resolveRequiredCopyRequestId(requestId)),
            onProgress = onProgress,
        )
    }

    override suspend fun controlCopy(
        requestId: String,
        action: CopyPathControlAction,
    ): Result<Boolean> {
        return controller.controlPeerCopy(remoteId, CopyPathControlRequest(requestId, action))
    }
}
