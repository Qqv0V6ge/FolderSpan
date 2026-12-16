package com.folderspan.runtime

import com.folderspan.db.FolderSpanDatabase
import com.folderspan.service.http.server.startBackgroundShareServices
import com.folderspan.service.mcp.McpServerSettingsStore
import com.folderspan.service.mcp.http.McpHttpServiceInterface
import com.folderspan.service.mcp.http.McpHttpServiceLifecycle
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.ui.state.main.SyncState
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.flow.collectLatest
import com.folderspan.utils.DatabaseReady
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import org.koin.core.Koin
import org.koin.core.context.GlobalContext
import strings.AppStrings
import java.nio.file.Path
import kotlin.system.exitProcess

private val runtimeMutex = Mutex()

/** Desktop business services; the Web UI listener runs in FolderSpanHeadless. */
suspend fun startFolderSpanRuntime(
    koin: Koin = GlobalContext.get(),
    onStarted: () -> Unit = {},
    runOptionalServices: suspend CoroutineScope.() -> Unit = {},
): Unit = coroutineScope {
    check(runtimeMutex.tryLock()) { "FolderSpan runtime is already running" }
    RuntimeServiceFailures.clear()
    var tasks: TaskState? = null
    var sync: SyncState? = null
    var devices: DeviceState? = null
    var files: FileState? = null
    var mcpLifecycle: McpHttpServiceLifecycle? = null
    var optionalServices: Job? = null
    var sharing: Job? = null
    var startupReported = false
    fun reportStarted() {
        if (startupReported) return
        startupReported = true
        onStarted()
    }
    try {
        koin.get<FolderSpanDatabase>()
        DatabaseReady.await()
        tasks = koin.get<TaskState>()
        files = koin.get<FileState>()
        SettingsUtils.welcomeAgreementAccepted.collectLatest { accepted ->
            if (!accepted) {
                reportStarted()
                return@collectLatest
            }
            try {
                sync = koin.get<SyncState>()
                devices = koin.get<DeviceState>()
                check(koin.get<NetworkState>().loadPersisted()) { "Network configuration failed to load" }
                optionalServices = launch(start = CoroutineStart.UNDISPATCHED) {
                    RuntimeServiceFailures.observe("account-services", runOptionalServices)
                }
                devices.start()
                sync.start()
                mcpLifecycle = McpHttpServiceLifecycle(
                    koin.get<McpHttpServiceInterface>(), koin.get<McpServerSettingsStore>()::read,
                )
                RuntimeServiceFailures.observe("mcp") { mcpLifecycle.enterForeground() }
                sharing = launch {
                    RuntimeServiceFailures.observe("sharing") { startBackgroundShareServices(koin.get<FileShareState>()) }
                }
                reportStarted()
                awaitCancellation()
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    RuntimeServiceFailures.observe("mcp-stop") { mcpLifecycle?.enterBackground() }
                    RuntimeServiceFailures.observe("sharing-stop") { sharing?.cancelAndJoin() }
                    RuntimeServiceFailures.observe("account-services-stop") { optionalServices?.cancelAndJoin() }
                    RuntimeServiceFailures.observe("sync-stop") { sync?.stop() }
                    RuntimeServiceFailures.observe("devices-stop") { devices?.stop() }
                }
            }
        }
    } finally {
        try {
            withContext(NonCancellable + Dispatchers.IO) {
                // Every cleanup gets a chance, even if another service fails to stop.
                RuntimeServiceFailures.observe("tasks-stop") { tasks?.stop() }
                RuntimeServiceFailures.observe("files-stop") { files?.mainScope?.coroutineContext?.get(Job)?.cancelAndJoin() }
            }
        } finally {
            runtimeMutex.unlock()
        }
    }
}

fun acquireRuntimeLockOrNull(directory: Path? = null): FolderSpanInstanceLock? {
    return if (directory == null) {
        FolderSpanInstanceLock.tryAcquire()
    } else {
        FolderSpanInstanceLock.tryAcquire(directory)
    }
}

// A shutdown hook can run after the UI dispatcher has stopped. The job belongs to
// the runtime scope, so timing out the join never cancels the caller's dispatcher.
suspend fun stopDesktopRuntime(job: Job, timeoutMillis: Long = 15_000): Boolean {
    job.cancel()
    return withTimeoutOrNull(timeoutMillis) { job.join(); true } ?: false
}

fun installRuntimeShutdownHook(job: Job, lock: FolderSpanInstanceLock?): Thread = Thread({
    try {
        if (!runBlocking { stopDesktopRuntime(job) }) {
            System.err.println("FolderSpan runtime shutdown timed out")
        }
    } finally {
        lock?.close()
    }
}, "folderspan-runtime-shutdown").also { Runtime.getRuntime().addShutdownHook(it) }

fun failIfRuntimeLocked(lock: FolderSpanInstanceLock?): Int {
    if (lock != null) return 0
    System.err.println(AppStrings.ui_folderspan_already_running)
    return 1
}

fun exitIfRuntimeLocked(lock: FolderSpanInstanceLock?) {
    val code = failIfRuntimeLocked(lock)
    if (code != 0) exitProcess(code)
}
