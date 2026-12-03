package com.folderspan.crash

import com.folderspan.ui.state.main.CrashInfo
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.system.exitProcess

private val exitRequested = AtomicBoolean()

actual fun installPlatformCrashHandler(onCrash: (CrashInfo) -> Unit) {
    Thread.setDefaultUncaughtExceptionHandler { _, throwable ->
        throwable.printStackTrace()
        runCatching { onCrash(CrashInfo.fromThrowable(throwable)) }
    }
}

actual fun exitApp() {
    if (!exitRequested.compareAndSet(false, true)) return

    // Runtime shutdown can dispatch cleanup to the AWT event thread.
    thread(name = "folderspan-app-exit") { exitProcess(0) }
}
