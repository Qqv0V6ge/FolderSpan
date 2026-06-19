package app.filemanager.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileState
import app.filemanager.utils.getPlatformDirectories
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import app.filemanager.ui.navigation.popUntilRoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 设置 -> 目录（二级页面）
 */
class DirectoriesSettingsScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val directories = remember { getPlatformDirectories() }
        val scope = rememberCoroutineScope()
        val fileState = koinInject<FileState>()

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("目录") },
                    navigationIcon = {
                        IconButton({ navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    }
                )
            }
        ) { padding ->
            if (directories.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    Text("暂无可用目录", style = MaterialTheme.typography.bodyMedium)
                }
                return@AppScaffold
            }

            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                items(
                    items = directories,
                    key = { item -> item.directory }
                ) { item ->
                    ListItem(
                        headlineContent = { Text(item.title) },
                        supportingContent = {
                            Column {
                                Text(item.description, style = MaterialTheme.typography.bodySmall)
                                SelectionContainer {
                                    Text(item.directory, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        },
                        trailingContent = {
                            IconButton(
                                onClick = {
                                    scope.launch(Dispatchers.Default) {
                                        if (fileState.deskType.value is Local) {
                                            fileState.updatePath(item.directory)
                                        } else {
                                            fileState.updateDesk(
                                                protocol = FileProtocol.Local,
                                                type = Local(),
                                                pathOverride = item.directory
                                            )
                                        }
                                    }
                                    navigator.popUntilRoot()
                                }
                            ) {
                                Icon(
                                    Icons.Outlined.Folder,
                                    contentDescription = "打开${item.title}"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
