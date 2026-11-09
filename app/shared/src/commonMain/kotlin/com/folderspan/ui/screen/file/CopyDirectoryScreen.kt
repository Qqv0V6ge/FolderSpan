package com.folderspan.ui.screen.file

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.ui.components.file.FileSelectorConstraints
import com.folderspan.ui.components.file.FileSelectorEntryKind
import com.folderspan.ui.components.file.FileSelectorEntryRegion
import com.folderspan.ui.components.showLatestSnackbar
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.file.CopyDestination
import com.folderspan.ui.state.file.CopyDestinationRequest
import com.folderspan.ui.state.file.CopyEndpointIdentity
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PlatformDirectoryItem
import com.folderspan.utils.getPlatformDirectories
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import strings.AppStrings

internal class CopyDirectoryScreen(
    private val request: CopyDestinationRequest,
    private val endpoint: CopyEndpointIdentity,
    private val directory: FileSimpleInfo,
    private val onSelect: (CopyDestination) -> Unit,
) : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        val desk = remember { request.discovery.destinationDesk(endpoint) }
        var selected by remember { mutableStateOf<List<FileSimpleInfo>>(emptyList()) }
        var busy by remember { mutableStateOf(false) }
        val folders = remember { FileSelectorConstraints(allowedKinds = setOf(FileSelectorEntryKind.Directory)) }
        AppScaffold(
            topBar = { TopAppBar(title = { Text(AppStrings.copy_destination_directory) }, navigationIcon = { IconButton({ navigator.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.copy_destination_back) } }) },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = { Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                Button(enabled = !busy && selected.isNotEmpty() && desk != null, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val targets = selected.map { request.resolveDirectory(endpoint, it) }
                            targets.forEach(onSelect)
                            navigator.pop()
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { scope.launch { snackbar.showLatestSnackbar(error.message ?: AppStrings.ui_target_unavailable) } }
                        finally { busy = false }
                    }
                }) { Text(AppStrings.copy_destination_directory) }
            } },
        ) { padding ->
            if (desk == null) Text(AppStrings.ui_target_endpoint_unavailable, Modifier.padding(padding).padding(16.dp))
            else Box(Modifier.fillMaxSize().padding(padding)) { FileSelectorEntryRegion(deskType = desk, openPath = directory.path, initialDirectory = directory, displayConstraints = folders, selectionConstraints = folders,
                onFilesSelected = { selected = it.map { file -> file.copy(protocol = endpoint.endpoint.protocol, protocolId = endpoint.endpoint.sourceId) } }) }
        }
    }
}

internal class CopyMoreLocationsScreen(
    private val request: CopyDestinationRequest,
    private val onSelect: (CopyDestination) -> Unit,
    private val directoryProvider: () -> List<PlatformDirectoryItem> = ::getPlatformDirectories,
) : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val directories = remember { directoryProvider() }
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var busy by remember { mutableStateOf(false) }
        AppScaffold(
            topBar = { TopAppBar(title = { Text(AppStrings.copy_destination_more) }, navigationIcon = { IconButton({ navigator.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.copy_destination_back) } }) },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                if (directories.isEmpty()) item { Text(AppStrings.ui_no_directory_available_yet, Modifier.padding(16.dp)) }
                items(directories, key = { it.directory }) { directory ->
                    ListItem(headlineContent = { Text(directory.title) }, supportingContent = { Text(directory.description) }, trailingContent = {
                        TextButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    val path = (directory.requestAccess?.invoke() ?: Result.success(directory.directory)).getOrThrow() ?: return@launch
                                    val endpoint = request.discovery.loads.value.first { it.endpoint.endpoint.protocol == FileProtocol.Local }.endpoint
                                    val file = FileUtils.getFile(FileAccessPermission.Allowed, path).getOrThrow()
                                    onSelect(request.resolveDirectory(endpoint, file))
                                    navigator.pop()
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (error: Exception) { scope.launch { snackbar.showLatestSnackbar(error.message ?: AppStrings.ui_authorize_folder_failed) } }
                                finally { busy = false }
                            }
                        }) { Text(AppStrings.copy_destination_directory) }
                    })
                }
            }
        }
    }
}
