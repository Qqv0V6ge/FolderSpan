package app.filemanager.service.webrtc.client

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.service.data.CreateDirectoryRequest
import app.filemanager.service.data.DeleteDirectoryRequest
import app.filemanager.service.data.ListRequest
import app.filemanager.service.data.PathExistsRequest
import app.filemanager.service.path.DevicePathClient
import app.filemanager.service.path.normalizeDeviceTraversePath
import app.filemanager.service.webrtc.controller.MultiPeerWebRtcController
import app.filemanager.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow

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
            val pending = ArrayDeque<String>()
            val visited = mutableSetOf<String>()

            pending.add(rootPath)
            visited.add(rootPath)

            try {
                while (pending.isNotEmpty()) {
                    currentCoroutineContext().ensureActive()

                    val currentPath = pending.removeFirst()
                    val listResult = listPath(ListRequest(currentPath), requestId = requestId, batchId = batchId)
                    if (listResult.isFailure) {
                        send(Result.failure(listResult.exceptionOrNull() ?: Exception("遍历失败")))
                        continue
                    }

                    val entries = listResult.getOrDefault(emptyList())
                    entries.forEach { info ->
                        if (info.isDirectory) {
                            val normalizedPath = normalizeDeviceTraversePath(info.path)
                            if (visited.add(normalizedPath)) {
                                pending.add(normalizedPath)
                            }
                        }
                    }
                    send(Result.success(entries))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                LogKit.e("WebRTC 遍历路径失败: remote=$remoteId, msg=${error.message}", error)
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
