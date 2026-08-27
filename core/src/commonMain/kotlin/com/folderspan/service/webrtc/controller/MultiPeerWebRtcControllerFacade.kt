package com.folderspan.service.webrtc.controller

import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.DeviceThemeResponse
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.message.DeviceMessageLiveEndpointRegistry
import com.folderspan.service.message.IncomingDeviceMessageCoordinator
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import com.folderspan.service.webrtc.controller.rpc.MultiPeerWebRtcControllerDeviceRpc
import kotlinx.coroutines.CoroutineScope

class MultiPeerWebRtcController(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
    deviceMessageEndpointRegistry: DeviceMessageLiveEndpointRegistry? = null,
    incomingDeviceMessageCoordinator: IncomingDeviceMessageCoordinator? = null,
) : MultiPeerWebRtcControllerDeviceRpc(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    init {
        require(
            (deviceMessageEndpointRegistry == null) == (incomingDeviceMessageCoordinator == null)
        ) { "WebRTC message registry and coordinator must be configured together" }
        if (deviceMessageEndpointRegistry != null && incomingDeviceMessageCoordinator != null) {
            configureDeviceMessaging(deviceMessageEndpointRegistry, incomingDeviceMessageCoordinator)
        }
    }
}
