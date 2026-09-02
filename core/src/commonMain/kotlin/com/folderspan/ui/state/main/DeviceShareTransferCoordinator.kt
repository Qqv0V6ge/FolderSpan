package com.folderspan.ui.state.main

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.share.Share
import com.folderspan.notification.DeviceShareRequestAction
import com.folderspan.service.data.SocketDevice

internal class DeviceShareTransferCoordinator(
    private val connectShare: suspend (SocketDevice) -> Share,
    private val loadSharedEntries: suspend (Share) -> List<FileSimpleInfo>,
    private val copyEntryToLocal: suspend (Share, FileSimpleInfo, String) -> Unit,
    private val openShareDesk: (Share, List<FileSimpleInfo>) -> Unit,
    private val disconnectShare: (Share) -> Unit,
) {
    suspend fun execute(
        device: SocketDevice,
        action: DeviceShareRequestAction,
        savePath: String,
    ) {
        require(action != DeviceShareRequestAction.Reject && action != DeviceShareRequestAction.AutoReject)
        val connectedShare = connectShare(device)
        if (action == DeviceShareRequestAction.View) {
            openShareDesk(connectedShare, loadSharedEntries(connectedShare))
            return
        }

        try {
            loadSharedEntries(connectedShare).forEach { entry ->
                copyEntryToLocal(connectedShare, entry, savePath)
            }
        } finally {
            disconnectShare(connectedShare)
        }
    }
}
