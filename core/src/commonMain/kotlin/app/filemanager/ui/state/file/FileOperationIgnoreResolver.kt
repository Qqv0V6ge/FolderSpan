package app.filemanager.ui.state.file

import app.filemanager.data.StatusEnum
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.ChunkReadableNetworkAccess
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.parentPath
import app.filemanager.ignore.ResolvedIgnoreMatcher
import app.filemanager.ignore.loadOperationIgnoreMatcher
import app.filemanager.ui.state.main.DeviceEndpointUnavailableException
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.ShareSessionUnavailableException
import app.filemanager.ui.state.main.Task
import app.filemanager.ui.state.main.TaskEndpointUnavailableException
import app.filemanager.ui.state.main.TaskType
import app.filemanager.utils.FileUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class FileOperationIgnoreResolver(
    private val database: FileManagerDatabase,
    private val deviceState: DeviceState,
    private val currentDesk: () -> DiskBase,
    private val resolveDevice: (DiskBase?, String) -> Device?,
    private val resolveNetworkAccess: (DiskBase?, String) -> NetworkAccess?,
) {
    suspend fun resolveForSource(
        source: FileSimpleInfo,
        separator: String,
    ): ResolvedIgnoreMatcher? {
        return loadOperationIgnoreMatcher(
            database = database,
            protocol = source.protocol,
            protocolId = source.protocolId,
            path = source.path,
            separator = separator,
        ) { filePath ->
            readOperationIgnoreFileLines(
                protocol = source.protocol,
                protocolId = source.protocolId,
                filePath = filePath,
                separator = separator,
            )
        }
    }

    private suspend fun readOperationIgnoreFileLines(
        protocol: FileProtocol,
        protocolId: String,
        filePath: String,
        separator: String,
    ): Result<List<String>> {
        return when (protocol) {
            FileProtocol.Local -> withContext(Dispatchers.Default) {
                runCatching { FileUtils.readFileLines(filePath) }
            }

            FileProtocol.Device -> {
                val device = resolveDevice(currentDesk(), protocolId)
                    ?: return Result.failure(DeviceEndpointUnavailableException("源设备已断开连接"))
                device.files.readLines(filePath)
            }

            FileProtocol.Share -> readShareOperationIgnoreFileLines(protocolId, filePath, separator)
            FileProtocol.Network -> readNetworkOperationIgnoreFileLines(protocolId, filePath, separator)
        }
    }

    private suspend fun readShareOperationIgnoreFileLines(
        protocolId: String,
        filePath: String,
        separator: String,
    ): Result<List<String>> {
        val share = deviceState.shares.firstOrNull { item -> item.id == protocolId }
            ?: return Result.failure(ShareSessionUnavailableException("源共享会话已失效"))
        val file = resolveOperationIgnoreFileInfo(filePath, separator) { parent ->
            share.getFileList(parent)
        } ?: return Result.failure(IllegalStateException("ignore 文件不存在"))
        if (file.isDirectory || file.size < 0 || file.size > IGNORE_FILE_OPERATION_MAX_BYTES) {
            return Result.failure(IllegalArgumentException("ignore 文件不可读取"))
        }
        return share.readBytes(file.path, 0, file.size)
            .map { bytes -> bytes.decodeToString().lines() }
    }

    private suspend fun readNetworkOperationIgnoreFileLines(
        protocolId: String,
        filePath: String,
        separator: String,
    ): Result<List<String>> {
        val networkAccess = resolveNetworkAccess(currentDesk(), protocolId)
            ?: return Result.failure(TaskEndpointUnavailableException("来源网络已断开连接"))
        val reader = networkAccess as? ChunkReadableNetworkAccess
            ?: return Result.failure(IllegalStateException("当前网络磁盘不支持读取 ignore 文件"))
        val file = resolveOperationIgnoreFileInfo(filePath, separator) { parent ->
            networkAccess.getList(parent)
        } ?: return Result.failure(IllegalStateException("ignore 文件不存在"))
        if (file.isDirectory || file.size < 0 || file.size > IGNORE_FILE_OPERATION_MAX_BYTES) {
            return Result.failure(IllegalArgumentException("ignore 文件不可读取"))
        }

        val chunks = mutableListOf<ByteArray>()
        var totalBytes = 0
        val task = Task(
            taskType = TaskType.Copy,
            status = StatusEnum.LOADING,
            protocol = file.protocol,
            protocolId = file.protocolId,
        )
        val result = reader.downloadFileByChunks(task, file) { chunk, _ ->
            totalBytes += chunk.size
            if (totalBytes > IGNORE_FILE_OPERATION_MAX_BYTES) {
                Result.failure(IllegalArgumentException("ignore 文件不可读取"))
            } else {
                chunks.add(chunk)
                Result.success(Unit)
            }
        }
        return result.map {
            val bytes = ByteArray(totalBytes)
            var offset = 0
            for (chunk in chunks) {
                chunk.copyInto(bytes, destinationOffset = offset)
                offset += chunk.size
            }
            bytes.decodeToString().lines()
        }
    }

    private suspend fun resolveOperationIgnoreFileInfo(
        filePath: String,
        separator: String,
        listParent: suspend (String) -> Result<List<FileSimpleInfo>>,
    ): FileSimpleInfo? {
        val parent = filePath.parentPath(separator)
        val name = filePath.substringAfterLast(separator)
        return listParent(parent).getOrNull()
            ?.firstOrNull { item -> item.name == name || item.path == filePath }
    }
}
