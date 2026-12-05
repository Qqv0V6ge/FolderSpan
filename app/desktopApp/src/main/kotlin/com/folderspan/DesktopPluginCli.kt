package com.folderspan

import com.folderspan.cleanup.ApplicationDataCleanup
import com.folderspan.di.initKoin
import com.folderspan.runtime.acquireRuntimeLockOrNull
import com.folderspan.runtime.installRuntimeShutdownHook
import com.folderspan.runtime.startFolderSpanRuntime
import com.folderspan.utils.MacAppStoreAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.stopKoin
import java.io.OutputStream
import java.io.PrintStream

internal sealed interface DesktopPluginCommand {
    data object Unrequested : DesktopPluginCommand
    data object Help : DesktopPluginCommand
    data object Invalid : DesktopPluginCommand
    data class Run(val pluginId: String) : DesktopPluginCommand
}

internal fun parseDesktopPluginCommand(args: Array<String>): DesktopPluginCommand = when {
    args.firstOrNull() != "plugin" -> DesktopPluginCommand.Unrequested
    args.contentEquals(arrayOf("plugin", "--help")) -> DesktopPluginCommand.Help
    args.size == 3 && args[1] == "run" && args[2].length <= 128 &&
        Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_-]*)+").matches(args[2]) -> DesktopPluginCommand.Run(args[2])
    else -> DesktopPluginCommand.Invalid
}

internal typealias DesktopPluginBootstrap = suspend (String, (String) -> Unit, (String) -> Unit) -> Int

internal fun runDesktopPluginCliIfRequested(
    args: Array<String>,
    execute: DesktopPluginBootstrap = ::runDesktopPluginApplication,
): Int? {
    val command = parseDesktopPluginCommand(args)
    if (command == DesktopPluginCommand.Unrequested) return null
    val output = System.out
    val error = System.err
    fun usage() = error.println("用法：FolderSpan plugin run <plugin-id>；插件 id 必须为小写反向域名。仅运行已安装插件，使用当前购买账号并持续联网。")
    if (command == DesktopPluginCommand.Help) { usage(); return 0 }
    if (command == DesktopPluginCommand.Invalid) { usage(); return 2 }
    System.setProperty("java.awt.headless", "true")
    // 业务日志和异常不能混入机器状态输出，原始打印流只供明确的CLI结果使用。
    return PrintStream(OutputStream.nullOutputStream()).use { quiet ->
        System.setOut(quiet)
        System.setErr(quiet)
        try {
            runBlocking {
                try { execute((command as DesktopPluginCommand.Run).pluginId,
                    { output.println(it); output.flush() }, { error.println(it); error.flush() }) }
                catch (_: CancellationException) { 130 }
                catch (_: Throwable) {
                    error.println("插件运行服务未能完成初始化、运行或关闭。请在应用中查看运行诊断后重试。")
                    1
                }
            }
        } finally {
            System.setOut(output)
            System.setErr(error)
        }
    }
}

private suspend fun runDesktopPluginApplication(id: String, output: (String) -> Unit, error: (String) -> Unit): Int = coroutineScope {
    val lock = acquireRuntimeLockOrNull()
    if (lock == null) {
        error("当前配置已有 FolderSpan 运行。请先退出该实例，再使用插件命令。")
        return@coroutineScope 1
    }
    var platform: Job? = null
    var shutdown: Thread? = null
    var sleepObserver: AutoCloseable? = null
    try {
        ApplicationDataCleanup.completePendingCleanup().getOrThrow()
        MacAppStoreAccess.restoreDirectories()
        sleepObserver = observeDesktopPluginSleep()
        initKoin()
        val ready = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            startFolderSpanRuntime(onStarted = { ready.complete(Unit) }) {}
        }
        platform = job
        job.invokeOnCompletion { failure ->
            if (!ready.isCompleted) ready.completeExceptionally(failure ?: IllegalStateException("Runtime stopped before startup"))
        }
        shutdown = installRuntimeShutdownHook(checkNotNull(currentCoroutineContext()[Job]), lock)
        job.start()
        ready.await()
        runDesktopPluginCommand(GlobalContext.get(), id, output, error)
    } finally {
        withContext(NonCancellable) {
            try { platform?.cancelAndJoin() }
            finally {
                try { sleepObserver?.close() }
                finally {
                    shutdown?.let { hook -> runCatching { Runtime.getRuntime().removeShutdownHook(hook) } }
                    try { stopKoin() } finally { lock.close() }
                }
            }
        }
    }
}
