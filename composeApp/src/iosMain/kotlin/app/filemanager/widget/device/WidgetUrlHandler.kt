package app.filemanager.widget

import app.filemanager.di.initKoin
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatformTools

private val widgetActionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

fun handleWidgetUrl(url: String?) {
    val urlString = url?.trim().orEmpty()
    if (urlString.isEmpty()) return
    val command = parseDeviceWidgetCommand(urlString) ?: return

    initKoin()
    val koin = KoinPlatformTools.defaultContext().get()
    val deviceState = koin.get<DeviceState>()
    val fileState = koin.get<FileState>()

    widgetActionScope.launch {
        DeviceWidgetCommandExecutor.execute(command, deviceState, fileState)
    }
}

