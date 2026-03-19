package app.filemanager.routes

import app.filemanager.createSettings
import app.filemanager.data.file.FileProtocol
import app.filemanager.extensions.parentPath
import app.filemanager.extensions.parsePath
import app.filemanager.extensions.randomString
import app.filemanager.plugins.*
import app.filemanager.service.data.*
import app.filemanager.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.utils.CryptoProtoBuf
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import io.ktor.http.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.utils.io.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private enum class RemoteCopyStatus {
    Running,
    Paused,
    Cancelled,
}

private object RemoteCopyControlRegistry {
    private val mutex = Mutex()
    private val statuses = mutableMapOf<String, RemoteCopyStatus>()

    suspend fun register(requestId: String) {
        if (requestId.isBlank()) return
        mutex.withLock {
            statuses[requestId] = RemoteCopyStatus.Running
        }
    }

    suspend fun update(requestId: String, status: RemoteCopyStatus): Boolean {
        if (requestId.isBlank()) return false
        return mutex.withLock {
            if (!statuses.containsKey(requestId)) {
                false
            } else {
                statuses[requestId] = status
                true
            }
        }
    }

    suspend fun awaitRunning(
        requestId: String,
        onPaused: (suspend () -> Unit)? = null,
    ): Boolean {
        if (requestId.isBlank()) return true
        var pauseNotified = false
        while (true) {
            val status = mutex.withLock { statuses[requestId] ?: return false }
            when (status) {
                RemoteCopyStatus.Running -> return true
                RemoteCopyStatus.Paused -> {
                    if (!pauseNotified) {
                        onPaused?.invoke()
                        pauseNotified = true
                    }
                    delay(150)
                }

                RemoteCopyStatus.Cancelled -> return false
            }
        }
    }

