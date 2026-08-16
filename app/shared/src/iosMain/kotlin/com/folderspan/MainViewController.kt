package com.folderspan

import androidx.compose.ui.window.ComposeUIViewController
import com.folderspan.cleanup.ApplicationDataCleanup
import com.folderspan.di.initKoin
import com.folderspan.service.http.server.startBackgroundShareServices
import com.folderspan.ui.state.file.FileShareState
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatformTools

private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private var backgroundShareServicesStarted = false
private var loggingInitialized = false

fun MainViewController() = run {
    initLoggingOnce()
    ApplicationDataCleanup.completePendingCleanup()
        .onFailure { error -> Napier.e("清理 FolderSpan 本地数据失败", error) }
    initKoin()
    ComposeUIViewController {
        App(onFirstFrameRendered = ::startBackgroundShareServicesOnce)
    }
}

private fun initLoggingOnce() {
    if (loggingInitialized) return
    Napier.base(DebugAntilog())
    loggingInitialized = true
}

private fun startBackgroundShareServicesOnce() {
    if (backgroundShareServicesStarted) return
    backgroundShareServicesStarted = true
    val fileShareState = KoinPlatformTools.defaultContext().get().get<FileShareState>()
    serviceScope.launch {
        startBackgroundShareServices(fileShareState)
    }
}
