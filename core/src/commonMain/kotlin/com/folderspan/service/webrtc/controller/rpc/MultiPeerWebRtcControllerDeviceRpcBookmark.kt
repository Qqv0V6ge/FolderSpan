package com.folderspan.service.webrtc.controller.rpc

import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.CreateBookmarkRequest
import com.folderspan.service.data.DeleteBookmarkRequest
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.data.ReorderBookmarksRequest
import com.folderspan.service.data.UpdateBookmarkRequest
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import com.folderspan.service.webrtc.models.WebRtcDeviceRpcMethod
import com.folderspan.ui.state.file.DrawerBookmark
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

    suspend fun reorderPeerBookmarks(remoteId: String, request: ReorderBookmarksRequest): Result<Boolean> {
        return requestBooleanDeviceRpc(
            remoteId = remoteId,
            method = WebRtcDeviceRpcMethod.ReorderBookmarks,
            requestPayload = ProtoBuf.encodeToByteArray(request),
        )
    }
}
