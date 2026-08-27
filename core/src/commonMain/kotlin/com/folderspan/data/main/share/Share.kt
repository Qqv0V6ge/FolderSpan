package com.folderspan.data.main.share

import com.folderspan.PlatformType
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.DiskMenuPermission
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.DeviceType
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.TimeoutException
import com.folderspan.service.http.client.HttpShareRouteClientManager
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.Task
import com.folderspan.utils.LogKit
import io.ktor.client.plugins.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import strings.AppStrings

@Serializable
enum class ShareProtocol {
    Remote,
    System,
}

const val SYSTEM_SHARE_DESK_ID = "system-share"

fun buildSystemShareDesk(): Share {
    return Share(
        id = SYSTEM_SHARE_DESK_ID,
        name = AppStrings.ui_other_apps,
        pathSeparator = "/",
        clientManager = HttpShareRouteClientManager(),
        protocol = ShareProtocol.System,
        type = PlatformType,
    )
}

data class Share(
    val id: String,
    override val name: String,
    override val pathSeparator: String,
    val clientManager: HttpShareRouteClientManager,
    val protocol: ShareProtocol = ShareProtocol.Remote,
    val type: DeviceType,
    val token: String = "",
) : DiskBase(), KoinComponent {
    override val menuPermission: DiskMenuPermission
        get() = clientManager.capabilities.let { capabilities ->
            DiskMenuPermission(
                read = capabilities.read,
                write = capabilities.upload,
                paste = capabilities.upload,
                copy = capabilities.read,
                move = capabilities.upload && capabilities.delete,
                delete = capabilities.delete,
                rename = capabilities.rename,
                favorite = capabilities.read,
                share = capabilities.read,
                info = capabilities.read,
            )
        }
    private val fileState: FileState by inject()
    private val deviceState: DeviceState by inject()

    private fun handleError() {
        deviceState.shares.remove(this)
        fileState.updateDesk(FileProtocol.Local, Local())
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
                if (error is CancellationException) {
                    return result
                } else if (shouldDisconnect(error)) {
                    LogKit.e("共享列表返回失败: ${error?.message}", error)
                    handleError()
                } else {
                    LogKit.w("共享列表返回失败: ${error?.message}", error)
                }
            }
            result
        } catch (e: CancellationException) {
            Result.failure(e)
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

    suspend fun readBytes(
        path: String,
        startOffset: Long,
        endOffset: Long,
    ): Result<ByteArray> {
        return try {
            val result = clientManager.readBytes(path, startOffset, endOffset)
            if (result.isFailure) {
                val error = result.exceptionOrNull()
                if (shouldDisconnect(error)) {
                    LogKit.e("共享读取范围失败: ${error?.message}", error)
                    handleError()
                } else {
                    LogKit.w("共享读取范围失败: ${error?.message}", error)
                }
            }
            result
        } catch (e: Exception) {
            LogKit.e("共享读取范围请求异常", e)
            if (shouldDisconnect(e)) {
                handleError()
            }
            Result.failure(e)
        }
    }

    fun traverse(
        path: String,
        requestId: String? = null,
        batchId: String? = null,
    ): Flow<Result<List<FileSimpleInfo>>> = flow {
        try {
            clientManager.traversePath(path, requestId, batchId).collect { result ->
                if (result.isFailure) {
                    val error = result.exceptionOrNull()
                    if (shouldDisconnect(error)) {
                        LogKit.e("共享遍历失败: ${error?.message}", error)
                        handleError()
                    } else {
                        LogKit.w("共享遍历失败: ${error?.message}", error)
                    }
                }
                emit(result)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogKit.e("共享遍历请求异常", e)
            if (shouldDisconnect(e)) {
                handleError()
            }
            emit(Result.failure(e))
        }
    }
}
