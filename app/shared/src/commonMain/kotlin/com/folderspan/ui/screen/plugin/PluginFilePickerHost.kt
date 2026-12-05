package com.folderspan.ui.screen.plugin

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.plugin.*
import com.folderspan.ui.components.dialog.FullSizeFileSelectorDialog
import com.folderspan.ui.components.file.*
import com.folderspan.ui.effects.UserNotificationLifecycleEffect
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import strings.AppStrings

@Composable
internal fun PluginFilePickerHost() {
    val controller = koinInject<PluginFilePickerController>()
    val requests by controller.requests.collectAsState()
    DisposableEffect(controller) {
        controller.attachHost()
        onDispose { controller.detachHost() }
    }
    UserNotificationLifecycleEffect(remember(controller) { controller::setForeground })
    requests.firstOrNull()?.let { request ->
        key(request) {
            var selected by remember { mutableStateOf<List<FileSimpleInfo>>(emptyList()) }
            val source = remember(request) { pluginPickerDataSource(request) }
            val displayConstraints = remember(request) { request.options.displayConstraints.selectorConstraints() }
            val selectionConstraints = remember(request) { request.options.selectionConstraints.selectorConstraints() }
            FullSizeFileSelectorDialog(
                onDismissRequest = { controller.respond(request, null) },
                title = { Text(AppStrings.ui_select_path) },
                dismissButton = { TextButton({ controller.respond(request, null) }) { Text(AppStrings.ui_cancel) } },
                confirmButton = { TextButton({ controller.respond(request, selected.map { it.path }) }, enabled = selected.isNotEmpty()) { Text(AppStrings.ui_confirm) } },
            ) {
                CompositionLocalProvider(LocalFileSelectorDataSource provides source) {
                    FileSelectorEntryRegion(
                        openPath = request.options.initialDirectory.path,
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

internal fun pluginPickerDataSource(request: PendingPluginFilePicker) = FileSelectorDataSource(
    sessionKey = "plugin-picker:${request.hashCode()}",
    pathSeparator = "/",
    loadRootPaths = { Result.success(request.roots.map { PathInfo(it, 0, 0) }) },
    loadFiles = { path ->
        try {
            Result.success(request.loadFiles(path).map { value ->
                val entry = value.jsonObject
                FileSimpleInfo(name = entry.getValue("name").jsonPrimitive.content,
                    isDirectory = entry.getValue("isDirectory").jsonPrimitive.boolean,
                    isHidden = entry.getValue("name").jsonPrimitive.content.startsWith('.'),
                    path = entry.getValue("path").jsonPrimitive.content,
                    mineType = entry["mimeType"]?.jsonPrimitive?.content.orEmpty(),
                    size = entry.getValue("size").jsonPrimitive.long,
                    createdDate = 0, updatedDate = entry.getValue("updatedAt").jsonPrimitive.long)
            })
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { Result.failure(error) }
    },
    allowsPath = { path -> request.roots.any { path == it || path.startsWith(it.trimEnd('/') + "/") } },
)

private fun PluginFilePickerConstraints.selectorConstraints() = FileSelectorConstraints(
    allowedKinds = allowedKinds.map { if (it == "file") FileSelectorEntryKind.File else FileSelectorEntryKind.Directory }.toSet(),
    allowedExtensions = allowedExtensions,
    minSizeBytes = minSizeBytes, maxSizeBytes = maxSizeBytes,
)
