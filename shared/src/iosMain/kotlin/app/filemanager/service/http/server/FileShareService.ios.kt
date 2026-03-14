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
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.ExperimentalSerializationApi
import platform.Foundation.NSLock

private val fileShareServiceStateLock = NSLock()
private var fileShareServiceStarting = false
private var fileShareServiceEngine: EmbeddedServer<*, *>? = null
private var fileShareServicePort: Int? = null
private val fileShareServiceScope = CoroutineScope(
    SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error ->
        val port = fileShareServiceStateLock.withLock {
            val currentPort = fileShareServicePort
            fileShareServiceEngine = null
            fileShareServicePort = null
            currentPort
        }
        val message = port?.let { error.toServerStartFailureMessage(it) }
            ?: (error.message ?: "文件共享服务发生未处理异常")
        LogKit.e("文件共享服务运行异常 (iOS): $message", error)
        if (port != null) {
            if (error.isPortInUseFailure()) {
                notifyServerPortInUse("文件共享服务", port)
            } else {
                notifyServerStartFailure("文件共享服务", port, error)
            }
        }
    }
)

@OptIn(ExperimentalSerializationApi::class)
actual suspend fun startFileShareService() {
    fileShareServiceStateLock.lock()
    try {
        if (fileShareServiceStarting || fileShareServiceEngine != null) {
            LogKit.i("文件共享服务已在运行，跳过重复启动 (iOS)")
            return
        }
        fileShareServiceStarting = true
    } finally {
        fileShareServiceStateLock.unlock()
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

        try {
            LogKit.i("启动文件共享服务 (CIO) 端口 $port")
            val engine = fileShareServiceScope.embeddedServer(CIO, port) {
                installCORS()

                LogKit.d("注册路由: device, bookmark, path, file, share")
                routing {
                    deviceRoutes()
                    bookmarkRoutes()
                    pathRoutes()
                    fileRoutes()
                    shareRoutes()
                }
            }
            engine.start(wait = false)
            fileShareServiceStateLock.lock()
            try {
                fileShareServiceEngine = engine
                fileShareServicePort = port
            } finally {
                fileShareServiceStateLock.unlock()
            }
            LogKit.i("文件共享服务已启动 (iOS)，端口 $port")
            return
        } catch (e: Throwable) {
            val message = e.toServerStartFailureMessage(port)
            LogKit.e("文件共享服务启动失败 (iOS): $message", e)
            fileShareServiceStateLock.lock()
            try {
                fileShareServiceEngine = null
                fileShareServicePort = null
            } finally {
                fileShareServiceStateLock.unlock()
            }
            if (e.isPortInUseFailure()) {
                notifyServerPortInUse("文件共享服务", port)
            } else {
                notifyServerStartFailure("文件共享服务", port, e)
            }
            return
        }
    } finally {
        fileShareServiceStateLock.lock()
        try {
            fileShareServiceStarting = false
        } finally {
            fileShareServiceStateLock.unlock()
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
