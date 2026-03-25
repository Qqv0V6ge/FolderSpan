package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.ui.state.main.ToolboxPluginState
import app.filemanager.utils.FileUtils
import kotlinx.coroutines.flow.toList
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private object PluginFileBridgeState : KoinComponent {
    val pluginState: ToolboxPluginState by inject()
}

internal suspend fun handleFileUtilsRequest(
    sessionContext: PluginWebViewSessionContext?,
    request: PluginBridgeRequest,
): PluginBridgeResponse =
    when (request.action) {
        "getFile" -> {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            val result = if (request.fileName.isNullOrBlank()) {
                FileUtils.getFile(request.requirePath())
            } else {
                FileUtils.getFile(request.requirePath(), request.fileName)
            }
            result.asResponse(::fileSimpleInfoResponse)
        }
        "getFileInfo" -> resultOf {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            FileUtils.getFileInfo(request.requirePath()).asResponse(::fileInfoResponse)
        }
        "openFile" -> {
            ensureLocalFilePermission(sessionContext, request.file ?: request.requirePath())
            sideEffectResponse { FileUtils.openFile(request.file ?: request.requirePath()) }
        }
        "deleteFile" -> resultOf {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            FileUtils.deleteFile(request.requirePath()).asResponse(::booleanResponse)
        }
        "totalSpace" -> {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            longResponse(FileUtils.totalSpace(request.requirePath()))
        }
        "freeSpace" -> {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            longResponse(FileUtils.freeSpace(request.requirePath()))
        }
        "createFolder" -> resultOf {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            ensureLocalWriteQuota(sessionContext, request.requirePath(), 0L)
            FileUtils.createFolder(request.requirePath()).asResponse(::booleanResponse)
        }
        "rename" -> resultOf {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            FileUtils.rename(
                path = request.requirePath(),
                oldName = request.requireOldName(),
                newName = request.requireNewName(),
            ).asResponse(::booleanResponse)
        }
        "readFile" -> resultOf {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            FileUtils.readFile(request.requirePath()).asResponse(::bytesResponse)
        }
        "readFileRange" -> resultOf {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            FileUtils.readFileRange(
                path = request.requirePath(),
                start = request.requireStart(),
                end = request.requireEnd(),
            ).asResponse(::bytesResponse)
        }
        "readFileChunks" -> {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            val chunks = FileUtils.readFileChunks(
                path = request.requirePath(),
                chunkSize = request.requireChunkSize(),
            ).toList().map { result ->
                result.fold(
                    onSuccess = { (index, bytes) ->
                        PluginBridgeFlowItem(
                            success = true,
                            chunkIndex = index,
                            chunkBytes = bytes,
                        )
                    },
                    onFailure = { throwable -> PluginBridgeFlowItem(success = false, error = throwable.readableMessage()) },
                )
            }
            flowItemsResponse(chunks)
        }
        "writeBytes" -> resultOf {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            ensureLocalWriteQuota(
                sessionContext = sessionContext,
                path = request.requirePath(),
                targetFileSize = request.requireFileSize(),
            )
            FileUtils.writeBytes(
                path = request.requirePath(),
                fileSize = request.requireFileSize(),
                data = request.requireData(),
                offset = request.requireOffset(),
            ).asResponse(::booleanResponse)
        }
        "createFile" -> resultOf {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            ensureLocalWriteQuota(sessionContext, request.requirePath(), 0L)
            FileUtils.createFile(request.requirePath()).asResponse(::booleanResponse)
        }
        "readFileLines" -> {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            stringListResponse(FileUtils.readFileLines(request.requirePath()))
        }
        "appendToFile" -> {
            ensureLocalFilePermission(sessionContext, request.requirePath())
            ensureLocalWriteQuota(
                sessionContext = sessionContext,
                path = request.requirePath(),
                targetFileSize = currentFileSize(request.requirePath()) + request.requireContent().encodeToByteArray().size,
            )
            sideEffectResponse { FileUtils.appendToFile(request.requirePath(), request.requireContent()) }
        }
        else -> errorResponse("不支持的 FileUtils 方法: ${request.action}")
    }

private suspend fun ensureLocalFilePermission(
    sessionContext: PluginWebViewSessionContext?,
    path: String,
) {
    if (sessionContext == null) return
    if (sessionContext.isLocalPathAllowed(path)) return

    val optionalPermission = sessionContext.findOptionalLocalPermission(path)
    if (optionalPermission != null) {
        val granted = PluginFileBridgeState.pluginState.requestOptionalPermission(sessionContext, optionalPermission)
        if (granted) return
    }

    throw IllegalStateException("未授予访问文件权限: $path")
}

private suspend fun ensureLocalWriteQuota(
    sessionContext: PluginWebViewSessionContext?,
    path: String,
    targetFileSize: Long,
) {
    val context = sessionContext ?: return
    PluginFileBridgeState.pluginState.ensureManagedStorageQuotaForWrite(context, path, targetFileSize)
}

private fun currentFileSize(path: String): Long {
    return FileUtils.getFile(path).getOrNull()
        ?.takeIf { item -> !item.isDirectory }
        ?.size
        ?.coerceAtLeast(0L)
        ?: 0L
}
