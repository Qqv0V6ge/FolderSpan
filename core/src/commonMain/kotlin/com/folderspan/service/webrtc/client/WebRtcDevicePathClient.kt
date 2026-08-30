package com.folderspan.service.webrtc.client

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.service.data.CreateDirectoryRequest
import com.folderspan.service.data.DeleteDirectoryRequest
import com.folderspan.service.data.ListRequest
import com.folderspan.service.data.PathExistsRequest
import com.folderspan.service.path.DevicePathClient
import com.folderspan.service.path.normalizeDeviceTraversePath
import com.folderspan.service.webrtc.controller.MultiPeerWebRtcController
import com.folderspan.service.operation.TraversalEndpointKind
import com.folderspan.service.operation.collectDirectoryEntriesAdaptive
import com.folderspan.service.operation.resolveTraversalParallelism
import com.folderspan.service.operation.resolveTraversalRuntimeMaxParallelism
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import strings.AppStrings

class WebRtcDevicePathClient(
    private val controller: MultiPeerWebRtcController,
    private val remoteId: String,
) : DevicePathClient {
    override suspend fun getRootPaths(
        requestId: String?,
        batchId: String?,
    ): Result<List<PathInfo>> {
        return controller.getPeerRootPaths(remoteId)
    }

    override suspend fun listPath(
        request: ListRequest,
        requestId: String?,
        batchId: String?,
    ): Result<List<FileSimpleInfo>> {
        return controller.listPeerPath(remoteId, request)
    }

    override fun traversePath(
        path: String,
        requestId: String?,
        batchId: String?,
    ): Flow<Result<List<FileSimpleInfo>>> {
        return channelFlow {
            val rootPath = normalizeDeviceTraversePath(path)

            try {
                collectDirectoryEntriesAdaptive(
                    root = FileSimpleInfo.pathFileSimpleInfo(rootPath).withCopy(protocol = FileProtocol.Device),
                    config = resolveTraversalParallelism(TraversalEndpointKind.Device),
                    pathSeparator = "/",
                    ensureRunning = {
                        currentCoroutineContext().ensureActive()
                    },
                    onEntriesDiscovered = { entries ->
                        if (entries.isNotEmpty()) {
                            send(Result.success(entries))
                        }
                    },
                    dynamicMaxParallelismProvider = {
                        resolveTraversalRuntimeMaxParallelism(TraversalEndpointKind.Device)
                    },
                    requireKnownSymbolicLinkMetadata = true,
                ) { directory ->
                    listPath(ListRequest(directory.path), requestId = requestId, batchId = batchId)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                LogKit.e(AppStrings.ui_webrtc_traverses_the_path_failed_remote_arg0_msg_arg1.format(arg0 = (remoteId).toString(), arg1 = (error.message).toString()), error)
                send(Result.failure(error))
            }
        }
    }

    override suspend fun exists(path: String): Result<Boolean> {
        return controller.existsPeerPath(remoteId, PathExistsRequest(path))
    }

    override suspend fun createDirectory(path: String): Result<Boolean> {
        return controller.createPeerDirectory(remoteId, CreateDirectoryRequest(path))
    }

    override suspend fun deleteDirectory(path: String): Result<Boolean> {
        return controller.deletePeerDirectory(remoteId, DeleteDirectoryRequest(path))
    }
}
