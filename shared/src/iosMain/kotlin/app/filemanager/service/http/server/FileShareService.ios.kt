package app.filemanager.service.http.server

import app.filemanager.createSettings
import app.filemanager.service.http.server.raw.RawTlsHttpServer
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import platform.Foundation.NSLock

private var fileShareServiceStartingOrRunning = false
private val fileShareServiceLock = NSLock()
private val fileShareRawTlsServer = RawTlsHttpServer()

actual suspend fun startFileShareService() {
    val shouldStart = fileShareServiceLock.withLock {
        if (fileShareServiceStartingOrRunning) {
            false
        } else {
            fileShareServiceStartingOrRunning = true
            true
        }
    }
    if (!shouldStart) {
        LogKit.i("文件共享 HTTPS 服务已在运行，跳过重复启动 (iOS)")
        return
    }

    try {
        val settings = createSettings()
        SettingsUtils.init(settings)
        if (!SettingsUtils.fileShare.isEnabled()) {
            LogKit.i("文件共享服务已禁用，跳过启动")
            return
        }

        val port = SettingsUtils.fileShare.getPort()
        try {
            LogKit.i("启动文件共享 Raw HTTP/TLS 服务端口 $port (iOS)")
            fileShareRawTlsServer.start(port)
            awaitCancellation()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            val message = error.toServerStartFailureMessage(port)
            LogKit.e("文件共享 Raw HTTP/TLS 服务启动失败 (iOS): $message", error)
            if (error.isPortInUseFailure()) {
                notifyServerPortInUse("文件共享服务", port)
            } else {
                notifyServerStartFailure("文件共享服务", port, error)
            }
        }
    } finally {
        try {
            fileShareRawTlsServer.stop()
        } catch (error: Throwable) {
            LogKit.w("停止文件共享 Raw HTTP/TLS 服务失败 (iOS): ${error.message}", error)
        }
        fileShareServiceLock.withLock {
            fileShareServiceStartingOrRunning = false
        }
    }
}

private inline fun <T> NSLock.withLock(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}
