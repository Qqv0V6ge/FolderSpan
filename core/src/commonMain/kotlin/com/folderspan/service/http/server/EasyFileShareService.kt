package com.folderspan.service.http.server

import com.folderspan.createSettings
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.utils.LogKit
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val easyShareServiceLock = Mutex()
private var easyShareServiceStartingOrRunning = false

suspend fun startBackgroundShareServices(
    fileShareState: FileShareState,
    awaitEasyShareInitializationReady: suspend () -> Boolean = { true },
) {
    runBackgroundShareServices(
        startFileShare = { startFileShareService() },
        startEasyShare = {
            startEasyFileShareService(
                fileShareState = fileShareState,
                awaitInitializationReady = awaitEasyShareInitializationReady,
            )
        }
    )
}

internal suspend fun runBackgroundShareServices(
    startFileShare: suspend () -> Unit,
    startEasyShare: suspend () -> Unit,
) {
    coroutineScope {
        launch { startFileShare() }
        launch { startEasyShare() }
    }
}

suspend fun startEasyFileShareService(
    fileShareState: FileShareState,
    awaitInitializationReady: suspend () -> Boolean = { true },
) {
    val shouldStart = easyShareServiceLock.withLock {
        if (easyShareServiceStartingOrRunning) {
            false
        } else {
            easyShareServiceStartingOrRunning = true
            true
        }
    }
    if (!shouldStart) {
        LogKit.i("简易分享服务已在运行，跳过重复启动")
        return
    }

    try {
        val settings = createSettings()
        SettingsUtils.init(settings)
        val port = SettingsUtils.easyFileShare.getPort()
        val server = HttpShareFileServer.getInstance(fileShareState)
        runEasyFileShareService(
            port = port,
            server = server,
            awaitInitializationReady = {
                if (
                    SettingsUtils.easyFileShare.isAutoStart() &&
                    SettingsUtils.easyFileShare.getSharePaths().isNotEmpty()
                ) {
                    awaitInitializationReady()
                } else {
                    true
                }
            },
            initializeIfNeeded = fileShareState::initializeEasyShareIfNeeded
        )
    } finally {
        easyShareServiceLock.withLock {
            easyShareServiceStartingOrRunning = false
        }
    }
}

internal suspend fun runEasyFileShareService(
    port: Int,
    server: HttpShareFileServerInterface,
    awaitInitializationReady: suspend () -> Boolean = { true },
    initializeIfNeeded: suspend () -> Boolean,
) {
    if (!awaitInitializationReady()) return
    if (!initializeIfNeeded()) return

    try {
        LogKit.i("启动简易分享服务端口 $port")
        server.start(port)
        if (!server.isRunning()) {
            return
        }
        awaitCancellation()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        val message = error.toServerStartFailureMessage(port)
        LogKit.e("简易分享服务启动失败: $message", error)
        if (error.isPortInUseFailure()) {
            notifyServerPortInUse(ServerStartNotificationService.SimpleSharing, port)
        } else {
            notifyServerStartFailure(ServerStartNotificationService.SimpleSharing, port, error)
        }
    } finally {
        try {
            server.stop()
        } catch (error: Throwable) {
            LogKit.w("停止简易分享服务失败: ${error.message}", error)
        }
    }
}
