package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginRuntimeManager
import com.folderspan.plugin.PluginSystemInfoSnapshot
import com.folderspan.data.file.PathInfo
import com.folderspan.service.data.DeviceDiscoveryStatus
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.ui.state.main.TaskState
import com.folderspan.data.StatusEnum
import com.folderspan.ui.state.main.TaskType
import com.folderspan.utils.SyncSnapshotChangeNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Bridges existing host state changes into the bounded plugin event admission path. */
internal class PluginHostEventBridge(
    private val scope: CoroutineScope,
    private val manager: PluginRuntimeManager,
    private val tasks: TaskState,
    private val devices: DeviceState,
    private val networks: NetworkState,
    private val fileRoots: (suspend () -> List<PathInfo>)? = null,
    private val systemInfo: () -> PluginSystemInfoSnapshot = { PluginSystemInfoSnapshot() },
) {
    private var monitor: Job? = null
    private var removeNotifier: (() -> Unit)? = null
    private var sequence = 0L
    private val foreground = MutableStateFlow(true)

    fun setForeground(active: Boolean) {
        foreground.value = active
    }

    fun start() {
        stop()
        removeNotifier = SyncSnapshotChangeNotifier.addPluginEventHandler(::onNotifierEvent)
        monitor = scope.launch {
            var previousTasks = tasks.tasks.associate { it.key to it.status }
            var previousDevices = deviceSnapshot()
            var previousNetworks = networks.connectedEntries.map { it.id }.toSet()
            var previousSystem = systemInfo()
            var previousRoots = emptyMap<String, PathInfo>()
            var tick = 0
            while (isActive) {
                delay(250)
                if (!foreground.value) continue
                tick++
                val currentTasks = tasks.tasks.associate { it.key to it.status }
                if (currentTasks != previousTasks) {
                    emitTaskEvents(previousTasks, currentTasks)
                    emitSyncTaskEvents(previousTasks, currentTasks)
                    previousTasks = currentTasks
                }
                val currentDevices = deviceSnapshot()
                (currentDevices.keys - previousDevices.keys).forEach { emit("device.online", it) }
                (previousDevices.keys - currentDevices.keys).forEach { emit("device.offline", it) }
                currentDevices.filter { (id, state) -> previousDevices[id]?.connected != state.connected }.forEach { (id, state) ->
                    emit(if (state.connected) "device.connected" else "device.disconnected", id)
                }
                currentDevices.filter { (id, state) -> previousDevices[id] != state }.forEach { (id, state) ->
                    emitDevice("device.changed", id, state)
                }
                currentDevices.filter { (id, state) -> previousDevices[id]?.role != state.role }.forEach { (id, state) ->
                    emitDevice("device.role.changed", id, state)
                }
                previousDevices = currentDevices
                val currentNetworks = networks.connectedEntries.map { it.id }.toSet()
                if (currentNetworks != previousNetworks) {
                    if (currentNetworks.any { it !in previousNetworks }) emit("network.restored", null)
                    emit("network.changed", null)
                    previousNetworks = currentNetworks
                }
                if (tick % 4 == 0) {
                    val nextSystem = systemInfo()
                    emitPluginSystemChanges(previousSystem, nextSystem) { emit(it, null) }
                    previousSystem = nextSystem
                    try { manager.pollFileWatches() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { }
                    try { manager.reapIdleFileWatches() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { }
                    val currentRoots = runCatching { fileRoots?.invoke().orEmpty() }
                        .getOrDefault(emptyList())
                        .filter { it.path.isNotBlank() }
                        .sortedBy { it.path }
                        .associateBy { it.path }
                    (currentRoots.keys - previousRoots.keys).forEach { path ->
                        emitStorage("storage.mounted", currentRoots.getValue(path), currentRoots.keys.indexOf(path))
                    }
                    (previousRoots.keys - currentRoots.keys).forEach { path ->
                        emitStorage("storage.unmounted", previousRoots.getValue(path), previousRoots.keys.indexOf(path))
                    }
                    currentRoots.values.forEachIndexed { index, root ->
                        if (root.freeSpace > 0L && root.totalSpace > 0L &&
                            root.freeSpace <= maxOf(root.totalSpace / 10L, 128L * 1024L * 1024L)) {
                            emitStorage("storage.low", root, index)
                        }
                    }
                    previousRoots = currentRoots
                }
            }
        }
    }

    fun stop() {
        monitor?.cancel()
        monitor = null
        removeNotifier?.invoke()
        removeNotifier = null
    }

    private fun onNotifierEvent(type: String) {
        emit(type, null)
    }

    private data class DeviceEventState(val connected: Boolean, val role: String)

    private fun deviceSnapshot(): Map<String, DeviceEventState> = buildMap {
        devices.devices.forEach { device -> put(device.id, DeviceEventState(true, device.type.name)) }
        devices.socketDevices.forEach { device ->
            if (device.discoveryStatus != DeviceDiscoveryStatus.Unverified) {
                put(device.id, DeviceEventState(device.hasActiveConnection(), device.type.name))
            }
        }
    }

    private fun emitTaskEvents(previous: Map<Long, StatusEnum>, current: Map<Long, StatusEnum>) {
        current.forEach { (key, status) ->
            val old = previous[key]
            if (old == status) return@forEach
            val task = tasks.tasks.firstOrNull { it.key == key } ?: return@forEach
            val type = when (status) {
                StatusEnum.SUCCESS -> if (task.taskType == TaskType.Download) "download.completed" else "task.completed"
                StatusEnum.FAILURE -> if (task.values["pluginCancelled"] == "true") "task.cancelled"
                    else if (task.taskType == TaskType.Download) "download.failed" else "task.failed"
                StatusEnum.LOADING -> if (task.taskType == TaskType.Download) "download.started" else null
                StatusEnum.PAUSE -> null
            } ?: return@forEach
            emit(type, key)
        }
    }

    /** Emits synchronization lifecycle changes from the task metadata already exposed by TaskState. */
    private fun emitSyncTaskEvents(previous: Map<Long, StatusEnum>, current: Map<Long, StatusEnum>) {
        current.forEach { (key, status) ->
            if (previous[key] == status) return@forEach
            val task = tasks.tasks.firstOrNull { it.key == key } ?: return@forEach
            val sync = task.values["syncTask"] == "true" || task.values["operation"] == "sync"
            if (!sync) return@forEach
            when (status) {
                StatusEnum.LOADING -> emit("sync.started", key)
                StatusEnum.SUCCESS -> emit("sync.completed", key)
                StatusEnum.FAILURE -> {
                    if (task.values["syncConflict"] == "true") emit("sync.conflict", key)
                    else if (task.values["pluginCancelled"] != "true") emit("sync.failed", key)
                }
                else -> Unit
            }
        }
    }

    private fun emit(type: String, subject: Any?) {
        val id = ++sequence
        scope.launch {
            runCatching {
                manager.publishPluginEvent(type, buildJsonObject {
                    put("source", "host")
                    put("sequence", id)
                    subject?.let { put("subject", it.toString()) }
                })
            }
        }
    }

    private fun emitStorage(type: String, root: PathInfo, index: Int) {
        val mountId = "local-root-$index"
        scope.launch {
            runCatching {
                manager.publishPluginEvent(type, buildJsonObject {
                    put("source", "host")
                    put("mountId", mountId)
                    put("freeSpace", root.freeSpace)
                    put("totalSpace", root.totalSpace)
                })
            }
        }
    }

    private fun emitDevice(type: String, id: String, state: DeviceEventState) {
        val eventSequence = ++sequence
        scope.launch {
            runCatching {
                manager.publishPluginEvent(type, buildJsonObject {
                    put("source", "host")
                    put("sequence", eventSequence)
                    put("deviceId", id)
                    put("connected", state.connected)
                    put("role", state.role)
                })
            }
        }
    }
}

internal inline fun emitPluginSystemChanges(
    previous: PluginSystemInfoSnapshot,
    current: PluginSystemInfoSnapshot,
    emit: (String) -> Unit,
) {
    if (previous == current) return
    emit("system.changed")
    if (previous.connected != current.connected) {
        emit("network.changed")
        if (current.connected == true) emit("network.restored")
    }
}
