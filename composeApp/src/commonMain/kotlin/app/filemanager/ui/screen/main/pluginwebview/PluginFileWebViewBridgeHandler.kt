package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.utils.FileUtils
import kotlinx.coroutines.flow.toList

internal suspend fun handleFileUtilsRequest(request: PluginBridgeRequest): PluginBridgeResponse =
    when (request.action) {
        "getFile" -> {
            val result = if (request.fileName.isNullOrBlank()) {
                FileUtils.getFile(request.requirePath())
            } else {
                FileUtils.getFile(request.requirePath(), request.fileName)
            }
            result.asResponse(::fileSimpleInfoResponse)
        }
        "getFileInfo" -> resultOf { FileUtils.getFileInfo(request.requirePath()).asResponse(::fileInfoResponse) }
        "openFile" -> sideEffectResponse { FileUtils.openFile(request.file ?: request.requirePath()) }
        "deleteFile" -> resultOf { FileUtils.deleteFile(request.requirePath()).asResponse(::booleanResponse) }
        "totalSpace" -> longResponse(FileUtils.totalSpace(request.requirePath()))
        "freeSpace" -> longResponse(FileUtils.freeSpace(request.requirePath()))
        "createFolder" -> resultOf { FileUtils.createFolder(request.requirePath()).asResponse(::booleanResponse) }
        "rename" -> resultOf {
            FileUtils.rename(
                path = request.requirePath(),
                oldName = request.requireOldName(),
                newName = request.requireNewName(),
            ).asResponse(::booleanResponse)
        }
        "readFile" -> resultOf { FileUtils.readFile(request.requirePath()).asResponse(::bytesResponse) }
        "readFileRange" -> resultOf {
            FileUtils.readFileRange(
                path = request.requirePath(),
                start = request.requireStart(),
                end = request.requireEnd(),
            ).asResponse(::bytesResponse)
        }
        "readFileChunks" -> {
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
            FileUtils.writeBytes(
                path = request.requirePath(),
                fileSize = request.requireFileSize(),
                data = request.requireData(),
                offset = request.requireOffset(),
            ).asResponse(::booleanResponse)
        }
        "createFile" -> resultOf { FileUtils.createFile(request.requirePath()).asResponse(::booleanResponse) }
        "readFileLines" -> stringListResponse(FileUtils.readFileLines(request.requirePath()))
        "appendToFile" -> sideEffectResponse { FileUtils.appendToFile(request.requirePath(), request.requireContent()) }
        else -> errorResponse("不支持的 FileUtils 方法: ${request.action}")
    }
