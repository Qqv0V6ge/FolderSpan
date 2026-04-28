package app.filemanager.service.webrtc.controller.rpc

import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.path.DevicePathService
import kotlinx.coroutines.CoroutineScope

abstract class MultiPeerWebRtcControllerDeviceRpc(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
) : MultiPeerWebRtcControllerDeviceRpcSystem(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
)