    suspend fun remove(requestId: String) {
        if (requestId.isBlank()) return
        mutex.withLock {
            statuses.remove(requestId)
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
fun Route.fileRoutes(): KoinComponent {
    val settings = createSettings()

    return object : KoinComponent {
        private val deviceCertificateState by inject<DeviceCertificateState>()

        init {
            route("/api/files") {
                install(AuthRequired)
                install(ProtobufRequest)

                post("/rename") {
                    try {
                        val request = call.receiveProtobuf<RenameRequest>()
                        LogKit.i("重命名请求: count=${request.renameInfos.size}")

                        if (request.renameInfos.isEmpty()) {
                            LogKit.w("重命名失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "重命名信息不能为空")
                            return@post
                        }

                        val results = request.renameInfos.map { renameInfo ->
                            val token = call.getAuthToken()
                            if (token != null && deviceCertificateState.checkPermission(
                                    token,
                                    "${renameInfo.path}${PathUtils.getPathSeparator()}${renameInfo.oldName}",
                                    "rename"
                                )
                            ) {
                                return@map SerializableResult.failure("没有权限")
                            }

                            if (renameInfo.hasEmptyField()) {
                                return@map SerializableResult.failure("重命名参数无效")
                            }

                            FileUtils.rename(renameInfo.path, renameInfo.oldName, renameInfo.newName)
                                .toSerializableResult()
                        }
                        LogKit.d("重命名完成: count=${results.size}")
                        call.respondProtobuf(results)
                    } catch (e: Exception) {
                        LogKit.e("重命名异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "重命名失败: ${e.message}")
                    }
                }

                post("/create-folder") {
                    try {
                        val request = call.receiveProtobuf<CreateFolderRequest>()
                        LogKit.i("创建文件夹请求: count=${request.paths.size}")

                        if (request.paths.isEmpty()) {
                            LogKit.w("创建文件夹失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "文件夹名称不能为空")
                            return@post
                        }

                        val separator = PathUtils.getPathSeparator()
                        val results = request.paths.map { path ->
                            val token = call.getAuthToken()
                            val parentPath = path.parentPath(separator)
                            if (token != null && deviceCertificateState.checkPermission(
                                    token,
                                    parentPath,
                                    "write"
                                )
                            ) {
                                return@map SerializableResult.failure("没有权限")
                            }
                            FileUtils.createFolder(path).toSerializableResult()
                        }

                        LogKit.d("创建文件夹完成: count=${results.size}")
                        call.respondProtobuf(results)
                    } catch (e: Exception) {
                        LogKit.e("创建文件夹异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "创建文件夹失败: ${e.message}")
                    }
                }

                post("/copy") {
                    try {
                        val request = call.receiveProtobuf<CopyPathRequest>()
                        LogKit.i("设备内复制请求: src=${request.srcPath}, dest=${request.destPath}")

                        if (request.srcPath.isBlank() || request.destPath.isBlank()) {
                            call.respond(HttpStatusCode.BadRequest, "复制路径不能为空")
                            return@post
                        }

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.srcPath,
                                "read"
                            )
                        ) {
                            call.respond(HttpStatusCode.Forbidden, "没有权限读取该路径")
                            return@post
                        }

                        val separator = PathUtils.getPathSeparator()
                        val destParentPath = request.destPath.parentPath(separator)
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                destParentPath,
                                "write"
                            )
                        ) {
                            call.respond(HttpStatusCode.Forbidden, "没有权限写入该路径")
                            return@post
                        }

                        val sourceInfo = FileUtils.getFile(request.srcPath)
                        if (sourceInfo.isFailure) {
                            val message = sourceInfo.exceptionOrNull()?.message ?: "源文件不存在"
                            call.respond(HttpStatusCode.InternalServerError, message)
                            return@post
                        }

                        call.response.headers.append(HttpHeaders.CacheControl, "no-cache")
                        call.response.headers.append(HttpHeaders.Connection, "keep-alive")
                        call.response.headers.append("Access-Control-Allow-Origin", "*")

                        call.respondBytesWriter(contentType = ContentType.Application.OctetStream) {
                            fun pathName(path: String): String {
                                val normalized = if (path.endsWith(separator) && path.length > separator.length) {
                                    path.dropLast(separator.length)
                                } else {
                                    path
                                }
                                return normalized.parsePath().lastOrNull()
                                    ?: throw Exception("目标路径无效")
                            }

                            fun joinPath(parent: String, child: String): String {
                                return when {
                                    parent.isEmpty() -> child
                                    parent.endsWith(separator) -> parent + child
                                    parent == separator -> parent + child
                                    else -> parent + separator + child
                                }
                            }

                            fun cleanupPath(path: String) {
                                if (!PathUtils.exists(path)) return
                                val file = FileUtils.getFile(path).getOrNull()
                                    ?: return
                                if (file.isDirectory) {
                                    PathUtils.deleteDirectory(path)
                                } else {
                                    val deleted = FileUtils.deleteFile(path)
                                    if (deleted.isFailure || !deleted.getOrDefault(false)) {
                                        throw deleted.exceptionOrNull() ?: Exception("删除临时文件失败")
                                    }
                                }
                            }

                            fun renamePath(oldPath: String, newPath: String): Result<Boolean> {
                                val oldParent = oldPath.parentPath(separator)
                                val newParent = newPath.parentPath(separator)
                                if (oldParent != newParent) {
                                    return Result.failure(Exception("仅支持同目录重命名"))
                                }
                                return FileUtils.rename(oldParent, pathName(oldPath), pathName(newPath))
                            }

                            fun mapProgressPath(rawPath: String, stagingPath: String, destPath: String): String {
                                if (rawPath.isBlank()) return destPath
                                return if (rawPath == stagingPath) {
                                    destPath
                                } else {
                                    val normalizedPrefix = "$stagingPath${PathUtils.getPathSeparator()}"
                                    if (rawPath.startsWith(normalizedPrefix)) {
                                        destPath + rawPath.removePrefix(stagingPath)
                                    } else {
                                        destPath
                                    }
                                }
                            }

                            var latestProgress = CopyPathProgress(path = request.destPath)
                            val destName = pathName(request.destPath)
                            val parentDir = request.destPath.parentPath(separator)
                            val stagePath = joinPath(
                                parentDir,
                                ".${destName}.copying-${16.randomString(includeSpecial = false)}"
                            )
                            val backupPath = joinPath(
                                parentDir,
                                ".${destName}.backup-${16.randomString(includeSpecial = false)}"
                            )
                            val destExists = PathUtils.exists(request.destPath)
                            var backupCreated = false

                            suspend fun emitProgress(progress: CopyPathProgress) {
                                latestProgress = progress
                                val bytes = CryptoProtoBuf.encode(progress)
                                writeInt(bytes.size)
                                writeFully(bytes)
                                flush()
                            }

                            runCatching { cleanupPath(stagePath) }
                            runCatching { cleanupPath(backupPath) }
                            RemoteCopyControlRegistry.register(request.requestId)

                            val copyResult = try {
                                sourceInfo.getOrThrow().copyTo(
                                    destPath = stagePath,
                                    shouldContinue = {
                                        currentCoroutineContext().isActive &&
                                                RemoteCopyControlRegistry.awaitRunning(request.requestId) {
                                                    emitProgress(
                                                        CopyPathProgress(
                                                            progressCur = latestProgress.progressCur,
                                                            progressMax = latestProgress.progressMax,
                                                            path = latestProgress.path.ifBlank { request.destPath },
                                                            message = "已暂停，等待继续复制"
                                                        )
                                                    )
                                                }
                                    },
                                    onProgress = { progress ->
                                        emitProgress(
                                            progress.copy(
                                                path = mapProgressPath(progress.path, stagePath, request.destPath)
                                            )
                                        )
                                    }
                                ).fold(
                                    onSuccess = { copied ->
                                        if (!copied) {
                                            Result.failure(Exception("复制失败"))
                                        } else {
                                            if (!currentCoroutineContext().isActive) {
                                                cleanupPath(stagePath)
                                                Result.failure(Exception("任务已取消"))
                                            } else {
                                                emitProgress(
                                                    CopyPathProgress(
                                                        progressCur = latestProgress.progressCur,
                                                        progressMax = latestProgress.progressMax,
                                                        path = request.destPath,
                                                        message = "正在提交复制结果"
                                                    )
                                                )

                                                if (destExists) {
                                                    val backupResult = renamePath(request.destPath, backupPath)
                                                    if (backupResult.isFailure || !backupResult.getOrDefault(false)) {
                                                        cleanupPath(stagePath)
                                                        return@fold Result.failure(
                                                            backupResult.exceptionOrNull() ?: Exception("备份目标失败")
                                                        )
                                                    }
                                                    backupCreated = true
                                                }

                                                val commitResult = renamePath(stagePath, request.destPath)
                                                if (commitResult.isFailure || !commitResult.getOrDefault(false)) {
                                                    runCatching { cleanupPath(stagePath) }
                                                    if (backupCreated) {
                                                        runCatching { renamePath(backupPath, request.destPath) }
                                                        backupCreated = false
                                                    }
                                                    Result.failure(
                                                        commitResult.exceptionOrNull() ?: Exception("提交复制结果失败")
                                                    )
                                                } else {
                                                    if (backupCreated) {
                                                        runCatching { cleanupPath(backupPath) }
                                                        backupCreated = false
                                                    }
                                                    Result.success(true)
                                                }
                                            }
                                        }
                                    },
                                    onFailure = { error ->
                                        runCatching { cleanupPath(stagePath) }
                                        Result.failure(error)
                                    }
                                )
                            } finally {
                                RemoteCopyControlRegistry.remove(request.requestId)
                                if (backupCreated && !PathUtils.exists(request.destPath)) {
                                    runCatching { renamePath(backupPath, request.destPath) }
                                }
                                if (PathUtils.exists(stagePath)) {
                                    runCatching { cleanupPath(stagePath) }
                                }
                            }

                            emitProgress(
                                CopyPathProgress(
                                    progressCur = latestProgress.progressCur,
                                    progressMax = latestProgress.progressMax,
                                    path = request.destPath,
                                    message = copyResult.exceptionOrNull()?.message
                                        ?: if (copyResult.getOrDefault(false)) "复制完成" else "复制失败",
                                    done = true,
                                    success = copyResult.isSuccess && copyResult.getOrDefault(false),
                                )
                            )
                        }
                    } catch (e: Exception) {
                        LogKit.e("设备内复制异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "复制失败: ${e.message}")
                    }
                }

                post("/copy-control") {
                    try {
                        val request = call.receiveProtobuf<CopyPathControlRequest>()
                        if (request.requestId.isBlank()) {
                            call.respond(HttpStatusCode.BadRequest, "请求标识不能为空")
                            return@post
                        }

                        val updated = when (request.action) {
                            CopyPathControlAction.Pause -> RemoteCopyControlRegistry.update(
                                request.requestId,
                                RemoteCopyStatus.Paused
                            )

                            CopyPathControlAction.Resume -> RemoteCopyControlRegistry.update(
                                request.requestId,
                                RemoteCopyStatus.Running
                            )

                            CopyPathControlAction.Cancel -> RemoteCopyControlRegistry.update(
                                request.requestId,
                                RemoteCopyStatus.Cancelled
                            )
                        }
                        call.respondProtobuf(updated)
                    } catch (e: Exception) {
                        LogKit.e("设备复制控制异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "复制控制失败: ${e.message}")
                    }
                }

                post("/delete") {
                    try {
                        val request = call.receiveProtobuf<DeleteRequest>()

                        if (request.paths.isEmpty()) {
                            call.respond(HttpStatusCode.BadRequest, "删除路径不能为空")
                            return@post
                        }

                        val results = request.paths.map { path ->
                            val token = call.getAuthToken()
                            if (token != null && deviceCertificateState.checkPermission(
                                    token,
                                    path,
                                    "remove"
                                )
                            ) {
                                return@map SerializableResult.failure("没有权限")
                            }

                            FileUtils.deleteFile(path).toSerializableResult()
                        }
                        call.respondProtobuf(results)
                    } catch (e: Exception) {
                        call.respond(HttpStatusCode.InternalServerError, "删除失败: ${e.message}")
                    }
                }

                post("/write-bytes") {
                    try {
                        val request = call.receiveProtobuf<WriteBytesRequest>()
                        val resolvedFileSize = request.resolveFileSize().getOrElse { error ->
                            LogKit.w("写入块失败：文件大小无效")
                            call.respond(HttpStatusCode.BadRequest, error.message ?: "文件大小无效")
                            return@post
                        }
                        LogKit.d(
                            "写入块请求: path=${request.path}, idx=${request.blockIndex}, len=${request.blockLength}, size=$resolvedFileSize"
                        )

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "write"
                            )
                        ) {
                            LogKit.w("写入块被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限写入该路径")
                            return@post
                        }

                        if (request.blockIndex < 0L || request.blockLength < 0L || request.path.isEmpty()) {
                            LogKit.w("写入块失败：参数无效")
                            call.respond(HttpStatusCode.BadRequest, "写入参数无效")
                            return@post
                        }

                        // 限制单次写入的数据大小，防止内存溢出
                        val maxBlockSize = MAX_LENGTH.toLong()
                        if (request.blockLength > maxBlockSize) {
                            LogKit.w("写入块失败：单次写入过大")
                            call.respond(
                                HttpStatusCode.BadRequest,
                                "单次写入数据过大，最大支持 ${maxBlockSize / 1024}KB"
                            )
                            return@post
                        }

                        val blockOffset = request.blockIndex * MAX_LENGTH
                        val blockEnd = blockOffset + request.blockLength
                        if (blockEnd > resolvedFileSize) {
                            LogKit.w("写入块失败：块范围超过文件大小")
                            call.respond(HttpStatusCode.BadRequest, "块范围超过文件大小")
                            return@post
                        }

                        // 检查实际数据大小是否与声明的大小匹配
                        if (request.byteArray.size.toLong() != request.blockLength) {
                            LogKit.w("写入块失败：长度不匹配")
                            call.respond(HttpStatusCode.BadRequest, "数据大小与声明的块长度不匹配")
                            return@post
                        }

                        val writeResult = FileUtils.writeBytes(
                            request.path,
                            resolvedFileSize,
                            request.byteArray,
                            blockOffset
                        )
                        val success = writeResult.isSuccess && writeResult.getOrDefault(false)
                        if (!success) {
                            val message = writeResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                                ?: "写入文件失败"
                            LogKit.w("写入块失败: idx=${request.blockIndex}, message=$message")
                            call.respond(HttpStatusCode.InternalServerError, message)
                            return@post
                        } else {
                            LogKit.d("写入块成功: idx=${request.blockIndex}")
                        }
                        call.respondProtobuf(true)
                    } catch (e: Exception) {
                        LogKit.e("写入块异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "写入文件失败: ${e.message}")
                    }
                }

                post("/read-bytes") {
                    try {
                        val request = call.receiveProtobuf<ReadBytesRequest>()
                        LogKit.d("读取范围请求: path=${request.path}, start=${request.startOffset}, end=${request.endOffset}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            call.respond(HttpStatusCode.Forbidden, "没有权限读取该路径")
                            return@post
                        }

                        if (request.startOffset < 0L || request.endOffset < 0L || request.path.isEmpty() || request.startOffset > request.endOffset) {
                            LogKit.w("读取范围失败：参数无效")
                            call.respond(HttpStatusCode.BadRequest, "读取参数无效")
                            return@post
                        }

                        // 限制单次读取的数据大小，防止内存溢出
                        val maxBlockSize = MAX_LENGTH.toLong()
                        val requestSize = request.endOffset - request.startOffset
                        if (requestSize > maxBlockSize) {
                            LogKit.w("读取范围失败：单次读取过大")
                            call.respond(
                                HttpStatusCode.BadRequest,
                                "单次读取数据过大，最大支持 ${maxBlockSize / 1024}KB"
                            )
                            return@post
                        }

                        val readResult = FileUtils.readFileRange(
                            request.path,
                            request.startOffset,
                            request.endOffset
                        )

                        if (readResult.isSuccess) {
                            val data = readResult.getOrNull() ?: byteArrayOf()
                            if (data.size.toLong() != requestSize) {
                                LogKit.w("读取范围失败：响应长度不匹配，expect=$requestSize, actual=${data.size}")
                                call.respond(HttpStatusCode.InternalServerError, "读取的数据长度与请求范围不匹配")
                                return@post
                            }
                            // 加密后的 Protobuf 字节数组响应
                            call.respondProtobuf(data)
                        } else {
                            LogKit.w("读取范围失败: ${readResult.exceptionOrNull()?.message}")
                            call.respond(
                                HttpStatusCode.InternalServerError,
                                "读取文件失败: ${readResult.exceptionOrNull()?.message}"
                            )
                        }
                    } catch (e: Exception) {
                        LogKit.e("读取范围异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "读取文件失败: ${e.message}")
                    }
                }

                post("/get-file-by-path") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathRequest>()
                        LogKit.i("按路径获取文件请求: ${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            LogKit.w("按路径获取文件被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("按路径获取文件失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        val result = FileUtils.getFile(request.path)
                        if (result.isSuccess) {
                            val fileInfo = result.getOrThrow().apply {
                                protocol = FileProtocol.Device
                                protocolId = settings.getString("deviceId", "")
                            }
                            LogKit.d("按路径获取文件成功: ${fileInfo.name}")
                            call.respondProtobuf(fileInfo)
                        } else {
                            call.respond(HttpStatusCode.NotFound, "文件不存在")
                        }
                    } catch (e: Exception) {
                        LogKit.e("按路径获取文件异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件信息失败: ${e.message}")
                    }
                }

                // 返回完整 FileInfo（含权限/用户/组）——通过路径
                post("/get-file-info-by-path") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathRequest>()
                        LogKit.i("按路径获取文件详情请求: ${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            LogKit.w("按路径获取文件详情被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("按路径获取文件详情失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        val result = FileUtils.getFileInfo(request.path)
                        if (result.isSuccess) {
                            val info = result.getOrThrow().copy(
                                protocol = FileProtocol.Device,
                                protocolId = settings.getString("deviceId", "")
                            )
                            LogKit.d("按路径获取文件详情成功: ${info.name}")
                            call.respondProtobuf(info)
                        } else {
                            call.respond(HttpStatusCode.NotFound, "文件不存在")
                        }
                    } catch (e: Exception) {
                        LogKit.e("按路径获取文件详情异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件详情失败: ${e.message}")
                    }
                }

                post("/get-file-by-path-and-name") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathAndNameRequest>()
                        LogKit.i("按路径+名称获取文件请求: ${request.path}/${request.name}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                "${request.path}${PathUtils.getPathSeparator()}${request.name}",
                                "read"
                            )
                        ) {
                            LogKit.w("按路径+名称获取文件被拒绝：无权限 path=${request.path}/${request.name}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        if (request.path.isEmpty() || request.name.isEmpty()) {
                            LogKit.w("按路径+名称获取文件失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "路径和文件名不能为空")
                            return@post
                        }

                        val result = FileUtils.getFile(request.path, request.name)
                        if (result.isSuccess) {
                            val fileInfo = result.getOrThrow().apply {
                                protocol = FileProtocol.Device
                                protocolId = settings.getString("deviceId", "")
                            }
                            LogKit.d("按路径+名称获取文件成功: ${fileInfo.name}")
                            call.respondProtobuf(fileInfo)
                        } else {
                            call.respond(HttpStatusCode.NotFound, "文件不存在")
                        }
                    } catch (e: Exception) {
                        LogKit.e("按路径+名称获取文件异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件信息失败: ${e.message}")
                    }
                }

                // 返回完整 FileInfo（含权限/用户/组）——通过路径与文件名
                post("/get-file-info-by-path-and-name") {
                    try {
                        val request = call.receiveProtobuf<GetFileByPathAndNameRequest>()
                        LogKit.i("按路径+名称获取文件详情请求: ${request.path}/${request.name}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                "${request.path}${PathUtils.getPathSeparator()}${request.name}",
                                "read"
                            )
                        ) {
                            LogKit.w("按路径+名称获取文件详情被拒绝：无权限 path=${request.path}/${request.name}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限访问该路径")
                            return@post
                        }

                        if (request.path.isEmpty() || request.name.isEmpty()) {
                            LogKit.w("按路径+名称获取文件详情失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "路径和文件名不能为空")
                            return@post
                        }

                        val result =
                            FileUtils.getFileInfo("${request.path}${PathUtils.getPathSeparator()}${request.name}")
                        if (result.isSuccess) {
                            val info = result.getOrThrow().copy(
                                protocol = FileProtocol.Device,
                                protocolId = settings.getString("deviceId", "")
                            )
                            LogKit.d("按路径+名称获取文件详情成功: ${info.name}")
                            call.respondProtobuf(info)
                        } else {
                            call.respond(HttpStatusCode.NotFound, "文件不存在")
                        }
                    } catch (e: Exception) {
                        LogKit.e("按路径+名称获取文件详情异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "获取文件详情失败: ${e.message}")
                    }
                }

                post("/create-file") {
                    try {
                        val request = call.receiveProtobuf<CreateFileRequest>()
                        LogKit.i("创建文件请求: count=${request.paths.size}")

                        if (request.paths.isEmpty()) {
                            LogKit.w("创建文件失败：参数为空")
                            call.respond(HttpStatusCode.BadRequest, "文件名称不能为空")
                            return@post
                        }

                        val separator = PathUtils.getPathSeparator()
                        val results = request.paths.map { path ->
                            val token = call.getAuthToken()
                            val parentPath = path.parentPath(separator)
                            if (token != null && deviceCertificateState.checkPermission(
                                    token,
                                    parentPath,
                                    "write"
                                )
                            ) {
                                return@map SerializableResult.failure("没有权限")
                            }

                            FileUtils.createFile(path).toSerializableResult()
                        }
                        LogKit.d("创建文件完成: count=${results.size}")
                        call.respondProtobuf(results)
                    } catch (e: Exception) {
                        LogKit.e("创建文件异常: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "创建文件失败: ${e.message}")
                    }
                }

                post("/read-lines") {
                    try {
                        val request = call.receiveProtobuf<ReadFileLinesRequest>()
                        LogKit.i("读取文件行请求: path=${request.path}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "read"
                            )
                        ) {
                            LogKit.w("读取文件行被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限读取该文件")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("读取文件行失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        val lines = FileUtils.readFileLines(request.path)
                        LogKit.d("读取文件行成功: path=${request.path}, lines=${lines.size}")
                        call.respondProtobuf(lines)
                    } catch (e: Exception) {
                        LogKit.e("读取文件行失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "读取文件行失败: ${e.message}")
                    }
                }

                post("/append-content") {
                    try {
                        val request = call.receiveProtobuf<AppendToFileRequest>()
                        LogKit.i("追加文件内容请求: path=${request.path}, contentLength=${request.content.length}")

                        val token = call.getAuthToken()
                        if (token != null && deviceCertificateState.checkPermission(
                                token,
                                request.path,
                                "write"
                            )
                        ) {
                            LogKit.w("追加文件内容被拒绝：无权限 path=${request.path}")
                            call.respond(HttpStatusCode.Forbidden, "没有权限写入该文件")
                            return@post
                        }

                        if (request.path.isEmpty()) {
                            LogKit.w("追加文件内容失败：路径为空")
                            call.respond(HttpStatusCode.BadRequest, "路径不能为空")
                            return@post
                        }

                        FileUtils.appendToFile(request.path, request.content)
                        LogKit.d("追加文件内容成功: path=${request.path}")
                        call.respondProtobuf(true)
                    } catch (e: Exception) {
                        LogKit.e("追加文件内容失败: ${e.message}", e)
                        call.respond(HttpStatusCode.InternalServerError, "追加文件内容失败: ${e.message}")
                    }
                }
            }
        }
    }
}
