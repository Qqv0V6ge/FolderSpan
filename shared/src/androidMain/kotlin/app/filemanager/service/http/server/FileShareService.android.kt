package app.filemanager.service.http.server

import app.filemanager.createSettings
import app.filemanager.service.http.server.raw.RawTlsHttpServer
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import org.koin.core.context.GlobalContext
import java.util.concurrent.atomic.AtomicBoolean

private val fileShareServiceStartingOrRunning = AtomicBoolean(false)
private val fileShareRawTlsServer = RawTlsHttpServer()

actual suspend fun startFileShareService() {
    if (!fileShareServiceStartingOrRunning.compareAndSet(false, true)) {
        LogKit.i("文件共享 HTTPS 服务已在运行，跳过重复启动 (Android)")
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
            LogKit.i("启动文件共享 Raw TLS 服务端口 $port")
            fileShareRawTlsServer.start(port)
            runCatching {
                GlobalContext.get().get<DeviceState>().startBrowserWebRtcHostForPort(port)
            }.onFailure { error ->
                LogKit.w("启动浏览器 WebRTC HTTP 信令 Host 失败: ${error.message}")
            }
            awaitCancellation()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            val message = error.toServerStartFailureMessage(port)
            LogKit.e("文件共享 Raw TLS 服务启动失败 (Android): $message", error)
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
            LogKit.w("停止文件共享 Raw TLS 服务失败: ${error.message}", error)
        }
        fileShareServiceStartingOrRunning.set(false)
    }
}
