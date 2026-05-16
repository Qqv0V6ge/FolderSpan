package app.filemanager.service.http.server

import app.filemanager.createSettings
import app.filemanager.utils.LogKit
import app.filemanager.utils.SettingsUtils

actual suspend fun startFileShareService() {
    val settings = createSettings()
    SettingsUtils.init(settings)
    if (!SettingsUtils.fileShare.isEnabled()) {
        LogKit.i("文件共享服务已禁用，跳过启动")
        return
    }

    val port = SettingsUtils.fileShare.getPort()
    val error = UnsupportedOperationException("iOS Raw TLS 文件共享服务尚未实现")
    LogKit.e("文件共享 HTTPS 服务启动失败 (iOS): ${error.message}", error)
    notifyServerStartFailure("文件共享服务", port, error)
}
