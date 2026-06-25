package app.filemanager.ui.state.file

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.service.operation.TraversalEndpointKind
import app.filemanager.service.operation.TraversalScanProgress
import app.filemanager.service.operation.collectDirectoryEntriesAdaptive
import app.filemanager.service.operation.resolveTraversalParallelism
import app.filemanager.service.operation.resolveTraversalRuntimeMaxParallelism
import app.filemanager.ui.state.main.DeviceEndpointUnavailableException
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.ui.state.main.ShareSessionUnavailableException
import app.filemanager.ui.state.main.TaskEndpointUnavailableException
import app.filemanager.utils.PathUtils

internal class FileStateDirectoryCollector(
    private val currentDesk: () -> DiskBase,
    private val deviceState: DeviceState,
    private val networkState: NetworkState,
) {
    suspend fun collectDirectoryEntries(
        root: FileSimpleInfo,
        ensureRunning: suspend () -> Unit = {},
        requestBatchId: String? = null,
        onScanProgress: suspend (TraversalScanProgress) -> Unit = {},
        onEntriesDiscovered: suspend (List<FileSimpleInfo>) -> Unit = {},
    ): List<FileSimpleInfo> {
        if (!root.isDirectory) return emptyList()
        return when (root.protocol) {
            FileProtocol.Local -> collectDirectoryEntriesAdaptive(
                root = root,
                config = resolveTraversalParallelism(TraversalEndpointKind.Local),
                pathSeparator = PathUtils.getPathSeparator(),
                ensureRunning = ensureRunning,
                onCancel = { cancelTaskScanRequests(root, requestBatchId) },
                onScanProgress = onScanProgress,
                onEntriesDiscovered = onEntriesDiscovered,
                dynamicMaxParallelismProvider = {
                    resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Local)
                },
            ) { directory ->
                PathUtils.getFileAndFolder(directory.path).map { entries ->
                    entries.map { entry -> entry.withCopy(protocol = FileProtocol.Local, protocolId = "") }
                }
            }

            FileProtocol.Device -> {
                ensureRunning()
                val device = resolveDevice(currentDesk(), root.protocolId)
                    ?: throw DeviceEndpointUnavailableException("源设备已断开连接")
                fun currentTransferStatus() = device.paths
                    .transferStatus()
                    .clamped()
                    .takeIf { status -> status.sampledAtMillis > 0L }
                fun currentTransferStatusBusy(): Boolean {
                    val status = currentTransferStatus() ?: return false
                    return status.busy ||
                        (status.maxParallelRequests > 0 && status.activeRequests >= status.maxParallelRequests)
                }
                val transferStatus = currentTransferStatus()
                collectDirectoryEntriesAdaptive(
                    root = root,
                    config = resolveTraversalParallelism(
                        endpointKind = TraversalEndpointKind.Device,
                        remoteRecommendedParallelism = transferStatus?.recommendedParallelRequests,
                        remoteBusy = currentTransferStatusBusy(),
                    ),
                    pathSeparator = device.pathSeparator.ifBlank { PathUtils.getPathSeparator() },
                    ensureRunning = ensureRunning,
                    onCancel = { cancelTaskScanRequests(root, requestBatchId) },
                    onScanProgress = onScanProgress,
                    onEntriesDiscovered = onEntriesDiscovered,
                    dynamicMaxParallelismProvider = {
                        val latestStatus = currentTransferStatus()
                        resolveTraversalRuntimeMaxParallelism(
                            endpointKind = TraversalEndpointKind.Device,
                            remoteRecommendedParallelism = latestStatus?.recommendedParallelRequests,
                            remoteBusy = currentTransferStatusBusy(),
                        )
                    },
                ) { directory ->
                    device.paths.getList(directory.path, batchId = requestBatchId).map { entries ->
                        entries.map { entry -> entry.withCopy(protocol = FileProtocol.Device, protocolId = root.protocolId) }
                    }
                }
            }

            FileProtocol.Share -> {
                ensureRunning()
                val share = deviceState.shares.firstOrNull { item -> item.id == root.protocolId }
                    ?: throw ShareSessionUnavailableException()
                collectDirectoryEntriesAdaptive(
                    root = root,
                    config = resolveTraversalParallelism(TraversalEndpointKind.Share),
                    pathSeparator = share.pathSeparator.ifBlank { "/" },
                    ensureRunning = ensureRunning,
                    onCancel = { cancelTaskScanRequests(root, requestBatchId) },
                    onScanProgress = onScanProgress,
                    onEntriesDiscovered = onEntriesDiscovered,
                    dynamicMaxParallelismProvider = {
                        resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Share)
                    },
                ) { directory ->
                    share.getFileList(directory.path, batchId = requestBatchId).map { entries ->
                        entries.map { entry -> entry.withCopy(protocol = FileProtocol.Share, protocolId = root.protocolId) }
                    }
                }
            }

            FileProtocol.Network -> {
                ensureRunning()
                val networkAccess = resolveNetworkAccess(currentDesk(), root.protocolId)
                    ?: throw TaskEndpointUnavailableException("来源网络已断开连接")
                collectDirectoryEntriesAdaptive(
                    root = root,
                    config = resolveTraversalParallelism(TraversalEndpointKind.Network),
                    pathSeparator = (networkAccess as? Network)?.pathSeparator ?: "/",
                    ensureRunning = ensureRunning,
                    onCancel = { cancelTaskScanRequests(root, requestBatchId) },
                    onScanProgress = onScanProgress,
                    onEntriesDiscovered = onEntriesDiscovered,
                    dynamicMaxParallelismProvider = {
                        resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Network)
                    },
                ) { directory ->
                    networkAccess.getList(directory.path, batchId = requestBatchId).map { entries ->
                        entries.map { entry -> entry.withCopy(protocol = FileProtocol.Network, protocolId = root.protocolId) }
                    }
                }
            }
        }
    }

    private suspend fun cancelTaskScanRequests(root: FileSimpleInfo, requestBatchId: String?) {
        val batchId = requestBatchId?.takeIf { item -> item.isNotBlank() } ?: return
        when (root.protocol) {
            FileProtocol.Device -> {
                val device = resolveDevice(currentDesk(), root.protocolId) ?: return
                device.host.values.forEach { manager ->
                    runCatching { manager.cancelBatch(batchId, "取消任务遍历列表请求") }
                }
            }

            FileProtocol.Share -> {
                val share = deviceState.shares.firstOrNull { item -> item.id == root.protocolId } ?: return
                runCatching { share.clientManager.cancelBatch(batchId, "取消任务遍历列表请求") }
            }

            FileProtocol.Network -> {
                val networkAccess = resolveNetworkAccess(currentDesk(), root.protocolId) ?: return
                runCatching { networkAccess.cancelBatch(batchId, "取消任务遍历列表请求") }
            }

            FileProtocol.Local -> Unit
        }
    }

    private fun resolveNetworkAccess(
        preferredDesk: DiskBase?,
        protocolId: String,
    ): NetworkAccess? {
        if (preferredDesk is NetworkAccess && (protocolId.isBlank() || preferredDesk.protocolId == protocolId)) {
            return preferredDesk
        }
        return networkState.networks.firstOrNull { item -> item.protocolId == protocolId }
    }

    private fun resolveDevice(
        preferredDesk: DiskBase?,
        deviceId: String,
    ): Device? {
        return deviceState.resolveConnectedDevice(
            deviceId = deviceId,
            preferredDevice = preferredDesk as? Device,
        )
    }
}
