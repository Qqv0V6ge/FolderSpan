package app.filemanager.ui.screen.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.screen.main.pluginwebview.PluginBridgeCapability
import app.filemanager.ui.screen.main.pluginwebview.parsePluginBridgeCapabilityPermission
import app.filemanager.ui.state.main.PluginPermissionPromptEntry
import app.filemanager.ui.state.main.ToolboxPluginDetails
import app.filemanager.ui.state.main.ToolboxPluginState
import app.filemanager.ui.state.main.buildPluginPermissionPromptEntry
import app.filemanager.ui.state.main.iconFilePathOrNull
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.koin.compose.koinInject

private val pluginDetailFabPadding = 96.dp

internal class ToolboxPluginDetailScreen(
    private val pluginId: String,
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val pluginState = koinInject<ToolboxPluginState>()
        val plugins by pluginState.plugins.collectAsState()
        val plugin = plugins.firstOrNull { item -> item.pluginId == pluginId }
        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }
        var detailResult by remember { mutableStateOf<Result<ToolboxPluginDetails>?>(null) }
        var showOptionalPermissionsDialog by remember { mutableStateOf(false) }

        suspend fun reloadDetails() {
            detailResult = pluginState.loadPluginDetails(pluginId)
        }

        LaunchedEffect(Unit) {
            pluginState.loadAll()
            reloadDetails()
        }

        LaunchedEffect(plugin?.updatedAt) {
            if (plugin != null) {
                reloadDetails()
            }
        }

        suspend fun showMessage(message: String) {
            snackbarHostState.showSnackbar(
                message = message,
                withDismissAction = true,
                duration = SnackbarDuration.Short,
            )
        }

        suspend fun toggleEnabled() {
            val current = plugin ?: run {
                showMessage("插件不存在")
                return
            }
            pluginState.setEnabled(current.pluginId, !current.enabled)
                .onSuccess {
                    showMessage(if (current.enabled) "已关闭 ${current.name}" else "已启动 ${current.name}")
                    reloadDetails()
                }
                .onFailure { throwable ->
                    showMessage(throwable.message ?: "更新插件状态失败")
                }
        }

        suspend fun confirmDelete() {
            val current = plugin ?: run {
                showMessage("插件不存在")
                return
            }
            val result = snackbarHostState.showSnackbar(
                message = "删除插件 ${current.name}？",
                actionLabel = "删除",
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
            if (result != SnackbarResult.ActionPerformed) return

            pluginState.deletePlugin(current.pluginId)
                .onSuccess {
                    navigator.pop()
                }
                .onFailure { throwable ->
                    showMessage(throwable.message ?: "删除插件失败")
                }
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(plugin?.name ?: "插件详情") },
                    navigationIcon = {
                        IconButton(onClick = { navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = null)
                        }
                    },
                    actions = {
                        if (plugin != null) {
                            IconButton(onClick = { scope.launch { confirmDelete() } }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除插件")
                            }
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                if (plugin != null) {
                    ExtendedFloatingActionButton(
                        onClick = { scope.launch { toggleEnabled() } },
                        icon = {
                            Icon(
                                Icons.Default.PowerSettingsNew,
                                contentDescription = if (plugin.enabled) "关闭插件" else "启动插件",
                            )
                        },
                        text = { Text(if (plugin.enabled) "关闭插件" else "启动插件") },
                    )
                }
            },
        ) { paddingValues ->
            val details = detailResult?.getOrNull()
            val errorMessage = detailResult?.exceptionOrNull()?.message

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentPadding = PaddingValues(bottom = pluginDetailFabPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                val iconPath = details?.iconPath ?: plugin?.iconFilePathOrNull()
                                if (iconPath != null) {
                                    PluginIcon(iconPath, Modifier.size(48.dp))
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Extension,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(48.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = plugin?.name ?: details?.manifest?.name ?: "未知插件",
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                    Text(
                                        text = plugin?.version ?: details?.manifest?.version.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                AssistChip(
                                    onClick = { scope.launch { toggleEnabled() } },
                                    label = { Text(if (plugin?.enabled == false) "已停用" else "已启用") },
                                )
                            }
                            if (!errorMessage.isNullOrBlank()) {
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }

                details?.let { info ->
                    item {
                        PluginDetailItem("插件 ID", info.plugin.pluginId)
                    }
                    item {
                        PluginDetailItem("插件路径", info.plugin.pluginPath)
                    }
                    item {
                        PluginDetailItem("Manifest", info.manifestPath)
                    }
                    item {
                        PluginDetailItem("入口文件", info.entryPath ?: "未找到入口文件")
                    }
                    item {
                        PluginDetailItem("描述", info.manifest.description.ifBlank { "无" })
                    }
                    item {
                        PluginDetailItem("分类", info.manifest.category.name)
                    }
                    item {
                        PluginDetailItem("启动权限", info.manifest.permissions.joinToString().ifBlank { "无" })
                    }
                    item {
                        PluginDetailItem("网站权限", info.manifest.hostPermissions.joinToString().ifBlank { "无" })
                    }
                    item {
                        PluginDetailItem("可选能力", info.manifest.optionalPermissions.joinToString().ifBlank { "无" })
                    }
                    if (info.manifest.optionalPermissions.isNotEmpty()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                FilledTonalButton(
                                    onClick = { showOptionalPermissionsDialog = true },
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null)
                                    Spacer(Modifier.size(8.dp))
                                    Text("管理可选能力")
                                }
                            }
                        }
                    }
                }
            }
        }

        val detailInfo = detailResult?.getOrNull()
        val detailPermissionSelections = remember(detailInfo?.plugin?.updatedAt, detailInfo?.manifest?.optionalPermissions) {
            mutableStateMapOf<String, Boolean>().apply {
                val grantedPermissions = detailInfo?.let { info ->
                    decodePermissionsJson(info.plugin.grantedOptionalPermissionsJson)
                }.orEmpty()
                detailInfo?.manifest?.optionalPermissions.orEmpty().forEach { permission ->
                    this[permission] = permission in grantedPermissions
                }
            }
        }
        if (showOptionalPermissionsDialog && detailInfo != null) {
            PluginPermissionsDialog(
                title = "管理可选能力",
                headline = "${detailInfo.manifest.name} 的可选能力设置",
                helperText = "这里的修改会直接影响后续打开插件时的可用能力。",
                permissions = detailInfo.manifest.optionalPermissions,
                items = detailInfo.manifest.optionalPermissions.map { permission ->
                    buildPluginPermissionPromptEntry(permission)
                },
                selectionState = detailPermissionSelections,
                confirmText = "保存",
                dismissText = "取消",
                onDismiss = { showOptionalPermissionsDialog = false },
                onConfirm = { selectedPermissions ->
                    scope.launch {
                        pluginState.updateOptionalPermissionsSelection(pluginId, selectedPermissions)
                            .onSuccess {
                                showOptionalPermissionsDialog = false
                                showMessage("已更新可选能力")
                                reloadDetails()
                            }
                            .onFailure { throwable ->
                                showMessage(throwable.message ?: "更新可选能力失败")
                            }
                    }
                },
            )
        }
    }
}

