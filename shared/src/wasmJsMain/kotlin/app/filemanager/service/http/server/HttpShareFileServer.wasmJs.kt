package app.filemanager.service.http.server

import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.LogKit

@Suppress("UNUSED_PARAMETER")
actual class HttpShareFileServer private actual constructor(
    private val fileShareState: FileShareState
) : HttpShareFileServerInterface {

    actual override fun start(port: Int, mode: HttpShareServerMode) {
        LogKit.w("HttpShareFileServer 在 JS 平台暂不可用")
    }

    actual override suspend fun stop() {
        // JS 平台不执行文件分享，保持空实现
    }

    actual override fun isRunning(): Boolean = false

    actual companion object {
        actual fun getInstance(fileShareState: FileShareState): HttpShareFileServer =
            HttpShareFileServer(fileShareState)
    }
}
