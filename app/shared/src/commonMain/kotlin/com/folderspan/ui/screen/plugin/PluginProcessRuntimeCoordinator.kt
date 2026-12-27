package com.folderspan.ui.screen.plugin

import com.folderspan.initializeProAuthSession
import com.folderspan.plugin.PluginAlarmScheduler
import com.folderspan.plugin.PluginDevelopmentManager
import com.folderspan.plugin.PluginHostApi
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginRuntimeManager
import com.folderspan.plugin.PluginStorageCoordinator
import com.folderspan.runPluginStorageRuntime
import com.folderspan.utils.LogKit
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.ui.state.main.TaskState
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal enum class PluginProcessRuntimeState { Waiting, Ready, Unavailable }

internal class PluginProcessRuntimeCoordinator(
    private val scope: CoroutineScope,
    private val softwareConsent: Flow<Boolean>,
    private val runRuntime: suspend (Flow<Boolean>, () -> Unit) -> Unit,
) {
    private val lifecycle = Mutex()
    private var runtime: Job? = null
    private var stopped = false
    private val hosts = MutableStateFlow<Map<Any, Boolean>>(emptyMap())
    val isForeground: Boolean get() = hosts.value.containsValue(true)
    private val foreground = hosts.map { it.containsValue(true) }.distinctUntilChanged()
    private val mutableState = MutableStateFlow(PluginProcessRuntimeState.Waiting)
    val state = mutableState.asStateFlow()

    fun ensureStarted() {
        scope.launch {
            lifecycle.withLock {
                if (stopped || runtime != null) return@withLock
                runtime = scope.launch {
                    softwareConsent.first { it }
                    try {
                        coroutineScope {
                            val running = launch {
                                runRuntime(foreground) { mutableState.value = PluginProcessRuntimeState.Ready }
                            }
                            softwareConsent.first { !it }
                            mutableState.value = PluginProcessRuntimeState.Waiting
                            running.cancelAndJoin()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        mutableState.value = PluginProcessRuntimeState.Unavailable
                        LogKit.w("Plugin runtime unavailable (${error::class.simpleName}). See plugin management for details.")
                    }
                }
            }
        }
    }

    fun setHostForeground(host: Any, foreground: Boolean) = hosts.update { it + (host to foreground) }

    fun removeHost(host: Any) = hosts.update { it - host }

    suspend fun shutdown() = withContext(NonCancellable) {
        lifecycle.withLock {
            stopped = true
            runtime?.cancelAndJoin()
            runtime = null
            mutableState.value = PluginProcessRuntimeState.Waiting
            hosts.value = emptyMap()
        }
    }
}

internal suspend fun runPluginProcessRuntime(
    settings: Settings,
    repository: PluginRepository,
    manager: PluginRuntimeManager,
    development: PluginDevelopmentManager,
    scheduler: PluginAlarmScheduler,
    storage: PluginStorageCoordinator,
    host: PluginHostApi,
    taskState: TaskState,
    deviceState: DeviceState,
    networkState: NetworkState,
    fileState: com.folderspan.ui.state.file.FileState,
    foreground: Flow<Boolean>,
    onReady: () -> Unit,
) {
    var hostEvents: PluginHostEventBridge? = null
    try {
        coroutineScope {
            initializeProAuthSession(settings)
            val storageReady = CompletableDeferred<Unit>()
            launch { runPluginStorageRuntime(settings, repository, manager, storage, foreground) { storageReady.complete(Unit) } }
            storageReady.await()
            manager.initialize()
            hostEvents = PluginHostEventBridge(this, manager, taskState, deviceState, networkState,
                fileRoots = fileState::getRootPaths, systemInfo = host::systemAppearance).also { it.start() }
            development.initialize()
            scheduler.start(this)
            manager.publishPluginEvent("app.started", buildJsonObject {})
            launch {
                foreground.distinctUntilChanged().collect { active ->
                    hostEvents?.setForeground(active)
                    manager.publishPluginEvent(
                        if (active) "app.resumed" else "app.background",
                        buildJsonObject { put("foreground", active) },
                    )
                }
            }
            onReady()
            awaitCancellation()
        }
    } finally {
        scheduler.stop()
        withContext(NonCancellable) {
            hostEvents?.stop()
            try {
                development.close()
            } finally {
                try {
                    manager.close()
                } finally {
                    host.close()
                }
            }
        }
    }
}
