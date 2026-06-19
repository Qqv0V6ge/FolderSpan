package app.filemanager.ui.screen.file.filter

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.filemanager.db.FileFilter
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileFilterState
import app.filemanager.utils.VerificationUtils
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class FileFilterManagerScreen(private val filterId: Long) : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow

        val fileFilterState = koinInject<FileFilterState>()
        var fileFilter by remember { mutableStateOf<FileFilter?>(null) }
        val scope = rememberCoroutineScope()

        LaunchedEffect(filterId) {
            fileFilter = fileFilterState.getFileFilter(filterId)
        }

        val snackbarHostState = remember { SnackbarHostState() }
        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("${fileFilter?.name.orEmpty()} - 过滤类型") },
                    navigationIcon = {
                        IconButton({
                            // TODO 这里应该是HomeNavigator文件处理
                            scope.launch {
                                fileFilterState.syncFilterFileTypes()
                            }
                            navigator.pop()
                        }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    },
                    actions = {}
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { fileFilterState.updateCreateDialog(true) },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("新增") }
                )
            }
        ) { item ->
            val currentFilter = fileFilter ?: return@AppScaffold
            val extensions = currentFilter.extensions
            GridList(
                modifier = Modifier.padding(item),
                floatingActionButtonPadding = GridListFabPadding
            ) {
                itemsIndexed(
                    items = extensions,
                    key = { _, type -> type }
                ) { index, type ->
                    ListItem(
                        headlineContent = { Text(type) },
                        trailingContent = {
                            Icon(
                                Icons.Outlined.Delete,
                                null,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(25.dp))
                                    .clickable {
                                        scope.launch {
                                            fileFilterState.updateFileFilter(
                                                extensions
                                                    .toMutableList().apply {
                                                        removeAt(index)
                                                    },
                                                currentFilter.id
                                            )
                                            fileFilter = fileFilterState.getFileFilter(filterId)
                                        }
                                    })
                        },
                        modifier = Modifier
                            .clickable {}
                    )
                }
            }
        }


        fileFilter?.let { current ->
            DialogContent(current) { updated ->
                fileFilter = updated
            }
        }
    }


    @Composable
    fun DialogContent(fileFilter: FileFilter, onUpdateFilter: (FileFilter) -> Unit) {
        val fileFilterState = koinInject<FileFilterState>()
        val isCreateDialog by fileFilterState.isCreateDialog.collectAsState()
        val scope = rememberCoroutineScope()

        if (isCreateDialog) {
            TextFieldDialog(
                "新增扩展名",
                label = "名称",
                verifyFun = { text -> VerificationUtils.filterExtensions(text, fileFilter.extensions) }
            ) { item ->
                fileFilterState.updateCreateDialog(false)
                if (item.isEmpty()) return@TextFieldDialog
                val extension = if (item.indexOf(".") == 0) item else ".$item"
                scope.launch {
                    fileFilterState.updateFileFilter(
                        fileFilter.extensions
                            .toMutableList().apply {
                                add(extension)
                            },
                        fileFilter.id
                    )
                    onUpdateFilter(fileFilterState.getFileFilter(filterId))
                }
            }
        }
    }
}
