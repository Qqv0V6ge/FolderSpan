package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.utils.PathUtils
import kotlinx.coroutines.flow.toList

internal suspend fun handlePathUtilsRequest(request: PluginBridgeRequest): PluginBridgeResponse =
    when (request.action) {
        "getFileAndFolder" -> resultOf { PathUtils.getFileAndFolder(request.requirePath()).asResponse(::fileSimpleInfoListResponse) }
        "getAppPath" -> stringResponse(PathUtils.getAppPath())
        "getHomePath" -> stringResponse(PathUtils.getHomePath())
        "getCachePath" -> stringResponse(PathUtils.getCachePath())
        "getPathSeparator" -> stringResponse(PathUtils.getPathSeparator())
        "getRootPaths" -> resultOf { PathUtils.getRootPaths().asResponse(::pathInfoListResponse) }
        "traverse" -> {
            val items = PathUtils.traverse(request.requirePath()).toList().map { result ->
                result.fold(
                    onSuccess = { data ->
                        PluginBridgeFlowItem(
                            success = true,
                            fileSimpleInfoList = data,
                        )
                    },
                    onFailure = { throwable -> PluginBridgeFlowItem(success = false, error = throwable.readableMessage()) },
                )
            }
            flowItemsResponse(items)
        }
        "exists" -> booleanResponse(PathUtils.exists(request.requirePath()))
        "createDirectoryIfNotExists" -> sideEffectResponse { PathUtils.createDirectoryIfNotExists(request.requirePath()) }
        "deleteDirectory" -> sideEffectResponse { PathUtils.deleteDirectory(request.requirePath()) }
        else -> errorResponse("不支持的 PathUtils 方法: ${request.action}")
    }
