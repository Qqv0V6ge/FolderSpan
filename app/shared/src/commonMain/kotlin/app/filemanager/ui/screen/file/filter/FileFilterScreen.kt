@file:OptIn(kotlin.time.ExperimentalTime::class)

package app.filemanager.ui.screen.file.filter

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.getFileFilterType
import app.filemanager.extensions.getExtensions
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.grid.GridListFabPadding
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.file.FileFilterState
import app.filemanager.utils.VerificationUtils
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

class FileFilterScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow

        val fileFilterState = koinInject<FileFilterState>()

        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }
        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("过滤类型") },
                    navigationIcon = {
                        IconButton({ navigator.pop() }) {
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
            val filterFileTypes = fileFilterState.filterFileTypes
            GridList(
                modifier = Modifier.padding(item),
                floatingActionButtonPadding = GridListFabPadding
            ) {
                items(
                    items = filterFileTypes,
                    key = { fileFilter -> fileFilter.type }
                ) { fileFilter ->
                    val extensions = filterFileTypes.getExtensions(fileFilter.type)
                    ListItem(
                        headlineContent = { Text(fileFilter.name) },
                        supportingContent = if (extensions.isNotEmpty()) {
                            {
                                Text(
                                    extensions.joinToString(", "),
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        } else {
                            null
                        },
                        leadingContent = { getFileFilterType(fileFilter.type) },
                        trailingContent = {
                            Icon(
                                Icons.Outlined.Delete,
                                null,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(25.dp))
                                    .clickable {
                                        scope.launch(Dispatchers.Default) {
                                            when (snackbarHostState.showSnackbar(
                                                message = fileFilter.name,
                                                actionLabel = "删除",
                                                withDismissAction = true,
                                                duration = SnackbarDuration.Short
                                            )) {
                                                SnackbarResult.Dismissed -> {}
                                                SnackbarResult.ActionPerformed -> {
                                                    fileFilterState.deleteFilter(fileFilter)
                                                }
                                            }
                                        }
                                    }
                            )
                        },
                        modifier = Modifier.clickable {
                            navigator.push(FileFilterManagerScreen(fileFilter.id))
                        }
                    )
                }
            }
        }


        DialogContent()
    }

    @Composable
    fun DialogContent() {
        val fileFilterState = koinInject<FileFilterState>()
        val isCreateDialog by fileFilterState.isCreateDialog.collectAsState()
        val scope = rememberCoroutineScope()

        if (isCreateDialog) {
            TextFieldDialog(
                "新增类型",
                label = "名称",
                verifyFun = { text -> VerificationUtils.filterType(text, fileFilterState.filterFileTypes) }
            ) { item ->
                fileFilterState.updateCreateDialog(false)
                if (item.isEmpty()) return@TextFieldDialog
                scope.launch {
                    fileFilterState.createFilter(item)
                }
            }
        }
    }
}
