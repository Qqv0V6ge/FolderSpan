package app.filemanager.service.http.server

import app.filemanager.createSettings
import app.filemanager.routes.*
import app.filemanager.service.http.plugins.installCORS
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import io.ktor.server.application.*
import io.ktor.server.cio.CIO
import io.ktor.server.engine.*
import io.ktor.server.routing.*
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.ExperimentalSerializationApi

@OptIn(ExperimentalSerializationApi::class)
actual suspend fun startFileShareService() {
    // 初始化设置
    val settings = createSettings()
    SettingsUtils.init(settings)

    // 检查文件共享是否启用
    if (!SettingsUtils.fileShare.isEnabled()) {
        LogKit.i("文件共享服务已禁用，跳过启动")
        return
    }

    // 从设置读取端口号
    val port = SettingsUtils.fileShare.getPort()

    try {
        LogKit.i("启动文件共享服务 (CIO) 端口 $port")
        val server = embeddedServer(CIO, port) {
            installCORS()

            LogKit.d("注册路由: device, bookmark, path, file, share")
            routing {
                deviceRoutes()
                bookmarkRoutes()
                pathRoutes()
                fileRoutes()
                shareRoutes()
            }
        }.start(wait = false)

        try {
            awaitCancellation()
        } finally {
            server.stop(500, 1000)
        }
    } catch (e: Throwable) {
        LogKit.e("文件共享服务启动失败 (Android): ${e.message}", e)
    }
}
