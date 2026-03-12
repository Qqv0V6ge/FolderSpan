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
            ensureLocalPermission(sessionContext, request.requirePath())
            PathUtils.getFileAndFolder(request.requirePath()).asResponse(::fileSimpleInfoListResponse)
        }
        "getPluginDataPath" -> {
            val context = sessionContext ?: return errorResponse("当前调用缺少插件上下文")
            stringResponse(PluginPathBridgeState.pluginState.getPluginDataPath(context))
        }
        "getPluginCachePath" -> {
            val context = sessionContext ?: return errorResponse("当前调用缺少插件上下文")
            stringResponse(PluginPathBridgeState.pluginState.getPluginCachePath(context))
        }
        "getAppPath" -> {
            ensureMetadataPermission(sessionContext)
            stringResponse(PathUtils.getAppPath())
        }
        "getHomePath" -> {
            ensureMetadataPermission(sessionContext)
            stringResponse(PathUtils.getHomePath())
        }
        "getCachePath" -> {
            ensureMetadataPermission(sessionContext)
            stringResponse(PathUtils.getCachePath())
        }
        "getPathSeparator" -> stringResponse(PathUtils.getPathSeparator())
        "getRootPaths" -> resultOf {
            ensureMetadataPermission(sessionContext)
            PathUtils.getRootPaths().asResponse(::pathInfoListResponse)
        }
        "traverse" -> {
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
            ensureLocalPermission(sessionContext, request.requirePath())
            booleanResponse(PathUtils.exists(request.requirePath()))
        }
        "createDirectoryIfNotExists" -> {
            ensureLocalPermission(sessionContext, request.requirePath())
            sideEffectResponse { PathUtils.createDirectoryIfNotExists(request.requirePath()) }
        }
        "deleteDirectory" -> {
            ensureLocalPermission(sessionContext, request.requirePath())
            sideEffectResponse { PathUtils.deleteDirectory(request.requirePath()) }
        }
        else -> errorResponse("不支持的 PathUtils 方法: ${request.action}")
    }

private suspend fun ensureLocalPermission(
    sessionContext: PluginWebViewSessionContext?,
    path: String,
) {
    if (sessionContext == null) return
    if (sessionContext.isLocalPathAllowed(path)) return

    val optionalPermission = sessionContext.findOptionalLocalPermission(path)
    if (optionalPermission != null) {
        val granted = PluginPathBridgeState.pluginState.requestOptionalPermission(sessionContext, optionalPermission)
        if (granted) return
    }

    throw IllegalStateException("未授予访问路径权限: $path")
}

private suspend fun ensureMetadataPermission(sessionContext: PluginWebViewSessionContext?) {
    if (sessionContext == null) return
    if (sessionContext.mandatoryPermissions.isNotEmpty() || sessionContext.grantedOptionalPermissions.isNotEmpty()) {
        return
    }
    throw IllegalStateException("插件未声明本地路径权限")
}
