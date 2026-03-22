package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.ui.state.main.ToolboxPluginState
import app.filemanager.utils.PathUtils
import kotlinx.coroutines.flow.toList
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private object PluginPathBridgeState : KoinComponent {
    val pluginState: ToolboxPluginState by inject()
}

internal suspend fun handlePathUtilsRequest(
    sessionContext: PluginWebViewSessionContext?,
    request: PluginBridgeRequest,
): PluginBridgeResponse =
    when (request.action) {
        "getFileAndFolder" -> resultOf {
            ensurePathCapability(sessionContext)
            ensureLocalPermission(sessionContext, request.requirePath())
            PathUtils.getFileAndFolder(request.requirePath()).asResponse(::fileSimpleInfoListResponse)
        }
        "getPluginDataPath" -> {
            val context = sessionContext ?: return errorResponse("当前调用缺少插件上下文")
            ensurePathCapability(context)
            stringResponse(PluginPathBridgeState.pluginState.getPluginDataPath(context))
        }
        "getPluginCachePath" -> {
            val context = sessionContext ?: return errorResponse("当前调用缺少插件上下文")
            ensurePathCapability(context)
            stringResponse(PluginPathBridgeState.pluginState.getPluginCachePath(context))
        }
        "getAppPath" -> {
            ensurePathCapability(sessionContext)
            stringResponse(PathUtils.getAppPath())
        }
        "getHomePath" -> {
            ensurePathCapability(sessionContext)
            stringResponse(PathUtils.getHomePath())
        }
        "getCachePath" -> {
            ensurePathCapability(sessionContext)
            stringResponse(PathUtils.getCachePath())
        }
        "getPathSeparator" -> {
            ensurePathCapability(sessionContext)
            stringResponse(PathUtils.getPathSeparator())
        }
        "getRootPaths" -> resultOf {
            ensurePathCapability(sessionContext)
            PathUtils.getRootPaths().asResponse(::pathInfoListResponse)
        }
        "traverse" -> {
            ensurePathCapability(sessionContext)
            ensureLocalPermission(sessionContext, request.requirePath())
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
        "exists" -> {
            ensurePathCapability(sessionContext)
            ensureLocalPermission(sessionContext, request.requirePath())
            booleanResponse(PathUtils.exists(request.requirePath()))
        }
        "createDirectoryIfNotExists" -> {
            ensurePathCapability(sessionContext)
            ensureLocalPermission(sessionContext, request.requirePath())
            sideEffectResponse { PathUtils.createDirectoryIfNotExists(request.requirePath()) }
        }
        "deleteDirectory" -> {
            ensurePathCapability(sessionContext)
            ensureLocalPermission(sessionContext, request.requirePath())
            sideEffectResponse { PathUtils.deleteDirectory(request.requirePath()) }
        }
        else -> errorResponse("不支持的 PathUtils 方法: ${request.action}")
    }

private suspend fun ensurePathCapability(sessionContext: PluginWebViewSessionContext?) {
    ensureBridgeCapability(sessionContext, PluginBridgeCapability.Path, PluginPathBridgeState.pluginState)
}

private suspend fun ensureLocalPermission(
    sessionContext: PluginWebViewSessionContext?,
    path: String,
) {
    if (sessionContext == null) return
    if (sessionContext.isLocalPathAllowed(path)) return
    throw IllegalStateException("未授予访问路径范围权限: $path")
}
