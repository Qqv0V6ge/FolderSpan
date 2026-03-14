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
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.ExperimentalSerializationApi

private var fileShareServiceStartingOrRunning = false

@OptIn(ExperimentalSerializationApi::class)
actual suspend fun startFileShareService() {
    if (fileShareServiceStartingOrRunning) {
        LogKit.i("文件共享服务已在运行，跳过重复启动 (iOS)")
        return
    }
    fileShareServiceStartingOrRunning = true

    try {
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
            embeddedServer(CIO, port) {
                installCORS()

                LogKit.d("注册路由: device, bookmark, path, file, share")
                routing {
                    deviceRoutes()
                    bookmarkRoutes()
                    pathRoutes()
                    fileRoutes()
                    shareRoutes()
                }
            }.start(wait = true)
            return
        } catch (e: CancellationException) {
            LogKit.i("文件共享服务已取消")
            throw e
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e("文件共享服务启动失败 (iOS): $message", e)
            if (e.isPortInUseFailure()) {
                notifyServerPortInUse("文件共享服务", port)
            } else {
                notifyServerStartFailure("文件共享服务", port, e)
            }
            return
        }
    } finally {
        fileShareServiceStartingOrRunning = false
    }
}
