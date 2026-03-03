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
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.ExperimentalSerializationApi
import platform.posix.AF_INET
import platform.posix.IPPROTO_TCP
import platform.posix.SOCK_STREAM
import platform.posix.bind
import platform.posix.close
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.socket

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
        if (!isPortAvailable(port)) {
            val error = IllegalStateException("Address already in use: $port")
            val message = error.toServerStartFailureMessage(port)
            LogKit.w("文件共享服务未启动 (iOS): $message")
            notifyServerStartFailure("文件共享服务", port, error)
            return
        }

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
            if (e.isPortInUseError()) {
                LogKit.w("文件共享服务启动失败 (iOS): $message")
            } else {
                LogKit.e("文件共享服务启动失败 (iOS): $message", e)
            }
            notifyServerStartFailure("文件共享服务", port, e)
            return
        }
    } finally {
        fileShareServiceStartingOrRunning = false
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun isPortAvailable(port: Int): Boolean {
    val socketFd = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP)
    if (socketFd < 0) return false
    return try {
        memScoped {
            val address = alloc<sockaddr_in>()
            address.sin_len = sizeOf<sockaddr_in>().convert()
            address.sin_family = AF_INET.convert()
            address.sin_port = port.toNetworkOrderPort()
            address.sin_addr.s_addr = 0u
            bind(
                socketFd,
                address.ptr.reinterpret<sockaddr>(),
                sizeOf<sockaddr_in>().convert()
            ) == 0
        }
    } finally {
        close(socketFd)
    }
}

private fun Int.toNetworkOrderPort(): UShort {
    val value = this and 0xFFFF
    val networkOrder = ((value and 0xFF) shl 8) or ((value ushr 8) and 0xFF)
    return networkOrder.toUShort()
}
