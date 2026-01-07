package app.filemanager

import androidx.compose.ui.window.ComposeUIViewController
import app.filemanager.di.initKoin
import app.filemanager.service.http.server.startFileShareService
import app.filemanager.widget.DeviceWidgetSupport
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private var fileShareStarted = false
private var loggingInitialized = false

fun MainViewController() = run {
    initLoggingOnce()
    initKoin()
    startFileShareServiceOnce()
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

private fun startFileShareServiceOnce() {
    if (fileShareStarted) return
    fileShareStarted = true
    serviceScope.launch {
        startFileShareService()
    }
}
