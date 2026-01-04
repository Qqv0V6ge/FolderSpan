package app.filemanager.service.http.server

import app.filemanager.ui.state.file.FileShareState

interface HttpShareFileServerInterface {
    fun start(port: Int, mode: HttpShareServerMode = HttpShareServerMode.Route)
    suspend fun stop()
    fun isRunning(): Boolean  // 添加状态检查方法
}

/**
 * 控制 HttpShareFileServer 的工作模式。
 *
 * - Route: 只开放原有路由（默认）。
 * - WebSocket: 仅提供 WebSocket 通道，禁用路由。
 */
enum class HttpShareServerMode(val displayName: String) {
    Route("Route"),
    WebSocket("WebSocket"),
}

expect class HttpShareFileServer private constructor(fileShareState: FileShareState) : HttpShareFileServerInterface {
    override fun start(port: Int, mode: HttpShareServerMode)
    override suspend fun stop()
    override fun isRunning(): Boolean

    companion object {
        fun getInstance(fileShareState: FileShareState): HttpShareFileServer
    }
}
