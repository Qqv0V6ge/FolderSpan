package com.folderspan.service.webrtc.controller.rpc

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.extensions.normalizeWebRtcRemoteProtocolId
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.*
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.http.archive.FolderSpanArchiveReadRequest
import com.folderspan.service.http.archive.FolderSpanArchiveRemoteWriteException
import com.folderspan.service.http.archive.FolderSpanArchiveStreamCapabilities
import com.folderspan.service.http.archive.FolderSpanArchiveTransferResult
import com.folderspan.service.http.archive.FolderSpanArchiveWriteRequest
import com.folderspan.service.path.DevicePathEntries
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.path.restoreDevicePathEntries
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import com.folderspan.service.webrtc.controller.core.normalizeWebRtcRemoteProtocolId
import com.folderspan.service.webrtc.controller.transfer.MultiPeerWebRtcControllerTransferReceive
import com.folderspan.service.webrtc.models.WebRtcDeviceRpcMethod
import com.folderspan.service.webrtc.transfer.WebRtcArchiveFrame
import com.folderspan.service.webrtc.transfer.WebRtcArchiveFrameType
import com.folderspan.service.webrtc.transfer.WebRtcArchiveFrameSequence
import com.folderspan.service.webrtc.transfer.WebRtcArchiveReadOpen
import com.folderspan.service.webrtc.transfer.WebRtcArchiveTransferTrailer
import com.folderspan.service.webrtc.transfer.WebRtcArchiveWriteOpen
import com.folderspan.utils.ProtoBufCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withTimeout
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
                val result = ProtoBuf.decodeFromByteArray<SerializableResult>(envelope.payload)
                    .toResult<DevicePathEntries>()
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

    suspend fun archivePeerCapabilities(remoteId: String): Result<FolderSpanArchiveStreamCapabilities> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ArchiveCapabilities,
            requestPayload = ByteArray(0),
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                runCatching {
                    ProtoBufCodec.decode<FolderSpanArchiveStreamCapabilities>(envelope.payload).normalized()
                }
            }
        }
    }

    suspend fun readPeerArchiveStream(
        remoteId: String,
        request: FolderSpanArchiveReadRequest,
        onChunk: suspend (ByteArray) -> Unit,
    ): Result<FolderSpanArchiveTransferResult> {
        val transferId = newArchiveTransferId()
        val frames = registerArchiveFrameChannel(remoteId, transferId)
        val opened = requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ArchiveRead,
            requestPayload = ProtoBufCodec.encode(WebRtcArchiveReadOpen(transferId, request)),
        ) { envelope ->
            if (envelope.errorMessage.isBlank()) Result.success(Unit)
            else Result.failure(IllegalStateException(envelope.errorMessage))
        }
        if (opened.isFailure) {
            removeArchiveFrameChannel(remoteId, transferId, opened.exceptionOrNull())
            return Result.failure(opened.exceptionOrNull() ?: IllegalStateException("archive read rejected"))
        }
        return try {
            val sequence = WebRtcArchiveFrameSequence()
            val result = withTimeout(fileStreamResultTimeoutMs) {
                while (true) {
                    val frame = frames.receive()
                    when (frame.type) {
                        WebRtcArchiveFrameType.Chunk -> {
                            sequence.acceptChunk(frame)
                            onChunk(frame.payload)
                        }
                        WebRtcArchiveFrameType.Result -> {
                            sequence.acceptTerminal(frame, WebRtcArchiveFrameType.Result)
                            val trailer = ProtoBufCodec.decode<WebRtcArchiveTransferTrailer>(frame.payload)
                            if (trailer.errorMessage.isNotBlank()) {
                                throw FolderSpanArchiveRemoteWriteException(trailer.errorMessage, trailer.result)
                            }
                            return@withTimeout trailer.result
                        }
                        WebRtcArchiveFrameType.Cancel -> throw CancellationException(
                            frame.errorMessage.ifBlank { "archive read cancelled" }
                        )
                        WebRtcArchiveFrameType.Complete -> throw IllegalArgumentException("unexpected archive complete frame")
                    }
                }
                error("unreachable")
            }
            Result.success(result)
        } catch (error: Throwable) {
            runCatching {
                sendArchiveFrame(
                    remoteId,
                    WebRtcArchiveFrame(transferId, WebRtcArchiveFrameType.Cancel, errorMessage = error.message.orEmpty()),
                )
            }
            Result.failure(error)
        } finally {
            removeArchiveFrameChannel(remoteId, transferId)
        }
    }

    suspend fun writePeerArchiveStream(
        remoteId: String,
        request: FolderSpanArchiveWriteRequest,
        chunks: Flow<ByteArray>,
    ): Result<FolderSpanArchiveTransferResult> {
        val transferId = newArchiveTransferId()
        val frames = registerArchiveFrameChannel(remoteId, transferId)
        val opened = requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ArchiveWrite,
            requestPayload = ProtoBufCodec.encode(WebRtcArchiveWriteOpen(transferId, request)),
        ) { envelope ->
            if (envelope.errorMessage.isBlank()) Result.success(Unit)
            else Result.failure(IllegalStateException(envelope.errorMessage))
        }
        if (opened.isFailure) {
            removeArchiveFrameChannel(remoteId, transferId, opened.exceptionOrNull())
            return Result.failure(opened.exceptionOrNull() ?: IllegalStateException("archive write rejected"))
        }
        return try {
            var sequence = 0
            chunks.collect { chunk ->
                if (chunk.isEmpty()) return@collect
                check(
                    sendArchiveFrame(
                        remoteId,
                        WebRtcArchiveFrame(transferId, WebRtcArchiveFrameType.Chunk, sequence++, chunk),
                    )
                ) { "archive DataChannel closed" }
            }
            check(
                sendArchiveFrame(
                    remoteId,
                    WebRtcArchiveFrame(transferId, WebRtcArchiveFrameType.Complete, sequence),
                )
            ) { "archive DataChannel closed" }
            val result = withTimeout(fileStreamResultTimeoutMs) {
                val frame = frames.receive()
                require(frame.type == WebRtcArchiveFrameType.Result) { "archive write result is missing" }
                val trailer = ProtoBufCodec.decode<WebRtcArchiveTransferTrailer>(frame.payload)
                if (trailer.errorMessage.isNotBlank()) {
                    throw FolderSpanArchiveRemoteWriteException(trailer.errorMessage, trailer.result)
                }
                trailer.result
            }
            Result.success(result)
        } catch (error: Throwable) {
            runCatching {
                sendArchiveFrame(
                    remoteId,
                    WebRtcArchiveFrame(transferId, WebRtcArchiveFrameType.Cancel, errorMessage = error.message.orEmpty()),
                )
            }
            Result.failure(error)
        } finally {
            removeArchiveFrameChannel(remoteId, transferId)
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
