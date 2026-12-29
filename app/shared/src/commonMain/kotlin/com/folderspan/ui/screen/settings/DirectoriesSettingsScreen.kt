package com.folderspan.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.Local
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.components.showLatestSnackbar
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.navigation.popUntilRoot
import com.folderspan.ui.state.file.FileState
import com.folderspan.utils.PlatformDirectoryItem
import com.folderspan.utils.getPlatformDirectories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import strings.AppStrings

/**
 * 设置 -> 目录（二级页面）
 */
class DirectoriesSettingsScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val directories = remember { getPlatformDirectories() }
        val scope = rememberCoroutineScope()
        val fileState = koinInject<FileState>()
        val snackbarHostState = remember { SnackbarHostState() }
        var requestingAccess by remember { mutableStateOf(false) }

        SettingsScaffold(
            title = AppStrings.ui_directory,
            onBack = navigator::pop,
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { modifier ->
            DirectoryOptions(directories, requestingAccess, modifier) { item ->
                scope.launch {
                    requestingAccess = true
                    try {
                        val access = item.requestAccess?.invoke() ?: Result.success(item.directory)
                        if (access.isFailure) {
                            snackbarHostState.showLatestSnackbar(AppStrings.ui_authorize_folder_failed)
                            return@launch
                        }
                        val directory = access.getOrNull() ?: return@launch
                        withContext(Dispatchers.Default) {
                            if (fileState.deskType.value is Local) {
                                fileState.updatePath(directory)
                            } else {
                                fileState.updateDesk(
                                    protocol = FileProtocol.Local,
                                    type = Local(),
                                    pathOverride = directory
                                )
                            }
                        }
                        navigator.popUntilRoot()
                    } finally {
                        requestingAccess = false
                    }
                }
            }
        }
    }
}

@Composable
internal fun DirectoryOptions(
    directories: List<PlatformDirectoryItem>,
    requestingAccess: Boolean,
    modifier: Modifier = Modifier,
    onOpen: (PlatformDirectoryItem) -> Unit,
) {
    GridList(
        modifier = modifier,
        isEmpty = directories.isEmpty(),
        emptyMessage = AppStrings.ui_no_directory_available_yet,
        adaptiveMinCellSize = 360.dp,
        horizontalSpacing = 16.dp,
        verticalSpacing = 8.dp,
    ) {
        items(directories, key = { it.directory }) { item ->
            ListItem(
                headlineContent = { Text(item.title, style = MaterialTheme.typography.titleMedium) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.description)
                        if (item.requestAccess == null) {
                            SelectionContainer {
                                Text(item.directory, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                },
                trailingContent = {
                    FilledTonalIconButton(enabled = !requestingAccess, onClick = { onOpen(item) }) {
                        Icon(Icons.Outlined.Folder, AppStrings.ui_open_arg0.format(arg0 = item.title))
                    }
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                modifier = Modifier.clip(MaterialTheme.shapes.large),
            )
        }
    }
}
