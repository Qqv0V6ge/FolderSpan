package app.filemanager

import app.filemanager.di.initKoin
import app.filemanager.ui.screen.file.share.FileShareScreen
import app.filemanager.ui.state.main.MainState
import org.koin.mp.KoinPlatformTools

private const val QUICK_ACTION_OPEN_FILE_SHARE = "app.filemanager.openFileShare"

fun handleQuickAction(type: String?): Boolean {
    if (type != QUICK_ACTION_OPEN_FILE_SHARE) {
        return false
    }
    initKoin()
    val koin = KoinPlatformTools.defaultContext().get()
    val mainState = koin.get<MainState>()
    mainState.requestOpenScreen(FileShareScreen)
    return true
}
