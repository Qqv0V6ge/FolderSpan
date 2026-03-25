package app.filemanager.ui.screen.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.settings.SettingsState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject

class PluginSettingsScreen : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val pluginStorageQuotaMb by settingsState.pluginStorageQuotaMb.collectAsState()
        val snackbarHostState = remember { SnackbarHostState() }
        val showEditQuotaDialog = remember { mutableStateOf(false) }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("插件") },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = "存储",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item {
                    ListItem(
                        headlineContent = { Text("插件存储上限") },
                        supportingContent = {
                            Text("当前上限: ${pluginStorageQuotaMb}MB，仅统计插件 data + cache 目录")
                        },
                        trailingContent = {
                            IconButton(onClick = { showEditQuotaDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑插件存储上限")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }
            }
        }

        if (showEditQuotaDialog.value) {
            TextFieldDialog(
                title = "修改插件存储上限",
                label = "容量（MB）",
                initText = pluginStorageQuotaMb.toString(),
                verifyFun = { text ->
                    val quota = text.toIntOrNull()
                    when {
                        text.isBlank() -> Pair(true, "容量不能为空")
                        quota == null -> Pair(true, "请输入有效的数字")
                        quota !in 1..10240 -> Pair(true, "容量范围: 1-10240MB")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditQuotaDialog.value = false
                val quota = text.toIntOrNull() ?: return@TextFieldDialog
                settingsState.setPluginStorageQuotaMb(quota)
            }
        }
    }
}
