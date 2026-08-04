package com.folderspan.ui.state.file

import strings.AppStrings

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.service.operation.TraversalEndpointKind
import com.folderspan.service.operation.TraversalScanProgress
import com.folderspan.service.operation.collectDirectoryEntriesAdaptive
import com.folderspan.service.operation.resolveTraversalParallelism
import com.folderspan.service.operation.resolveTraversalRuntimeMaxParallelism
import com.folderspan.ui.state.main.DeviceEndpointUnavailableException
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.ui.state.main.ShareSessionUnavailableException
import com.folderspan.ui.state.main.TaskEndpointUnavailableException
import com.folderspan.utils.PathUtils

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
        retainDiscoveredEntries: Boolean = true,
        rejectSymbolicLinkEntries: Boolean = false,
        onEntriesDiscovered: suspend (List<FileSimpleInfo>) -> Unit = {},
    ): List<FileSimpleInfo> {
        if (!root.isDirectory) return emptyList()
        return when (root.protocol) {
            FileProtocol.Local -> {
                if (PathUtils.isSymbolicLink(root.path)) return emptyList()
                collectDirectoryEntriesAdaptive(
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
                    retainDiscoveredEntries = retainDiscoveredEntries,
                    rejectSymbolicLinkEntries = rejectSymbolicLinkEntries,
                ) { directory ->
                    PathUtils.getFileAndFolder(directory.path).map { entries ->
                        entries
                            .asSequence()
                            .map { entry ->
                                entry.withCopy(
                                    protocol = FileProtocol.Local,
                                    protocolId = "",
                                    isSymbolicLink = entry.isSymbolicLinkKnown && entry.isSymbolicLink ||
                                        (!entry.isSymbolicLinkKnown && PathUtils.isSymbolicLink(entry.path)),
                                    isSymbolicLinkKnown = true,
                                )
                            }
                            .toList()
                    }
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
                    retainDiscoveredEntries = retainDiscoveredEntries,
                    requireKnownSymbolicLinkMetadata = true,
                    rejectSymbolicLinkEntries = rejectSymbolicLinkEntries,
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
                    retainDiscoveredEntries = retainDiscoveredEntries,
                    requireKnownSymbolicLinkMetadata = true,
                    rejectSymbolicLinkEntries = rejectSymbolicLinkEntries,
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
                    retainDiscoveredEntries = retainDiscoveredEntries,
                    requireKnownSymbolicLinkMetadata = true,
                    rejectSymbolicLinkEntries = rejectSymbolicLinkEntries,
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
                    runCatching { manager.cancelBatch(batchId, AppStrings.ui_cancel_task_traversal_list_request) }
                }
            }

            FileProtocol.Share -> {
                val share = deviceState.shares.firstOrNull { item -> item.id == root.protocolId } ?: return
                runCatching { share.clientManager.cancelBatch(batchId, AppStrings.ui_cancel_task_traversal_list_request) }
            }

            FileProtocol.Network -> {
                val networkAccess = resolveNetworkAccess(currentDesk(), root.protocolId) ?: return
                runCatching { networkAccess.cancelBatch(batchId, AppStrings.ui_cancel_task_traversal_list_request) }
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
