package app.filemanager.service.webrtc.controller

import app.filemanager.service.bookmark.DeviceBookmarkService
import app.filemanager.service.data.DeviceThemeResponse
import app.filemanager.service.file.DeviceFileCopyService
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.path.DevicePathService
import app.filemanager.service.webrtc.controller.core.IncomingFileChunkWriterFactory
import app.filemanager.service.webrtc.controller.rpc.MultiPeerWebRtcControllerDeviceRpc
import kotlinx.coroutines.CoroutineScope

class MultiPeerWebRtcController(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerDeviceRpc(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
)