@Composable
internal fun ToolboxPluginDetailDialog(
    pluginId: String,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit = onDismiss,
) {
    val pluginState = koinInject<ToolboxPluginState>()
    val plugins by pluginState.plugins.collectAsState()
    val plugin = plugins.firstOrNull { item -> item.pluginId == pluginId }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var detailResult by remember { mutableStateOf<Result<ToolboxPluginDetails>?>(null) }
    var showOptionalPermissionsDialog by remember { mutableStateOf(false) }

    suspend fun reloadDetails() {
        detailResult = pluginState.loadPluginDetails(pluginId)
    }

    LaunchedEffect(Unit) {
        pluginState.loadAll()
        reloadDetails()
    }

    LaunchedEffect(plugin?.updatedAt) {
        if (plugin != null) {
            reloadDetails()
        }
    }

    suspend fun showMessage(message: String) {
        snackbarHostState.showSnackbar(
            message = message,
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
    }

    suspend fun toggleEnabled() {
        val current = plugin ?: run {
            showMessage("插件不存在")
            return
        }
        pluginState.setEnabled(current.pluginId, !current.enabled)
            .onSuccess {
                showMessage(if (current.enabled) "已关闭 ${current.name}" else "已启动 ${current.name}")
                reloadDetails()
            }
            .onFailure { throwable ->
                showMessage(throwable.message ?: "更新插件状态失败")
            }
    }

    suspend fun confirmDelete() {
        val current = plugin ?: run {
            showMessage("插件不存在")
            return
        }
        val result = snackbarHostState.showSnackbar(
            message = "删除插件 ${current.name}？",
            actionLabel = "删除",
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        if (result != SnackbarResult.ActionPerformed) return

        pluginState.deletePlugin(current.pluginId)
            .onSuccess {
                onDeleted()
            }
            .onFailure { throwable ->
                showMessage(throwable.message ?: "删除插件失败")
            }
    }

    val details = detailResult?.getOrNull()
    val errorMessage = detailResult?.exceptionOrNull()?.message

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(plugin?.name ?: "插件详情") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                val iconPath = details?.iconPath ?: plugin?.iconFilePathOrNull()
                                if (iconPath != null) {
                                    PluginIcon(iconPath, Modifier.size(48.dp))
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Extension,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(48.dp),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = plugin?.name ?: details?.manifest?.name ?: "未知插件",
                                        style = MaterialTheme.typography.titleLarge,
                                    )
                                    Text(
                                        text = plugin?.version ?: details?.manifest?.version.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                AssistChip(
                                    onClick = { scope.launch { toggleEnabled() } },
                                    label = { Text(if (plugin?.enabled == false) "已停用" else "已启用") },
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                FilledTonalButton(onClick = { scope.launch { toggleEnabled() } }) {
                                    Text(if (plugin?.enabled == false) "启动" else "关闭")
                                }
                                FilledTonalButton(onClick = { scope.launch { confirmDelete() } }) {
                                    Text("删除")
                                }
                            }

                            if (!errorMessage.isNullOrBlank()) {
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }

                details?.let { info ->
                    item { PluginDetailItem("插件 ID", info.plugin.pluginId) }
                    item { PluginDetailItem("插件路径", info.plugin.pluginPath) }
                    item { PluginDetailItem("Manifest", info.manifestPath) }
                    item { PluginDetailItem("入口文件", info.entryPath ?: "未找到入口文件") }
                    item { PluginDetailItem("描述", info.manifest.description.ifBlank { "无" }) }
                    item { PluginDetailItem("分类", info.manifest.category.name) }
                    item { PluginDetailItem("启动权限", info.manifest.permissions.joinToString().ifBlank { "无" }) }
                    item { PluginDetailItem("网站权限", info.manifest.hostPermissions.joinToString().ifBlank { "无" }) }
                    item { PluginDetailItem("可选能力", info.manifest.optionalPermissions.joinToString().ifBlank { "无" }) }
                    if (info.manifest.optionalPermissions.isNotEmpty()) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                FilledTonalButton(
                                    onClick = { showOptionalPermissionsDialog = true },
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null)
                                    Spacer(Modifier.size(8.dp))
                                    Text("管理可选能力")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
        dismissButton = null,
    )

    val detailPermissionSelections = remember(details?.plugin?.updatedAt, details?.manifest?.optionalPermissions) {
        mutableStateMapOf<String, Boolean>().apply {
            val grantedPermissions = details?.let { info ->
                decodePermissionsJson(info.plugin.grantedOptionalPermissionsJson)
            }.orEmpty()
            details?.manifest?.optionalPermissions.orEmpty().forEach { permission ->
                this[permission] = permission in grantedPermissions
            }
        }
    }
    if (showOptionalPermissionsDialog && details != null) {
        PluginPermissionsDialog(
            title = "管理可选能力",
            headline = "${details.manifest.name} 的可选能力设置",
            helperText = "这里的修改会直接影响后续打开插件时的可用能力。",
            permissions = details.manifest.optionalPermissions,
            items = details.manifest.optionalPermissions.map { permission ->
                buildPluginPermissionPromptEntry(permission)
            },
            selectionState = detailPermissionSelections,
            confirmText = "保存",
            dismissText = "取消",
            onDismiss = { showOptionalPermissionsDialog = false },
            onConfirm = { selectedPermissions ->
                scope.launch {
                    pluginState.updateOptionalPermissionsSelection(pluginId, selectedPermissions)
                        .onSuccess {
                            showOptionalPermissionsDialog = false
                            showMessage("已更新可选能力")
                            reloadDetails()
                        }
                        .onFailure { throwable ->
                            showMessage(throwable.message ?: "更新可选能力失败")
                        }
                }
            },
        )
    }
}

@Composable
private fun PluginDetailItem(
    label: String,
    value: String,
) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = {
            Text(
                text = value,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

private val detailScreenJson = Json { ignoreUnknownKeys = true }

private fun decodePermissionsJson(raw: String): List<String> {
    return runCatching {
        detailScreenJson.decodeFromString(ListSerializer(String.serializer()), raw)
    }.getOrDefault(emptyList())
}
