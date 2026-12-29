package com.folderspan.ui.screen.plugin

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import com.folderspan.PluginWindowTarget
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.FileEndpointErrorCode
import com.folderspan.service.mcp.file.FileEndpointException
import com.folderspan.ui.components.dialog.FullSizeFileSelectorDialog
import com.folderspan.ui.components.file.*
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import strings.AppStrings

@Composable
internal fun PluginFilePickerHost(
    hostId: String,
    target: PluginWindowTarget? = null,
    isWindowFocused: Boolean = true,
    videoLifecycleKey: Any? = null,
) {
    val controller = koinInject<PluginFilePickerController>()
    val requests by controller.requests.collectAsState()
    val foreground = pluginWindowForeground()
    SideEffect {
        controller.registerHost(PluginUiHostRegistration(hostId, target?.pluginId, target?.projectId, isWindowFocused, foreground))
    }
    DisposableEffect(controller, hostId) { onDispose { controller.unregisterHost(hostId) } }
    PluginWindowRequestHost(controller.windowRequests, hostId)
    key(videoLifecycleKey) { PluginVideoPreviewPresenter(controller, hostId) }
    requests.firstOrNull { it.targetHostId == hostId }?.let { request ->
        key(request) {
            var selected by remember { mutableStateOf<List<FileSimpleInfo>>(emptyList()) }
            val source = remember(request) { pluginPickerDataSource(request) }
            val pathMemory = rememberFileSelectorPathMemory(
                featureKey = request.pluginId?.let { "${FileSelectorFeatureKeys.PLUGIN_RUNTIME_PICKER_PREFIX}$it" }
                    ?: "${FileSelectorFeatureKeys.PLUGIN_RUNTIME_PICKER_PREFIX}default",
                defaultOpenPath = request.options.initialDirectory.path,
                endpointKeyOverride = "plugin-endpoint:${request.options.initialDirectory.endpoint}",
                pathValidator = source.allowsPath,
            )
            val displayConstraints = remember(request) { request.options.displayConstraints.selectorConstraints() }
            val selectionConstraints = remember(request) { request.options.selectionConstraints.selectorConstraints() }
            FullSizeFileSelectorDialog(
                onDismissRequest = { controller.respond(request, null) },
                title = { Text(AppStrings.ui_select_path) },
                dismissButton = { TextButton({ controller.respond(request, null) }) { Text(AppStrings.ui_cancel) } },
                confirmButton = {
                    PluginBrowserVideoPickerButton(controller, request)
                    TextButton(
                        onClick = {
                            try {
                                pathMemory.recordConfirm()
                            } catch (failure: Exception) {
                                LogKit.w("Could not remember the plugin file picker path", failure)
                            }
                            controller.respond(request, selected.map { it.path })
                        },
                        enabled = selected.isNotEmpty(),
                    ) { Text(AppStrings.ui_confirm) }
                },
            ) {
                CompositionLocalProvider(LocalFileSelectorDataSource provides source) {
                    FileSelectorEntryRegion(
                        openPath = pathMemory.initialOpenPath,
                        pathMemory = pathMemory,
                        onFilesSelected = { values -> selected = values.filter {
                            displayConstraints.evaluate(it) === FileSelectorConstraintResult.Allowed &&
                                selectionConstraints.evaluate(it) === FileSelectorConstraintResult.Allowed
                        } },
                        dependencies = FileSelectorDependencies(),
                        isSingleSelection = !request.options.multiple,
                        displayConstraints = displayConstraints,
                        selectionConstraints = selectionConstraints,
                    )
                }
            }
        }
    }
}

@Composable
internal expect fun PluginBrowserVideoPickerButton(controller: PluginFilePickerController, request: PendingPluginFilePicker)

internal fun pluginPickerDataSource(request: PendingPluginFilePicker) = FileSelectorDataSource(
    sessionKey = "plugin-picker:${request.hashCode()}",
    pathSeparator = "/",
    loadRootPaths = { Result.success(request.roots.map { PathInfo(it, 0, 0) }) },
    loadFiles = { path ->
        try {
            withContext(Dispatchers.Default) {
                Result.success(request.loadFiles(path).map { it.jsonObject.toPluginPickerFile() })
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { Result.failure(pluginPickerLoadFailure(error)) }
    },
    allowsPath = { path -> request.roots.any { path == it || path.startsWith(it.trimEnd('/') + "/") } },
)

internal fun pluginPickerLoadFailure(error: Exception): IllegalStateException {
    val denied = when (error) {
        is FileEndpointException -> error.code == FileEndpointErrorCode.PermissionDenied
        is PluginApiException -> error.code == "permission_denied"
        else -> false
    }
    return IllegalStateException(
        if (denied) AppStrings.plugin_picker_folder_reauthorize else AppStrings.ui_file_loading_failed,
        error,
    )
}

internal fun JsonObject.toPluginPickerFile(): FileSimpleInfo {
    val name = getValue("name").jsonPrimitive.content
    val isDirectory = getValue("isDirectory").jsonPrimitive.boolean
    return FileSimpleInfo(
        name = name,
        isDirectory = isDirectory,
        isHidden = name.startsWith('.'),
        path = getValue("path").jsonPrimitive.content,
        mineType = this["mimeType"]?.jsonPrimitive?.content.orEmpty(),
        size = if (isDirectory) this["childCount"]?.jsonPrimitive?.longOrNull ?: -1L else getValue("size").jsonPrimitive.long,
        createdDate = -1,
        updatedDate = getValue("updatedAt").jsonPrimitive.long,
    )
}

private fun PluginFilePickerConstraints.selectorConstraints() = FileSelectorConstraints(
    allowedKinds = allowedKinds.map { if (it == "file") FileSelectorEntryKind.File else FileSelectorEntryKind.Directory }.toSet(),
    allowedExtensions = allowedExtensions,
    minSizeBytes = minSizeBytes, maxSizeBytes = maxSizeBytes,
)
