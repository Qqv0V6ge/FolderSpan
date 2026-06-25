package app.filemanager.crash

import app.filemanager.ui.state.main.CrashInfo

expect fun installPlatformCrashHandler(onCrash: (CrashInfo) -> Unit)

expect fun exitApp()
