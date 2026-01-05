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
import io.ktor.server.sse.*
import io.ktor.utils.io.errors.PosixException
import kotlinx.coroutines.CancellationException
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
    val basePort = SettingsUtils.fileShare.getPort()
    var port = basePort

    repeat(PORT_RETRY_COUNT) { attempt ->
        try {
            if (port != basePort) {
                settings.putInt(SettingsUtils.KEY_FILE_SHARE_PORT, port)
            }
            LogKit.i("启动文件共享服务 (CIO) 端口 $port")
            embeddedServer(CIO, port) {
                installCORS()
                install(SSE)
                configureShareSse()

                LogKit.d("注册路由: device, bookmark, path, file, share; 启用 SSE")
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
            if (port != basePort) {
                settings.putInt(SettingsUtils.KEY_FILE_SHARE_PORT, basePort)
            }
            LogKit.i("文件共享服务已取消")
            throw e
        } catch (e: Throwable) {
            if (isAddressInUse(e) && attempt < PORT_RETRY_COUNT - 1) {
                LogKit.w("端口 $port 已被占用，尝试端口 ${port + 1}")
                port += 1
                return@repeat
            }
            if (port != basePort) {
                settings.putInt(SettingsUtils.KEY_FILE_SHARE_PORT, basePort)
            }
            LogKit.e("文件共享服务启动失败 (iOS): ${e.message}", e)
            return
        }
    }
}

private const val PORT_RETRY_COUNT = 5

private fun isAddressInUse(error: Throwable): Boolean {
    var current: Throwable? = error
    while (current != null) {
        if (current is PosixException.AddressAlreadyInUseException) {
            return true
        }
        current = current.cause
    }
    return false
}
