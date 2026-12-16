package com.folderspan.crash

import com.folderspan.ui.state.main.CrashInfo
import kotlinx.coroutines.CompletableDeferred

private val exitRequested = CompletableDeferred<Unit>()

suspend fun awaitDesktopExit() = exitRequested.await()

actual fun installPlatformCrashHandler(onCrash: (CrashInfo) -> Unit) {
    Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
        throwable.printStackTrace()
        runCatching { onCrash(CrashInfo.fromThrowable(throwable)) }
    }
}

actual fun exitApp() {
    exitRequested.complete(Unit)
}
