package app.filemanager.service.webrtc.client

import app.filemanager.service.bookmark.DeviceBookmarkClient
import app.filemanager.ui.state.file.DrawerBookmark
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.service.data.CreateBookmarkRequest
import app.filemanager.service.data.DeleteBookmarkRequest
import app.filemanager.service.data.UpdateBookmarkRequest
import app.filemanager.service.webrtc.controller.MultiPeerWebRtcController

class WebRtcDeviceBookmarkClient(
    private val controller: MultiPeerWebRtcController,
    private val remoteId: String,
) : DeviceBookmarkClient {
    override suspend fun getBookmarks(): Result<List<DrawerBookmark>> {
        return controller.getPeerBookmarks(remoteId)
    }

    override suspend fun createBookmark(
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String,
    ): Result<Boolean> {
        return controller.createPeerBookmark(
            remoteId,
            CreateBookmarkRequest(name, path, iconType, iconPath)
        )
    }

    override suspend fun updateBookmark(
        id: Long,
        name: String,
        path: String,
        iconType: DrawerBookmarkType,
        iconPath: String,
    ): Result<Boolean> {
        return controller.updatePeerBookmark(
            remoteId,
            UpdateBookmarkRequest(id, name, path, iconType, iconPath)
        )
    }

    override suspend fun deleteBookmark(id: Long): Result<Boolean> {
        return controller.deletePeerBookmark(remoteId, DeleteBookmarkRequest(id))
    }
}
