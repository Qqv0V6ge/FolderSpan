package app.filemanager.service.webrtc.controller.rpc

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.extensions.normalizeWebRtcRemoteProtocolId
import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.AppendToFileRequest
import app.filemanager.service.data.CreateDirectoryRequest
import app.filemanager.service.data.CreateFileRequest
import app.filemanager.service.data.CreateFolderRequest
import app.filemanager.service.data.DeleteDirectoryRequest
import app.filemanager.service.data.DeleteRequest
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.data.GetFileByPathAndNameRequest
import app.filemanager.service.data.GetFileByPathRequest
import app.filemanager.service.data.ListRequest
import app.filemanager.service.data.PathExistsRequest
import app.filemanager.service.data.ReadBytesRequest
import app.filemanager.service.data.ReadFileLinesRequest
import app.filemanager.service.data.RenameRequest
import app.filemanager.service.data.SerializableResult
import app.filemanager.service.data.WriteBytesRequest
import app.filemanager.service.data.toResult
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.path.DevicePathEntries
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.path.restoreDevicePathEntries
import app.filemanager.service.webrtc.controller.transfer.MultiPeerWebRtcControllerTransferReceive
import app.filemanager.service.webrtc.WebRtcDeviceRpcMethod
import app.filemanager.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import app.filemanager.service.webrtc.controller.core.normalizeWebRtcRemoteProtocolId
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf

@OptIn(ExperimentalSerializationApi::class)
abstract class MultiPeerWebRtcControllerDeviceRpcFile(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerTransferReceive(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    suspend fun getPeerRootPaths(remoteId: String): Result<List<PathInfo>> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.RootPaths,
            requestPayload = null,
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<List<PathInfo>>(envelope.payload))
            }
        }
    }

    suspend fun listPeerPath(remoteId: String, request: ListRequest): Result<List<FileSimpleInfo>> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.List,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                val result = ProtoBuf.decodeFromByteArray<SerializableResult<DevicePathEntries>>(envelope.payload).toResult()
                result.map { entries ->
                    restoreDevicePathEntries(request.path, entries)
                        .map { info -> info.normalizeWebRtcRemoteProtocolId(remoteId) }
                }
            }
        }
    }

    suspend fun existsPeerPath(remoteId: String, request: PathExistsRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.Exists,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun createPeerDirectory(remoteId: String, request: CreateDirectoryRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.CreateDirectory,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun deletePeerDirectory(remoteId: String, request: DeleteDirectoryRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.DeleteDirectory,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun renamePeerFiles(remoteId: String, request: RenameRequest): Result<List<Result<Boolean>>> {
        return requestBatchBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.RenameFiles,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun createPeerFolders(remoteId: String, request: CreateFolderRequest): Result<List<Result<Boolean>>> {
        return requestBatchBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.CreateFolders,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun createPeerFiles(remoteId: String, request: CreateFileRequest): Result<List<Result<Boolean>>> {
        return requestBatchBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.CreateFiles,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun deletePeerFiles(remoteId: String, request: DeleteRequest): Result<List<Result<Boolean>>> {
        return requestBatchBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.DeleteFiles,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun writePeerBytes(remoteId: String, request: WriteBytesRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.WriteBytes,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun readPeerBytes(remoteId: String, request: ReadBytesRequest): Result<ByteArray> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ReadBytes,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<ByteArray>(envelope.payload))
            }
        }
    }

    suspend fun getPeerFileByPath(remoteId: String, request: GetFileByPathRequest): Result<FileSimpleInfo> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetFileByPath,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<FileSimpleInfo>(envelope.payload)
                        .normalizeWebRtcRemoteProtocolId(remoteId)
                )
            }
        }
    }

    suspend fun getPeerFileByPathAndName(remoteId: String, request: GetFileByPathAndNameRequest): Result<FileSimpleInfo> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetFileByPathAndName,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<FileSimpleInfo>(envelope.payload)
                        .normalizeWebRtcRemoteProtocolId(remoteId)
                )
            }
        }
    }

    suspend fun getPeerFileInfoByPath(remoteId: String, request: GetFileByPathRequest): Result<FileInfo> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetFileInfoByPath,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<FileInfo>(envelope.payload)
                        .normalizeWebRtcRemoteProtocolId(remoteId)
                )
            }
        }
    }

    suspend fun getPeerFileInfoByPathAndName(remoteId: String, request: GetFileByPathAndNameRequest): Result<FileInfo> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetFileInfoByPathAndName,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(
                    ProtoBuf.decodeFromByteArray<FileInfo>(envelope.payload)
                        .normalizeWebRtcRemoteProtocolId(remoteId)
                )
            }
        }
    }

    suspend fun readPeerFileLines(remoteId: String, request: ReadFileLinesRequest): Result<List<String>> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ReadFileLines,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<List<String>>(envelope.payload))
            }
        }
    }

    suspend fun appendPeerFile(remoteId: String, request: AppendToFileRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.AppendToFile,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }
}
