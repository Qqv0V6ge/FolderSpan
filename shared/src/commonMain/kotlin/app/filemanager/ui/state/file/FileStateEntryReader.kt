package app.filemanager.ui.state.file

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.share.SYSTEM_SHARE_DESK_ID
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.extensions.*
import app.filemanager.service.operation.TraversalScanProgress
import app.filemanager.utils.FileUtils
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

internal class FileStateEntryReader(
    private val currentDesk: () -> DiskBase,
    private val directoryCollector: FileStateDirectoryCollector,
) {
    private fun buildListRequestBatchId(desk: DiskBase): String {
        return "file-list:${buildDiskPathKey(desk)}"
    }

    suspend fun cancelListRequestsForDesk(desk: DiskBase) {
        val batchId = buildListRequestBatchId(desk)
        when (desk) {
            is Device -> {
                desk.host.values.forEach { manager ->
                    runCatching { manager.cancelBatch(batchId, "取消列表请求") }
                }
            }

            is Share -> {
                runCatching { desk.clientManager.cancelBatch(batchId, "取消列表请求") }
            }

            is NetworkAccess -> {
                runCatching { desk.cancelBatch(batchId, "取消列表请求") }
            }
        }
    }

    suspend fun getFileAndFolder(path: String): Result<List<FileSimpleInfo>> {
        return withContext(Dispatchers.Default) {
            when (val desk = currentDesk()) {
                is Local -> path.getFileAndFolder()
                is Device -> desk.paths.getList(path, batchId = buildListRequestBatchId(desk))
                is Share -> {
                    if (desk.protocol == ShareProtocol.System) {
                        when {
                            path == "/" -> "content://".getFileAndFolder()
                            path.startsWith("content://") -> path.getFileAndFolder()
                            else -> Result.failure(AuthorityException("系统分享不支持访问该路径"))
                        }
                    } else {
                        desk.getFileList(path, batchId = buildListRequestBatchId(desk))
                    }
                }

                is NetworkAccess -> desk.getList(path, batchId = buildListRequestBatchId(desk))
                else -> Result.failure(EmptyDataException())
            }
        }
    }

    suspend fun getRootPaths(): List<PathInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = currentDesk()) {
                is Local -> PathUtils.getRootPaths().getOrDefault(listOf())
                is Device -> desk.paths.getRootPaths().getOrDefault(listOf())
                is Share -> listOf(PathInfo("/", 0L, 0L))
                is NetworkAccess -> desk.getRootPaths()
                else -> listOf()
            }
        }
    }

    suspend fun getFileInfo(path: String): Result<FileInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = currentDesk()) {
                is Local -> FileUtils.getFileInfo(path)
                is Device -> desk.files.getInfo(path)
                is Share -> if (desk.protocol == ShareProtocol.System) {
                    when {
                        path == "/" -> Result.success(
                            FileInfo.pathFileInfo("/").copy(
                                protocol = FileProtocol.Share,
                                protocolId = SYSTEM_SHARE_DESK_ID,
                            )
                        )

                        path.startsWith("content://") -> FileUtils.getFileInfo(path)
                        else -> Result.failure(AuthorityException("系统分享不支持访问该路径"))
                    }
                } else {
                    Result.failure(Exception("获取失败"))
                }

                else -> Result.failure(Exception("获取失败"))
            }
        }
    }

    fun traversePath(path: String): Flow<Result<List<FileSimpleInfo>>> {
        return flow {
            val root = when (val desk = currentDesk()) {
                is Local -> FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    protocol = FileProtocol.Local,
                    protocolId = "",
                )

                is Device -> FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    protocol = FileProtocol.Device,
                    protocolId = desk.id,
                )

                is Share -> FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    protocol = FileProtocol.Share,
                    protocolId = desk.id,
                )

                is NetworkAccess -> FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    protocol = FileProtocol.Network,
                    protocolId = desk.protocolId,
                )

                else -> {
                    emit(Result.failure(Exception("获取失败")))
                    return@flow
                }
            }

            var emitted = false
            collectDirectoryEntries(
                root = root,
                ensureRunning = { currentCoroutineContext().ensureActive() },
                onEntriesDiscovered = { entries ->
                    emitted = true
                    emit(Result.success(entries))
                },
            )
            if (!emitted) {
                emit(Result.success(emptyList()))
            }
        }.catch { error ->
            if (error is CancellationException) throw error
            emit(Result.failure(error))
        }.flowOn(Dispatchers.Default)
    }

    suspend fun getFile(path: String): Result<FileSimpleInfo> {
        return withContext(Dispatchers.Default) {
            when (val desk = currentDesk()) {
                is Local -> FileUtils.getFile(path)
                is Device -> desk.files.get(path)
                is Share -> if (desk.protocol == ShareProtocol.System) {
                    when {
                        path == "/" -> Result.success(
                            FileSimpleInfo.pathFileSimpleInfo("/").withCopy(
                                protocol = FileProtocol.Share,
                                protocolId = SYSTEM_SHARE_DESK_ID,
                            )
                        )

                        path.startsWith("content://") -> FileUtils.getFile(path)
                        else -> Result.failure(AuthorityException("系统分享不支持访问该路径"))
                    }
                } else {
                    Result.failure(Exception("获取失败"))
                }

                is NetworkAccess -> desk.getFile(path)
                else -> Result.failure(Exception("获取失败"))
            }
        }
    }

    suspend fun collectDirectoryEntries(
        root: FileSimpleInfo,
        ensureRunning: suspend () -> Unit = {},
        requestBatchId: String? = null,
        onScanProgress: suspend (TraversalScanProgress) -> Unit = {},
        onEntriesDiscovered: suspend (List<FileSimpleInfo>) -> Unit = {},
    ): List<FileSimpleInfo> = directoryCollector.collectDirectoryEntries(
        root = root,
        ensureRunning = ensureRunning,
        requestBatchId = requestBatchId,
        onScanProgress = onScanProgress,
        onEntriesDiscovered = onEntriesDiscovered,
    )
}
