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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.dialog.CryptoKeyDialog
import app.filemanager.ui.components.dialog.TextFieldDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.ui.navigation.currentOrThrow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 设置 -> 安全（二级页面）
 */
class SecuritySettingsScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val snackbarHostState = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        val cryptoKey by settingsState.cryptoKey.collectAsState()
        val cryptoAlgorithm by settingsState.cryptoAlgorithm.collectAsState()
        val cryptoKeyAlgorithm by settingsState.cryptoKeyAlgorithm.collectAsState()
        val cryptoKeyDigestAlgorithm by settingsState.cryptoKeyDigestAlgorithm.collectAsState()
        val cryptoIvSize by settingsState.cryptoIvSize.collectAsState()

        val showEditKeyDialog = remember { mutableStateOf(false) }
        val showEditAlgorithmDialog = remember { mutableStateOf(false) }
        val showEditKeyAlgorithmDialog = remember { mutableStateOf(false) }
        val showEditKeyDigestAlgorithmDialog = remember { mutableStateOf(false) }
        val showEditIvSizeDialog = remember { mutableStateOf(false) }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("安全") },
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
                        text = "本地数据加密",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListItem(
                        headlineContent = { Text("加密密钥") },
                        supportingContent = { Text("用于本地保存的敏感数据，不影响 HTTPS 文件共享传输") },
                        trailingContent = {
                            IconButton(onClick = { showEditKeyDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑密钥")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SecuritySettingItem(
                        title = "加密算法",
                        subtitle = "当前算法: $cryptoAlgorithm",
                        contentDescription = "编辑算法",
                        onClick = { showEditAlgorithmDialog.value = true }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SecuritySettingItem(
                        title = "密钥算法",
                        subtitle = "当前算法: $cryptoKeyAlgorithm",
                        contentDescription = "编辑密钥算法",
                        onClick = { showEditKeyAlgorithmDialog.value = true }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SecuritySettingItem(
                        title = "摘要算法",
                        subtitle = "当前算法: $cryptoKeyDigestAlgorithm",
                        contentDescription = "编辑摘要算法",
                        onClick = { showEditKeyDigestAlgorithmDialog.value = true }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SecuritySettingItem(
                        title = "初始化向量大小",
                        subtitle = "当前大小: $cryptoIvSize 字节",
                        contentDescription = "编辑IV大小",
                        onClick = { showEditIvSizeDialog.value = true }
                    )
                }
            }
        }

        if (showEditKeyDialog.value) {
            CryptoKeyDialog(
                initText = cryptoKey,
                onDismiss = {
                    showEditKeyDialog.value = false
                },
                onConfirm = { text ->
                    showEditKeyDialog.value = false
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "密钥修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoKey(text)
                        }
                    }
                }
            )
        }

        if (showEditAlgorithmDialog.value) {
            TextFieldDialog(
                title = "修改加密算法",
                label = "算法",
                initText = cryptoAlgorithm,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, "算法不能为空")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditAlgorithmDialog.value = false
                if (text.isNotBlank()) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "算法修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoAlgorithm(text)
                        }
                    }
                }
            }
        }

        if (showEditKeyAlgorithmDialog.value) {
            TextFieldDialog(
                title = "修改密钥算法",
                label = "密钥算法",
                initText = cryptoKeyAlgorithm,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, "密钥算法不能为空")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditKeyAlgorithmDialog.value = false
                if (text.isNotBlank()) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "密钥算法修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoKeyAlgorithm(text)
                        }
                    }
                }
            }
        }

        if (showEditKeyDigestAlgorithmDialog.value) {
            TextFieldDialog(
                title = "修改摘要算法",
                label = "摘要算法",
                initText = cryptoKeyDigestAlgorithm,
                verifyFun = { text ->
                    when {
                        text.isBlank() -> Pair(true, "摘要算法不能为空")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditKeyDigestAlgorithmDialog.value = false
                if (text.isNotBlank()) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "摘要算法修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoKeyDigestAlgorithm(text)
                        }
                    }
                }
            }
        }

        if (showEditIvSizeDialog.value) {
            TextFieldDialog(
                title = "修改初始化向量大小",
                label = "IV大小（字节）",
                initText = cryptoIvSize.toString(),
                verifyFun = { text ->
                    val size = text.toIntOrNull()
                    when {
                        text.isBlank() -> Pair(true, "IV大小不能为空")
                        size == null -> Pair(true, "请输入有效的数字")
                        size !in 8..32 -> Pair(true, "IV大小范围: 8-32字节")
                        else -> Pair(false, "")
                    }
                }
            ) { text ->
                showEditIvSizeDialog.value = false
                val size = text.toIntOrNull()
                if (size != null && size in 8..32) {
                    scope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = "IV大小修改需要重启应用才能生效",
                            actionLabel = "确定",
                            withDismissAction = true,
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            settingsState.setCryptoIvSize(size)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SecuritySettingItem(
    title: String,
    subtitle: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            IconButton(onClick = onClick) {
                Icon(Icons.Filled.Edit, contentDescription = contentDescription)
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    )
}
