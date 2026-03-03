package app.filemanager.service.http.server

import app.filemanager.createSettings
import app.filemanager.routes.*
import app.filemanager.service.http.plugins.installCORS
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.routing.*
import kotlinx.serialization.ExperimentalSerializationApi
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean

private val fileShareServiceStartingOrRunning = AtomicBoolean(false)

@OptIn(ExperimentalSerializationApi::class)
actual suspend fun startFileShareService() {
    if (!fileShareServiceStartingOrRunning.compareAndSet(false, true)) {
        LogKit.i("文件共享服务已在运行，跳过重复启动 (JVM)")
        return
    }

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
            LogKit.w("文件共享服务未启动 (JVM): $message")
            notifyServerStartFailure("文件共享服务", port, error)
            return
        }

        try {
            LogKit.i("启动文件共享服务 (Netty) 端口 $port")
            embeddedServer(Netty, port) {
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
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            if (e.isPortInUseError()) {
                LogKit.w("文件共享服务启动失败 (JVM): $message")
            } else {
                LogKit.e("文件共享服务启动失败 (JVM): $message", e)
            }
            notifyServerStartFailure("文件共享服务", port, e)
        }
    } finally {
        fileShareServiceStartingOrRunning.set(false)
    }
}

private fun isPortAvailable(port: Int): Boolean {
    return try {
        ServerSocket().use { socket ->
            socket.reuseAddress = false
            socket.bind(InetSocketAddress(port))
        }
        true
    } catch (_: IOException) {
        false
    }
}
