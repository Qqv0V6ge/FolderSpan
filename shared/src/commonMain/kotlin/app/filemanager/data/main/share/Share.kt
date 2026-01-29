package app.filemanager.data.main.share

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.DeviceType
import app.filemanager.data.main.DiskMenuPermission
import app.filemanager.exception.AuthorityException
import app.filemanager.exception.TimeoutException
import app.filemanager.service.http.client.HttpShareRouteClientManager
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.Task
import app.filemanager.utils.LogKit
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.io.IOException
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

data class Share(
    val id: String,
    override val name: String,
    override val pathSeparator: String,
    val clientManager: HttpShareRouteClientManager,
    val type: DeviceType,
    val token: String = "",
) : app.filemanager.data.main.DiskBase(), KoinComponent {
    override val menuPermission: DiskMenuPermission = DiskMenuPermission(
        copy = true
    )
    private val fileState: FileState by inject()
    private val deviceState: DeviceState by inject()

    private fun handleError() {
        deviceState.shares.remove(this)
        fileState.updateDesk(FileProtocol.Local, _root_ide_package_.app.filemanager.data.main.Local())
        LogKit.e("共享会话异常，已回退至本地磁盘")
    }

    private fun shouldDisconnect(error: Throwable?): Boolean {
        return when (error) {
            is AuthorityException -> true
            is TimeoutException -> true
            is HttpRequestTimeoutException -> true
            is IOException -> true
            else -> false
        }
    }

    suspend fun getFileList(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Result<List<FileSimpleInfo>> {
        return try {
            val deferred = CompletableDeferred<Result<List<FileSimpleInfo>>>()
            clientManager.getList(path, requestId, batchId) { result ->
                if (!deferred.isCompleted) {
                    deferred.complete(result)
                }
            }
            val result = deferred.await()
            if (result.isFailure) {
                val error = result.exceptionOrNull()
                if (shouldDisconnect(error)) {
                    LogKit.e("共享列表返回失败: ${error?.message}", error)
                    handleError()
                } else {
                    LogKit.w("共享列表返回失败: ${error?.message}", error)
                }
            }
            result
        } catch (e: Exception) {
            LogKit.e("共享列表请求异常", e)
            if (shouldDisconnect(e)) {
                handleError()
            }
            Result.failure(e)
        }
    }

    suspend fun copyTo(
        task: Task,
        srcFileSimpleInfo: FileSimpleInfo,
        destFileSimpleInfo: FileSimpleInfo,
    ): Result<Boolean> {
        return try {
            val result = clientManager.copyTo(task, srcFileSimpleInfo, destFileSimpleInfo)
            if (result.isFailure) {
                val error = result.exceptionOrNull()
                if (shouldDisconnect(error)) {
                    LogKit.e("共享复制失败: ${error?.message}", error)
                    handleError()
                } else {
                    LogKit.w("共享复制失败: ${error?.message}", error)
                }
            }
            result
        } catch (e: Exception) {
            LogKit.e("共享复制请求异常", e)
            if (shouldDisconnect(e)) {
                handleError()
            }
            Result.failure(e)
        }
    }
}
