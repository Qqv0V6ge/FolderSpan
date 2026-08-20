package com.folderspan.service.webrtc.client

import com.folderspan.service.bookmark.DeviceBookmarkClient
import com.folderspan.ui.state.file.DrawerBookmark
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.service.data.CreateBookmarkRequest
import com.folderspan.service.data.DeleteBookmarkRequest
import com.folderspan.service.data.ReorderBookmarksRequest
import com.folderspan.service.data.UpdateBookmarkRequest
import com.folderspan.service.webrtc.controller.MultiPeerWebRtcController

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

    override suspend fun reorderBookmarks(orderedIds: List<Long>): Result<Boolean> {
        return controller.reorderPeerBookmarks(remoteId, ReorderBookmarksRequest(orderedIds))
    }
}
