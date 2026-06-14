package app.filemanager.service.webrtc.client

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.data.CopyPathControlAction
import app.filemanager.service.data.CopyPathProgress
import app.filemanager.service.data.CopyPathRequest
import app.filemanager.service.data.CopyPathControlRequest
import app.filemanager.service.data.AppendToFileRequest
import app.filemanager.service.data.CreateFileRequest
import app.filemanager.service.data.CreateFolderRequest
import app.filemanager.service.data.DeleteRequest
import app.filemanager.service.data.GetFileByPathAndNameRequest
import app.filemanager.service.data.GetFileByPathRequest
import app.filemanager.service.data.ReadBytesRequest
import app.filemanager.service.data.ReadFileLinesRequest
import app.filemanager.service.data.RenameInfo
import app.filemanager.service.data.RenameRequest
import app.filemanager.service.data.WriteBytesRequest
import app.filemanager.service.file.DeviceFileClient
import app.filemanager.service.webrtc.controller.MultiPeerWebRtcController
import app.filemanager.service.webrtc.controller.core.IncomingFileChunkWriter

class WebRtcDeviceFileClient(
    private val controller: MultiPeerWebRtcController,
    private val remoteId: String,
) : DeviceFileClient {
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
        reason: String = "任务已取消",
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
            request = CopyPathRequest(srcPath = srcPath, destPath = destPath, requestId = requestId.orEmpty()),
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
