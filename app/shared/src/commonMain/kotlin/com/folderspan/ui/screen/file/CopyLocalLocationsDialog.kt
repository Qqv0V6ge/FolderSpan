package com.folderspan.ui.screen.file

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.ui.components.dialog.FullSizeFileSelectorDialog
import com.folderspan.ui.state.file.CopyDestination
import com.folderspan.ui.state.file.CopyDestinationRequest
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PlatformDirectoryItem
import com.folderspan.utils.getPlatformDirectories
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import strings.AppStrings

@Composable
internal fun CopyLocalLocationsDialog(
    request: CopyDestinationRequest,
    onSelect: (CopyDestination) -> Unit,
    onDismiss: () -> Unit,
    directoryProvider: () -> List<PlatformDirectoryItem> = ::getPlatformDirectories,
) {
    val directories = remember { directoryProvider() }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    FullSizeFileSelectorDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(AppStrings.copy_destination_more, style = MaterialTheme.typography.headlineSmall) },
        dismissButton = { TextButton(onDismiss, enabled = !busy) { Text(AppStrings.ui_cancel) } },
        confirmButton = {},
    ) {
        Column(Modifier.fillMaxSize()) {
            error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                if (directories.isEmpty()) item { Text(AppStrings.ui_no_directory_available_yet, Modifier.padding(16.dp)) }
                items(directories, key = { it.directory }) { directory ->
                    ListItem(headlineContent = { Text(directory.title) }, supportingContent = { Text(directory.description) }, trailingContent = {
                        TextButton(enabled = !busy, onClick = {
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    val path = (directory.requestAccess?.invoke() ?: Result.success(directory.directory)).getOrThrow() ?: return@launch
                                    val endpoint = request.discovery.loads.value.first { it.endpoint.endpoint.protocol == FileProtocol.Local }.endpoint
                                    val file = FileUtils.getFile(FileAccessPermission.Allowed, path).getOrThrow()
                                    onSelect(request.resolveDirectory(endpoint, file))
                                    onDismiss()
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (failure: Exception) { error = failure.message ?: AppStrings.ui_authorize_folder_failed }
                                finally { busy = false }
                            }
                        }) { Text(AppStrings.copy_destination_directory) }
                    })
                }
            }
        }
    }
}
