package app.filemanager.service.http

import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.LogKit

@Suppress("UNUSED_PARAMETER")
actual class HttpShareFileServer private actual constructor(
    private val fileShareState: FileShareState
) : HttpShareFileServerInterface {

    actual override fun start(port: Int, mode: HttpShareServerMode) {
        LogKit.w("HttpShareFileServer is not available on iOS")
    }

    actual override suspend fun stop() {
    }

    actual override fun isRunning(): Boolean = false

    actual companion object {
        actual fun getInstance(fileShareState: FileShareState): HttpShareFileServer =
            HttpShareFileServer(fileShareState)
    }
}
