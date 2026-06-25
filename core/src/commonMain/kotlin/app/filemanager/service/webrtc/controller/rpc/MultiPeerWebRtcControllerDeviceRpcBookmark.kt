package app.filemanager.service.webrtc.controller.rpc

import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.CreateBookmarkRequest
import app.filemanager.service.data.DeleteBookmarkRequest
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.data.UpdateBookmarkRequest
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import app.filemanager.service.webrtc.models.WebRtcDeviceRpcMethod
import app.filemanager.ui.state.file.DrawerBookmark
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf

@OptIn(ExperimentalSerializationApi::class)
abstract class MultiPeerWebRtcControllerDeviceRpcBookmark(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerDeviceRpcFile(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    suspend fun getPeerBookmarks(remoteId: String): Result<List<DrawerBookmark>> {
        return requestDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.GetBookmarks,
            requestPayload = null,
        ) { envelope ->
            if (envelope.errorMessage.isNotBlank()) {
                Result.failure(IllegalStateException(envelope.errorMessage))
            } else {
                Result.success(ProtoBuf.decodeFromByteArray<List<DrawerBookmark>>(envelope.payload))
            }
        }
    }

    suspend fun createPeerBookmark(remoteId: String, request: CreateBookmarkRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.CreateBookmark,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun updatePeerBookmark(remoteId: String, request: UpdateBookmarkRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.UpdateBookmark,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }

    suspend fun deletePeerBookmark(remoteId: String, request: DeleteBookmarkRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.DeleteBookmark,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }
}
