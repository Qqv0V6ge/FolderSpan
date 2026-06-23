package app.filemanager

import androidx.compose.ui.window.ComposeUIViewController
import app.filemanager.di.initKoin
import app.filemanager.service.http.server.startBackgroundShareServices
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.widget.DeviceWidgetSupport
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
    initKoin()
    startBackgroundShareServicesOnce()
    ComposeUIViewController {
        App {
            DeviceWidgetSupport()
        }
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
